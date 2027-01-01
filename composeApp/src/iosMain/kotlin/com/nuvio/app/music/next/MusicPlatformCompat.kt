package com.nuvio.app.music.next

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import platform.Foundation.NSDate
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
internal annotation class Synchronized

internal object System {
    fun currentTimeMillis(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()
    fun nanoTime(): Long = elapsedClock.elapsedNow().inWholeNanoseconds
}

private val elapsedClock = TimeSource.Monotonic.markNow()

internal fun musicCurrentTimeMillis(): Long = System.currentTimeMillis()
internal fun musicElapsedRealtimeMs(): Long = elapsedClock.elapsedNow().inWholeMilliseconds

internal fun interface Runnable {
    fun run()
}

internal class Thread(private val runnable: Runnable?, val name: String = "") {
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

internal class JavaClass(val simpleName: String)

internal val Any.javaClass: JavaClass
    get() = JavaClass(this::class.simpleName ?: "Object")

internal fun String.format(vararg args: Any?): String = musicStringFormat(null, this, args)

internal fun String.format(locale: java.util.Locale?, vararg args: Any?): String = musicStringFormat(locale, this, args)

internal fun String.Companion.format(format: String, vararg args: Any?): String = musicStringFormat(null, format, args)

internal fun String.Companion.format(locale: java.util.Locale?, format: String, vararg args: Any?): String =
    musicStringFormat(locale, format, args)

private fun musicStringFormat(locale: java.util.Locale?, pattern: String, args: Array<out Any?>): String {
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
