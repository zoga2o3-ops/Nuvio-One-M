@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.music.next

import com.nuvio.app.music.next.compat.HideFromSwift

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import platform.Foundation.NSDate
import platform.Foundation.NSRecursiveLock
import platform.Foundation.timeIntervalSince1970
import platform.posix.usleep
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.time.TimeSource

@Target(
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY_GETTER,
    AnnotationTarget.PROPERTY_SETTER,
    AnnotationTarget.CLASS,
    AnnotationTarget.CONSTRUCTOR,
)
@Retention(AnnotationRetention.SOURCE)
@HideFromSwift
annotation class Synchronized

@PublishedApi
internal val musicCompatGlobalLock = NSRecursiveLock()

/** Kotlin/Native has no JVM `synchronized`; this reentrant global monitor keeps the ported code's locking valid. */
@HideFromSwift
inline fun <R> synchronized(@Suppress("UNUSED_PARAMETER") lock: Any, block: () -> R): R {
    musicCompatGlobalLock.lock()
    try {
        return block()
    } finally {
        musicCompatGlobalLock.unlock()
    }
}

@HideFromSwift
fun musicAppContext(): android.content.Context = android.content.musicAppContext()

@HideFromSwift
class InterruptedException(message: String? = null) : Exception(message)

@HideFromSwift
object System {
    fun currentTimeMillis(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()
    fun nanoTime(): Long = elapsedClock.elapsedNow().inWholeNanoseconds
}

private val elapsedClock = TimeSource.Monotonic.markNow()

internal fun musicCurrentTimeMillis(): Long = System.currentTimeMillis()
internal fun musicElapsedRealtimeMs(): Long = elapsedClock.elapsedNow().inWholeMilliseconds

@HideFromSwift
fun interface Runnable {
    fun run()
}

@HideFromSwift
class Thread(private val runnable: Runnable?, val name: String = "") {
    var isDaemon: Boolean = false
    val stackTrace: String get() = ""
    fun start() {
        if (runnable == null) return
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch { runnable.run() }
    }
    companion object {
        fun currentThread(): Thread = Thread(null, "main")
        fun sleep(millis: Long) {
            var remaining = millis.coerceAtLeast(0L)
            while (remaining > 0L) {
                val chunk = minOf(remaining, 1_000_000L)
                usleep((chunk * 1000L).toUInt())
                remaining -= chunk
            }
        }
    }
}

@HideFromSwift
fun thread(start: Boolean = true, isDaemon: Boolean = false, name: String? = null, block: () -> Unit): Thread {
    val worker = Thread({ block() }, name ?: "")
    worker.isDaemon = isDaemon
    if (start) worker.start()
    return worker
}

internal fun <K, V> MutableMap<K, V>.putIfAbsent(key: K, value: V): V? {
    val existing = this[key]
    if (existing == null) this[key] = value
    return existing
}

internal fun <K : Comparable<K>, V> Map<K, V>.toSortedMap(): Map<K, V> =
    entries.sortedBy { it.key }.associate { it.key to it.value }

@HideFromSwift
class JavaClass(val simpleName: String)

internal val Any.javaClass: JavaClass
    get() = JavaClass(this::class.simpleName ?: "Object")

internal fun String.lowercase(locale: java.util.Locale): String = lowercase()
internal fun String.uppercase(locale: java.util.Locale): String = uppercase()

internal object Math {
    fun floorMod(x: Int, y: Int): Int {
        val mod = x % y
        return if (mod < 0) mod + y else mod
    }
    fun floorMod(x: Long, y: Long): Long {
        val mod = x % y
        return if (mod < 0L) mod + y else mod
    }
    fun floorDiv(x: Long, y: Long): Long {
        val q = x / y
        return if ((x xor y) < 0 && q * y != x) q - 1 else q
    }
    fun floorDiv(x: Int, y: Int): Int {
        val q = x / y
        return if ((x xor y) < 0 && q * y != x) q - 1 else q
    }
    fun round(value: Double): Long = kotlin.math.round(value).toLong()
    fun round(value: Float): Int = kotlin.math.round(value).toInt()
    fun abs(value: Int): Int = kotlin.math.abs(value)
    fun abs(value: Long): Long = kotlin.math.abs(value)
    fun abs(value: Double): Double = kotlin.math.abs(value)
    fun abs(value: Float): Float = kotlin.math.abs(value)
    fun min(a: Int, b: Int): Int = kotlin.math.min(a, b)
    fun max(a: Int, b: Int): Int = kotlin.math.max(a, b)
    fun sqrt(value: Double): Double = kotlin.math.sqrt(value)
    fun toRadians(degrees: Double): Double = degrees * kotlin.math.PI / 180.0
    fun toDegrees(radians: Double): Double = radians * 180.0 / kotlin.math.PI
}

internal object Character {
    enum class UnicodeScript {
        LATIN, GREEK, CYRILLIC, HAN, HIRAGANA, KATAKANA, HANGUL, ARABIC, HEBREW, OTHER;
        companion object {
            fun of(codePoint: Int): UnicodeScript = when {
                codePoint in 0x0041..0x024F || codePoint in 0x1E00..0x1EFF -> LATIN
                codePoint in 0x0370..0x03FF -> GREEK
                codePoint in 0x0400..0x052F -> CYRILLIC
                codePoint in 0x3040..0x309F -> HIRAGANA
                codePoint in 0x30A0..0x30FF || codePoint in 0xFF66..0xFF9F -> KATAKANA
                codePoint in 0x4E00..0x9FFF || codePoint in 0x3400..0x4DBF || codePoint in 0xF900..0xFAFF -> HAN
                codePoint in 0xAC00..0xD7AF || codePoint in 0x1100..0x11FF -> HANGUL
                codePoint in 0x0600..0x06FF -> ARABIC
                codePoint in 0x0590..0x05FF -> HEBREW
                else -> OTHER
            }
        }
    }
    fun isValidCodePoint(codePoint: Int): Boolean = codePoint in 0..0x10FFFF && codePoint !in 0xD800..0xDFFF
    fun toChars(codePoint: Int): CharArray = Character_codePointToChars(codePoint).toCharArray()
    private fun Character_codePointToChars(codePoint: Int): String {
        if (codePoint <= 0xFFFF) return codePoint.toChar().toString()
        val v = codePoint - 0x10000
        return charArrayOf((0xD800 + (v shr 10)).toChar(), (0xDC00 + (v and 0x3FF)).toChar()).concatToString()
    }
}

internal fun String.format(vararg args: Any?): String = musicStringFormat(null, this, *args)

internal fun String.format(locale: java.util.Locale?, vararg args: Any?): String = musicStringFormat(locale, this, *args)

internal fun musicStringFormat(locale: java.util.Locale?, pattern: String, vararg args: Any?): String {
    val out = StringBuilder()
    var i = 0
    var arg = 0
    while (i < pattern.length) {
        val ch = pattern[i]
        if (ch != '%') {
            out.append(ch)
            i++
            continue
        }
        if (i + 1 < pattern.length && pattern[i + 1] == '%') {
            out.append('%')
            i += 2
            continue
        }
        var j = i + 1
        var zeroPad = false
        if (j < pattern.length && pattern[j] == '0') { zeroPad = true; j++ }
        var width = 0
        while (j < pattern.length && pattern[j].isDigit()) {
            width = width * 10 + (pattern[j] - '0')
            j++
        }
        var precision = -1
        if (j < pattern.length && pattern[j] == '.') {
            j++
            precision = 0
            while (j < pattern.length && pattern[j].isDigit()) {
                precision = precision * 10 + (pattern[j] - '0')
                j++
            }
        }
        while (j < pattern.length && pattern[j] in ",-+ #") j++
        if (j >= pattern.length) break
        val spec = pattern[j]
        val value = if (arg < args.size) args[arg++] else null
        var rendered: String = when (spec) {
            's' -> value?.toString() ?: "null"
            'd' -> when (value) {
                is Byte -> value.toString()
                is Short -> value.toString()
                is Int -> value.toString()
                is Long -> value.toString()
                else -> value?.toString() ?: "null"
            }
            'x' -> when (value) {
                is Byte -> (value.toInt() and 0xFF).toString(16)
                is Short -> (value.toInt() and 0xFFFF).toString(16)
                is Int -> (value.toInt()).toUInt().toString(16)
                is Long -> value.toULong().toString(16)
                else -> value?.toString() ?: "0"
            }
            'X' -> when (value) {
                is Byte -> (value.toInt() and 0xFF).toString(16).uppercase()
                is Short -> (value.toInt() and 0xFFFF).toString(16).uppercase()
                is Int -> value.toUInt().toString(16).uppercase()
                is Long -> value.toULong().toString(16).uppercase()
                else -> value?.toString()?.uppercase() ?: "0"
            }
            'f', 'e', 'g' -> {
                val number = when (value) {
                    is Number -> value.toDouble()
                    else -> value?.toString()?.toDoubleOrNull() ?: 0.0
                }
                val digits = if (precision >= 0) precision else 6
                formatFixed(number, digits)
            }
            'b' -> (value as? Boolean ?: (value != null && value != false)).toString()
            'c' -> when (value) {
                is Char -> value.toString()
                is Number -> value.toInt().toChar().toString()
                else -> value?.toString()?.take(1) ?: ""
            }
            else -> value?.toString() ?: ""
        }
        if (spec == 's' && precision >= 0 && rendered.length > precision) rendered = rendered.take(precision)
        if (width > rendered.length) {
            val pad = if (zeroPad) '0' else ' '
            rendered = if (zeroPad && (spec == 'd' || spec == 'x' || spec == 'X' || spec == 'f') && value is Number && value.toDouble() < 0)
                "-" + pad.toString().repeat(width - rendered.length) + rendered.drop(1)
            else pad.toString().repeat(width - rendered.length) + rendered
        }
        out.append(rendered)
        i = j + 1
    }
    return out.toString()
}

private fun formatFixed(value: Double, digits: Int): String {
    if (digits <= 0) return value.roundToLong().toString()
    var multiplier = 1.0
    repeat(digits.coerceAtMost(9)) { multiplier *= 10.0 }
    val scaled = (value * multiplier).roundToLong()
    val negative = scaled < 0
    val absolute = abs(scaled)
    val whole = absolute / multiplier.toLong()
    val frac = (absolute % multiplier.toLong()).toString().padStart(digits, '0')
    return (if (negative) "-" else "") + whole + "." + frac
}
