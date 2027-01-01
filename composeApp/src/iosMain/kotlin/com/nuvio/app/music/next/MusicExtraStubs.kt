package com.nuvio.app.music.next

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object MusicCachedSongs {
    private val _songs = MutableStateFlow<List<Song>>(emptyList())
    val songs: StateFlow<List<Song>> = _songs.asStateFlow()
    fun refresh() = Unit
}

@Composable
internal fun MusicMotionArtBackdrop(
    song: Song?,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) = Unit

@Composable
internal fun MusicVideoBackdrop(
    video: Song?,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    onShowingChange: (Boolean) -> Unit,
    publishFrames: Boolean,
    fadeTop: Dp,
    fadeBottom: Dp,
) = Unit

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
