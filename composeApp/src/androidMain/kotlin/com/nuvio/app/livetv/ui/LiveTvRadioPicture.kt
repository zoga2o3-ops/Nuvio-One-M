package com.nuvio.app.livetv.ui

import android.os.Build
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import coil3.compose.AsyncImage
import com.nuvio.app.livetv.LiveTv
import com.nuvio.app.livetv.player.RadioCovers
import com.nuvio.app.livetv.player.RadioNow
import com.nuvio.app.livetv.player.RadioSong
import com.nuvio.app.livetv.player.RadioSound
import java.util.Date

/** In place of the black screen of a channel that has sound and no picture. Draws nothing for any other channel. */
@Composable
internal fun LiveTvRadioPicture(player: Player?, channelKey: String, modifier: Modifier) {
    if (player == null) return
    val now by remember(player) { RadioSound.of(player) }.collectAsStateWithLifecycle()
    if (!now.soundOnly) return
    val context = LocalContext.current
    val live = remember { LiveTv.get(context.applicationContext) }
    val channels by live.store.displayChannels.collectAsStateWithLifecycle()
    val programs by live.repository.programs.collectAsStateWithLifecycle()
    val channel = remember(channels, channelKey) { channels.firstOrNull { it.key == channelKey } }
    val at = System.currentTimeMillis()
    val show = programs[channelKey]?.firstOrNull { at in it.startMs until it.stopMs }
    val clock = remember { DateFormat.getTimeFormat(context) }
    RadioCard(now, channelKey, channel?.name.orEmpty(), channel?.logo, show?.title, show?.let { it.title + ", " + clock.format(Date(it.startMs)) + " \u2013 " + clock.format(Date(it.stopMs)) }, modifier)
}

@Composable
internal fun RadioCard(now: RadioNow, channelKey: String, name: String, logo: String?, showTitle: String?, show: String?, modifier: Modifier, find: suspend (RadioSong) -> String? = RadioCovers::find) {
    val song = now.song
    // The cover before stays until the next song's is known, so the picture doesn't blink.
    var cover by remember(channelKey) { mutableStateOf<String?>(null) }
    // Some stations send nothing, but their guide has the song as the show that is on.
    val wanted = song ?: showTitle?.let(RadioSound::parse)?.takeIf { it.artist.isNotEmpty() }
    LaunchedEffect(channelKey, wanted) { cover = wanted?.let { find(it) } }
    var coverBroken by remember(cover) { mutableStateOf(false) }
    var logoShown by remember(logo) { mutableStateOf(false) }
    BoxWithConstraints(modifier.clipToBounds().background(Ground), contentAlignment = Alignment.Center) {
        if (cover != null) {
            // Older phones can't blur, so there the plain ground stays.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) AsyncImage(cover, null, Modifier.fillMaxSize().blur(40.dp), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.58f)))
        }
        val picture: @Composable (Modifier) -> Unit = { m ->
            Box(m.clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
                val covered = cover != null && !coverBroken
                // For a channel that has no logo, or whose logo doesn't load.
                if (!covered && !logoShown) Icon(Icons.Rounded.Radio, null, Modifier.fillMaxSize(0.42f), tint = Color.White.copy(alpha = 0.7f))
                if (covered) AsyncImage(cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onError = { coverBroken = true })
                else if (!logo.isNullOrBlank()) AsyncImage(logo, null, Modifier.fillMaxSize().padding(16.dp), contentScale = ContentScale.Fit, onSuccess = { logoShown = true })
            }
        }
        val title = song?.title ?: name
        val under = if (song != null) song.artist.ifEmpty { null } else show
        if (maxHeight > maxWidth) Column(Modifier.fillMaxWidth().padding(horizontal = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (song != null) Line(name, 14.sp, 0.78f, 1, TextAlign.Center)
            Spacer(Modifier.height(14.dp))
            picture(Modifier.size(minOf(this@BoxWithConstraints.maxWidth * 0.78f, this@BoxWithConstraints.maxHeight * 0.5f)))
            Spacer(Modifier.height(20.dp))
            Line(title, 24.sp, 1f, 3, TextAlign.Center)
            under?.let { Line(it, 16.sp, 0.8f, 2, TextAlign.Center) }
        } else {
            val small = maxHeight < 260.dp
            val gap = if (small) 14.dp else 32.dp
            Row(Modifier.fillMaxWidth().padding(horizontal = gap), verticalAlignment = Alignment.CenterVertically) {
                picture(Modifier.size(this@BoxWithConstraints.maxHeight * if (small) 0.56f else 0.5f))
                Spacer(Modifier.width(gap))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (song != null) Line(name, if (small) 12.sp else 15.sp, 0.78f, 1)
                    Line(title, if (small) 17.sp else 32.sp, 1f, 2)
                    under?.let { Line(it, if (small) 13.sp else 18.sp, 0.8f, if (small) 1 else 2) }
                }
            }
        }
    }
}

@Composable
private fun Line(text: String, size: TextUnit, alpha: Float, lines: Int, align: TextAlign = TextAlign.Start) = Text(
    text, color = Color.White.copy(alpha = alpha), fontSize = size, lineHeight = size * 1.15f, maxLines = lines, overflow = TextOverflow.Ellipsis, textAlign = align,
    fontWeight = if (alpha == 1f) FontWeight.Bold else FontWeight.Medium
)

private val Ground = Color(0xFF14161C)
