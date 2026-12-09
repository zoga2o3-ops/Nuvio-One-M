package com.nuvio.app.livetv.data

import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.addons.fetchAddonResponseText
import com.nuvio.app.livetv.model.AddonChannelRef
import com.nuvio.app.livetv.model.AddonChannelSource
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.model.PlaylistSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import android.util.Log
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import com.nuvio.app.livetv.model.CatchupInfo
import com.nuvio.app.livetv.model.DrmInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Catalog types whose entries are things to watch live: "tv" channels, and the sports and events
 * catalogs some add-ons (Sports Streams, MediaFusion) list instead. The same set as the TV and desktop.
 */
internal fun isLiveCatalogType(rawType: String?): Boolean =
    rawType?.trim()?.lowercase() in setOf("tv", "sport", "sports", "events")

/** The type to ask an add-on with: the catalog's own, or "tv" when it does not say. */
internal fun liveCatalogType(rawType: String?): String =
    rawType?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "tv"

private const val MANIFEST_SUFFIX = "/manifest.json"

/**
 * An add-on's address as its list is saved: without "/manifest.json" (in any letter case) and without a
 * trailing slash, keeping any "?…" part. The TV and desktop write it the same way.
 */
internal fun addonBaseOf(manifestUrl: String): String {
    val clean = manifestUrl.trim().trimEnd('/')
    val q = clean.indexOf('?')
    var path = (if (q >= 0) clean.substring(0, q) else clean).trimEnd('/')
    if (path.endsWith(MANIFEST_SUFFIX, ignoreCase = true)) path = path.dropLast(MANIFEST_SUFFIX.length).trimEnd('/')
    return if (q >= 0) path + clean.substring(q) else path
}

/**
 * The id of an add-on's list for one catalog: "addon_" and the first 32 hex characters of the SHA-256 of
 * "<base>|<catalogId>|<type>". The same on the TV, phone and desktop, so two devices that add the same list
 * merge into one, and safe to use as a file name.
 */
internal fun addonListId(addonUrl: String, catalogId: String, type: String?): String {
    val key = "${addonBaseOf(addonUrl)}|$catalogId|${liveCatalogType(type)}"
    val digest = java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
    return "addon_" + digest.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }.take(32)
}

/**
 * The catalog's option names, lowercased, as the TV app reads them: its "extra" options and the older
 * "extraSupported" list (so an add-on that declares "limit" or "date" the old way is asked the same way).
 */
internal fun addonExtraNames(catalog: com.nuvio.app.features.addons.AddonCatalog): Set<String> =
    (catalog.extra.map { it.name } + catalog.legacyExtra).mapTo(HashSet()) { it.trim().lowercase() }

/** Whether two add-on addresses point at the same add-on, with or without "/manifest.json". */
internal fun sameAddonAddress(a: String, b: String): Boolean = addonBaseOf(a) == addonBaseOf(b)

/**
 * The add-on list made from one of an add-on's Live TV catalogs, if it has been added. Matched the
 * way the TV app matches its list, so the picker's ticks and the guide agree.
 */
internal fun addonCatalogPlaylist(
    lists: List<PlaylistSource>,
    addon: ManagedAddon,
    catalog: com.nuvio.app.features.addons.AddonCatalog,
): PlaylistSource? {
    val type = liveCatalogType(catalog.type)
    return lists.firstOrNull {
        it.isAddon && sameAddonAddress(it.url, addon.manifestUrl) && liveCatalogType(it.addonType) == type && it.addonCatalog == catalog.id
    }
}

/** Imports selected `tv` catalogs from installed add-ons as Live TV channels. */
internal object AddonChannelRepository {
    data class Loaded(
        val channels: List<LiveChannel>,
        val counts: Map<String, Int>,
        val errors: Map<String, String>,
    )

    /** Pages read per group, as the TV app: enough for a 30,000 channel list at 200 a page. */
    private const val MAX_PAGES = 150
    /** Channels asked for per page from add-ons whose lists take a "limit". */
    private const val PAGE_LIMIT = 2000
    /** At most this many channels from one list (a runaway add-on can't fill the phone's memory). */
    private const val MAX_CHANNELS = 30_000
    /** Groups of one list read at the same time, as the TV app (paced requests still wait their turn). */
    private const val PARALLEL = 4
    private const val CACHE_MS = 10 * 60_000L
    private var cacheKey: String? = null
    private var cacheAt = 0L
    private var cached = Loaded(emptyList(), emptyMap(), emptyMap())

    /** A saved copy of the channels is used at start-up for this long before the add-ons are read again. */
    private const val SAVED_MAX_AGE_MS = 24 * 60 * 60_000L
    /** Bump when the saved format, or what it is built from, changes. */
    private const val SAVED_VERSION = 1

    /** The saved copy, when it was made from the same lists and is recent enough; otherwise null. */
    private fun readSaved(file: File, key: String, now: Long): Loaded? {
        if (!file.exists()) return null
        return runCatching {
            val root = JSONObject(file.readText())
            if (root.optString("key") != key || now - root.optLong("at") > SAVED_MAX_AGE_MS) return@runCatching null
            val array = root.getJSONArray("channels")
            // An empty copy is never trusted: it can be left from a load that didn't finish.
            if (array.length() == 0) return@runCatching null
            val channels = ArrayList<LiveChannel>(array.length())
            for (i in 0 until array.length()) channels += channelFromJson(array.getJSONObject(i))
            val countsJson = root.getJSONObject("counts")
            val counts = countsJson.keys().asSequence().associateWith { countsJson.getInt(it) }
            Loaded(channels, counts, emptyMap())
        }.onFailure { Log.w("LiveTvAddons", "Saved add-on channel list unreadable", it) }.getOrNull()
    }

    private fun writeSaved(file: File, key: String, loaded: Loaded, now: Long) {
        runCatching {
            val array = JSONArray()
            loaded.channels.forEach { array.put(channelToJson(it)) }
            val root = JSONObject()
                .put("key", key)
                .put("at", now)
                .put("counts", JSONObject(loaded.counts))
                .put("channels", array)
            file.parentFile?.mkdirs()
            // Written to a temporary file first, so a stop in the middle leaves the old copy whole.
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }.onFailure { Log.w("LiveTvAddons", "Could not save the add-on channel list", it) }
    }

    private fun channelToJson(c: LiveChannel): JSONObject {
        fun opt(v: String?): Any = v ?: JSONObject.NULL
        return JSONObject()
            .put("key", c.key)
            .put("sourceId", c.sourceId)
            .put("sourceName", c.sourceName)
            .put("name", c.name)
            .put("tvgId", opt(c.tvgId))
            .put("tvgName", opt(c.tvgName))
            .put("logo", opt(c.logo))
            .put("groupId", c.groupId)
            .put("group", c.group)
            .put("number", c.number)
            .put("url", c.url)
            .put("headers", JSONObject(c.headers))
            .put("catchup", c.catchup?.let {
                JSONObject().put("type", it.type).put("source", opt(it.source)).put("days", it.days)
                    .put("correctionHours", it.correctionHours)
            } ?: JSONObject.NULL)
            .put("drm", c.drm?.let {
                JSONObject().put("scheme", it.scheme).put("license", it.license)
                    .put("licenseHeaders", JSONObject(it.licenseHeaders)).put("manifestType", opt(it.manifestType))
            } ?: JSONObject.NULL)
            .put("addon", c.addon?.let {
                JSONObject().put("manifestUrl", it.manifestUrl).put("addonName", it.addonName)
                    .put("addonLogo", opt(it.addonLogo)).put("channelId", it.channelId).put("channelType", it.channelType)
            } ?: JSONObject.NULL)
    }

    private fun channelFromJson(o: JSONObject): LiveChannel {
        fun str(k: String): String? = if (o.isNull(k)) null else o.getString(k)
        val h = o.getJSONObject("headers")
        val headers = h.keys().asSequence().associateWith { h.getString(it) }
        val catchup = o.optJSONObject("catchup")?.let { c ->
            CatchupInfo(
                type = c.getString("type"),
                source = if (c.isNull("source")) null else c.getString("source"),
                days = c.getInt("days"),
                correctionHours = c.getDouble("correctionHours"),
            )
        }
        val drm = o.optJSONObject("drm")?.let { d ->
            val lh = d.getJSONObject("licenseHeaders")
            DrmInfo(
                scheme = d.getString("scheme"),
                license = d.getString("license"),
                licenseHeaders = lh.keys().asSequence().associateWith { lh.getString(it) },
                manifestType = if (d.isNull("manifestType")) null else d.getString("manifestType"),
            )
        }
        val addon = o.optJSONObject("addon")?.let { a ->
            AddonChannelRef(
                manifestUrl = a.getString("manifestUrl"),
                addonName = a.getString("addonName"),
                addonLogo = if (a.isNull("addonLogo")) null else a.getString("addonLogo"),
                channelId = a.getString("channelId"),
                channelType = a.getString("channelType"),
            )
        }
        return LiveChannel(
            key = o.getString("key"),
            sourceId = o.getString("sourceId"),
            sourceName = o.getString("sourceName"),
            name = o.getString("name"),
            tvgId = str("tvgId"),
            tvgName = str("tvgName"),
            logo = str("logo"),
            groupId = o.getString("groupId"),
            group = o.getString("group"),
            number = o.getInt("number"),
            url = o.getString("url"),
            headers = headers,
            catchup = catchup,
            drm = drm,
            addon = addon,
        )
    }

    /**
     * [onProgress] is told each switched-on list as its read starts, and again after each page with the channels read
     * so far, so the Live TV status line can show a list that is still loading (a large add-on list takes minutes).
     * [onChannels] is given a copy of the channels read so far after each page, so they can be shown while the rest load.
     */
    suspend fun load(
        sources: List<AddonChannelSource>,
        force: Boolean = false,
        onChannels: ((List<LiveChannel>) -> Unit)? = null,
        onProgress: ((AddonChannelSource, Int) -> Unit)? = null,
        /** Where the channels are kept between starts. Without it they are read from the add-ons each time. */
        savedFile: File? = null,
    ): Loaded = withContext(Dispatchers.IO) {
        // Add-on manifests are refreshed asynchronously during app startup. Wait until that
        // initial load settles so selected catalogs aren't mistaken for missing add-ons.
        AddonRepository.initialize()
        val enabled = sources.filter { it.enabled && it.id.isNotBlank() }
        if (enabled.isEmpty()) return@withContext Loaded(emptyList(), emptyMap(), emptyMap())
        val key = "v$SAVED_VERSION|" + enabled.joinToString("|") { it.id }
        val now = System.currentTimeMillis()
        // A saved copy made from these same lists and still recent is shown at once, without waiting for the add-ons.
        if (!force && savedFile != null) {
            readSaved(savedFile, key, now)?.let { saved ->
                cached = saved
                cacheKey = key
                cacheAt = now
                onChannels?.invoke(saved.channels)
                return@withContext saved
            }
        }
        // Lists are matched by the add-on's address (the form the TV saves), so this works before the
        // add-on's manifest URL is known. Wait until the add-ons have settled (see awaitAddonsSettled): there
        // are switched-on lists here, so an empty add-on list means it has not arrived yet (a fresh sign-in).
        awaitAddonsSettled(expectAddons = true)

        if (!force && cached.errors.isEmpty() && key == cacheKey && now - cacheAt < CACHE_MS) return@withContext cached

        val installed = AddonRepository.uiState.value.addons
            .filter { it.enabled && it.manifest != null }
        val channels = ArrayList<LiveChannel>()
        val counts = HashMap<String, Int>()
        val errors = HashMap<String, String>()
        val keys = HashSet<String>()

        enabled.forEach { source ->
            onProgress?.invoke(source, channels.size)
            val addon = installed.firstOrNull { sameAddonAddress(it.manifestUrl, source.manifestUrl) }
            val manifest = addon?.manifest
            if (addon == null || manifest == null) {
                errors[source.id] = "This add-on is no longer installed or enabled."
                counts[source.id] = 0
                Log.w("LiveTvAddons", "Selected add-on is missing or disabled: ${source.addonName}")
                return@forEach
            }
            val catalog = manifest.catalogs.firstOrNull { isLiveCatalogType(it.type) && it.id == source.catalogId }
            if (catalog == null) {
                errors[source.id] = "This Live TV catalog is no longer in the add-on."
                counts[source.id] = 0
                Log.w("LiveTvAddons", "Selected catalog is no longer in ${source.addonName}: ${source.catalogName}")
                return@forEach
            }

            val before = channels.size
            runCatching {
                readCatalog(addon, catalog, source, channels, keys) {
                    // Told after each page, under the same lock the pages are added under, so each copy is whole.
                    val shown = synchronized(channels) { ArrayList(channels).also { onChannels?.invoke(it) } }
                    onProgress?.invoke(source, shown.size)
                }
            }
                .onFailure {
                    errors[source.id] = it.message ?: "The add-on catalog couldn't be loaded."
                    Log.w("LiveTvAddons", "Catalog ${source.addonName}/${source.catalogName} failed: ${it.message}", it)
                }
            counts[source.id] = channels.size - before
            Log.i("LiveTvAddons", "Catalog ${source.addonName}/${source.catalogName}: ${counts[source.id]} channels")
        }

        Loaded(channels, counts, errors).also { loaded ->
            cached = loaded
            cacheKey = key.takeIf { errors.isEmpty() }
            cacheAt = if (errors.isEmpty()) now else 0L
            // Only a complete read is kept, so a failed or partial read never replaces the saved copy.
            if (errors.isEmpty() && savedFile != null && channels.isNotEmpty()) writeSaved(savedFile, key, loaded, now)
        }
    }

    /** Set when a wait for add-ons ran out with none on this phone. Later loads then don't wait again this session. */
    @Volatile private var addonWaitGaveUp = false

    /**
     * Waits until the installed add-ons have settled: none is still refreshing without a manifest, and,
     * when [expectAddons] (this phone has switched-on add-on lists, so it should have add-ons too), the add-on
     * list is not empty. A fresh sign-in can take a moment to bring the add-ons in, so the first wait is up to
     * 10 seconds. If none arrive, later loads in this session don't wait, so a phone without add-ons is not
     * held up on every load. A phone with no add-on lists never calls this with [expectAddons].
     */
    suspend fun awaitAddonsSettled(expectAddons: Boolean) {
        fun settled(state: com.nuvio.app.features.addons.AddonsUiState) =
            (!expectAddons || state.addons.isNotEmpty()) &&
                state.addons.none { it.manifest == null && it.isRefreshing }
        if (settled(AddonRepository.uiState.value)) {
            addonWaitGaveUp = false
            return
        }
        if (addonWaitGaveUp) return
        val arrived = withTimeoutOrNull(10_000) { AddonRepository.uiState.first { settled(it) } }
        if (arrived == null) addonWaitGaveUp = true
    }

    fun invalidate() {
        cacheKey = null
        cacheAt = 0L
        cached = Loaded(emptyList(), emptyMap(), emptyMap())
    }

    private suspend fun readCatalog(
        addon: ManagedAddon,
        catalog: com.nuvio.app.features.addons.AddonCatalog,
        source: AddonChannelSource,
        out: MutableList<LiveChannel>,
        usedKeys: MutableSet<String>,
        onPage: () -> Unit,
    ) {
        val manifestUrl = addon.manifest?.transportUrl ?: return
        val seen = HashSet<String>()
        // As the TV app: one read per genre option, or of the whole list when it has none (with the limit either way).
        val genreReads: List<String?> = genreOptions(catalog).ifEmpty { listOf<String?>(null) }
        val limit = if ("limit" in addonExtraNames(catalog)) PAGE_LIMIT else null

        // Genres are read PARALLEL at a time. A genre that fails is skipped, so one bad group can't take the whole
        // list down with it. Each page is added under the list's lock (see readPages).
        val gate = Semaphore(PARALLEL)
        coroutineScope {
            genreReads.map { genre ->
                async { gate.withPermit { readPages(manifestUrl, catalog, genre, limit, source, addon, out, usedKeys, seen, onPage) } }
            }.awaitAll()
        }
        if (out.isNotEmpty()) return

        // As the TV app: when the genre reads brought nothing and the list can be asked for a day, ask for today's list.
        if ("date" in addonExtraNames(catalog)) {
            val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                .format(java.util.Date())
            readPages(manifestUrl, catalog, null, limit, source, addon, out, usedKeys, seen, onPage, date = today)
            if (out.isNotEmpty()) return
        }

        // Still nothing: read the plain list the way it always was, without the genre, date or limit, which some add-ons refuse.
        readPages(manifestUrl, catalog, null, null, source, addon, out, usedKeys, seen, onPage)
        if (out.isEmpty()) error("The add-on returned no channels for \"${catalog.name}\".")
    }

    /**
     * Reads the pages of one genre (or of the whole list when [genre] is null). Returns false when the first
     * page could not be read, so the caller can move on. A later page that fails keeps what came before it.
     * Channels are added under [out]'s lock, since genres are read at the same time.
     */
    private suspend fun readPages(
        manifestUrl: String,
        catalog: com.nuvio.app.features.addons.AddonCatalog,
        genre: String?,
        limit: Int?,
        source: AddonChannelSource,
        addon: ManagedAddon,
        out: MutableList<LiveChannel>,
        usedKeys: MutableSet<String>,
        seen: MutableSet<String>,
        onPage: () -> Unit,
        date: String? = null,
    ): Boolean {
        var skip = 0
        // As TV's readAll: "already seen" for paging is per genre, so a genre keeps paging when its channels also appear
        // in other genres. The shared set only caps the total (MAX_CHANNELS); a channel listed under two genres is kept under both.
        val seenGenre = HashSet<String>()
        for (page in 0 until MAX_PAGES) {
            if (synchronized(out) { seen.size } >= MAX_CHANNELS) return true
            val extras = buildList {
                genre?.let { add("genre" to it) }
                date?.let { add("date" to it) }
                if (skip > 0 || limit != null) add("skip" to skip.toString())
                limit?.let { add("limit" to it.toString()) }
            }
            val extraSegment = extras.takeIf { it.isNotEmpty() }
                ?.joinToString("&") { (k, v) -> "$k=${java.net.URLEncoder.encode(v, "UTF-8").replace("+", "%20")}" }
            val url = buildAddonResourceUrl(manifestUrl, "catalog", liveCatalogType(catalog.type), catalog.id, extraSegment)
            val raw = try {
                fetchPaced(url, forceRefresh = page > 0 || genre != null)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (page == 0) {
                    Log.w("LiveTvAddons", "Catalog ${catalog.name} (${genre ?: "all"}) page ${page + 1} failed: ${e.message}")
                    return false
                }
                break
            }
            val metas = runCatching { JSONObject(raw).optJSONArray("metas") }.getOrNull()
            if (metas == null) {
                if (page == 0) return false
                break
            }
            var fresh = 0
            synchronized(out) {
                for (i in 0 until metas.length()) {
                    val item = metas.optJSONObject(i) ?: continue
                    val id = item.optString("id").trim().takeIf(String::isNotBlank) ?: continue
                    val name = item.optString("name").trim().takeIf(String::isNotBlank) ?: continue
                    if (!seenGenre.add(id)) continue
                    fresh++
                    if (seen.size >= MAX_CHANNELS) break
                    seen.add(id)
                    // The add-on list's playlist id, as M3U channels carry their playlist's id: the playlist picker filters on it.
                    val sourceId = source.id
                    // Keyed as TV keys a list's channel: the list's id, then the (empty) tvg id, then the name. TV's add-on
                    // channels come from its M3U list, which has no tvg id, so this is the same key on every device.
                    val baseKey = "$sourceId||${name.replace('\n', ' ').replace('\r', ' ')}"
                    var channelKey = baseKey
                    var suffix = 2
                    while (!usedKeys.add(channelKey)) channelKey = "$baseKey#${suffix++}"
                    // The group is named as the other apps name it: the genre, else the list's own name. Its id is the same
                    // title (see LiveTvRepository, which adds the list's id in front only when several IPTV playlists are on).
                    val groupName = genre ?: "${source.addonName} · ${source.catalogName}"
                    out += LiveChannel(
                        key = channelKey,
                        sourceId = sourceId,
                        sourceName = addon.displayTitle,
                        name = name,
                        tvgId = id,
                        tvgName = name,
                        logo = item.optString("logo").ifBlank { null } ?: item.optString("poster").ifBlank { null },
                        groupId = groupName,
                        group = groupName,
                        number = 0,
                        url = "",
                        addon = AddonChannelRef(
                            manifestUrl = manifestUrl,
                            addonName = addon.displayTitle,
                            addonLogo = addon.manifest?.logoUrl,
                            channelId = id,
                            // The type the add-on lists the catalog under: its streams are asked for under it too.
                            // As the TV: the item's own type, else the catalog's (as the add-on writes it).
                            channelType = item.optString("type").trim().ifBlank { catalog.type }.ifBlank { liveCatalogType(catalog.type) },
                        ),
                    )
                }
            }
            onPage()
            if (metas.length() == 0 || fresh == 0) break
            skip += metas.length()
        }
        return true
    }

    /**
     * Background list requests to one add-on server are paced, as the TV app does (12 a minute, since some add-ons
     * such as PenguPlay allow about 15). A "too many requests" reply waits and tries again a few times.
     */
    private const val BACKGROUND_PER_MINUTE = 12
    private val paceMutex = Mutex()
    private val nextAllowedByHost = HashMap<String, Long>()
    /** When an add-on server said "too many requests", the time its requests may start again. */
    private val holdUntilByHost = ConcurrentHashMap<String, Long>()

    internal suspend fun fetchPaced(url: String, forceRefresh: Boolean): String {
        val host = runCatching { java.net.URI(url).host }.getOrNull().orEmpty()
        var tries = 0
        while (true) {
            paceFor(host)
            try {
                return fetchAddonResponseText(url, forceRefresh)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                val tooMany = e.message?.contains("429") == true
                if (!tooMany || ++tries > 3) throw e
                Log.i("LiveTvAddons", "Add-on at $host asked too often; waiting before trying again")
                // Every request to this server waits, not only this one (genres are read at the same time).
                holdUntilByHost[host] = System.currentTimeMillis() + 20_000L
                delay(20_000L)
            }
        }
    }

    /** An add-on on this phone or the home network: not paced, as the TV app (its answers aren't limited). */
    private fun isLocalHost(host: String): Boolean =
        host == "localhost" || host == "::1" || host == "[::1]" || host.startsWith("127.") || host.startsWith("10.") ||
            host.startsWith("192.168.") || Regex("^172\\.(1[6-9]|2\\d|3[01])\\.").containsMatchIn(host) || host.endsWith(".local")

    /** Waits until this server may be asked again: one request every 60 s / [BACKGROUND_PER_MINUTE]. */
    private suspend fun paceFor(host: String) {
        if (isLocalHost(host)) return
        while (true) {
            val hold = (holdUntilByHost[host] ?: 0L) - System.currentTimeMillis()
            if (hold <= 0) break
            delay(hold)
        }
        val gap = 60_000L / BACKGROUND_PER_MINUTE
        val wait = paceMutex.withLock {
            val now = System.currentTimeMillis()
            val at = maxOf(now, nextAllowedByHost[host] ?: 0L)
            nextAllowedByHost[host] = at + gap
            at - now
        }
        if (wait > 0) delay(wait)
    }

    /** The values of the catalog's "genre" option, which are the list's own groups (empty when it has none). */
    private fun genreOptions(catalog: com.nuvio.app.features.addons.AddonCatalog): List<String> {
        // As the TV app: the catalog's "genre" option when it has one (even an empty one), else the older "genres" list.
        val option = catalog.extra.firstOrNull { it.name.equals("genre", ignoreCase = true) }
        val names = if (option != null) option.options else catalog.legacyGenres
        return names.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    private fun addonSourceId(manifestUrl: String): String =
        "addon_${manifestUrl.trimEnd('/').hashCode()}_${manifestUrl.length}"
}
