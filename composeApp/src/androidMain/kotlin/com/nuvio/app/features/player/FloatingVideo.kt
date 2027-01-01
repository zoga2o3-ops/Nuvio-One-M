package com.nuvio.app.features.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.LayoutInflater
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import com.nuvio.app.AppScreenTab
import com.nuvio.app.R
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.delay

/** A video that plays in its own page and goes on in the small window when that page is left. */
internal abstract class FloatingVideoSource {
    /** The player whose picture to show, or null while there is none (then [artwork] shows). Compose state. */
    abstract val player: Player?
    /** False until the first picture is there: [artwork] stays in front. Compose state. */
    open val hasPicture: Boolean get() = true
    abstract val title: String
    open val subtitle: String? get() = null
    open val artwork: String? get() = null

    /** Playing, or about to: paused videos stay behind when their page is left. */
    open val wantsToPlay: Boolean get() = player?.let { it.playWhenReady && it.playbackState != Player.STATE_IDLE && it.playbackState != Player.STATE_ENDED } == true
    open val loading: Boolean get() = player?.playbackState == Player.STATE_BUFFERING

    /** Where it is and how long it is, or null for something without a length. */
    open val place: Pair<Long, Long>?
        get() = player?.takeIf { !it.isCurrentMediaItemLive && it.duration > 0L }?.let { it.currentPosition to it.duration }

    abstract fun toggle()

    /** The window was tapped: back to where it belongs. */
    abstract fun open(openTab: (AppScreenTab) -> Unit)

    /** Closed with the X. */
    abstract fun close()

    /** Another video starts. */
    open fun takenOver() = close()

    /** Its page was left and it does not go on in the window. */
    open fun left() {}

    /** Its page is on screen again. */
    open fun entered() {}

    /** Android's own small window was closed. */
    abstract fun dismissed()

    /** What it needs to keep going whichever page is open. */
    @Composable
    open fun Keep() {}
}

/** Which video is in the small window. There is one at a time, and never one next to the full player. */
internal object FloatingVideo {
    var source by mutableStateOf<FloatingVideoSource?>(null)
        private set

    /** Shown in the app's small window. */
    var floating by mutableStateOf(false)
        private set
    private var onPage by mutableStateOf<FloatingVideoSource?>(null)

    /** The app is in Android's small window with this video in it. */
    var inAndroidWindow by mutableStateOf(false)

    /** Settings > Playback: the small window in the app may be turned off. Replaced in tests. */
    internal var allowed: () -> Boolean = { PlayerSettingsRepository.uiState.value.miniPlayerEnabled }

    val visible: Boolean get() = source != null && floating && onPage !== source

    /** A video is in the app's small window or in Android's. Nothing else should start by itself then. */
    val small: Boolean get() = source != null && (inAndroidWindow || visible)

    /** [s] starts: whatever else was playing in a small window makes room. */
    fun claim(s: FloatingVideoSource) {
        MiniPlayerController.close()
        val before = source
        if (before === s) return
        source = s
        floating = false
        before?.takenOver()
    }

    fun drop(s: FloatingVideoSource) {
        if (source !== s) return
        source = null
        floating = false
    }

    fun enter(s: FloatingVideoSource) {
        onPage = s
        if (source === s) floating = false
        s.entered()
    }

    fun leave(s: FloatingVideoSource) {
        if (onPage === s) onPage = null
        if (source === s && floating) return
        if (s.wantsToPlay && allowed()) {
            claim(s)
            floating = true
        } else {
            s.left()
        }
    }

    /** Started, but its page was already gone by then: it shows in the window, or waits for the page. */
    fun settle() {
        val s = source ?: return
        if (floating || onPage === s) return
        if (s.wantsToPlay && allowed()) floating = true else s.left()
    }

    val onItsPage: Boolean get() = onPage === source

    /** The user made it small. */
    fun minimize(s: FloatingVideoSource) {
        claim(s)
        floating = true
    }

    /** The full player opens, or nobody is there to watch any more. */
    fun takeOver() {
        val s = source ?: return
        source = null
        floating = false
        s.takenOver()
    }

    /** True while [s] is drawn by a small window, so its page lets go of the picture. */
    fun elsewhere(s: FloatingVideoSource): Boolean = source === s && (inAndroidWindow || visible)
}

/** Tells the small window that this page shows [source], for as long as it is on screen. */
@Composable
internal fun ShowsFloatingVideo(source: FloatingVideoSource) {
    val active = LocalScreenActive.current
    DisposableEffect(source, active) {
        if (active) FloatingVideo.enter(source)
        onDispose { if (active) FloatingVideo.leave(source) }
    }
}

/** Drawn over the whole app. [playerOpen] is true while the full player, or its own small window, is there. */
@Composable
internal fun FloatingVideoHost(playerOpen: Boolean, openTab: (AppScreenTab) -> Unit) {
    val inWindow = rememberIsInPictureInPicture()
    SideEffect { FloatingVideo.inAndroidWindow = inWindow && !playerOpen }
    DisposableEffect(Unit) {
        onDispose {
            FloatingVideo.inAndroidWindow = false
            FloatingVideo.takeOver()
        }
    }
    val source = FloatingVideo.source
    LaunchedEffect(source, playerOpen) { if (playerOpen) FloatingVideo.takeOver() }
    if (source == null) return
    val profiles by ProfileRepository.state.collectAsStateWithLifecycle()
    key(source) {
        // Another profile never sees what this one was watching.
        val profile = remember { ProfileRepository.activeProfileId }
        LaunchedEffect(profiles) { if (ProfileRepository.activeProfileId != profile) source.close() }
        source.Keep()
        val placed = FloatingVideo.floating || FloatingVideo.onItsPage
        LaunchedEffect(placed) {
            if (!placed) {
                delay(1_000)
                FloatingVideo.settle()
            }
        }
        val info = rememberFloatingInfo(source)
        AndroidWindow(source, info.playing)
        if (!playerOpen && (inWindow || FloatingVideo.visible)) {
            MiniVideoCard(
                small = !inWindow,
                info = info,
                onExpand = { source.open(openTab) },
                onToggle = source::toggle,
                onClose = source::close,
            ) { FloatingPicture(source, info.playing) }
        }
    }
}

private fun FloatingVideoSource.info(): MiniVideoInfo = MiniVideoInfo(
    title = title,
    subtitle = subtitle,
    progress = place?.let { (at, length) -> (at.toFloat() / length).coerceIn(0f, 1f) },
    playing = wantsToPlay,
    loading = loading,
)

@Composable
private fun rememberFloatingInfo(source: FloatingVideoSource): MiniVideoInfo {
    var info by remember { mutableStateOf(source.info()) }
    LaunchedEffect(source) {
        while (true) {
            info = source.info()
            delay(250)
        }
    }
    return info
}

/** Leaving the app carries the video on in Android's own window. */
@Composable
private fun AndroidWindow(source: FloatingVideoSource, playing: Boolean) {
    val context = LocalContext.current
    val activity = remember(context) { context.activity() } ?: return
    DisposableEffect(activity) { onDispose { PlayerPictureInPictureManager.clearFloating(activity) } }
    SideEffect {
        val size = source.player?.videoSize
        PlayerPictureInPictureManager.updateFloating(
            activity = activity,
            isPlaying = playing,
            videoSize = if (size == null || size.width <= 0) IntSize(16, 9) else IntSize(size.width, size.height),
            onDismissed = source::dismissed,
        )
    }
}

@Composable
private fun FloatingPicture(source: FloatingVideoSource, playing: Boolean) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val player = source.player
        if (player != null) AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(R.layout.player_view_texture, null) as PlayerView).apply {
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                }
            },
            update = { view ->
                if (view.player !== player) view.player = player
                view.keepScreenOn = playing
            },
            onRelease = { view ->
                view.keepScreenOn = false
                view.player = null
            },
        )
        (source as? com.nuvio.app.livetv.ui.LiveTvWindow)?.request?.channelKey?.let { com.nuvio.app.livetv.ui.LiveTvRadioPicture(player, it, Modifier.fillMaxSize()) }
        if (player == null || !source.hasPicture) {
            source.artwork?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
    }
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}
