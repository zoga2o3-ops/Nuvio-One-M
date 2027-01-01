package com.nuvio.app.livetv.studio

import android.content.Context
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.catalog.fetchCatalogPage
import com.nuvio.app.features.debrid.DirectDebridPlaybackResolver
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.home.HomeRepository
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.skip.AutoSkipSegmentType
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.livetv.LiveTv
import com.nuvio.app.livetv.data.ChannelPin
import com.nuvio.app.livetv.data.ChannelSources
import com.nuvio.app.livetv.data.CustomChannelDef
import com.nuvio.app.livetv.data.CustomChannelEntry
import com.nuvio.app.livetv.data.CustomChannels
import com.nuvio.app.livetv.data.SeriesChannels
import com.nuvio.app.livetv.data.toCustomEntry
import com.nuvio.app.livetv.ui.metaMovieEntry
import com.nuvio.app.livetv.ui.metaSeasonOptions
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A kind of release found for a title, and the size of the one it was found on (0: unknown). */
internal data class StudioRelease(val pin: ChannelPin, val bytes: Long) {
    companion object {
        fun of(stream: StreamItem) = StudioRelease(ChannelSources.pinOf(stream), stream.behaviorHints.videoSize ?: 0L)

        /** One of each kind an add-on has, the sharpest and fullest first. */
        fun kindsOf(streams: List<StreamItem>, perAddon: Int): List<StudioRelease> = streams.map(::of)
            .sortedWith(
                compareByDescending<StudioRelease> { it.pin.height }.thenByDescending { it.pin.remux }
                    .thenBy { KINDS.indexOf(it.pin.kind).let { at -> if (at < 0) KINDS.size else at } }
                    .thenBy { LOOKS.indexOf(it.pin.look).let { at -> if (at < 0) LOOKS.size else at } }
                    .thenBy { ChannelSources.soundPlace(it.pin.sound) }
                    .thenByDescending { it.bytes }
            )
            .distinctBy { it.pin.label }
            .let { all ->
                val seen = HashMap<String, Int>()
                all.filter { seen.merge(it.pin.addon, 1, Int::plus)!! <= perAddon }
            }

        private val KINDS = listOf("BluRay", "WEB", "HDTV")
        private val LOOKS = listOf("DV", "HDR10+", "HDR")
    }
}

/** Looks up what Channel Builder shows, and saves what it makes. */
internal object ChannelStudioData {
    private const val MAX_RESULTS = 120
    private const val MAX_RELEASES = 60
    private val titles = ConcurrentHashMap<String, StudioTitle>()
    private val metaSlots = Semaphore(3)

    /** Full details of a title: every episode it has. Null when no add-on answers. */
    suspend fun title(type: String, id: String): StudioTitle? {
        titles["$type:$id"]?.let { return it }
        val meta = metaSlots.withPermit {
            try {
                withTimeoutOrNull(30_000L) { MetaDetailsRepository.fetch(type, id) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        } ?: return null
        val movie = metaMovieEntry(meta)
        val entries = (if (movie != null) listOf(movie) else metaSeasonOptions(meta).flatMap { it.episodes }).map { it.toCustomEntry() }
        val key = entries.firstOrNull()?.titleKey ?: return null
        return StudioTitle(key, meta.name, meta.poster, entries).also {
            titles[key] = it
            titles["$type:$id"] = it
        }
    }

    suspend fun title(key: String): StudioTitle? = title(key.substringBefore(':'), key.substringAfter(':'))

    /** Names of the add-ons that give videos, as their streams carry them. */
    fun sourceAddons(): List<String> = AddonRepository.uiState.value.addons.enabledAddons()
        .filter { a -> a.manifest?.resources?.any { it.name == "stream" } == true }.map { it.displayTitle }.distinct()

    /** What the catalogs already loaded, shown before anything is typed. */
    fun catalogTitles(): List<MetaPreview> =
        HomeRepository.uiState.value.sections.flatMap { it.items }.filter { it.usable() }.distinctBy { it.studioKey() }.take(MAX_RESULTS)

    /** Titles matching [query] from every searchable catalog, growing as the add-ons answer. */
    fun search(query: String): Flow<List<MetaPreview>> = channelFlow {
        val targets = AddonRepository.uiState.value.addons.enabledAddons().mapNotNull { it.manifest }.flatMap { manifest ->
            manifest.catalogs.filter { c ->
                isUsableType(c.type) && c.extra.any { it.name == "search" } && c.extra.none { it.isRequired && it.name != "search" }
            }.map { manifest.transportUrl to it }
        }
        val found = ConcurrentHashMap<Int, List<MetaPreview>>()
        val asking = Semaphore(6)
        targets.forEachIndexed { index, (address, catalog) ->
            launch {
                asking.withPermit {
                    try {
                        val page = withTimeoutOrNull(20_000L) { fetchCatalogPage(address, catalog.type, catalog.id, search = query) } ?: return@withPermit
                        found[index] = page.items.filter { it.usable() }
                        send(ranked(query, found.toSortedMap().values.flatten()))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // One add-on failing leaves the others' results.
                    }
                }
            }
        }
    }.flowOn(Dispatchers.Default)

    /** The kinds of release the add-ons have for [entry], best first, growing as they answer. */
    fun releases(entry: CustomChannelEntry): Flow<List<StudioRelease>> = channelFlow {
        SeriesChannels.streamItems(entry.parentType, entry.toSeriesEpisode()) { soFar ->
            val usable = soFar.filter { it.directPlaybackUrl != null || !it.infoHash.isNullOrBlank() || DirectDebridPlaybackResolver.shouldResolveToPlayableStream(it) }
            trySend(StudioRelease.kindsOf(usable, MAX_RELEASES))
        }
    }.flowOn(Dispatchers.Default)

    /** The schedule [def] would have if it was saved now. */
    suspend fun day(context: Context, def: CustomChannelDef, day: Int): StudioDay = withContext(Dispatchers.Default) {
        val date = nextDate(day, System.currentTimeMillis())
        val start = date.startMs()
        val end = date.plusDays(1).startMs()
        if (def.entries.isEmpty()) return@withContext StudioDay(start, end, emptyList())
        val saved = withContext(Dispatchers.IO) { LiveTv.get(context).repository.customChannelIfSaved(def) }
        StudioDay(start, end, CustomChannels.scheduleFor(saved.copy(entries = def.entries)).showsBetween(start, end))
    }

    /** The channel as it was stored, or null when it couldn't be. */
    suspend fun save(context: Context, def: CustomChannelDef, isNew: Boolean): CustomChannelDef? {
        val repository = LiveTv.get(context).repository
        return try {
            if (isNew) repository.createCustomChannel(def.name, def.poster, def.shuffle, def.entries, def.plan, def.sources, def.id, language = def.language)
            else if (repository.updateCustomChannel(def)) repository.customChannel(def.id) ?: def else null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private fun ranked(query: String, items: List<MetaPreview>): List<MetaPreview> {
        val wanted = query.trim().lowercase()
        return items.distinctBy { it.studioKey() }.sortedBy { item ->
            val name = item.name.lowercase()
            when {
                name == wanted -> 0
                name.startsWith(wanted) -> 1
                name.contains(wanted) -> 2
                else -> 3
            }
        }.take(MAX_RESULTS)
    }
}

/** Whether a movie on a 24/7 channel makes way when its credits start. Until it is chosen, it follows the player's own setting. */
internal object ChannelCredits {
    private fun saved(context: Context) = context.getSharedPreferences("channel_builder", Context.MODE_PRIVATE)

    fun skips(context: Context): Boolean = saved(context).let {
        if (it.contains(KEY)) it.getBoolean(KEY, false) else AutoSkipSegmentType.MOVIE_CREDITS in PlayerSettingsRepository.uiState.value.autoSkipSegmentTypes
    }

    fun set(context: Context, on: Boolean) = saved(context).edit().putBoolean(KEY, on).apply()

    private const val KEY = "skip_movie_credits"
}

private fun isShowType(type: String) = type.lowercase() in setOf("series", "tv", "anime", "show")
private fun isUsableType(type: String) = isShowType(type) || type.equals("movie", ignoreCase = true)
internal val MetaPreview.isShow: Boolean get() = isShowType(type)
private fun MetaPreview.usable() = name.isNotBlank() && isUsableType(type)

/** The type its details are asked for under. */
internal val MetaPreview.studioType: String get() = if (isShow) "series" else "movie"

/** The key this title has on a channel. */
internal fun MetaPreview.studioKey(): String = studioType + ":" + SeriesChannels.canonicalId(id, null)
