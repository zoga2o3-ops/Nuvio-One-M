package com.nuvio.app.music.next

import android.content.Context

/**
 * Android-only main-thread stall watchdog.
 *
 * Disabled on iOS: the Android port polls on a plain thread and dumps the main thread's stack.
 * Kotlin/Native has no Java stack traces or Looper here, and a blocking poll loop launched through
 * the compatibility `Thread` shim takes one of the few Dispatchers.Default workers (only two on a
 * 2-core device) forever, which can deadlock the Music startup IO work instead of diagnosing it.
 */
internal object MusicMainWatchdog {
    fun start(@Suppress("UNUSED_PARAMETER") context: Context) = Unit
}
