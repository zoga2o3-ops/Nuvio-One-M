@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package android.os

import com.nuvio.app.music.next.compat.HideFromSwift

import com.nuvio.app.music.next.Runnable
import com.nuvio.app.music.next.Thread
import com.nuvio.app.music.next.musicElapsedRealtimeMs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.Foundation.NSFileManager
import platform.UIKit.UIDevice

@HideFromSwift
object Build {
    object VERSION {
        const val SDK_INT = 34
        const val RELEASE = "17.0"
        const val CODENAME = "REL"
    }
    object VERSION_CODES {
        const val M = 23
        const val N = 24
        const val O = 26
        const val P = 28
        const val Q = 29
        const val R = 30
        const val S = 31
        const val TIRAMISU = 33
        const val UPSIDE_DOWN_CAKE = 34
        const val LOLLIPOP = 21
    }
    const val MODEL: String = "iPhone"
    const val MANUFACTURER: String = "Apple"
    const val BRAND: String = "Apple"
    const val DEVICE: String = "iPhone"
    const val PRODUCT: String = "Nuvio"
    const val HARDWARE: String = "arm64"
    const val FINGERPRINT: String = "nuvio-ios"
    val SUPPORTED_ABIS: Array<String> = arrayOf("arm64")
}

@HideFromSwift
object SystemClock {
    fun elapsedRealtime(): Long = musicElapsedRealtimeMs()
    fun uptimeMillis(): Long = musicElapsedRealtimeMs()
    fun elapsedRealtimeNanos(): Long = musicElapsedRealtimeMs() * 1_000_000L
    fun sleep(millis: Long) = Thread.sleep(millis)
}

@HideFromSwift
class Looper private constructor(val thread: Thread) {
    companion object {
        private val main = Looper(Thread(null, "main"))
        fun getMainLooper(): Looper = main
        fun myLooper(): Looper? = main
    }
}

@HideFromSwift
class Handler(private val looper: Looper = Looper.getMainLooper()) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val jobs = HashMap<Runnable, Job>()

    fun post(runnable: Runnable): Boolean {
        scope.launch { runnable.run() }
        return true
    }

    fun postDelayed(runnable: Runnable, delayMillis: Long): Boolean {
        val job = scope.launch {
            delay(delayMillis.coerceAtLeast(0L))
            runnable.run()
        }
        jobs[runnable] = job
        return true
    }

    fun removeCallbacks(runnable: Runnable) {
        jobs.remove(runnable)?.cancel()
    }

    fun removeCallbacksAndMessages(token: Any?) {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
    }
}

@HideFromSwift
object Process {
    const val THREAD_PRIORITY_BACKGROUND = 10
    const val THREAD_PRIORITY_DEFAULT = 0
    const val THREAD_PRIORITY_LOWEST = 19
    fun myTid(): Int = 0
    fun myPid(): Int = 0
    fun getThreadPriority(tid: Int): Int = 0
    fun setThreadPriority(priority: Int): Unit = Unit
    fun setThreadPriority(tid: Int, priority: Int): Unit = Unit
    fun killProcess(pid: Int) = Unit
}

@HideFromSwift
object Environment {
    const val DIRECTORY_MUSIC = "Music"
    const val DIRECTORY_DOWNLOADS = "Download"
    const val DIRECTORY_DOCUMENTS = "Documents"
    const val DIRECTORY_PICTURES = "Pictures"
    const val DIRECTORY_CACHE = "cache"
    fun getExternalStorageDirectory(): java.io.File = java.io.File("/")
    fun getExternalStorageState(): String = "mounted"
}

@HideFromSwift
class StatFs(private val path: String) {
    private fun attr(key: String): Long = runCatching {
        val attrs = NSFileManager.defaultManager.attributesOfFileSystemForPath(path, error = null)
        when (val value = attrs?.get(key)) {
            is Long -> value
            is Number -> value.toLong()
            else -> 0L
        }
    }.getOrDefault(0L)
    val availableBytes: Long get() = attr("NSFileSystemFreeSize")
    val freeBytes: Long get() = attr("NSFileSystemFreeSize")
    val totalBytes: Long get() = attr("NSFileSystemSize")
    val blockSizeLong: Long get() = 4096L
    val blockCountLong: Long get() = totalBytes / blockSizeLong
    val availableBlocksLong: Long get() = availableBytes / blockSizeLong
}
