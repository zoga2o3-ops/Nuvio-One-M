package com.nuvio.app.music.next

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.app.core.youtube.YtPlaybackUrls
import com.nuvio.app.core.youtube.YtPlayerClient
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.youtube.iosapp.OneTubePlayerController
import com.nuvio.app.youtube.iosapp.OneTubePlayerState
import com.nuvio.app.youtube.iosapp.OneTubeVideoSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** How long a song has to stay before its video starts, so skipping through songs does not start a decoder for each. */
private const val VideoSettleMs = 700L

/** How often the picture is brought back to the song. */
private const val VideoSyncTickMs = 250L

/** More than this out of step with the song and the picture is moved to the song's place. */
private const val HardSeekMs = 1_200L

/**
 * The song's music video drawn over its cover in the player, muted and kept in step with the song.
 * The cover stays until the first picture, so nothing flashes; it waits a moment after a song starts,
 * so skipping through songs starts no decoders, and it stops with the app in the background.
 */
@Composable
internal fun MusicVideoBackdrop(
    video: Song?,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    onShowingChange: (Boolean) -> Unit = {},
    publishFrames: Boolean = false,
    fadeTop: Dp = 0.dp,
    fadeBottom: Dp = 0.dp,
) {
    if (video == null) return
    // it never starts by itself: only the video asked for in the More sheet plays here
    val requested by MusicHeroVideo.requested.collectAsState()
    if (requested != video.videoId) return

    var settledId by remember(video.videoId) { mutableStateOf<String?>(null) }
    LaunchedEffect(video.videoId) {
        settledId = null
        delay(VideoSettleMs)
        settledId = video.videoId
    }
    if (settledId != video.videoId) return

    var urls by remember(video.videoId) { mutableStateOf<YtPlaybackUrls?>(null) }
    var failed by remember(video.videoId) { mutableStateOf(false) }
    LaunchedEffect(video.videoId) {
        failed = false
        urls = null
        val resolved = withContext(Dispatchers.IO) { YtPlayerClient.playbackUrls(video.videoId) }.getOrNull()
        if (resolved == null || resolved.videoUrl.isBlank()) failed = true else urls = resolved
    }
    val ready = urls
    if (ready == null || failed) return

    val sourceKey = ready.videoUrl + "\u0000" + ready.audioUrl.orEmpty() + "\u0000" + ready.clientName.orEmpty()
    val controller = remember(sourceKey) {
        OneTubePlayerController().apply { feedPreview = true }
    }
    var playerState by remember(controller) { mutableStateOf(OneTubePlayerState(isLoading = true)) }
    val latestState by rememberUpdatedState(playerState)
    val latestPlaying by rememberUpdatedState(isPlaying)

    val lifecycleOwner = LocalLifecycleOwner.current
    var resumed by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> resumed = false
                Lifecycle.Event.ON_START -> resumed = true
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val startAt = remember(ready.videoUrl) { MusicPlayer.videoPositionNowMs(video.videoId) }
    val hasFrame = playerState.error == null && (
        playerState.positionMs > 0L || playerState.isPlaying || playerState.durationMs > 0L
    )
    val showing = hasFrame && !failed
    val onShowing by rememberUpdatedState(onShowingChange)
    LaunchedEffect(showing) { onShowing(showing) }
    DisposableEffect(controller) { onDispose { onShowing(false) } }

    LaunchedEffect(controller, video.videoId) {
        while (isActive) {
            val state = latestState
            if (state.error == null && !state.isLoading && state.durationMs > 0L) {
                val songPos = MusicPlayer.videoPositionNowMs(video.videoId)
                if (songPos in 0L..state.durationMs && abs(state.positionMs - songPos) > HardSeekMs) {
                    controller.seek(songPos)
                }
            }
            delay(VideoSyncTickMs)
        }
    }

    val fadeIn by animateFloatAsState(
        targetValue = if (hasFrame) 1f else 0f,
        animationSpec = tween(1100, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)),
        label = "heroVideoFade",
    )
    val density = LocalDensity.current
    val fadeTopPx = with(density) { fadeTop.toPx() }
    val fadeBottomPx = with(density) { fadeBottom.toPx() }
    // the layout dissolves the picture's top and bottom edges into the page behind it
    val mask = if (fadeTopPx > 0f || fadeBottomPx > 0f) {
        Modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                if (fadeTopPx > 0f) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to Color.Transparent,
                            1f to Color.Black,
                            startY = 0f,
                            endY = fadeTopPx,
                        ),
                        size = Size(size.width, fadeTopPx),
                        blendMode = BlendMode.DstIn,
                    )
                }
                if (fadeBottomPx > 0f) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to Color.Black,
                            1f to Color.Transparent,
                            startY = size.height - fadeBottomPx,
                            endY = size.height,
                        ),
                        topLeft = Offset(0f, size.height - fadeBottomPx),
                        size = Size(size.width, fadeBottomPx),
                        blendMode = BlendMode.DstIn,
                    )
                }
            }
    } else {
        Modifier
    }

    Box(modifier.graphicsLayer { alpha = fadeIn }.then(mask)) {
        OneTubeVideoSurface(
            videoUrl = ready.videoUrl,
            audioUrl = ready.audioUrl,
            headers = ready.headers,
            startPositionMs = startAt,
            playWhenReady = isPlaying && resumed,
            controller = controller,
            onState = { updated -> playerState = updated },
            onEnded = {
                if (latestPlaying) {
                    controller.seek(0L)
                    controller.togglePlay()
                }
            },
            clientName = ready.clientName,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
