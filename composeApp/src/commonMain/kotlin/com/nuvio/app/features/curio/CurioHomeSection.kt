package com.nuvio.app.features.curio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioShelfSection
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.curio_dismissed
import org.jetbrains.compose.resources.stringResource

/**
 * The Curio rows on Home, one for each Movies, Series, Documentaries or Anime row switched on in Curio settings.
 * Ported from the TV app (core/curio/CurioHomePicks.kt): each row is that mood's shelf from the Curio page, built from
 * the catalogs Home has loaded and this profile's history.
 */
@Composable
fun CurioHomeSection(
    sections: List<HomeCatalogSection>,
    watchedItems: List<WatchedItem>,
    watchedKeys: Set<String>,
    fullyWatchedSeriesKeys: Set<String>,
    sectionPadding: Dp,
    onPosterClick: ((MetaPreview) -> Unit)?,
    modifier: Modifier = Modifier,
    progressEntries: List<WatchProgressEntry> = emptyList(),
    onSeeAllClick: (() -> Unit)? = null,
) {
    val profileId = ProfileRepository.activeProfileId
    val revision by CurioStateRepository.revision.collectAsStateWithLifecycle()
    val stored = remember(profileId, revision) { CurioStateRepository.current(profileId) }
    var rows by remember(profileId) { mutableStateOf<List<CurioHomeRow>>(emptyList()) }

    LaunchedEffect(
        profileId,
        sections,
        watchedItems,
        watchedKeys,
        fullyWatchedSeriesKeys,
        progressEntries,
        stored,
    ) {
        val keys = stored.homeRowKeys()
        val catalog = curioCatalogOf(sections)
        if (keys.isEmpty() || (catalog.isEmpty() && watchedItems.isEmpty())) {
            rows = emptyList()
            return@LaunchedEffect
        }
        val history = curioHistoryOf(progressEntries, watchedItems)
        val watchedCurioKeys = curioWatchedKeysOf(catalog, watchedKeys, fullyWatchedSeriesKeys)
        val recommendations = if (history.isEmpty()) emptyMap() else CurioTmdb.recommendationsFor(history)
        val pools = CurioMoodLists.pools()
        val episodes = curioEpisodesWatchedOf(watchedItems)
        val nowYear = curioCurrentYear()
        val seed = curioDayRotationSeed()

        // Movies and Series rows come from the mood shelves; Documentaries and Anime have their own filtered shelves.
        val moodShelves = CurioEngine.buildShelves(
            catalog = catalog,
            history = history,
            watchedKeys = watchedCurioKeys,
            reactions = stored.reactions(),
            dismissed = stored.dismissedKeys(),
            rotationSeed = seed,
            nowYear = nowYear,
            episodesWatched = episodes,
            recommendations = recommendations,
            moodPools = pools,
        )
        val filterShelf: suspend (CurioFilter) -> CurioDeck = { filter ->
            val filterItems = CurioGenreCatalogs.fetch(filter)
            CurioEngine.build(
                catalog = filterItems + catalog,
                history = history,
                watchedKeys = watchedCurioKeys,
                reactions = stored.reactions(),
                dismissed = stored.dismissedKeys(),
                mood = CurioMood.ForYou,
                rotationSeed = seed,
                nowYear = nowYear,
                filter = filter,
                episodesWatched = episodes,
                recommendations = recommendations,
                moodPools = pools,
            )
        }

        val built = mutableListOf<CurioHomeRow>()
        for (section in CurioHomeType.entries) {
            if (section.hasMoods) {
                for (mood in CurioMood.entries) {
                    if (curioRowHomeKey(section, mood) !in keys) continue
                    val deck = moodShelves[mood] ?: continue
                    val rowsForKind = deck.rowsFor(if (section == CurioHomeType.Movie) CurioKind.Movie else CurioKind.Series)
                    val picks = rowsForKind.flatMap { it.picks }.distinctBy { curioKeyOf(it.item) }
                    if (picks.isNotEmpty()) built += CurioHomeRow("Curio - ${mood.homeRowTitle()}", picks)
                }
            } else {
                val key = curioRowHomeKey(section, CurioMood.ForYou)
                if (key !in keys) continue
                val filter = if (section == CurioHomeType.Documentary) CurioFilter.Documentary else CurioFilter.Anime
                val picks = filterShelf(filter).rowsFor(null).flatMap { it.picks }.distinctBy { curioKeyOf(it.item) }
                if (picks.isNotEmpty()) built += CurioHomeRow("Curio - ${section.homeRowTitle()}", picks)
            }
        }
        rows = built
    }

    if (rows.isEmpty()) return

    val dismissedMessage = stringResource(Res.string.curio_dismissed)
    val onHide: (CurioPick) -> Unit = { pick ->
        val key = curioKeyOf(pick.item)
        if (key != null) {
            CurioStateRepository.save(profileId, stored.copy(dismissed = (stored.dismissed + key).distinct()))
        }
        NuvioToastController.show(dismissedMessage)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        rows.forEach { row ->
            NuvioShelfSection(
                title = row.title,
                entries = row.picks,
                modifier = Modifier.fillMaxWidth(),
                headerHorizontalPadding = sectionPadding,
                rowContentPadding = PaddingValues(horizontal = sectionPadding),
                onViewAllClick = onSeeAllClick,
                key = { it.item.stableKey() },
            ) { pick ->
                CurioPosterCard(
                    pick = pick,
                    onClick = onPosterClick?.let { { it(pick.item) } },
                    onLongClick = { onHide(pick) },
                )
            }
        }
    }
}

/** One Curio row on Home: its name and its picks. */
private data class CurioHomeRow(val title: String, val picks: List<CurioPick>)
