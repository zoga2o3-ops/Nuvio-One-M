package com.nuvio.app.music.next

import com.nuvio.app.music.next.compat.HideFromSwift

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.core.youtube.YtPlayerClient
import com.nuvio.app.core.youtube.YtStreamFormat
import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.sources.TrackMatcher
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile

internal class MusicUnplayable(message: String, val lasting: Boolean) : IllegalStateException(message)

@HideFromSwift
data class ResolvedMusicStream(
    val videoId: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val mimeType: String? = null,
    val carriesVideo: Boolean = false,
    val cacheKey: String? = null,
    val sourceName: String? = null,
    val lookedUpAt: Long = musicElapsedRealtimeMs(),
    val audioOnly: Boolean = false,
) {
    val isFresh: Boolean get() = musicElapsedRealtimeMs() - lookedUpAt < 20 * 60 * 1000L
}

/**
 * Resolves Music streams on iOS for the source selector, Stream Info and source checks.
 *
 * Audio playback itself stays in the existing AVPlayer engine; the resolver uses the same YouTube
 * player client ([YtPlayerClient]) and the ported Monochrome / add-on sources so picking a source
 * in the new UI produces the same stream the player asks for.
 */
@HideFromSwift
object MusicStreamResolver {
    private const val TAG = "MusicStream"
    private const val ADDON_STREAM_TTL_MS = 4 * 60 * 1000L
    private const val PICK_PREFS = "music_source_pick"
    private const val PICK_KEY = "picked"
    private const val FALLBACK_WAIT_MS = 15_000L

    private val cache = ConcurrentHashMap<String, ResolvedMusicStream>()
    private val forcedStreams = ConcurrentHashMap<String, ResolvedMusicStream>()

    @Volatile
    private var initialized = false

    @Volatile
    private var appContext: Context? = null

    private var pickPrefs: SharedPreferences? = null

    @Volatile
    private var forced: ForcedProvider? = null

    /**
     * The source the listener last picked, for any song: the next songs try it first too, and a song it has nothing
     * for plays from the usual source without losing the choice.
     */
    @Volatile
    private var sticky: String? = null

    /** The source the listener last picked, kept across songs and launches; null when none was picked. */
    val pickedProviderId: String? get() = sticky

    private val _missed = MutableStateFlow<SourceMiss?>(null)
    val missed: StateFlow<SourceMiss?> = _missed.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        val app = context.applicationContext
        appContext = app
        pickPrefs = app.getSharedPreferences(PICK_PREFS, Context.MODE_PRIVATE)
        sticky = pickPrefs?.getString(PICK_KEY, null)?.takeIf { it.isNotBlank() }
        runCatching { MusicMonochrome.init(app) }
        runCatching { MusicAddonRegistry.init(app) }
        initialized = true
    }

    internal fun missFor(videoId: String): SourceMiss? =
        _missed.value?.takeIf { it.videoId == videoId }

    private fun addonsForPick(): List<ProviderAddon> =
        MusicAddonRegistry.configs.value.map {
            ProviderAddon(it.id, it.displayName, it.enabled, it.requiresLossless)
        }

    private fun labelOf(providerId: String): String = when {
        providerId == MusicProviderIds.YOUTUBE -> MusicProviderIds.YOUTUBE_LABEL
        providerId == MusicProviderIds.MONOCHROME -> MusicProviderIds.MONOCHROME_LABEL
        else -> addonsForPick().firstOrNull { MusicProviderIds.addon(it.id) == providerId }?.name ?: providerId
    }

    private fun isLosslessSource(providerId: String): Boolean =
        providerId == MusicProviderIds.MONOCHROME ||
            MusicProviderIds.addonConfigId(providerId)
                ?.let { id -> MusicAddonRegistry.configs.value.firstOrNull { it.id == id }?.requiresLossless } == true

    private suspend fun resolveLossless(song: Song): ResolvedMusicStream? {
        if (!MusicMonochrome.enabled) return null
        if (MusicSettings.dataSaverActive.value) return null
        cached(song.videoId)?.takeIf { it.sourceName == "Monochrome" }?.let { return it }
        val stream = MusicMonochrome.resolve(
            videoId = song.videoId,
            title = song.title,
            artist = song.artist,
            durationMs = TrackMatcher.secondsOf(song.durationText)?.let { it * 1000L },
            album = song.albumName,
        ) ?: return null
        remember(stream)
        return stream
    }

    /** [song] on [providerId]: the lookup already running or answered, or a new one. Never throws. */
    private fun lookupFrom(song: Song, providerId: String) =
        MusicSourceProbe.lookup(song.videoId, providerId) {
            try {
                withContext(Dispatchers.IO) { resolveFrom(providerId, song) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }

    /** Starts looking [song] up on each of [providerIds] but YouTube, for the marks next to the sources. */
    fun checkSources(song: Song, providerIds: List<String>) {
        providerIds.filter { it != MusicProviderIds.YOUTUBE }.forEach { lookupFrom(song, it) }
    }

    private fun dropPick() {
        sticky = null
        forced = null
        _missed.value = null
        pickPrefs?.edit()?.remove(PICK_KEY)?.apply()
    }

    fun providerOptionsFor(song: Song): List<MusicStreamProvider> {
        val downloaded = MusicDownloads.state.value.entry(song.videoId)?.status == MusicDownloadStatus.COMPLETE
        return streamProviderOptions(
            videoId = song.videoId,
            isVideo = song.isVideo,
            isLocal = song.localUri != null || downloaded,
            monochromeOn = MusicMonochrome.enabled,
            dataSaverActive = MusicSettings.dataSaverActive.value,
            addons = addonsForPick(),
        )
    }

    /** Plays [videoId] from [providerId] the next time it is resolved, and the songs after it too. */
    fun forceProvider(videoId: String, providerId: String) {
        forced?.takeIf { it.videoId != videoId }?.let { forcedStreams.remove(it.videoId) }
        forced = ForcedProvider(videoId, providerId)
        sticky = providerId
        _missed.value = null
        pickPrefs?.edit()?.putString(PICK_KEY, providerId)?.apply()
        MusicSourceProbe.forget(videoId, providerId)
        forcedStreams.remove(videoId)
    }

    fun forcedProviderId(videoId: String): String? = forcedProviderFor(forced, videoId)

    fun releaseForcedExcept(playingVideoId: String) {
        val stale = forced?.takeIf { forcedProviderIsStale(it, playingVideoId) } ?: return
        forced = null
        forcedStreams.remove(stale.videoId)
    }

    /**
     * The stream [song] plays from when a source was forced for it, or null when none was (the caller then
     * resolves as usual) or the forced source had nothing.
     */
    suspend fun resolveForced(song: Song): ResolvedMusicStream? {
        releaseForcedExcept(song.videoId)
        val providerId = pickedProviderFor(forced, sticky, song.videoId) ?: return null
        when (pickState(providerId, MusicMonochrome.enabled, MusicSettings.dataSaverActive.value, addonsForPick())) {
            PickState.GONE -> {
                dropPick()
                return null
            }
            PickState.PAUSED -> return null
            PickState.READY -> Unit
        }
        val chain = pickChain(
            providerId,
            MusicMonochrome.enabled && !MusicSettings.dataSaverActive.value,
            addonsForPick(),
        )
        val pending = chain.map { id -> id to if (id == MusicProviderIds.YOUTUBE) null else lookupFrom(song, id) }
        var stream: ResolvedMusicStream? = null
        var playedFrom: String? = null
        for ((id, lookup) in pending) {
            val found = try {
                when {
                    lookup == null -> withContext(Dispatchers.IO) { resolveFrom(id, song) }
                    id == providerId -> lookup.await()
                    else -> withTimeoutOrNull(FALLBACK_WAIT_MS) { lookup.await() }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (found != null) {
                stream = found
                playedFrom = id
                break
            }
        }
        if (stream == null || playedFrom == null) {
            forced = null
            if (providerId != MusicProviderIds.YOUTUBE || MusicAddonRegistry.isAddonTrack(song.videoId)) {
                _missed.value = SourceMiss(song.videoId, providerId, labelOf(providerId), isLosslessSource(providerId))
            }
            return null
        }
        if (playedFrom != providerId && idFallbackLabel(playedFrom) != null) {
            _missed.value = SourceMiss(
                videoId = song.videoId,
                providerId = providerId,
                label = labelOf(providerId),
                lossless = isLosslessSource(providerId),
                fallbackLabel = labelOf(playedFrom),
            )
        }
        forcedStreams[stream.videoId] = stream
        remember(stream)
        return stream
    }

    private fun idFallbackLabel(playedFrom: String): String? =
        if (playedFrom == MusicProviderIds.YOUTUBE) null else labelOf(playedFrom)

    private fun remember(stream: ResolvedMusicStream) {
        if (cache.size >= 64) cache.clear()
        cache[stream.videoId] = stream
    }

    /** Records the stream the AVPlayer engine actually resolved, so Stream Info has the real host and format. */
    internal fun noteResolved(
        videoId: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        mimeType: String? = null,
        sourceName: String? = null,
        audioOnly: Boolean = false,
    ) {
        if (videoId.isBlank() || url.isBlank()) return
        remember(
            ResolvedMusicStream(
                videoId = videoId,
                url = url,
                headers = headers,
                mimeType = mimeType,
                sourceName = sourceName,
                audioOnly = audioOnly,
            )
        )
    }

    internal fun forget(videoId: String) {
        cache.remove(videoId)
    }

    fun activeStream(videoId: String): ResolvedMusicStream? =
        forcedStreams[videoId]?.takeIf { it.isFresh } ?: cached(videoId)

    fun cached(videoId: String): ResolvedMusicStream? =
        cache[videoId]?.takeIf { stream ->
            val ttl = if (MusicAddonRegistry.isAddonTrack(videoId) || stream.sourceName == "Monochrome") {
                ADDON_STREAM_TTL_MS
            } else {
                20 * 60 * 1000L
            }
            musicElapsedRealtimeMs() - stream.lookedUpAt < ttl
        }

    /** Blocking; call from an IO dispatcher. */
    fun resolve(videoId: String, withVideo: Boolean = false): ResolvedMusicStream {
        val known = cached(videoId)
        known?.let { return it }
        if (MusicAddonRegistry.isAddonTrack(videoId)) {
            val stream = MusicAddonRegistry.resolveStream(videoId).getOrThrow()
            val resolved = ResolvedMusicStream(
                videoId = videoId,
                url = stream.url,
                mimeType = stream.resolvedMimeType(),
                sourceName = stream.sourceName ?: MusicAddonRegistry.sourceName(videoId),
            )
            remember(resolved)
            return resolved
        }
        val formats = kotlinx.coroutines.runBlocking(Dispatchers.IO) {
            YtPlayerClient.audioStreams(videoId).getOrThrow()
        }
        val picked = pickAudioFormat(formats)
            ?: throw MusicUnplayable("No playable audio stream for this track.", lasting = false)
        val url = picked.url?.takeIf { it.isNotBlank() }
            ?: throw MusicUnplayable("This track's stream address isn't valid.", lasting = false)
        val resolved = ResolvedMusicStream(
            videoId = videoId,
            url = url,
            mimeType = picked.mimeBase,
            sourceName = MusicProviderIds.YOUTUBE_LABEL,
            audioOnly = true,
        )
        remember(resolved)
        return resolved
    }

    private suspend fun resolveFrom(providerId: String, song: Song): ResolvedMusicStream? {
        val videoId = song.videoId
        return when {
            providerId == MusicProviderIds.YOUTUBE && MusicAddonRegistry.isAddonTrack(videoId) -> {
                val copy = YtMusicRepository.songOnYouTube(song) ?: return null
                forget(copy.videoId)
                resolveYouTube(copy.videoId)?.copy(videoId = videoId, sourceName = MusicProviderIds.YOUTUBE_LABEL)
            }
            providerId == MusicProviderIds.YOUTUBE -> {
                forget(videoId)
                resolveYouTube(videoId)
            }
            providerId == MusicProviderIds.MONOCHROME -> {
                if (!MusicMonochrome.enabled) return null
                MusicMonochrome.resolve(
                    videoId = videoId,
                    title = song.title,
                    artist = song.artist,
                    durationMs = TrackMatcher.secondsOf(song.durationText)?.let { it * 1000L },
                    album = song.albumName,
                    patient = true,
                )
            }
            else -> {
                val configId = MusicProviderIds.addonConfigId(providerId) ?: return null
                val own = MusicAddonRegistry.parseTrackKey(videoId)?.first == configId
                val stream = if (own) {
                    MusicAddonRegistry.resolveStream(videoId, ignoreOutputCheck = true).getOrNull()
                } else {
                    MusicAddonRegistry.substitute(song, onlyConfigId = configId)
                } ?: return null
                ResolvedMusicStream(
                    videoId = videoId,
                    url = stream.url,
                    mimeType = stream.resolvedMimeType(),
                    sourceName = stream.sourceName,
                    audioOnly = true,
                )
            }
        }
    }

    private suspend fun resolveYouTube(videoId: String): ResolvedMusicStream? {
        val formats = YtPlayerClient.audioStreams(videoId).getOrNull() ?: return null
        val picked = pickAudioFormat(formats) ?: return null
        val url = picked.url?.takeIf { it.isNotBlank() } ?: return null
        val stream = ResolvedMusicStream(
            videoId = videoId,
            url = url,
            mimeType = picked.mimeBase,
            sourceName = MusicProviderIds.YOUTUBE_LABEL,
            audioOnly = true,
        )
        remember(stream)
        return stream
    }

    /** AVPlayer plays AAC in MP4 natively; pick the best one inside the chosen quality ceiling. */
    private fun pickAudioFormat(formats: List<YtStreamFormat>): YtStreamFormat? {
        val cap = MusicSettings.audioQuality.value.maxKbps * 1000
        val aac = formats.filter { it.mimeBase == "audio/mp4" && !it.url.isNullOrBlank() }
            .sortedByDescending { it.bitrate }
        aac.firstOrNull { it.bitrate <= cap }?.let { return it }
        aac.lastOrNull()?.let { return it }
        return formats.firstOrNull { !it.url.isNullOrBlank() }
    }
}
