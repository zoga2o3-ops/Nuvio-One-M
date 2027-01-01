package com.nuvio.app.core.diagnostics

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Notes, for the debug report, when the screen stopped answering and what it was busy with, and when the
 * app used a lot of processor time in the background. Kept in a file, as Android may close the app for the
 * second one. Code places only: no texts, titles or addresses.
 */
internal object SlowLog {
    private const val FILE = "slow_log.txt"
    private const val MOST = 24
    private const val TICK_MS = 500L
    const val FREEZE_MS = 1_000L
    private const val BACKGROUND_MS = 60_000L

    @Volatile private var started = false
    @Volatile private var file: File? = null
    private val wake = Object()
    private var shown = 0

    fun start(app: android.app.Application) {
        if (started) return
        started = true
        file = File(app.filesDir, FILE)
        app.registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: android.app.Activity) = synchronized(wake) { shown++; wake.notifyAll() }
            override fun onActivityStopped(a: android.app.Activity) = synchronized(wake) { shown = (shown - 1).coerceAtLeast(0); wake.notifyAll() }
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) = Unit
            override fun onActivityResumed(a: android.app.Activity) = Unit
            override fun onActivityPaused(a: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) = Unit
            override fun onActivityDestroyed(a: android.app.Activity) = Unit
        })
        Thread(::watch, "slow-log").apply { isDaemon = true; priority = Thread.MIN_PRIORITY + 1 }.start()
    }

    private fun watch() {
        while (true) runCatching { if (synchronized(wake) { shown } > 0) onScreen() else inBackground() }
            .onFailure { SystemClock.sleep(BACKGROUND_MS) }
    }

    private fun onScreen() {
        val main = Looper.getMainLooper()
        val answered = java.util.concurrent.CountDownLatch(1)
        val asked = SystemClock.uptimeMillis()
        // Ahead of the drawing, so only real work in the way counts.
        Handler(main).postAtFrontOfQueue { answered.countDown() }
        if (!answered.await(TICK_MS, java.util.concurrent.TimeUnit.MILLISECONDS)) {
            val page = DebugReportHost.page
            val seen = ArrayList<List<String>>()
            do {
                if (seen.size < 20) seen += places(main.thread.stackTrace)
            } while (!answered.await(250, java.util.concurrent.TimeUnit.MILLISECONDS) && SystemClock.uptimeMillis() - asked < 60_000)
            val took = SystemClock.uptimeMillis() - asked
            if (took >= FREEZE_MS) add(freeze(took, page, seen))
        }
        SystemClock.sleep(TICK_MS)
    }

    private fun inBackground() {
        val cpu = Process.getElapsedCpuTime()
        val since = SystemClock.uptimeMillis()
        val before = threads()
        synchronized(wake) { if (shown == 0) wake.wait(BACKGROUND_MS) else return }
        val passed = SystemClock.uptimeMillis() - since
        if (passed < 20_000 || synchronized(wake) { shown } > 0) return
        val share = (Process.getElapsedCpuTime() - cpu) * 100 / passed
        if (share < 20) return
        val busy = threads().map { (id, t) -> t.first to t.second - (before[id]?.second ?: 0L) }.filter { it.second > 0 }.sortedByDescending { it.second }.take(6)
        val stacks = Thread.getAllStackTraces().entries
            .filter { (t, s) -> t.state == Thread.State.RUNNABLE && t !== Thread.currentThread() && s.any { it.className.startsWith("com.nuvio") || it.fileName == "SourceFile" } }.take(3)
        add(buildString {
            append("background: $share% of a processor for ${passed / 1000} s; threads: ")
            append(busy.joinToString(", ") { "${it.first} ${it.second}" })
            stacks.forEach { (t, s) -> append("\n  ${t.name}: ").append(places(s).take(10).joinToString(" < ")) }
        })
    }

    /** Each thread's name and processor time so far, in the system's own ticks. */
    private fun threads(): Map<String, Pair<String, Long>> = runCatching {
        File("/proc/self/task").listFiles().orEmpty().mapNotNull { dir ->
            runCatching {
                val stat = File(dir, "stat").readText()
                val rest = stat.substringAfterLast(')').trim().split(' ')
                dir.name to (stat.substringAfter('(').substringBeforeLast(')') to rest[11].toLong() + rest[12].toLong())
            }.getOrNull()
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun places(stack: Array<StackTraceElement>): List<String> = stack.take(60).map { "${it.className}.${it.methodName}:${it.lineNumber}" }

    /** The places the freeze was seen at most, with how often. */
    fun freeze(took: Long, page: String, seen: List<List<String>>): String = buildString {
        append("screen stopped for $took ms on ${page.ifBlank { "an unknown page" }}")
        seen.groupingBy { it.take(6) }.eachCount().entries.sortedByDescending { it.value }.take(3).forEach { (top, n) ->
            val whole = seen.first { it.take(6) == top }
            append("\n  seen $n of ${seen.size}: ").append(whole.take(28).joinToString(" < "))
        }
    }

    private fun add(what: String) = synchronized(this) {
        val f = file ?: return@synchronized
        val at = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
        runCatching { f.writeText(keep(f.takeIf(File::isFile)?.readText().orEmpty(), "$at $what")) }
    }

    fun keep(old: String, new: String): String = (old.split("\n\n").filter(String::isNotBlank) + new).takeLast(MOST).joinToString("\n\n")

    fun read(context: Context): String = synchronized(this) {
        runCatching { File(context.applicationContext.filesDir, FILE).takeIf(File::isFile)?.readText() }.getOrNull()?.takeIf(String::isNotBlank)?.takeLast(30_000)
    } ?: "Nothing slow was noted."
}
