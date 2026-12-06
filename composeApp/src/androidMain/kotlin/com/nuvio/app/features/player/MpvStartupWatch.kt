package com.nuvio.app.features.player

// Ported from NuvioTV (MpvStartupWatchdogPolicy.kt) so both apps give up on a stuck load the same way.
// libmpv can sit on a bad stream without reporting any error, so the player needs its own timeout.

private const val MPV_STALL_TIMEOUT_MS = 20_000L
private const val MPV_ABSOLUTE_TIMEOUT_MS = 30_000L

/**
 * Counts how long a libmpv load has been waiting to start playing. It gives up when the buffer has not grown for
 * [MPV_STALL_TIMEOUT_MS], or when playback has not started [MPV_ABSOLUTE_TIMEOUT_MS] after the load began.
 * Time the user spends paused does not count.
 */
internal class MpvStartupWatch {
    private var armedAtMs = 0L
    private var lastProgressAtMs = 0L
    private var lastBufferedMs = -1L

    /** Starts counting for a new load. */
    fun arm(nowMs: Long) {
        armedAtMs = nowMs
        lastProgressAtMs = nowMs
        lastBufferedMs = -1L
    }

    /** Stops counting: playback has started, the load failed, or the player is going away. */
    fun disarm() {
        armedAtMs = 0L
    }

    /**
     * Called on each poll. [held] is true while the user has paused; the timers then restart, so the load gets a
     * fresh window once playback is resumed. Returns true when the load should be reported as failed.
     */
    fun timedOut(nowMs: Long, bufferedMs: Long, held: Boolean): Boolean {
        if (armedAtMs == 0L) return false
        if (held) {
            armedAtMs = nowMs
            lastProgressAtMs = nowMs
            return false
        }
        if (bufferedMs > lastBufferedMs) {
            lastBufferedMs = bufferedMs
            lastProgressAtMs = nowMs
        }
        return nowMs - armedAtMs >= MPV_ABSOLUTE_TIMEOUT_MS || nowMs - lastProgressAtMs >= MPV_STALL_TIMEOUT_MS
    }
}
