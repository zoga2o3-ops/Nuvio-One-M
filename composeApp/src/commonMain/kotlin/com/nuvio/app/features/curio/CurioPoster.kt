package com.nuvio.app.features.curio

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.nuvio.app.core.ui.NuvioPosterCard
import com.nuvio.app.core.ui.NuvioPosterShape
import com.nuvio.app.features.home.PosterShape
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.curio_mood_cozy
import nuvio.composeapp.generated.resources.curio_mood_family
import nuvio.composeapp.generated.resources.curio_mood_feel_good
import nuvio.composeapp.generated.resources.curio_mood_for_you
import nuvio.composeapp.generated.resources.curio_mood_funny
import nuvio.composeapp.generated.resources.curio_mood_gritty
import nuvio.composeapp.generated.resources.curio_mood_hidden_gems
import nuvio.composeapp.generated.resources.curio_mood_international
import nuvio.composeapp.generated.resources.curio_mood_mind_bending
import nuvio.composeapp.generated.resources.curio_mood_moving
import nuvio.composeapp.generated.resources.curio_mood_quick
import nuvio.composeapp.generated.resources.curio_mood_romantic
import nuvio.composeapp.generated.resources.curio_mood_scary
import nuvio.composeapp.generated.resources.curio_mood_strange
import nuvio.composeapp.generated.resources.curio_mood_thriller
import nuvio.composeapp.generated.resources.curio_reason_genre
import nuvio.composeapp.generated.resources.curio_reason_hidden_gem
import nuvio.composeapp.generated.resources.curio_reason_new
import nuvio.composeapp.generated.resources.curio_reason_popular
import nuvio.composeapp.generated.resources.curio_type_all
import nuvio.composeapp.generated.resources.curio_type_anime
import nuvio.composeapp.generated.resources.curio_type_documentary
import nuvio.composeapp.generated.resources.curio_type_movies
import nuvio.composeapp.generated.resources.curio_type_series
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun CurioPosterCard(
    pick: CurioPick,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** Shows the wide artwork, as the TV shelf does, whatever shape the title came with. */
    forceLandscape: Boolean = false,
) {
    val landscape = forceLandscape || pick.item.posterShape == PosterShape.Landscape
    NuvioPosterCard(
        title = pick.item.name,
        imageUrl = if (landscape) pick.item.banner ?: pick.item.poster else pick.item.poster ?: pick.item.banner,
        fallbackImageUrl = pick.item.rawPosterUrl,
        modifier = modifier,
        shape = if (landscape) NuvioPosterShape.Landscape else NuvioPosterShape.Poster,
        onClick = onClick,
        onLongClick = onLongClick,
    )
}

/** The short line under a title: why it is on the shelf, in the words TV uses. */
@Composable
internal fun curioReasonText(pick: CurioPick): String = when (val reason = pick.reason) {
    is CurioReason.Taste -> stringResource(Res.string.curio_reason_genre, reason.cluster)
    is CurioReason.Genre -> stringResource(Res.string.curio_reason_genre, reason.genre)
    CurioReason.HiddenGem -> stringResource(Res.string.curio_reason_hidden_gem)
    CurioReason.NewRelease -> stringResource(Res.string.curio_reason_new)
    CurioReason.Popular -> stringResource(Res.string.curio_reason_popular)
}

@Composable
internal fun curioTypeLabel(type: CurioContentType): String = stringResource(
    when (type) {
        CurioContentType.All -> Res.string.curio_type_all
        CurioContentType.Movies -> Res.string.curio_type_movies
        CurioContentType.Series -> Res.string.curio_type_series
        CurioContentType.Documentary -> Res.string.curio_type_documentary
        CurioContentType.Anime -> Res.string.curio_type_anime
    },
)

@Composable
internal fun curioMoodLabel(mood: CurioMood): String = stringResource(
    when (mood) {
        CurioMood.ForYou -> Res.string.curio_mood_for_you
        CurioMood.FeelGood -> Res.string.curio_mood_feel_good
        CurioMood.Cozy -> Res.string.curio_mood_cozy
        CurioMood.Funny -> Res.string.curio_mood_funny
        CurioMood.Romantic -> Res.string.curio_mood_romantic
        CurioMood.Moving -> Res.string.curio_mood_moving
        CurioMood.Scary -> Res.string.curio_mood_scary
        CurioMood.Thriller -> Res.string.curio_mood_thriller
        CurioMood.Gritty -> Res.string.curio_mood_gritty
        CurioMood.MindBending -> Res.string.curio_mood_mind_bending
        CurioMood.Strange -> Res.string.curio_mood_strange
        CurioMood.HiddenGems -> Res.string.curio_mood_hidden_gems
        CurioMood.Family -> Res.string.curio_mood_family
        CurioMood.International -> Res.string.curio_mood_international
        CurioMood.Quick -> Res.string.curio_mood_quick
    },
)
