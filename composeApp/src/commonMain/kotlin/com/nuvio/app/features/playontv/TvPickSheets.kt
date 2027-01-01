package com.nuvio.app.features.playontv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioBottomSheetActionRow
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.dismissNuvioBottomSheet
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** The seasons of a show in the order they are offered: the specials last. */
internal fun tvSeasons(episodes: List<TvEpisode>): List<Int> =
    episodes.map { it.title.season ?: 0 }.distinct().sortedBy { if (it == 0) Int.MAX_VALUE else it }

internal fun tvSize(bytes: Long): String {
    if (bytes <= 0) return ""
    if (bytes < 1_000_000_000) return "${(bytes / 1_000_000.0).roundToInt().coerceAtLeast(1)} MB"
    val tenths = (bytes / 100_000_000.0).roundToInt()
    return "${tenths / 10}.${tenths % 10} GB"
}

@Composable
private fun SheetHead(title: String, text: String?) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
        if (!text.isNullOrBlank()) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun <T> Pills(all: List<T>, chosen: T, name: @Composable (T) -> String, onChoose: (T) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(all) { one ->
            val on = one == chosen
            Box(
                Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(40.dp))
                    .background(if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(role = Role.Tab) { onChoose(one) }.semantics { selected = on }.padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(name(one), style = MaterialTheme.typography.titleSmall, color = if (on) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/** Tapping Play on TV for a show: the one to go on with on top, and under it every season. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TvEpisodeSheet(show: TvTitle, onDismiss: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val send: (TvTitle) -> Unit = { title ->
        scope.launch { dismissNuvioBottomSheet(state) { onDismiss(); PlayOnTv.send(title) } }
    }
    val seasons = remember(show.episodes) { tvSeasons(show.episodes) }
    var season by remember { mutableStateOf((show.season ?: 0).takeIf { it in seasons } ?: seasons.first()) }
    NuvioModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(Modifier.fillMaxWidth().heightIn(max = 680.dp)) {
            SheetHead(show.name, stringResource(Res.string.tv_eps_pick))
            show.code()?.let { code ->
                NuvioBottomSheetActionRow(stringResource(Res.string.tv_eps_next, code), icon = Icons.Filled.PlayArrow, onClick = { send(show.copy(episodes = emptyList())) })
            }
            if (seasons.size > 1) Pills(
                seasons, season,
                { if (it == 0) stringResource(Res.string.episodes_specials) else stringResource(Res.string.episodes_season, it) },
            ) { season = it }
            LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(bottom = nuvioSafeBottomPadding(16.dp))) {
                items(show.episodes.filter { (it.title.season ?: 0) == season }) { EpisodeRow(it) { send(it.title) } }
            }
        }
    }
}

@Composable
private fun EpisodeRow(episode: TvEpisode, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.width(112.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            episode.picture?.let { AsyncImage(it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Column(Modifier.weight(1f)) {
            val number = com.nuvio.app.core.i18n.localizedSeasonEpisodeCode(episode.title.season, episode.title.episode)
            Text(
                listOfNotNull(number, if (episode.watched) stringResource(Res.string.tv_eps_watched) else null).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                episode.title.episodeName?.takeIf { it.isNotBlank() } ?: number.orEmpty(), style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }
}

/** What the TV found, to choose from. Closing it stops what was asked for. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TvSourceSheet(now: TvSources, sender: TvSender) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var quality by remember { mutableStateOf("") }
    val kinds = remember(now.list) { listOf("") + now.list.map { it.quality }.filter { it.isNotEmpty() }.distinct() }
    val shown = quality.takeIf { it in kinds }.orEmpty()
    NuvioModalBottomSheet(onDismissRequest = sender::chooseNothing, sheetState = state) {
        Column(Modifier.fillMaxWidth().heightIn(max = 680.dp).padding(bottom = nuvioSafeBottomPadding(16.dp))) {
            SheetHead(now.title.name, now.title.code())
            if (now.failed) Text(
                stringResource(Res.string.tv_src_failed), Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
            )
            when {
                now.starting -> Waiting(stringResource(Res.string.tv_play_opening, now.tv))
                now.list.isEmpty() && now.loading -> Waiting(stringResource(Res.string.tv_src_looking, now.tv))
                now.list.isEmpty() -> Text(
                    stringResource(Res.string.tv_src_none), Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> {
                    val all = stringResource(Res.string.tv_src_all)
                    if (kinds.size > 2) Pills(kinds, shown, { it.ifEmpty { all } }) { quality = it }
                    LazyColumn(Modifier.weight(1f, fill = false)) {
                        items(now.list.filter { shown.isEmpty() || it.quality == shown }, key = { it.id }) { SourceRow(it) { sender.choose(it) } }
                        if (now.loading) item { Waiting(stringResource(Res.string.tv_src_looking, now.tv)) }
                    }
                }
            }
            val cancel = stringResource(Res.string.action_cancel)
            if (now.starting || now.list.isEmpty() && !now.loading) {
                TvChoice(cancel, false, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), sender::chooseNothing)
            } else TvChoices(cancel, stringResource(Res.string.tv_src_auto), sender::chooseNothing) { sender.choose(null) }
        }
    }
}

@Composable
private fun Waiting(text: String) {
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SourceRow(source: TvSource, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (source.quality.isNotEmpty()) Text(
            source.quality,
            Modifier.widthIn(min = 58.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)).padding(horizontal = 8.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center, maxLines = 1,
        )
        Column(Modifier.weight(1f)) {
            Text(source.about, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(source.from, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        tvSize(source.size).takeIf { it.isNotEmpty() }?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
