package com.nuvio.app.music

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player
import com.nuvio.app.AppScreenTab
import com.nuvio.app.features.player.FloatingVideo
import com.nuvio.app.features.player.FloatingVideoSource
import kotlinx.coroutines.delay

/**
 * The music video, from full screen into the small window over the app. The picture follows the song, so it goes on to
 * the next song's video by itself; a song without one shows its cover.
 */
internal object MusicVideoWindow : FloatingVideoSource() {
    private var on by mutableStateOf(false)
    private var session by mutableStateOf<MusicVideoSession?>(null)

    /** Counts up when the small window is tapped, so Music opens the video full screen again. */
    var openRequest by mutableIntStateOf(0)
        private set
    var handledOpenRequest = 0

    override val player: Player? get() = session?.takeIf { !it.failed }?.player
    override val hasPicture: Boolean get() = session?.hasFrame == true
    override val title: String get() = MusicPlayer.state.value.song?.title.orEmpty()
    override val subtitle: String? get() = MusicPlayer.state.value.song?.artist?.withoutChannelHandles()?.takeIf { it.isNotBlank() }
    override val artwork: String? get() = MusicPlayer.state.value.song?.thumbnailUrl
    override val wantsToPlay: Boolean get() = on && MusicPlayer.state.value.isPlaying
    override val loading: Boolean get() = session?.let { !it.failed && (!it.hasFrame || it.stalled) } == true
    override val place: Pair<Long, Long>? get() = MusicPlayer.state.value.let { s -> (s.positionMs to s.durationMs).takeIf { s.durationMs > 0L } }

    /** Full screen opens. */
    override fun entered() {
        on = true
        FloatingVideo.claim(this)
    }

    override fun toggle() = MusicPlayer.toggle()

    override fun open(openTab: (AppScreenTab) -> Unit) {
        openRequest++
        openTab(AppScreenTab.Music)
    }

    /** The song itself goes on, with its own sound. */
    override fun close() {
        on = false
        FloatingVideo.drop(this)
    }

    override fun dismissed() {
        if (MusicPlayer.state.value.isPlaying) MusicPlayer.toggle()
    }

    @Composable
    override fun Keep() {
        val context = LocalContext.current
        val state by MusicPlayer.state.collectAsState()
        val video = state.videoSong
        val videoId = video?.videoId
        // Now Playing is not open under this, so the video of each song that comes next is looked up here.
        LaunchedEffect(state.song?.videoId) { MusicPlayer.prepareVideoForCurrentTrack() }
        val current = remember(videoId) { videoId?.let { MusicVideoSessions.acquire(context, it, 1080) } }
        DisposableEffect(current) {
            session = current
            onDispose {
                if (session === current) session = null
                current?.let(MusicVideoSessions::release)
            }
        }
        LaunchedEffect(current) { current?.let { it.start(MusicPlayer.videoPositionNowMs(it.videoId)) } }
        // Its own sound, unless the listener keeps the song's. Closing it goes back to the song.
        val ownSound by MusicSettings.videoOwnSound.collectAsState()
        LaunchedEffect(videoId, ownSound) { if (video != null) MusicPlayer.useVideoSound(video.takeIf { ownSound }) }
        DisposableEffect(Unit) { onDispose { MusicPlayer.useVideoSound(null) } }
        // No picture is drawn with the app away; Android's own small window counts as being there.
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(current, lifecycle) {
            while (current != null) {
                val seen = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                current.sync(MusicPlayer.videoPositionNowMs(current.videoId), MusicPlayer.state.value.isPlaying, MusicSettings.playbackSpeed.value, seen)
                delay(VideoSyncTickMs)
            }
        }
    }
}
