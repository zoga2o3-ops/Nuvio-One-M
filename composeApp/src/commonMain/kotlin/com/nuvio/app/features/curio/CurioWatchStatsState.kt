
package com.nuvio.app.features.curio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.curio.engine.curioNowMs
import com.nuvio.app.features.home.HomeRepository
import com.nuvio.app.features.library.LibraryItem
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.settings.ProfileTitleFacts
import com.nuvio.app.features.settings.ProfileTitleFactsStore
import com.nuvio.app.features.settings.ProfileTitleHydrationRequest
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The span the watch time, titles, balance and Taste DNA cover. The level and XP always count everything. */
internal enum class CurioStatsRange(val days: Int?) { Week(7), Month(30), All(null) }

/** Everything the stats are worked out from, for the profile in use. */
internal class CurioStatsInputs(
    val progress: List<CurioWatchEntry>,
    val watched: List<CurioWatchedRow>,
    val library: List<LibraryItem>,
    val fullyWatchedSeriesIds: Set<String>,
    val genresById: Map<String, List<String>>,
    val facts: Map<String, CurioTitleRuntimes>,
) {
    fun build(range: CurioStatsRange): CurioWatchStats {
        val cutoff = range.days?.let { curioNowMs() - it * DAY_MS }
            ?: return buildCurioWatchStats(progress, genresById, watched, facts, library, fullyWatchedSeriesIds)
        // Only what was watched in the span counts.
        return buildCurioWatchStats(
            progress.filter { it.lastWatched >= cutoff },
            genresById,
            watched.filter { it.watchedAt >= cutoff },
            facts,
            library,
            emptySet(),
        )
    }

    private companion object {
        const val DAY_MS = 86_400_000L
    }
}

/**
 * The stats' inputs, following the profile's history. Runtimes and genres come from the titles' own details, which the
 * Profile page keeps on file too; [hydrate] looks up the ones that are missing, a few at a time, and the numbers then
 * replace the usual 115 minutes for a film and 42 for an episode.
 */
@Composable
internal fun rememberCurioStatsInputs(hydrate: Boolean): CurioStatsInputs? {
    val progressState by WatchProgressRepository.uiState.collectAsStateWithLifecycle()
    val watchedState by WatchedRepository.uiState.collectAsStateWithLifecycle()
    val seriesKeys by WatchedRepository.fullyWatchedSeriesKeys.collectAsStateWithLifecycle()
    val libraryState by LibraryRepository.uiState.collectAsStateWithLifecycle()
    val homeState by HomeRepository.uiState.collectAsStateWithLifecycle()
    val titleFacts by ProfileTitleFactsStore.facts.collectAsStateWithLifecycle()

    val inputs by produceState<CurioStatsInputs?>(
        null,
        progressState.entries,
        watchedState.items,
        seriesKeys,
        libraryState.items,
        homeState.sections,
        titleFacts,
    ) {
        value = withContext(Dispatchers.Default) {
            val genresById = HashMap<String, List<String>>()
            homeState.sections.forEach { section ->
                section.items.forEach { item ->
                    if (item.genres.isNotEmpty()) genresById.getOrPut(item.id.trim().lowercase()) { item.genres }
                }
            }
            CurioStatsInputs(
                progress = curioWatchEntriesOf(progressState.entries),
                watched = curioWatchedRowsOf(watchedState.items),
                library = libraryState.items,
                fullyWatchedSeriesIds = curioSeriesIdsOf(seriesKeys),
                genresById = genresById,
                facts = titleFacts.mapValues { (_, facts) -> facts.toCurio() },
            )
        }
    }

    LaunchedEffect(Unit) { ProfileTitleFactsStore.ensureLoaded() }
    val wanted = remember(inputs?.progress, inputs?.watched, inputs?.fullyWatchedSeriesIds) {
        inputs?.let(::curioFactKeysOf).orEmpty()
    }
    LaunchedEffect(hydrate, wanted) {
        if (hydrate && wanted.isNotEmpty()) {
            ProfileTitleFactsStore.hydrate(ProfileTitleHydrationRequest(wanted, wanted, wanted, wanted))
        }
    }
    return inputs
}

/** The titles whose runtimes and genres the stats use: the ones that count as watched, then every watched mark. */
private fun curioFactKeysOf(inputs: CurioStatsInputs): List<String> {
    val keys = LinkedHashSet(curioTypeBalanceTitleKeys(inputs.progress, inputs.watched, inputs.fullyWatchedSeriesIds))
    inputs.watched.forEach { row ->
        val kind = curioContentKind(row.contentType) ?: return@forEach
        val id = row.contentId.trim()
        if (id.isNotBlank()) keys += "$kind:$id"
    }
    return keys.toList()
}

private fun ProfileTitleFacts.toCurio() = CurioTitleRuntimes(
    movieRuntimeMinutes = runtimeMinutes,
    episodeRuntimeMinutes = episodeRuntimeMinutes.entries.associate { (key, minutes) ->
        ((key shr 32).toInt() to (key and 0xFFFFFFFFL).toInt()) to minutes
    },
    genres = curioCleanGenres(genres),
)

/** The show ids in the watched list's own keys, which read "series:tt123:-1:-1". */
internal fun curioSeriesIdsOf(keys: Set<String>): Set<String> =
    keys.mapTo(HashSet()) { it.removeSuffix(":-1:-1").substringAfter(':') }
