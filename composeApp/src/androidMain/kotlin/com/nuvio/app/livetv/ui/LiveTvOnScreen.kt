package com.nuvio.app.livetv.ui

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.Player
import com.nuvio.app.livetv.sports.SportsRepository

/** Where a channel goes on after it was stopped for a while. */
internal sealed interface ComeBack {
    /** Whatever is on now. */
    data object Live : ComeBack
    data class At(val positionMs: Long) : ComeBack
    /** The show it was playing has ended in the meantime. */
    data object Ended : ComeBack
}

/** A 24/7 channel plays files on a clock, so the time away counts; anything else is simply live. */
internal fun comeBack(live: Boolean, opened: Boolean, positionMs: Long, durationMs: Long, awayMs: Long): ComeBack = when {
    live -> ComeBack.Live
    !opened -> if (positionMs > 0L) ComeBack.At(positionMs + awayMs) else ComeBack.Live
    durationMs == C.TIME_UNSET || durationMs <= 0L -> ComeBack.Live
    positionMs + awayMs >= durationMs -> ComeBack.Ended
    else -> ComeBack.At(positionMs + awayMs)
}

private class Away(val at: Long, val live: Boolean, val opened: Boolean, val positionMs: Long, val durationMs: Long)

/**
 * Plays [players] only while their page is really on screen. Every tab stays alive in the background, so without this
 * a channel went on after leaving Live TV. Leaving stops it completely, which also gives its connection back to the
 * provider; coming back starts it again at what is on now.
 *
 * Returns whether the page is on screen.
 */
@Composable
internal fun playsWhileOnScreen(players: List<Player?>, playing: Boolean = true, onEnded: () -> Unit = {}, resume: () -> Boolean = { true }): Boolean {
    val owner = LocalLifecycleOwner.current
    var onScreen by remember(owner) { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    val away = remember(players) { HashMap<Player, Away>() }
    val ended by rememberUpdatedState(onEnded)
    val wanted by rememberUpdatedState(playing)
    fun leave() = players.filterNotNull().forEach { p ->
        if (p in away) return@forEach
        away[p] = Away(SystemClock.elapsedRealtime(), p.isCurrentMediaItemLive, !p.currentTracks.isEmpty, p.currentPosition, p.duration)
        p.playWhenReady = false
        p.stop()
    }
    fun back() = players.filterNotNull().forEach { p ->
        val was = away.remove(p) ?: return@forEach
        when (val next = comeBack(was.live, was.opened, was.positionMs, was.durationMs, SystemClock.elapsedRealtime() - was.at)) {
            ComeBack.Live -> p.seekToDefaultPosition()
            is ComeBack.At -> p.seekTo(next.positionMs)
            ComeBack.Ended -> { ended(); return@forEach }
        }
        p.prepare()
        p.playWhenReady = resume()
    }
    // Straight from the page's own state: once the app is in the background nothing is drawn or recomposed any more.
    DisposableEffect(owner, players) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> { onScreen = true; if (wanted) back() }
                Lifecycle.Event.ON_STOP -> { onScreen = false; leave() }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(players, playing, onScreen) { if (playing && onScreen) back() else leave() }
    return onScreen
}

/** The screen stays on while a channel is playing in the page. */
@Composable
internal fun KeepsScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        if (on) screenOn[view] = (screenOn[view] ?: 0) + 1
        view.keepScreenOn = (screenOn[view] ?: 0) > 0
        onDispose {
            if (on) screenOn[view] = ((screenOn[view] ?: 1) - 1).coerceAtLeast(0)
            view.keepScreenOn = (screenOn[view] ?: 0) > 0
        }
    }
}

/** How many players ask it of each window, so one that leaves doesn't let the screen go off for another. */
private val screenOn = java.util.WeakHashMap<android.view.View, Int>()

/** Scores are kept fresh while someone is looking at them, and only then. */
@Composable
internal fun SportsOnScreen(repo: SportsRepository) {
    LifecycleStartEffect(repo) {
        repo.setViewing(true)
        onStopOrDispose { repo.setViewing(false) }
    }
}
