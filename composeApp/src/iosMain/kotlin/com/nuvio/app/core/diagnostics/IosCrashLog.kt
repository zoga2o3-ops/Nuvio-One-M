package com.nuvio.app.core.diagnostics

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.livetv.platform.LiveTvFiles
import kotlin.concurrent.Volatile

private const val CRASH_LOG_NAME = "last-kotlin-crash.txt"

@Volatile
private var installed = false

/**
 * Persists the next uncaught Kotlin/Native exception (message, stack trace and the recent in-app
 * log) to the app's files folder so the next debug report can include it. iOS itself does not let
 * the app read system crash reports; this covers the Kotlin exceptions that previously vanished.
 */
@OptIn(kotlin.experimental.ExperimentalNativeApi::class)
fun installIosCrashLog() {
    if (installed) return
    installed = true
    runCatching {
        val previous = kotlin.native.setUnhandledExceptionHook { throwable ->
            runCatching { writeCrashLog(throwable) }
            val old = previousHook
            if (old != null) {
                old(throwable)
            } else {
                kotlin.native.terminateWithUnhandledException(throwable)
            }
        }
        previousHook = previous
    }.onFailure {
        InAppLogger.warn("Crash", "could not install unhandled exception hook: ${it.message}")
    }
}

@Volatile
private var previousHook: ((Throwable) -> Unit)? = null

private fun writeCrashLog(throwable: Throwable) {
    val text = buildString {
        appendLine("Unhandled Kotlin exception")
        appendLine("${throwable::class.simpleName ?: "Throwable"}: ${throwable.message.orEmpty()}")
        appendLine(throwable.stackTraceToString())
        throwable.cause?.let { cause ->
            if (cause !== throwable) {
                appendLine()
                appendLine("Caused by: ${cause::class.simpleName ?: "Throwable"}: ${cause.message.orEmpty()}")
                appendLine(cause.stackTraceToString())
            }
        }
        appendLine()
        appendLine("== RECENT LOG ==")
        appendLine(InAppLogger.lines.value.takeLast(160).joinToString("\n"))
    }
    LiveTvFiles.write(CRASH_LOG_NAME, text)
    InAppLogger.error("Crash", "unhandled exception: ${throwable::class.simpleName}: ${throwable.message}")
}

fun readIosCrashLog(): String = runCatching { LiveTvFiles.read(CRASH_LOG_NAME).orEmpty() }.getOrDefault("")

fun clearIosCrashLog() {
    runCatching { LiveTvFiles.delete(CRASH_LOG_NAME) }
}
