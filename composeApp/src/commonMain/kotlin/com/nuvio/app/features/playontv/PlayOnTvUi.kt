package com.nuvio.app.features.playontv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.app.core.i18n.localizedSeasonEpisodeCode
import com.nuvio.app.core.ui.NuvioBottomSheetActionRow
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.accentBrush
import com.nuvio.app.core.ui.dismissNuvioBottomSheet
import com.nuvio.app.core.ui.floatingNavigationBarPadding
import com.nuvio.app.core.ui.glass.ambientLiquidGlass
import com.nuvio.app.core.ui.glass.isAmbientLiquidGlassActive
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.core.ui.themePalette
import com.nuvio.app.features.music.MusicHost
import com.nuvio.app.features.settings.remoteLauncher
import com.nuvio.app.features.youtube.WatchFullscreenState
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** The TVs something can be sent to. Empty until this phone has been connected to one. */
@Composable
internal fun rememberTvs(): List<TvPlace> {
    val sender = PlayOnTv.sender ?: return emptyList()
    LaunchedEffect(sender) { sender.refresh() }
    val tvs by sender.tvs.collectAsStateWithLifecycle()
    return tvs
}

/** The wide button under Play. Nothing without a TV. */
@Composable
internal fun PlayOnTvButton(title: TvTitle?, height: Dp, modifier: Modifier = Modifier) {
    val tvs = rememberTvs()
    if (title == null || tvs.isEmpty()) return
    var choosing by remember { mutableStateOf(false) }
    if (choosing) TvEpisodeSheet(title, onDismiss = { choosing = false })
    val shape = RoundedCornerShape(40.dp)
    val glass = isAmbientLiquidGlassActive()
    Surface(
        modifier = modifier
            .height(height)
            .then(
                if (glass) Modifier.ambientLiquidGlass(
                    shape = shape,
                    tint = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    fallback = Color.Transparent,
                ) else Modifier,
            ),
        shape = shape,
        color = if (glass) Color.Transparent else MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            modifier = Modifier.fillMaxSize().clickable(role = Role.Button) { if (title.episodes.size > 1) choosing = true else PlayOnTv.send(title) }.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Tv, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = tvs.singleOrNull()?.let { stringResource(Res.string.tv_play_named, it.name) } ?: stringResource(Res.string.tv_play),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** What holding Play does. With a TV there are two things to choose from, so a menu opens. */
@Composable
internal fun rememberPlayHold(title: TvTitle?, manually: (() -> Unit)?): (() -> Unit)? {
    val tvs = rememberTvs()
    var open by remember { mutableStateOf(false) }
    if (title == null || tvs.isEmpty()) return manually
    if (open) TvSheet(title.name, title.code(), onDismiss = { open = false }) { close ->
        NuvioBottomSheetActionRow(stringResource(Res.string.tv_play), icon = Icons.Filled.Tv, onClick = { close { PlayOnTv.send(title) } })
        manually?.let { play ->
            NuvioBottomSheetActionRow(stringResource(Res.string.play_manually), icon = Icons.Filled.PlayArrow, onClick = { close(play) })
        }
    }
    return { open = true }
}

@Composable
internal fun TvTitle.code(): String? = localizedSeasonEpisodeCode(season, episode)
    ?.let { code -> listOfNotNull(code, episodeName?.takeIf { it.isNotBlank() }).joinToString(" · ") }

/** [content] gets a function that closes the sheet and then does something. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TvSheet(title: String, text: String?, onDismiss: () -> Unit, content: @Composable (close: (() -> Unit) -> Unit) -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val close: (() -> Unit) -> Unit = { then ->
        scope.launch { dismissNuvioBottomSheet(state) { onDismiss(); then() } }
    }
    NuvioModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(Modifier.fillMaxWidth().padding(bottom = nuvioSafeBottomPadding(16.dp))) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                if (!text.isNullOrBlank()) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content(close)
        }
    }
}

@Composable
internal fun TvChoices(no: String, yes: String, onNo: () -> Unit, onYes: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TvChoice(no, false, Modifier.weight(1f), onNo)
        TvChoice(yes, true, Modifier.weight(1f), onYes)
    }
}

@Composable
internal fun TvChoice(text: String, main: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(40.dp)
    Box(
        modifier.height(50.dp).clip(shape)
            .then(if (main) Modifier.background(MaterialTheme.themePalette.accentBrush()) else Modifier.background(MaterialTheme.colorScheme.surfaceVariant))
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (main) MaterialTheme.nuvio.colors.onAccent else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Over the whole app: the bar while something plays on the TV, and what has to be asked. */
@Composable
internal fun PlayOnTvHost(playerOpen: Boolean, aboveTabs: Boolean) {
    val sender = PlayOnTv.sender ?: return
    val now by sender.now.collectAsStateWithLifecycle()
    val ask by sender.ask.collectAsStateWithLifecycle()
    val fullscreen by WatchFullscreenState.active.collectAsStateWithLifecycle()
    val openRemote = remoteLauncher?.invoke()
    now?.takeIf { !playerOpen && !fullscreen && !MusicHost.videoFullScreen }?.let { PlayOnTvBar(it, aboveTabs, sender::pause, openRemote) }
    ask?.let { PlayOnTvAsk(it, sender, openRemote) }
    val sources by sender.sources.collectAsStateWithLifecycle()
    sources?.let { TvSourceSheet(it, sender) }
}

@Composable
private fun PlayOnTvBar(now: TvNow, aboveTabs: Boolean, onPause: () -> Unit, openRemote: (() -> Unit)?) {
    val lift = floatingNavigationBarPadding().calculateBottomPadding() +
        (if (aboveTabs) 72.dp else 0.dp) + (if (aboveTabs && MusicHost.nowPlayingVisible) 72.dp else 0.dp)
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        // The app's own small window over other apps has no room for it.
        if (maxHeight < 280.dp) return@BoxWithConstraints
        Surface(
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = lift).widthIn(max = 480.dp).fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.nuvio.colors.surfaceSheet,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 10.dp,
        ) {
            Row(
                Modifier.then(if (openRemote != null) Modifier.clickable(onClick = openRemote) else Modifier).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(width = 36.dp, height = 50.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Tv, contentDescription = null, modifier = Modifier.size(18.dp))
                    now.title.poster?.let { AsyncImage(it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(now.title.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        stringResource(
                            when (now.step) {
                                TvStep.CONNECTING -> Res.string.tv_play_connecting
                                TvStep.OPENING -> Res.string.tv_play_opening
                                TvStep.PICK -> Res.string.tv_play_pick
                                TvStep.PLAYING -> Res.string.tv_play_on
                                TvStep.PAUSED -> Res.string.tv_play_paused
                            },
                            now.tv,
                        ),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (now.step == TvStep.PLAYING) BarButton(Icons.Filled.Pause, stringResource(Res.string.compose_action_pause), onPause)
                if (now.step == TvStep.PAUSED) BarButton(Icons.Filled.PlayArrow, stringResource(Res.string.action_play), onPause)
                openRemote?.let { BarButton(Icons.Filled.SettingsRemote, stringResource(Res.string.tv_remote_title), it) }
            }
        }
    }
}

@Composable
private fun BarButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun PlayOnTvAsk(ask: TvAsk, sender: TvSender, openRemote: (() -> Unit)?) {
    val tvs by sender.tvs.collectAsStateWithLifecycle()
    val cancel = stringResource(Res.string.action_cancel)
    val again = stringResource(Res.string.compose_auth_link_try_again)
    when (ask) {
        is TvAsk.Which -> TvSheet(stringResource(Res.string.tv_play_which), ask.title.name, sender::dismiss) { close ->
            tvs.forEachIndexed { at, tv ->
                NuvioBottomSheetActionRow(
                    tv.name, icon = Icons.Filled.Tv, onClick = { close { sender.send(ask.title, tv) } },
                    trailingContent = if (at > 0) null else {
                        { Text(stringResource(Res.string.tv_play_last), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    },
                )
            }
        }
        is TvAsk.Busy -> TvSheet(
            stringResource(Res.string.tv_play_busy), stringResource(Res.string.tv_play_busy_text, ask.playing, ask.tv.name), sender::dismiss,
        ) { TvChoices(cancel, stringResource(Res.string.tv_play_busy_go, ask.title.name), sender::dismiss, sender::goOn) }
        is TvAsk.Away -> TvSheet(
            stringResource(Res.string.tv_play_away, ask.tv.name), stringResource(Res.string.tv_play_away_text), sender::dismiss,
        ) { close ->
            tvs.filter { it.id != ask.tv.id }.forEach { tv ->
                NuvioBottomSheetActionRow(stringResource(Res.string.tv_play_named, tv.name), icon = Icons.Filled.Tv, onClick = { close { sender.send(ask.title, tv) } })
            }
            TvChoices(cancel, again, sender::dismiss) { close { sender.send(ask.title, ask.tv) } }
        }
        is TvAsk.Who -> TvSheet(
            stringResource(Res.string.tv_play_who), stringResource(Res.string.tv_play_who_text, ask.tv.name), sender::dismiss,
        ) { close -> TvChoices(cancel, again, sender::dismiss) { close { sender.send(ask.title, ask.tv) } } }
        is TvAsk.Old -> TvSheet(
            stringResource(Res.string.tv_play_old, ask.tv.name), stringResource(Res.string.tv_play_old_text), sender::dismiss,
        ) { TvChoice(stringResource(Res.string.action_ok), true, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), sender::dismiss) }
        is TvAsk.Forgotten -> TvSheet(
            stringResource(Res.string.tv_play_forgot, ask.tv.name), stringResource(Res.string.tv_play_forgot_text), sender::dismiss,
        ) { close -> TvChoices(cancel, stringResource(Res.string.tv_remote_title), sender::dismiss) { close { openRemote?.invoke() } } }
    }
}
