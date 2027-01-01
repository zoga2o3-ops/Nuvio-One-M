package com.nuvio.app.features.watched

import co.touchlab.kermit.Logger
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.details.MetaLookupOutcome
import com.nuvio.app.features.servers.ServerItemRef
import com.nuvio.app.features.simkl.SimklSyncRepository
import com.nuvio.app.features.simkl.toSimklShowIdSiblings
import com.nuvio.app.features.tracking.TrackingProviderId
import com.nuvio.app.features.tracking.TrackingSettingsRepository
import com.nuvio.app.features.tracking.WatchProgressSource
import com.nuvio.app.features.tracking.effectiveWatchProgressSource
import com.nuvio.app.features.tracking.providerId
import com.nuvio.app.features.trakt.TraktProgressRepository
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

private const val AMBIGUOUS_MARKER = "__ambiguous__"

private val log = Logger.withTag("WatchedBadgeBulk")
private val badgeMemory = WatchedBadgeMemory()
private val badgeLock = Mutex()

private class BadgeMeta(val meta: MetaDetails?, val later: Boolean = false)

/** A show's episode list for its watched mark: nothing else about the show is needed, so nothing else is looked up. */
private suspend fun badgeMeta(contentId: String): BadgeMeta = try {
    val known = MetaDetailsRepository.peek(type = "series", id = contentId)
    if (known != null) BadgeMeta(known)
    else if (ServerItemRef.parse(contentId) != null) BadgeMeta(MetaDetailsRepository.fetch(type = "series", id = contentId, cacheResult = false))
    else when (val found = MetaDetailsRepository.fetchLightweight(type = "series", id = contentId)) {
        is MetaLookupOutcome.Loaded -> BadgeMeta(found.meta)
        is MetaLookupOutcome.Throttled -> BadgeMeta(null, later = true)
        MetaLookupOutcome.Unavailable -> BadgeMeta(null)
        MetaLookupOutcome.Failed -> BadgeMeta(MetaDetailsRepository.fetch(type = "series", id = contentId, cacheResult = false))
    }
} catch (e: CancellationException) {
    throw e
} catch (_: Throwable) {
    BadgeMeta(null)
}

suspend fun resolveWatchedBadgesBulk(
    watchedItems: List<WatchedItem>,
    progressEntries: List<WatchProgressEntry>,
    todayIsoDate: String = CurrentDateProvider.todayIsoDate(),
): Boolean = withContext(Dispatchers.Default) {
    val touchedSeriesIds = buildSet {
        watchedItems.forEach { item ->
            if (item.type.isSeriesLikeWatchedType() && item.season != null && item.episode != null) {
                add(item.id)
            }
        }
        progressEntries.forEach { entry ->
            if (entry.parentMetaType.isSeriesLikeWatchedType() && entry.isEpisode && entry.isEffectivelyCompleted) {
                add(entry.parentMetaId)
            }
        }
        WatchedRepository.baseFullyWatchedSeriesKeys().mapNotNullTo(this, ::extractContentIdFromWatchedKey)
    }
    if (touchedSeriesIds.isEmpty()) return@withContext true

    // Use the full watchedKeys from UI state which includes extra keys from
    // provider alternate IDs (e.g. Simkl anime alternate MAL/Kitsu keys).
    val watchedKeys = WatchedRepository.uiState.value.watchedKeys

    log.i { "Bulk badge resolution starting: ${touchedSeriesIds.size} series candidates" }

    // Trackers can know the same episode under other ids, so for them any change means looking again.
    val trackerState = if (TrackingSettingsRepository.uiState.value.watchProgressSource.providerId != null) watchedKeys.hashCode() else 0
    val watchedById = watchedItems.groupBy(WatchedItem::id)
    val finishedById = progressEntries.filter(WatchProgressEntry::isEffectivelyCompleted).groupBy(WatchProgressEntry::parentMetaId)
    val finishedVideos = progressEntries.filter(WatchProgressEntry::isEffectivelyCompleted).mapTo(HashSet(), WatchProgressEntry::videoId)
    fun stateOf(ids: Set<String>): Int {
        val episodes = HashSet<Any?>()
        ids.forEach { id ->
            watchedById[id].orEmpty().forEach { episodes.add(it.season to it.episode) }
            finishedById[id].orEmpty().forEach { episodes.add(it.videoId) }
        }
        return 31 * episodes.hashCode() + trackerState
    }

    val resolvedIds = mutableSetOf<String>()
    val resolvedStates = linkedMapOf<String, Boolean>()
    var asked = 0

    badgeLock.withLock {
        for (contentId in touchedSeriesIds) {
            val now = WatchedClock.nowEpochMs()
            val known = badgeMemory.recall(contentId, todayIsoDate, now, ::stateOf)
            if (known != null) {
                known.key?.let { resolvedStates[it] = known.watched }
                if (known.hasEpisodes) resolvedIds.add(contentId)
                continue
            }
            asked++
            val answer = badgeMeta(contentId)
            if (answer.later) continue
            val meta = answer.meta
            if (meta == null) {
                badgeMemory.missed(contentId, todayIsoDate, now, ::stateOf)
                continue
            }
            val isFullyWatched = WatchedRepository.calculateFullyWatchedSeriesState(
                meta = meta,
                todayIsoDate = todayIsoDate,
                isEpisodeWatched = { episode ->
                    val keys = watchedItemKeys(meta.type, meta.id, episode.season, episode.episode)
                    if (keys.any(watchedKeys::contains)) {
                        true
                    } else {
                        val episodeNumber = episode.episode
                        if (episodeNumber != null) {
                            com.nuvio.app.features.simkl.SimklAnimeWatchedFallback.isWatched(episode.id, episodeNumber)
                        } else {
                            false
                        }
                    }
                },
                isEpisodeCompleted = { episode -> meta.episodePlaybackId(episode) in finishedVideos },
            )
            val key = watchedItemKey(meta.type, meta.id)
            val hasEpisodes = meta.type.isSeriesLikeWatchedType() && meta.videos.isNotEmpty()
            resolvedStates[key] = isFullyWatched
            if (hasEpisodes) resolvedIds.add(contentId)
            badgeMemory.keep(contentId, meta.id, key, isFullyWatched, hasEpisodes, todayIsoDate, ::stateOf)
            yield()
        }
    }

    WatchedRepository.updateFullyWatchedSeriesStates(resolvedStates)
    log.i { "Bulk badge resolution complete: resolved ${resolvedIds.size}/${touchedSeriesIds.size}, looked up $asked" }

    // Sibling expansion
    expandFullyWatchedWithSiblings()
    resolvedIds.size == touchedSeriesIds.size
}

fun expandFullyWatchedWithSiblings() {
    val siblingMap = getActiveProviderSiblingMap()
    if (siblingMap.isEmpty()) {
        WatchedRepository.setExpandedFullyWatchedSeriesKeys(emptySet())
        return
    }

    // Use base keys (without previous sibling expansion) to avoid feedback loops
    val baseKeys = WatchedRepository.baseFullyWatchedSeriesKeys()
    if (baseKeys.isEmpty()) {
        WatchedRepository.setExpandedFullyWatchedSeriesKeys(emptySet())
        return
    }

    // Compute only the sibling-derived keys (not including base keys themselves)
    val siblingKeys = buildSet {
        for (key in baseKeys) {
            val contentId = extractContentIdFromWatchedKey(key) ?: continue
            val siblings = siblingMap[contentId] ?: continue
            siblings.forEach { siblingId ->
                if (siblingId != contentId && !siblingId.startsWith(AMBIGUOUS_MARKER)) {
                    val siblingKey = rebuildWatchedKeyWithSiblingId(key, siblingId)
                    if (siblingKey != null) add(siblingKey)
                }
            }
        }
    }

    if (siblingKeys != WatchedRepository.currentExpandedSiblingKeys()) {
        log.i { "Sibling expansion: ${baseKeys.size} base keys -> +${siblingKeys.size} sibling keys" }
        WatchedRepository.setExpandedFullyWatchedSeriesKeys(siblingKeys)
    }
}

private fun getActiveProviderSiblingMap(): Map<String, Set<String>> {
    val source = TrackingSettingsRepository.uiState.value.watchProgressSource
    val effectiveSource = effectiveWatchProgressSource(
        requestedSource = source,
        isProviderAuthenticated = { providerId ->
            com.nuvio.app.features.tracking.TrackingProviderRegistry.isAuthenticated(providerId)
        },
    )
    return effectiveSource.providerId?.let {
        com.nuvio.app.features.tracking.TrackingProviderRegistry.progressProvider(it)?.showIdSiblings()
    }.orEmpty()
}

private fun extractContentIdFromWatchedKey(key: String): String? {
    // Format: "type:contentId:season:episode"
    // Split from the end to handle contentIds with colons (like "tmdb:123")
    val parts = key.split(':')
    if (parts.size < 4) return null
    // Last two parts are season and episode (-1:-1)
    // First part is type, everything in between is contentId
    val type = parts.first()
    val season = parts[parts.size - 2]
    val episode = parts.last()
    if (season.toIntOrNull() == null || episode.toIntOrNull() == null) return null
    val contentId = parts.subList(1, parts.size - 2).joinToString(":")
    return contentId.takeIf { it.isNotBlank() }
}

private fun rebuildWatchedKeyWithSiblingId(originalKey: String, siblingId: String): String? {
    val parts = originalKey.split(':')
    if (parts.size < 4) return null
    val type = parts.first()
    return watchedItemKey(type = type, id = siblingId)
}

private fun String.isSeriesLikeWatchedType(): Boolean =
    trim().lowercase() in setOf("series", "show", "tv", "tvshow", "anime")
