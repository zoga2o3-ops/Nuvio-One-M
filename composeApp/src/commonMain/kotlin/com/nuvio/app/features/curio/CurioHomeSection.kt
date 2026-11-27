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
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.curio_dismissed
import nuvio.composeapp.generated.resources.curio_movies_title
import nuvio.composeapp.generated.resources.curio_series_title
import org.jetbrains.compose.resources.stringResource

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
    var deck by remember(profileId) { mutableStateOf<CurioDeck?>(null) }
    var loading by remember(profileId) { mutableStateOf(false) }

    LaunchedEffect(
        profileId,
        sections,
        watchedItems,
        watchedKeys,
        fullyWatchedSeriesKeys,
        progressEntries,
        stored,
    ) {
        if (sections.isEmpty() && watchedItems.isEmpty()) {
            deck = null
            return@LaunchedEffect
        }
        loading = true
        deck = CurioEngine.build(
            sections = sections,
            watchedItems = watchedItems,
            watchedKeys = watchedKeys,
            fullyWatchedSeriesKeys = fullyWatchedSeriesKeys,
            progressEntries = progressEntries,
            dismissedKeys = stored.dismissedKeys(),
            reactions = stored.reactions(),
            mood = stored.mood(),
            rotationSeed = curioDayRotationSeed(),
            nowYear = curioCurrentYear(),
        )
        loading = false
    }

    val moviePicks = deck?.movieRows?.firstOrNull()?.picks.orEmpty()
    val seriesPicks = deck?.seriesRows?.firstOrNull()?.picks.orEmpty()
    if (loading || (moviePicks.isEmpty() && seriesPicks.isEmpty())) return

    val dismissedMessage = stringResource(Res.string.curio_dismissed)
    val onHide: (CurioPick) -> Unit = { pick ->
        CurioStateRepository.save(
            profileId,
            stored.copy(
                dismissed = (stored.dismissed + pick.item.stableCurioKey()).distinct(),
            ),
        )
        NuvioToastController.show(dismissedMessage)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (moviePicks.isNotEmpty()) {
            CurioShelf(
                title = stringResource(Res.string.curio_movies_title),
                picks = moviePicks,
                sectionPadding = sectionPadding,
                onPosterClick = onPosterClick,
                onSeeAllClick = onSeeAllClick,
                onHide = onHide,
            )
        }
        if (seriesPicks.isNotEmpty()) {
            CurioShelf(
                title = stringResource(Res.string.curio_series_title),
                picks = seriesPicks,
                sectionPadding = sectionPadding,
                onPosterClick = onPosterClick,
                onSeeAllClick = onSeeAllClick,
                onHide = onHide,
            )
        }
    }
}

@Composable
private fun CurioShelf(
    title: String,
    picks: List<CurioPick>,
    sectionPadding: Dp,
    onPosterClick: ((MetaPreview) -> Unit)?,
    onSeeAllClick: (() -> Unit)?,
    onHide: (CurioPick) -> Unit,
) {
    NuvioShelfSection(
        title = title,
        entries = picks,
        modifier = Modifier.fillMaxWidth(),
        headerHorizontalPadding = sectionPadding,
        rowContentPadding = PaddingValues(horizontal = sectionPadding),
        onViewAllClick = onSeeAllClick,
        key = { it.item.stableCurioKey() },
    ) { pick ->
        CurioPosterCard(
            pick = pick,
            onClick = onPosterClick?.let { { it(pick.item) } },
            onLongClick = { onHide(pick) },
        )
    }
}
