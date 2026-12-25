package com.nuvio.app.features.curio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioShelfSection
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.curio.engine.CurioPicks
import com.nuvio.app.features.curio.engine.CurioPicksStore
import com.nuvio.app.features.curio.engine.CurioTitleKind
import com.nuvio.app.features.curio.engine.CurioView
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.profiles.ProfileRepository
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.curio_dismissed
import org.jetbrains.compose.resources.stringResource

/** How many titles a Curio row on Home holds, as on TV. */
private const val CURIO_HOME_PICK_LIMIT = 15

/**
 * The Curio rows on Home, one for each Movies, Series, Documentaries or Anime row switched on in Curio settings.
 * Ported from the TV app (core/curio/CurioHomePicks.kt): each row is a shelf of the saved picks, the same ones the Curio
 * page shows, so nothing is ranked or fetched here.
 */
@Composable
fun CurioHomeSection(
    sectionPadding: Dp,
    onPosterClick: ((MetaPreview) -> Unit)?,
    modifier: Modifier = Modifier,
    onSeeAllClick: (() -> Unit)? = null,
) {
    val profileState by ProfileRepository.state.collectAsStateWithLifecycle()
    val profileId = remember(profileState) { ProfileRepository.activeProfileId }
    val revision by CurioStateRepository.revision.collectAsStateWithLifecycle()
    val stored = remember(profileId, revision) { CurioStateRepository.current(profileId) }
    val saved by CurioPicksStore.picks.collectAsStateWithLifecycle(initialValue = null)
    val rows = remember(saved, stored.homeRows, profileId) {
        curioHomeRowsOf(saved?.takeIf { it.profileId == profileId }, stored.homeRowKeys())
    }

    if (rows.isEmpty()) return

    val dismissedMessage = stringResource(Res.string.curio_dismissed)
    val onHide: (CurioPick) -> Unit = { pick ->
        CurioStateRepository.react(profileId, pick.key, CurioReaction.Hidden)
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
internal data class CurioHomeRow(val title: String, val picks: List<CurioPick>)

/** The rows for the switched-on [keys], in the order Curio settings lists them. A row with nothing in it is left out. */
internal fun curioHomeRowsOf(saved: CurioPicks?, keys: List<String>): List<CurioHomeRow> {
    if (saved == null || keys.isEmpty()) return emptyList()
    return CurioHomeType.entries.flatMap { section ->
        val moods = if (section.hasMoods) CurioMood.entries else listOf(CurioMood.ForYou)
        moods.filter { curioRowHomeKey(section, it) in keys }.mapNotNull { mood ->
            val shelf = when (section) {
                CurioHomeType.Movie, CurioHomeType.Series ->
                    saved.shelves.firstOrNull { it.view == CurioView.General && it.mood?.name == mood.name }
                CurioHomeType.Documentary -> saved.shelves.firstOrNull { it.view == CurioView.Documentary }
                CurioHomeType.Anime -> saved.shelves.firstOrNull { it.view == CurioView.Anime }
            } ?: return@mapNotNull null
            val wanted = when (section) {
                CurioHomeType.Movie -> CurioTitleKind.Movie
                CurioHomeType.Series -> CurioTitleKind.Series
                else -> null
            }
            val picks = shelf.picks
                .filter { wanted == null || it.kind == wanted }
                .take(CURIO_HOME_PICK_LIMIT)
                .map { it.toPhonePick() }
            val name = if (section.hasMoods) mood.homeRowTitle() else section.homeRowTitle()
            if (picks.isEmpty()) null else CurioHomeRow("Curio - $name", picks)
        }
    }
}
