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
import org.json.JSONObject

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

    private const val PAGE_SIZE = 100
    private const val MAX_PAGES = 5
    private const val CACHE_MS = 10 * 60_000L
    private var cacheKey: String? = null
    private var cacheAt = 0L
    private var cached = Loaded(emptyList(), emptyMap(), emptyMap())

    suspend fun load(sources: List<AddonChannelSource>, force: Boolean = false): Loaded = withContext(Dispatchers.IO) {
        // Add-on manifests are refreshed asynchronously during app startup. Wait until that
        // initial load settles so selected catalogs aren't mistaken for missing add-ons.
        AddonRepository.initialize()
        val enabled = sources.filter { it.enabled && it.id.isNotBlank() }
        if (enabled.isEmpty()) return@withContext Loaded(emptyList(), emptyMap(), emptyMap())
        // Lists are matched by the add-on's address (the form the TV saves), so this works before the
        // add-on's manifest URL is known. Wait until the add-ons have settled (see awaitAddonsSettled): there
        // are switched-on lists here, so an empty add-on list means it has not arrived yet (a fresh sign-in).
        awaitAddonsSettled(expectAddons = true)

        val key = enabled.joinToString("|") { it.id }
        val now = System.currentTimeMillis()
        if (!force && cached.errors.isEmpty() && key == cacheKey && now - cacheAt < CACHE_MS) return@withContext cached

        val installed = AddonRepository.uiState.value.addons
            .filter { it.enabled && it.manifest != null }
        val channels = ArrayList<LiveChannel>()
        val counts = HashMap<String, Int>()
        val errors = HashMap<String, String>()
        val keys = HashSet<String>()

        enabled.forEach { source ->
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
            runCatching { readCatalog(addon, catalog, source, channels, keys) }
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
    ) {
        val manifestUrl = addon.manifest?.transportUrl ?: return
        val seen = HashSet<String>()
        repeat(MAX_PAGES) { page ->
            val extra = if (page == 0) null else "skip=${page * PAGE_SIZE}"
            val url = buildAddonResourceUrl(manifestUrl, "catalog", liveCatalogType(catalog.type), catalog.id, extra)
            val raw = fetchAddonResponseText(url, forceRefresh = page > 0)
            val metas = JSONObject(raw).optJSONArray("metas")
                ?: error("Catalog response did not include channel items.")
            var fresh = 0
            for (i in 0 until metas.length()) {
                val item = metas.optJSONObject(i) ?: continue
                val id = item.optString("id").trim().takeIf(String::isNotBlank) ?: continue
                val name = item.optString("name").trim().takeIf(String::isNotBlank) ?: continue
                if (!seen.add(id)) continue
                // The add-on list's playlist id, as M3U channels carry their playlist's id: the playlist picker filters on it.
                val sourceId = source.id
                val baseKey = "$sourceId|${catalog.id}|$id"
                var channelKey = baseKey
                var suffix = 2
                while (!usedKeys.add(channelKey)) channelKey = "$baseKey#${suffix++}"
                out += LiveChannel(
                    key = channelKey,
                    sourceId = sourceId,
                    sourceName = addon.displayTitle,
                    name = name,
                    tvgId = id,
                    tvgName = name,
                    logo = item.optString("logo").ifBlank { null } ?: item.optString("poster").ifBlank { null },
                    groupId = "$sourceId::${catalog.id}",
                    group = "${addon.displayTitle} · ${catalog.name}",
                    number = 0,
                    url = "",
                    addon = AddonChannelRef(
                        manifestUrl = manifestUrl,
                        addonName = addon.displayTitle,
                        addonLogo = addon.manifest.logoUrl,
                        channelId = id,
                        // The type the add-on lists the catalog under: its streams are asked for under it too.
                        // As the TV: the item's own type, else the catalog's (as the add-on writes it).
                        channelType = item.optString("type").trim().ifBlank { catalog.type }.ifBlank { liveCatalogType(catalog.type) },
                    ),
                )
                fresh++
            }
            if (fresh == 0 || metas.length() < PAGE_SIZE) return
        }
    }

    private fun addonSourceId(manifestUrl: String): String =
        "addon_${manifestUrl.trimEnd('/').hashCode()}_${manifestUrl.length}"
}
