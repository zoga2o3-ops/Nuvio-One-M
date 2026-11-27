package com.nuvio.app.features.curio

import androidx.compose.runtime.Composable
import com.nuvio.app.core.ui.NuvioPosterCard
import com.nuvio.app.core.ui.NuvioPosterShape
import com.nuvio.app.features.home.PosterShape
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.curio_mood_darker
import nuvio.composeapp.generated.resources.curio_mood_family
import nuvio.composeapp.generated.resources.curio_mood_for_you
import nuvio.composeapp.generated.resources.curio_mood_hidden_gems
import nuvio.composeapp.generated.resources.curio_mood_international
import nuvio.composeapp.generated.resources.curio_mood_lighter
import nuvio.composeapp.generated.resources.curio_mood_newer
import nuvio.composeapp.generated.resources.curio_mood_older
import nuvio.composeapp.generated.resources.curio_mood_quick
import nuvio.composeapp.generated.resources.curio_reason_genre
import nuvio.composeapp.generated.resources.curio_reason_hidden_gem
import nuvio.composeapp.generated.resources.curio_reason_new
import nuvio.composeapp.generated.resources.curio_reason_popular
import nuvio.composeapp.generated.resources.curio_reason_trending
import nuvio.composeapp.generated.resources.curio_reason_watched
import nuvio.composeapp.generated.resources.curio_type_all
import nuvio.composeapp.generated.resources.curio_type_movies
import nuvio.composeapp.generated.resources.curio_type_series
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun CurioPosterCard(
    pick: CurioPick,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)?,
) {
    NuvioPosterCard(
        title = pick.item.name,
        imageUrl = pick.item.poster ?: pick.item.banner,
        fallbackImageUrl = pick.item.rawPosterUrl,
        shape = if (pick.item.posterShape == PosterShape.Landscape) {
            NuvioPosterShape.Landscape
        } else {
            NuvioPosterShape.Poster
        },
        detailLine = curioReasonText(pick),
        onClick = onClick,
        onLongClick = onLongClick,
    )
}

@Composable
internal fun curioReasonText(pick: CurioPick): String = when (pick.reasonKind) {
    CurioReasonKind.WatchedTitle -> pick.reasonSeedName
        ?.let { stringResource(Res.string.curio_reason_watched, it) }
        ?: stringResource(Res.string.curio_reason_popular)
    CurioReasonKind.Genre -> pick.reasonGenre
        ?.let { stringResource(Res.string.curio_reason_genre, it) }
        ?: stringResource(Res.string.curio_reason_popular)
    CurioReasonKind.HiddenGem -> stringResource(Res.string.curio_reason_hidden_gem)
    CurioReasonKind.NewRelease -> stringResource(Res.string.curio_reason_new)
    CurioReasonKind.Trending -> stringResource(Res.string.curio_reason_trending)
    CurioReasonKind.Popular -> stringResource(Res.string.curio_reason_popular)
}

@Composable
internal fun curioTypeLabel(type: CurioContentType): String = stringResource(
    when (type) {
        CurioContentType.All -> Res.string.curio_type_all
        CurioContentType.Movies -> Res.string.curio_type_movies
        CurioContentType.Series -> Res.string.curio_type_series
    },
)

@Composable
internal fun curioMoodLabel(mood: CurioMood): String = stringResource(
    when (mood) {
        CurioMood.ForYou -> Res.string.curio_mood_for_you
        CurioMood.Lighter -> Res.string.curio_mood_lighter
        CurioMood.Darker -> Res.string.curio_mood_darker
        CurioMood.Newer -> Res.string.curio_mood_newer
        CurioMood.Older -> Res.string.curio_mood_older
        CurioMood.HiddenGems -> Res.string.curio_mood_hidden_gems
        CurioMood.Family -> Res.string.curio_mood_family
        CurioMood.International -> Res.string.curio_mood_international
        CurioMood.Quick -> Res.string.curio_mood_quick
    },
)
