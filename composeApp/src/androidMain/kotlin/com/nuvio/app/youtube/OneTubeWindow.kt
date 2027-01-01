package com.nuvio.app.youtube

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.Player
import com.nuvio.app.AppScreenTab
import com.nuvio.app.features.cast.CastHost
import com.nuvio.app.features.player.FloatingVideo
import com.nuvio.app.features.player.FloatingVideoSource
import kotlinx.coroutines.delay

/** The video of the OneTube watch page. It goes on in the small window over the app when the page is left. */
internal class OneTubeWindow private constructor(context: Context) : FloatingVideoSource() {
    val holder = WatchPlayerHolder(context)
    private val memory = YouTubeInlineWatchMemory
    private val playable: YtPlayable? get() = memory.playable ?: memory.minimized

    /** Stopped by leaving, so coming back starts it again. */
    private var resume = false

    init {
        holder.onStarted = { FloatingVideo.claim(this) }
        holder.onEndedAway = {
            holder.loadedVideoId?.let { ended -> YouTubeSession.feed?.playNext(ended, onReady = { switchTo(it) }, onNone = {}) }
        }
    }

    override val player: Player? get() = holder.player
    override val title: String get() = playable?.title.orEmpty()
    override val artwork: String? get() = playable?.poster

    /** The next video, on the watch page or in the small window, whichever this one is in. */
    fun switchTo(next: YtPlayable) {
        YouTubeProgress.remember(next.videoId, next.title, next.poster)
        if (memory.playable != null) memory.playable = next else if (memory.minimized != null) memory.minimized = next
    }

    override fun toggle() {
        val current = holder.player ?: return
        if (current.playWhenReady && current.playbackState != Player.STATE_ENDED) {
            current.pause()
        } else {
            if (current.playbackState == Player.STATE_ENDED) current.seekTo(0L)
            current.play()
        }
    }

    override fun open(openTab: (AppScreenTab) -> Unit) {
        if (memory.playable == null) memory.playable = memory.minimized
        memory.minimized = null
        openTab(AppScreenTab.YouTube)
    }

    override fun close() {
        record()
        holder.stop()
        memory.forget()
        OneTubePlayerHandoff.discardReturned()
        FloatingVideo.drop(this)
    }

    /** The watch page keeps its place, for when it is opened again. */
    override fun takenOver() {
        record()
        holder.stop()
        memory.minimized = null
        FloatingVideo.drop(this)
    }

    override fun left() = hold()
    override fun entered() = goOn()

    override fun dismissed() {
        resume = false
        holder.player?.pause()
    }

    private fun hold() {
        val current = holder.player ?: return
        if (current.playWhenReady) resume = true
        current.pause()
    }

    private fun goOn() {
        if (resume) holder.player?.play()
        resume = false
    }

    private fun record() {
        val id = holder.loadedVideoId ?: return
        val current = holder.player ?: return
        if (current.playbackState != Player.STATE_IDLE) YouTubeProgress.record(id, current.currentPosition, current.duration.coerceAtLeast(0L))
    }

    @Composable
    override fun Keep() {
        // Android's own small window keeps the app started, so this is only for the app really going away.
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) { hold() }
        LifecycleEventEffect(Lifecycle.Event.ON_START) { goOn() }
        // The next video starts here too when the watch page is not there to do it.
        val current = playable
        LaunchedEffect(current?.videoId) { 
            if (current != null && !holder.has(current)) holder.play(current, start = CastHost.ui.value == null)
        }
        // Keep Home's Continue Watching row and YouTube history moving as this plays.
        LaunchedEffect(Unit) {
            while (true) {
                delay(5_000)
                if (holder.player?.isPlaying == true) record()
            }
        }
    }

    companion object {
        private var only: OneTubeWindow? = null
        fun of(context: Context): OneTubeWindow = only ?: OneTubeWindow(context.applicationContext).also { only = it }
    }
}
