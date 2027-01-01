package com.nuvio.app.livetv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.player.ShowsFloatingVideo
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * The video window on the Sports page: the game in [SportsWindow] plays at the top while you keep scrolling the
 * games below. Full screen hands it over to the normal player; closing it frees the player.
 */
@Composable
internal fun SportsVideoWindow(onFullScreen: () -> Unit) {
    val window = SportsWindow
    ShowsFloatingVideo(window)
    Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 480.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.Black).aspectRatio(16f / 9f)) {
        LiveTvWindowPicture(window, Modifier.fillMaxSize())
        if (window.buffering && !window.failed) CircularProgressIndicator(Modifier.align(Alignment.Center))
        if (window.failed) Text(stringResource(Res.string.live_tv_ui_this_channel_didn_t_play_here_try_full_screen), Modifier.align(Alignment.Center).padding(16.dp), color = Color.White)
        LiveTvPausedButton(window, Modifier.align(Alignment.Center))
        Row(Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color(0x66000000)), verticalAlignment = Alignment.CenterVertically) {
            Text(window.title, Modifier.weight(1f).padding(start = 12.dp), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = onFullScreen) { Text(stringResource(Res.string.live_tv_ui_full_screen), color = Color.White) }
            TextButton(onClick = window::close) { Text(stringResource(Res.string.action_close), color = Color.White) }
        }
    }
}
