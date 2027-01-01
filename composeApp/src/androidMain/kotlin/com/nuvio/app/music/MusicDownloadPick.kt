package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** What the library offers to pick songs from. */
internal class MusicPickSources(
    val liked: List<Song>,
    val recents: List<Song>,
    val playlists: List<StoredPlaylist>,
    val accountPlaylists: List<MusicAccountPlaylist>,
)

/** A playlist or an album. [songs] is null while they are only online: [load] gets them. */
internal class MusicPickGroup(
    val key: String,
    val title: String,
    val artwork: String?,
    val songs: List<Song>?,
    val load: (suspend () -> List<Song>)? = null,
)

/** The choices made on the page, by video id, in the order they were made. */
internal object MusicPick {
    /** A song that is here already, or on its way, can't be picked again; one that failed can. */
    fun canPick(song: Song, downloads: MusicDownloadsState, status: Map<String, MusicDownloadStatus>): Boolean {
        if (song.videoId.isBlank() || song.videoId in downloads.starting) return false
        val now = status[song.videoId]
        return now == null || now == MusicDownloadStatus.FAILED
    }

    /** All of [songs] when some are missing, and none of them when they were all picked. */
    fun toggleAll(picked: Map<String, Song>, songs: List<Song>): Map<String, Song> =
        if (songs.all { it.videoId in picked }) picked - songs.map { it.videoId }.toSet()
        else picked + songs.associateBy { it.videoId }

    fun state(picked: Map<String, Song>, free: List<Song>): ToggleableState {
        val count = free.count { it.videoId in picked }
        return when {
            free.isEmpty() || count == free.size -> ToggleableState.On
            count > 0 -> ToggleableState.Indeterminate
            else -> ToggleableState.Off
        }
    }

    fun find(songs: List<Song>, text: String): List<Song> {
        val words = text.trim().lowercase().split(' ').filter { it.isNotBlank() }
        return songs.filter { song -> "${song.title} ${song.artist} ${song.albumName.orEmpty()}".lowercase().let { all -> words.all { it in all } } }
    }

    /** "3:45" or "1:02:03" in seconds; 0 when it isn't known. */
    fun seconds(duration: String?): Int =
        duration?.split(':')?.map { it.trim().toIntOrNull() ?: return 0 }?.fold(0) { total, part -> total * 60 + part } ?: 0

    /** A guess at the size, or null when the length of most songs isn't known. */
    fun bytes(songs: Collection<Song>, kbps: Int): Long? {
        val known = songs.map { seconds(it.durationText) }.filter { it > 0 }
        if (known.size * 2 < songs.size || known.isEmpty()) return null
        // Songs without a length count as an average one.
        return known.sum().toLong() * songs.size / known.size * kbps * 1000 / 8
    }
}

private enum class PickSource { LIKED, PLAYLISTS, ALBUMS, RECENT }

/**
 * Pick songs from the library and download them together: liked songs, whole playlists and albums or songs from them,
 * and what was played last. Picks stay while changing tabs, opening a playlist and searching.
 */
@Composable
internal fun MusicDownloadPickPage(
    sources: MusicPickSources,
    onDismiss: () -> Unit,
    onDownload: (List<Song>) -> Unit,
) {
    val downloads by MusicDownloads.state.collectAsState()
    val savedAlbums by MusicSaved.albums.collectAsState()
    val quality by MusicSettings.downloadQuality.collectAsState()
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf(PickSource.LIKED) }
    var openKey by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<Map<String, Song>>(emptyMap()) }
    // Songs of online playlists and albums, once they were asked for.
    var loaded by remember { mutableStateOf<Map<String, List<Song>>>(emptyMap()) }
    var loading by remember { mutableStateOf<Set<String>>(emptySet()) }
    var failed by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pickAllJob by remember { mutableStateOf<Job?>(null) }
    var leaving by remember { mutableStateOf(false) }

    val status = remember(downloads.items) { downloads.items.associate { it.videoId to it.status } }
    val free: (List<Song>) -> List<Song> = { songs -> songs.filter { MusicPick.canPick(it, downloads, status) } }
    val clean: (List<Song>) -> List<Song> = { songs -> songs.filter { it.videoId.isNotBlank() }.distinctBy { it.videoId } }

    val playlists = remember(sources.playlists, sources.accountPlaylists) {
        sources.accountPlaylists
            .filterNot { it.id == "WL" || it.title.trim().equals("Watch later", ignoreCase = true) }
            .map { p -> MusicPickGroup("account:${p.id}", p.title, p.thumbnailUrl, null) { MusicAccountRepository.playlistSongs(p.id).getOrThrow() } } +
            sources.playlists.map { p -> MusicPickGroup("local:${p.id}", p.name, p.songs.firstOrNull()?.thumbnailUrl, clean(p.songs.map { it.toSong() })) }
    }
    val albums = remember(sources.liked, savedAlbums) {
        val known = sources.liked.filter { !it.albumId.isNullOrBlank() }.groupBy { it.albumId!! }
        // A liked song is one song of its album: the whole album is asked for.
        val fromSongs = known.map { (id, songs) ->
            if (MusicNavidromeIds.isNavidromeBrowseId(id)) MusicPickGroup("album:$id", songs.first().albumName ?: songs.first().title, songs.first().thumbnailUrl, clean(songs))
            else MusicPickGroup("album:$id", songs.first().albumName ?: songs.first().title, songs.first().thumbnailUrl, null) { YtMusicRepository.allSongs(id).getOrThrow() }
        }
        val saved = savedAlbums.filter { it.browseId !in known && !MusicNavidromeIds.isNavidromeBrowseId(it.browseId) }
            .map { a -> MusicPickGroup("album:${a.browseId}", a.title, a.thumbnailUrl, null) { YtMusicRepository.allSongs(a.browseId).getOrThrow() } }
        (fromSongs + saved).sortedBy { it.title.lowercase() }
    }
    fun songsOf(group: MusicPickGroup): List<Song>? = group.songs ?: loaded[group.key]
    suspend fun fetch(group: MusicPickGroup): List<Song>? {
        songsOf(group)?.let { return it }
        val load = group.load ?: return null
        loading = loading + group.key
        failed = failed - group.key
        val songs = try {
            withContext(Dispatchers.IO) { runCatching { clean(load()) }.getOrNull() }
        } finally {
            loading = loading - group.key
        }
        if (songs.isNullOrEmpty()) { failed = failed + group.key; return null }
        loaded = loaded + (group.key to songs)
        return songs
    }

    val groups = when (source) {
        PickSource.PLAYLISTS -> playlists
        PickSource.ALBUMS -> albums
        else -> null
    }
    val open = groups?.firstOrNull { it.key == openKey }
    val searching = query.isNotBlank()
    val showGroups = groups != null && open == null && !searching
    val songs = remember(source, openKey, query, loaded, sources, playlists) {
        when {
            searching -> MusicPick.find(
                clean(sources.liked + sources.recents + playlists.flatMap { it.songs.orEmpty() } + loaded.values.flatten()),
                query,
            )
            open != null -> songsOf(open).orEmpty()
            source == PickSource.LIKED -> clean(sources.liked)
            source == PickSource.RECENT -> clean(sources.recents)
            else -> emptyList()
        }
    }
    val freeSongs = free(songs)
    val canPickMore = if (showGroups) groups!!.any { g -> songsOf(g)?.let { s -> free(s).any { it.videoId !in picked } } ?: true }
    else freeSongs.any { it.videoId !in picked }
    // What was picked and has come in some other way since isn't counted.
    val ready = free(picked.values.toList())

    val back: () -> Unit = {
        when {
            leaving -> leaving = false
            searching -> query = ""
            open != null -> openKey = null
            ready.isNotEmpty() -> leaving = true
            else -> onDismiss()
        }
    }
    val listState = remember(source, openKey, searching) { LazyListState() }

    SrcPage(
        title = open?.title ?: stringResource(Res.string.music_batch_title),
        subtitle = null,
        onBack = back,
        scrollable = false,
        overlay = {
            if (leaving) {
                SrcConfirmSheet(
                    title = stringResource(Res.string.music_batch_leave_title),
                    body = stringResource(Res.string.music_batch_leave_body, pickSongCount(ready.size)),
                    confirmLabel = stringResource(Res.string.music_batch_leave),
                    onConfirm = onDismiss,
                    onDismiss = { leaving = false },
                )
            }
        },
    ) {
        if (open == null) {
            PickSearch(query) { query = it }
            if (!searching) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        PickSource.LIKED to stringResource(Res.string.music_lib_liked_tab),
                        PickSource.PLAYLISTS to stringResource(Res.string.yt_tab_playlists),
                        PickSource.ALBUMS to stringResource(Res.string.music_lib_albums),
                        PickSource.RECENT to stringResource(Res.string.music_batch_recent),
                    ).forEach { (target, label) ->
                        PickTab(label, source == target) { source = target }
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PgPill(
                label = stringResource(Res.string.music_batch_all),
                enabled = canPickMore,
                onClick = {
                    if (showGroups) {
                        pickAllJob?.cancel()
                        // One after the other: online lists are asked for as they come up.
                        pickAllJob = scope.launch {
                            groups!!.forEach { g -> fetch(g)?.let { s -> picked = picked + free(s).associateBy { it.videoId } } }
                        }
                    } else picked = picked + freeSongs.associateBy { it.videoId }
                },
            )
            PgPill(
                label = stringResource(Res.string.music_batch_none),
                enabled = picked.isNotEmpty() || pickAllJob?.isActive == true,
                onClick = { pickAllJob?.cancel(); picked = emptyMap() },
            )
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
            if (showGroups) {
                items(groups!!, key = { it.key }) { group ->
                    val inside = songsOf(group)
                    val freeInside = inside?.let(free).orEmpty()
                    val count = freeInside.count { it.videoId in picked }
                    val have = inside != null && freeInside.isEmpty()
                    PickRow(
                        title = group.title,
                        detail = when {
                            group.key in loading -> stringResource(Res.string.music_batch_group_loading)
                            group.key in failed -> stringResource(Res.string.music_batch_group_error)
                            inside == null -> null
                            have -> stringResource(Res.string.music_batch_all_have)
                            count > 0 -> stringResource(Res.string.music_batch_group_picked, count, freeInside.size)
                            else -> pickSongCount(inside.size)
                        },
                        bad = group.key in failed,
                        artwork = group.artwork,
                        state = if (inside == null) ToggleableState.Off else MusicPick.state(picked, freeInside),
                        enabled = !have && group.key !in loading,
                        loading = group.key in loading,
                        onClick = {
                            scope.launch { fetch(group)?.let { picked = MusicPick.toggleAll(picked, free(it)) } }
                        },
                        onOpen = {
                            scope.launch { if (fetch(group) != null) openKey = group.key }
                        },
                        openLabel = stringResource(Res.string.music_batch_open_group, group.title),
                    )
                }
            } else {
                items(songs, key = { it.videoId }) { song ->
                    val can = MusicPick.canPick(song, downloads, status)
                    val now = status[song.videoId]
                    val note = when {
                        now == MusicDownloadStatus.FAILED && can -> stringResource(Res.string.music_batch_failed_before)
                        can -> null
                        now == MusicDownloadStatus.COMPLETE -> stringResource(Res.string.music_batch_have)
                        else -> stringResource(Res.string.music_batch_on_its_way)
                    }
                    PickRow(
                        title = song.title,
                        detail = listOfNotNull(song.artist.withoutMusicServiceBrand(), note).filter { it.isNotBlank() }.joinToString(" · "),
                        artwork = song.thumbnailUrl,
                        state = if (!can || song.videoId in picked) ToggleableState.On else ToggleableState.Off,
                        enabled = can,
                        length = song.durationText,
                        onClick = {
                            picked = if (song.videoId in picked) picked - song.videoId else picked + (song.videoId to song)
                        },
                    )
                }
            }
            if (if (showGroups) groups!!.isEmpty() else songs.isEmpty()) {
                item(key = "pick-empty") {
                    PgStateCard(
                        title = stringResource(if (searching) Res.string.music_batch_not_found else Res.string.music_batch_empty),
                        body = if (searching) stringResource(Res.string.music_batch_not_found_body) else null,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val size = remember(ready.size, quality) { MusicPick.bytes(ready, quality.maxKbps) }
            Column(Modifier.weight(1f)) {
                Text(
                    if (ready.isEmpty()) stringResource(Res.string.music_batch_pick)
                    else stringResource(Res.string.music_batch_picked, pickSongCount(ready.size)),
                    color = MusicPalette.text, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                )
                val under = if (ready.isEmpty()) stringResource(Res.string.music_batch_pick_detail)
                else size?.let { stringResource(Res.string.music_batch_size, formatDownloadBytes(it)) }
                if (under != null) Text(under, color = MusicPalette.textSecondary, fontSize = 13.sp)
            }
            PgPill(
                label = stringResource(Res.string.music_batch_download),
                icon = Icons.Default.Download,
                main = true,
                enabled = ready.isNotEmpty(),
                onClick = { onDownload(ready) },
            )
        }
    }
}

@Composable
internal fun pickSongCount(count: Int): String =
    if (count == 1) stringResource(Res.string.music_lib_song_count_one) else stringResource(Res.string.music_lib_song_count, count)

@Composable
private fun PickSearch(query: String, onChange: (String) -> Unit) {
    Box {
        SrcField(
            label = stringResource(Res.string.music_batch_search),
            value = query,
            onValueChange = onChange,
            imeAction = ImeAction.Search,
        )
        if (query.isNotEmpty()) {
            PgCircleButton(
                icon = Icons.Default.Close,
                label = stringResource(Res.string.action_close),
                onClick = { onChange("") },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 4.dp, bottom = 4.dp),
                fill = MusicPalette.surfaceRaised,
                iconSize = 18.dp,
            )
        }
    }
}

@Composable
private fun PickTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .background(if (selected) Color.White else MusicPalette.surfaceRaised)
            .pgFocusRing(CircleShape)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (selected) Color.Black else MusicPalette.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** A song, a playlist or an album with its mark in front. [onOpen] puts an arrow at the end. */
@Composable
private fun PickRow(
    title: String,
    detail: String?,
    artwork: String?,
    state: ToggleableState,
    enabled: Boolean,
    onClick: () -> Unit,
    bad: Boolean = false,
    loading: Boolean = false,
    length: String? = null,
    onOpen: (() -> Unit)? = null,
    openLabel: String = "",
) {
    val shape = RoundedCornerShape(musicCorner(18.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 64.dp)
                .clip(shape)
                .pgFocusRing(shape)
                .triStateToggleable(state = state, enabled = enabled, role = Role.Checkbox, onClick = onClick)
                .alpha(if (enabled || loading) 1f else 0.5f)
                .padding(vertical = 8.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (loading) {
                SrcSpinner(size = 24.dp)
            } else {
                val on = state != ToggleableState.Off
                Box(
                    Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(if (on) MusicPalette.accent else Color.Transparent)
                        .border(2.dp, if (on) Color.Transparent else MusicPalette.textMuted, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (on) Icon(
                        if (state == ToggleableState.Indeterminate) Icons.Default.Remove else Icons.Default.Check,
                        contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp),
                    )
                }
            }
            MusicArtwork(url = artwork, modifier = Modifier.size(46.dp), cornerRadius = 12.dp, iconSize = 20.dp)
            Column(Modifier.weight(1f)) {
                Text(title, color = MusicPalette.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!detail.isNullOrBlank()) Text(
                    detail,
                    color = if (bad) MusicPalette.error else MusicPalette.textSecondary,
                    fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (!length.isNullOrBlank()) Text(length, color = MusicPalette.textSecondary, fontSize = 13.sp)
        }
        if (onOpen != null) {
            PgCircleButton(
                icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                label = openLabel,
                onClick = onOpen,
                enabled = !loading,
                fill = Color.Transparent,
                tint = MusicPalette.textSecondary,
            )
        }
    }
}
