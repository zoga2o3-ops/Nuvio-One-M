@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package android.util

import com.nuvio.app.music.next.compat.HideFromSwift

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.music.next.Charset
import com.nuvio.app.music.next.Charsets
import com.nuvio.app.music.next.musicDecode
import com.nuvio.app.music.next.musicEncode

internal object Log {
    const val VERBOSE = 2
    const val DEBUG = 3
    const val INFO = 4
    const val WARN = 5
    const val ERROR = 6
    const val ASSERT = 7

    fun v(tag: String, msg: String): Int { runCatching { InAppLogger.info("Music/$tag", msg) }; return 0 }
    fun d(tag: String, msg: String): Int { runCatching { InAppLogger.info("Music/$tag", msg) }; return 0 }
    fun i(tag: String, msg: String): Int { runCatching { InAppLogger.info("Music/$tag", msg) }; return 0 }
    fun w(tag: String, msg: String): Int { runCatching { InAppLogger.warn("Music/$tag", msg) }; return 0 }
    fun w(tag: String, msg: String, tr: Throwable): Int = w(tag, "$msg (${tr::class.simpleName}: ${tr.message})")
    fun w(tag: String, tr: Throwable): Int = w(tag, "${tr::class.simpleName}: ${tr.message}")
    fun e(tag: String, msg: String): Int { runCatching { InAppLogger.warn("Music/$tag", msg) }; return 0 }
    fun e(tag: String, msg: String, tr: Throwable): Int = e(tag, "$msg (${tr::class.simpleName}: ${tr.message})")
    fun e(tag: String, tr: Throwable): Int = e(tag, "${tr::class.simpleName}: ${tr.message}")
    fun v(tag: String, msg: String, tr: Throwable): Int = v(tag, "$msg ($tr)")
    fun d(tag: String, msg: String, tr: Throwable): Int = d(tag, "$msg ($tr)")
    fun i(tag: String, msg: String, tr: Throwable): Int = i(tag, "$msg ($tr)")
    fun println(priority: Int, tag: String, msg: String): Int = d(tag, msg)
    fun getStackTraceString(tr: Throwable): String = tr.stackTraceToString()
}

@HideFromSwift
object Base64 {
    const val DEFAULT = 0
    const val NO_PADDING = 1
    const val NO_WRAP = 2
    const val CRLF = 4
    const val URL_SAFE = 8
    fun encodeToString(input: ByteArray, flags: Int): String = java.util.Base64.encodeToString(input, flags)
    fun encode(input: ByteArray, flags: Int): String = encodeToString(input, flags)
    fun decode(str: String, flags: Int): ByteArray = java.util.Base64.decode(str, flags)
    fun decode(input: ByteArray, flags: Int): ByteArray = decode(musicDecode(input, Charsets.UTF_8), flags)
}
