package com.nuvio.app.music.next

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The pure rules behind the floating lyrics pill; kept cross-platform for tests and future overlay hosts. */
internal object MusicFloatingLyricsLogic {
    const val MaxExtrapolationMs = 600L
    data class PillText(val primary: String, val secondary: String?)

    fun currentLineIndex(timesMs: List<Long>, positionMs: Long): Int {
        var low = 0
        var high = timesMs.size - 1
        var found = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (timesMs[mid] <= positionMs) {
                found = mid
                low = mid + 1
            } else high = mid - 1
        }
        return found
    }

    fun estimatePositionMs(anchorMs: Long, anchoredAtMs: Long, nowMs: Long, playing: Boolean): Long {
        if (!playing) return anchorMs
        val elapsed = (nowMs - anchoredAtMs).coerceIn(0L, MaxExtrapolationMs)
        return anchorMs + elapsed
    }

    fun anchoredX(dockEnd: Boolean, width: Int, screenWidth: Int, gap: Int): Int =
        if (dockEnd) (screenWidth - gap - width).coerceAtLeast(0) else gap

    fun dockEndFor(x: Int, width: Int, screenWidth: Int): Boolean = x + width / 2 > screenWidth / 2

    fun clampY(y: Int, height: Int, screenHeight: Int, topInset: Int, bottomInset: Int): Int {
        val bottom = screenHeight - bottomInset - height
        return if (bottom < topInset) topInset else y.coerceIn(topInset, bottom)
    }

    fun pillText(line: String?, title: String, artist: String): PillText {
        val lyric = line?.trim().orEmpty()
        if (lyric.isNotEmpty()) return PillText(lyric, null)
        return PillText(title.trim(), artist.trim().takeIf { it.isNotEmpty() })
    }

    fun shouldShow(
        enabled: Boolean,
        overlayAllowed: Boolean,
        hasSong: Boolean,
        appInForeground: Boolean,
        dismissed: Boolean,
    ): Boolean = enabled && overlayAllowed && hasSong && !appInForeground && !dismissed

    fun hiddenForExplicit(filterOn: Boolean, isExplicit: Boolean?): Boolean = filterOn && isExplicit != false
}

/**
 * Floating lyrics requires an Android-style system overlay window, which iOS does not allow. The preference is
 * still persisted and exposed so the Music settings page stays consistent; no overlay is created on iOS.
 */
internal object MusicFloatingLyrics {
    private const val PrefsName = "nuvio_music_floating_lyrics"
    private const val KeyEnabled = "enabled"

    data class Snapshot(val primary: String = "", val secondary: String? = null, val playing: Boolean = false)

    private val snapshotState = MutableStateFlow(Snapshot())
    val snapshot: StateFlow<Snapshot> = snapshotState.asStateFlow()

    fun enabled(context: Context): StateFlow<Boolean> {
        val store = context.applicationContext.getSharedPreferences(PrefsName, Context.MODE_PRIVATE)
        return MutableStateFlow(store.getBoolean(KeyEnabled, false))
    }

    fun canDrawOverlay(context: Context): Boolean = false

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PrefsName, Context.MODE_PRIVATE)
            .edit().putBoolean(KeyEnabled, enabled).apply()
    }
}
