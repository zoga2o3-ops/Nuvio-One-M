package com.nuvio.app.features.discord

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.PosterZoomOverlayAction
import com.nuvio.app.features.home.MetaPreview
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.discord_hide_title
import nuvio.composeapp.generated.resources.discord_unhide_title
import org.jetbrains.compose.resources.stringResource

/** "Hide from Discord" in the menu of a held poster; null until Discord is connected. */
@Composable
internal fun discordHideAction(item: MetaPreview): PosterZoomOverlayAction? {
    val door = DiscordHost.door ?: return null
    val state by door.state.collectAsStateWithLifecycle()
    if (!state.connected) return null
    val hidden = state.choices.hides(item.id, item.name)
    return PosterZoomOverlayAction(
        icon = if (hidden) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
        label = stringResource(if (hidden) Res.string.discord_unhide_title else Res.string.discord_hide_title),
        onSelected = { door.choose { it.hiding(item.id, item.name, !hidden) } },
    )
}
