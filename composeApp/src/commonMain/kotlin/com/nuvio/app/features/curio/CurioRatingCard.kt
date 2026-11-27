package com.nuvio.app.features.curio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.glass.ambientLiquidGlass
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.curio_dismissed
import nuvio.composeapp.generated.resources.curio_liked
import nuvio.composeapp.generated.resources.curio_love
import nuvio.composeapp.generated.resources.curio_loved
import nuvio.composeapp.generated.resources.curio_like
import nuvio.composeapp.generated.resources.curio_not_for_me
import nuvio.composeapp.generated.resources.curio_rate_movie_prompt
import nuvio.composeapp.generated.resources.curio_rate_prompt_hint
import nuvio.composeapp.generated.resources.curio_rate_season_prompt
import org.jetbrains.compose.resources.stringResource

/**
 * Shown over the player once a movie ends or the last episode of a season finishes.
 * The answer feeds the same local Curio taste signals as the full page.
 */
@Composable
internal fun CurioRatingCard(
    target: CurioRatingTarget,
    modifier: Modifier = Modifier,
    onHandled: () -> Unit = {},
) {
    val revision by CurioStateRepository.revision.collectAsStateWithLifecycle()
    val state = remember(target.profileId, revision) {
        CurioStateRepository.current(target.profileId)
    }
    if (!state.isRatingPromptDue(target.promptKey, target.reactionKey)) {
        LaunchedEffect(target.promptKey, revision) { onHandled() }
        return
    }

    val lovedMessage = stringResource(Res.string.curio_loved)
    val likedMessage = stringResource(Res.string.curio_liked)
    val dismissedMessage = stringResource(Res.string.curio_dismissed)
    val prompt = stringResource(
        if (target.isSeries) Res.string.curio_rate_season_prompt else Res.string.curio_rate_movie_prompt,
    )
    val shape = RoundedCornerShape(16.dp)

    Column(
        modifier = modifier
            .widthIn(max = 340.dp)
            .clip(shape)
            .ambientLiquidGlass(
                shape = shape,
                tint = Color(0xFF191919).copy(alpha = 0.66f),
                fallback = Color(0xFF191919).copy(alpha = 0.92f),
                blurRadius = 20.dp,
                refractionHeight = 10.dp,
                refractionAmount = 14.dp,
            )
            .border(1.dp, Color.White.copy(alpha = 0.12f), shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = prompt,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = target.title,
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(Res.string.curio_rate_prompt_hint),
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 10.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .clickable {
                        CurioStateRepository.markPrompted(target.profileId, target.promptKey)
                        onHandled()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(Res.string.action_close),
                    tint = Color.White.copy(alpha = 0.75f),
                    modifier = Modifier.size(15.dp),
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RatingChoice(
                text = stringResource(Res.string.curio_love),
                emphasized = true,
                modifier = Modifier.weight(1f),
            ) {
                CurioStateRepository.reactAndMarkPrompted(
                    target.profileId,
                    target.reactionKey,
                    target.promptKey,
                    CurioReactionAction.ToggleLove,
                )
                NuvioToastController.show(lovedMessage)
                onHandled()
            }
            RatingChoice(
                text = stringResource(Res.string.curio_like),
                modifier = Modifier.weight(1f),
            ) {
                CurioStateRepository.reactAndMarkPrompted(
                    target.profileId,
                    target.reactionKey,
                    target.promptKey,
                    CurioReactionAction.ToggleLike,
                )
                NuvioToastController.show(likedMessage)
                onHandled()
            }
            RatingChoice(
                text = stringResource(Res.string.curio_not_for_me),
                modifier = Modifier.weight(1f),
            ) {
                CurioStateRepository.reactAndMarkPrompted(
                    target.profileId,
                    target.reactionKey,
                    target.promptKey,
                    CurioReactionAction.Hide,
                )
                NuvioToastController.show(dismissedMessage)
                onHandled()
            }
        }
    }
}

@Composable
private fun RatingChoice(
    text: String,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(999.dp)
    Surface(
        modifier = modifier
            .clip(shape)
            .clickable(onClick = onClick),
        shape = shape,
        color = if (emphasized) Color(0xFFEDEDED) else Color.White.copy(alpha = 0.12f),
        contentColor = if (emphasized) Color(0xFF111111) else Color.White,
    ) {
        Box(
            modifier = Modifier
                .background(Color.Transparent)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
