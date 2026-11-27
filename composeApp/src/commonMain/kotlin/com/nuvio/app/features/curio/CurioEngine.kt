package com.nuvio.app.features.curio

import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watched.isEpisode
import com.nuvio.app.features.watching.application.WatchingState
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal data class CurioDeck(
    val seeds: List<CurioSeed>,
    val movieRows: List<CurioRow> = emptyList(),
    val seriesRows: List<CurioRow> = emptyList(),
) {
    val rows: List<CurioRow> get() = movieRows + seriesRows
    val primaryRow: CurioRow? get() = rows.firstOrNull()
}

internal object CurioEngine {
    suspend fun build(
        sections: List<HomeCatalogSection>,
        watchedItems: List<WatchedItem>,
        watchedKeys: Set<String>,
        fullyWatchedSeriesKeys: Set<String>,
        progressEntries: List<WatchProgressEntry>,
        dismissedKeys: Set<String> = emptySet(),
        reactions: CurioReactions = CurioReactions(),
        mood: CurioMood = CurioMood.ForYou,
        rotationSeed: Int = 0,
        nowYear: Int? = null,
    ): CurioDeck {
        if (sections.isEmpty() && watchedItems.isEmpty()) {
            return CurioDeck(seeds = emptyList())
        }

        val progressById = progressEntries
            .groupBy { it.parentMetaId.trim().lowercase() }
            .mapValues { (_, entries) -> entries.maxByOrNull { it.lastUpdatedEpochMs } }

        val recent = watchedItems
            .asSequence()
            .filterNot(WatchedItem::isEpisode)
            .filterNot { "${it.type}:${it.id}".lowercase() in dismissedKeys }
            .distinctBy { "${it.type}:${it.id}".lowercase() }
            .take(CURIO_SEED_LIMIT)
            .toList()

        val gate = Semaphore(CURIO_METADATA_CONCURRENCY)
        val seedMeta = coroutineScope {
            recent.map { item ->
                async {
                    item to gate.withPermit {
                        MetaDetailsRepository.fetch(type = item.type, id = item.id)
                    }
                }
            }.awaitAll()
        }

        val seeds = seedMeta.mapIndexedNotNull { index, (item, meta) ->
            meta?.let {
                val key = "${item.type}:${item.id}".lowercase()
                val reactionWeight = when (key) {
                    in reactions.loved -> 1.5
                    in reactions.liked -> 1.2
                    else -> 1.0
                }
                val completionWeight = curioCompletionWeight(
                    entry = progressById[item.id.trim().lowercase()],
                    fullyWatched = fullyWatchedSeriesKeys.any { watchedKey ->
                        watchedKey.endsWith(":${item.id}", ignoreCase = true)
                    },
                )
                CurioSeed(
                    name = item.name,
                    type = item.type,
                    genres = it.genres.mapNotNull(String::normalizeCurioGenre).toSet(),
                    recency = index,
                    weight = completionWeight * reactionWeight,
                )
            }
        }

        val candidates = buildList {
            sections.forEach { section -> section.items.forEach { add(CurioCandidate(it)) } }
            seedMeta.forEach { (item, meta) ->
                meta?.moreLikeThis.orEmpty().forEach { pick ->
                    add(CurioCandidate(pick, setOf(item.name)))
                }
            }
        }
            .groupBy { it.item.stableCurioKey() }
            .values
            .map { duplicates ->
                duplicates.first().copy(
                    relatedTo = duplicates.flatMapTo(linkedSetOf()) { it.relatedTo },
                )
            }

        val visibleCandidates = filterUnwatchedCurioCandidates(candidates) { item ->
            WatchingState.isPosterWatched(
                watchedKeys = watchedKeys,
                item = item,
                fullyWatchedSeriesKeys = fullyWatchedSeriesKeys,
            ) || progressById[item.id.trim().lowercase()]?.isResumable == true
        }

        val rowsFor = { sectionCandidates: List<CurioCandidate>, sectionSeeds: List<CurioSeed> ->
            buildCurioRows(
                candidates = sectionCandidates,
                seeds = sectionSeeds,
                dismissedKeys = dismissedKeys,
                reactions = reactions,
                mood = mood,
                rotationSeed = rotationSeed,
                nowYear = nowYear,
            )
        }
        val movieSeeds = seeds
            .filter { curioSectionType(it.type) == CurioContentType.Movies }
            .ifEmpty { seeds }
        val seriesSeeds = seeds
            .filter { curioSectionType(it.type) == CurioContentType.Series }
            .ifEmpty { seeds }

        return CurioDeck(
            seeds = seeds,
            movieRows = rowsFor(
                visibleCandidates.filter { curioSectionType(it.item.type) == CurioContentType.Movies },
                movieSeeds,
            ),
            seriesRows = rowsFor(
                visibleCandidates.filter { curioSectionType(it.item.type) == CurioContentType.Series },
                seriesSeeds,
            ),
        )
    }
}

private fun curioCompletionWeight(
    entry: WatchProgressEntry?,
    fullyWatched: Boolean,
): Double {
    if (entry == null) return if (fullyWatched) 1.25 else 1.0
    if (entry.isEffectivelyCompleted) return 1.3
    val fraction = entry.progressFraction
    return when {
        fraction >= 0.5 -> 1.0
        fraction >= 0.1 -> 0.7
        fraction > 0.0 -> 0.5
        else -> if (fullyWatched) 1.25 else 1.0
    }
}

private fun String.normalizeCurioGenre(): String? =
    trim().takeIf(String::isNotEmpty)?.lowercase()

private const val CURIO_SEED_LIMIT = 8
private const val CURIO_METADATA_CONCURRENCY = 3
