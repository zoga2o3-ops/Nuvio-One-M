package com.nuvio.app.livetv.ui

import android.content.Context
import android.view.LayoutInflater
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.nuvio.app.AppScreenTab
import com.nuvio.app.R
import com.nuvio.app.features.livetv.LiveTvHost
import com.nuvio.app.features.livetv.LiveTvPlayRequest
import com.nuvio.app.features.player.FloatingVideo
import com.nuvio.app.features.player.FloatingVideoSource
import com.nuvio.app.livetv.data.StalkerLinks
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.player.LiveTvReconnect
import com.nuvio.app.livetv.player.LiveTvRefused
import com.nuvio.app.livetv.player.StalkerPlayback
import com.nuvio.app.livetv.player.liveTvHttpFactory
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A channel in a small player on a Live TV page. It belongs to the app rather than to the page, so it goes on in the
 * small window over the other pages. One at a time: that is one connection to the provider.
 */
internal class LiveTvWindow : FloatingVideoSource() {
    private val scope = MainScope()
    var key by mutableStateOf<String?>(null)
        private set
    var channel: LiveChannel? = null
        private set
    var request by mutableStateOf<LiveTvPlayRequest?>(null)
        private set
    override var player by mutableStateOf<ExoPlayer?>(null)
        private set
    var buffering by mutableStateOf(true)
        private set
    var failed by mutableStateOf(false)
        private set
    var pictureSize by mutableStateOf<VideoSize?>(null)
        private set

    /** Paused by hand, or by another app that took the sound. */
    var paused by mutableStateOf(false)
        private set

    /** The full player has this channel now; it comes back when that one leaves the app. */
    private var suspended by mutableStateOf(false)
    private var hidden by mutableStateOf(false)

    override val title: String get() = request?.title.orEmpty()
    override val subtitle: String? get() = request?.subtitle?.takeIf { it.isNotBlank() }
    override val artwork: String? get() = request?.poster
    override val wantsToPlay: Boolean get() = player != null && !paused && !suspended && !hidden && !failed
    override val loading: Boolean get() = buffering && !failed

    fun start(context: Context, key: String, request: LiveTvPlayRequest, channel: LiveChannel? = null) {
        close()
        this.key = key
        this.request = request
        this.channel = channel
        val http = liveTvHttpFactory(request.headers).let { StalkerPlayback.wrap(it) }
        val exo = ExoPlayer.Builder(context.applicationContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            // A small buffer: it's a window, and it starts quickly.
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(5_000, 20_000, 1_500, 3_000).build())
            // Music or a movie that starts elsewhere pauses it, instead of both being heard.
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .build()
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) { buffering = state == Player.STATE_BUFFERING }
            override fun onPlayerError(error: PlaybackException) {
                LiveTvRefused.note(context, request.channelKey, error, "small player")
                if (!request.catchup && LiveTvRefused.worthNewLink(request.channelKey, error)) {
                    buffering = true
                    scope.launch {
                        val fresh = LiveTvRefused.newLink(context.applicationContext, request.channelKey, request.url)
                        // Closed, or on another channel, in the meantime.
                        if (player !== exo) return@launch
                        if (fresh != null && !suspended && !hidden) {
                            start(context, key, request.copy(url = fresh.url, headers = fresh.headers), channel?.let { fresh })
                        } else { failed = true; buffering = false }
                    }
                    return
                }
                failed = true
                buffering = false
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) { pictureSize = videoSize.takeIf { it.width > 0 && it.height > 0 } }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady) paused = false
                else if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS || reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) paused = true
            }
        })
        exo.setMediaItem(
            MediaItem.Builder().setUri(request.url)
                .apply { if (StalkerLinks.isStalker(request.url)) StalkerLinks.mimeHint(request.url)?.let { setMimeType(it) } }
                .build()
        )
        (request.startPositionMs ?: 0L).takeIf { it > 0L }?.let(exo::seekTo)
        player = exo
        FloatingVideo.claim(this)
        exo.playWhenReady = true
        exo.prepare()
    }

    /** The same channel opens in the full player, or in another app: this one gives its connection back. */
    fun handOver() { suspended = true }

    override fun close() {
        player?.release()
        player = null
        key = null
        request = null
        channel = null
        buffering = true
        failed = false
        pictureSize = null
        paused = false
        suspended = false
        hidden = false
        FloatingVideo.drop(this)
    }

    override fun toggle() {
        val exo = player ?: return
        if (paused) {
            paused = false
            // A live channel goes on at what is on now.
            if (exo.isCurrentMediaItemLive) exo.seekToDefaultPosition()
            exo.play()
        } else {
            paused = true
            exo.pause()
        }
    }

    override fun open(openTab: (AppScreenTab) -> Unit) {
        val r = request ?: return
        LiveTvReconnect.arm(r.url, r.channelKey)
        handOver()
        LiveTvHost.playFromBrowse?.invoke(r)
    }

    override fun left() { hidden = true }
    override fun entered() { hidden = false }
    override fun dismissed() = close()

    @Composable
    override fun Keep() {
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { suspended = false }
        val players = remember(player) { listOf(player) }
        val showing = playsWhileOnScreen(players, playing = !suspended && !hidden && !failed, onEnded = ::close, resume = { !paused })
        KeepsScreenOn(showing && !suspended && !hidden && !failed && !paused)
        LaunchedEffect(failed) {
            if (failed) {
                delay(2_500)
                close()
            }
        }
    }
}

/** The channel played small in the Live TV pages. */
internal val LiveTvInline = LiveTvWindow()

/** The game in the video window of the older Sports page. */
internal val SportsWindow = LiveTvWindow()

/** The picture on the page itself. It lets go while a small window shows it. */
@Composable
internal fun LiveTvWindowPicture(window: LiveTvWindow, modifier: Modifier, update: (PlayerView) -> Unit = {}) {
    val player = window.player.takeUnless { FloatingVideo.elsewhere(window) }
    AndroidView(
        modifier = modifier,
        factory = { c -> LayoutInflater.from(c).inflate(R.layout.player_view_texture, null) as PlayerView },
        update = { view ->
            if (view.player !== player) view.player = player
            update(view)
        },
        onRelease = { it.player = null },
    )
    window.request?.channelKey?.let { LiveTvRadioPicture(player, it, modifier) }
}
