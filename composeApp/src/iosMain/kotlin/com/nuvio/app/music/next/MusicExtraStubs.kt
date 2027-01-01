package com.nuvio.app.music.next

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Songs that play offline from the stream cache: recently played songs whose complete progressive
 * stream is cached and that are not downloads.
 */
internal object MusicCachedSongs {
    private val _songs = MutableStateFlow<List<Song>>(emptyList())
    val songs: StateFlow<List<Song>> = _songs.asStateFlow()
    fun refresh() {
        runCatching { _songs.value = MusicStreamCache.cachedSongs() }
    }
}

@Composable
internal fun MusicVideoModeScreen(onClose: () -> Unit) {
    val playback by MusicPlayer.state.collectAsState()
    val video = playback.videoSong ?: playback.song
    if (video == null) {
        androidx.compose.runtime.LaunchedEffect(Unit) { onClose() }
        return
    }
    com.nuvio.app.music.MusicVideoPlayerScreen(
        video = video,
        startPositionMs = MusicPlayer.videoStartPositionMs(),
        minimized = false,
        onMinimize = { _ -> },
        onExpand = { _ -> },
        onClose = { _ -> onClose() },
        onSkip = { direction -> if (direction > 0) MusicPlayer.next() else MusicPlayer.previous() },
        onSelectQueue = { index -> MusicPlayer.jumpTo(index) },
        onEnded = { MusicPlayer.next(auto = true) },
        pipGestureModifier = Modifier,
        modifier = Modifier,
    )
}
