package com.nuvio.app.features.curio

import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watching.application.WatchingState
import com.nuvio.app.features.watchprogress.WatchProgressEntry

/**
 * Adapts the phone's own state (Home's loaded catalogs, watched titles and watch progress) to the inputs Curio's
 * engine reads. Nothing is fetched here.
 */

/** Every title Home has already loaded, in one list. */
internal fun curioCatalogOf(sections: List<HomeCatalogSection>): List<MetaPreview> =
    sections.flatMap { it.items }

/** Titles that count as watched for Curio: an explicit watched mark, or a finished series. */
internal fun curioWatchedKeysOf(
    items: List<MetaPreview>,
    watchedKeys: Set<String>,
    fullyWatchedSeriesKeys: Set<String>,
): Set<String> = items
    .filter { item ->
        WatchingState.isPosterWatched(
            watchedKeys = watchedKeys,
            item = item,
            fullyWatchedSeriesKeys = fullyWatchedSeriesKeys,
        )
    }
    .mapNotNullTo(HashSet()) { curioKeyOf(it) }

/**
 * The profile's history as Curio reads it, as the TV app builds it: the latest episode of each show (its next-up
 * seed), plus every title watched past 80%. Titles only started are not history, and a watched film with no progress
 * entry is not history either; it is still excluded from suggestions through [curioWatchedKeysOf].
 */
internal fun curioHistoryOf(
    progress: List<WatchProgressEntry>,
    watchedItems: List<WatchedItem>,
): List<CurioHistoryEntry> {
    val entries = progress.map { entry ->
        CurioHistoryEntry(
            contentId = entry.parentMetaId,
            name = entry.title,
            contentType = entry.parentMetaType.ifBlank { entry.contentType },
            season = entry.seasonNumber,
            episode = entry.episodeNumber,
            lastWatched = entry.lastUpdatedEpochMs,
            progressFraction = entry.progressFraction(),
            position = entry.lastPositionMs,
            completed = entry.isCompleted,
        )
    }
    val seeds = entries
        .filter { it.season != null || it.contentType.equals("series", ignoreCase = true) }
        .groupBy { it.contentId.trim().lowercase() }
        .map { (_, episodes) -> episodes.maxBy { it.lastWatched } }
    val enough = entries.filter { it.completed || it.progressFraction >= CURIO_TASTE_FRACTION }
    return seeds + enough.filter { p -> seeds.none { s -> s.contentId == p.contentId && s.season == p.season } }
}

/** Share of a title that must be watched before Curio counts it as taste, so credits can be skipped. */
private const val CURIO_TASTE_FRACTION = 0.8f

/** Watched episodes per show, keyed by the lowercased show id, so a show weighs by how much was watched. */
internal fun curioEpisodesWatchedOf(watchedItems: List<WatchedItem>): Map<String, Int> =
    watchedItems
        .filter { it.episode != null }
        .groupBy { it.id.trim().lowercase() }
        .mapValues { (_, episodes) -> episodes.distinctBy { it.season to it.episode }.size }

private fun WatchProgressEntry.progressFraction(): Float {
    val percent = progressPercent
    if (percent != null) return (percent / 100f).coerceIn(0f, 1f)
    if (durationMs <= 0L) return 0f
    return (lastPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
}
