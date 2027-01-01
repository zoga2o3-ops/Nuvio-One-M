@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package java.util

import com.nuvio.app.music.next.compat.HideFromSwift

import com.nuvio.app.music.next.System
import platform.Foundation.NSDate
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.NSUUID
import platform.Foundation.NSTimeZone
import platform.Foundation.localTimeZone
import kotlin.io.encoding.Base64 as KotlinBase64
import kotlin.io.encoding.ExperimentalEncodingApi

@HideFromSwift
class Locale private constructor(val language: String, private val tag: String) {
    val languageTag: String get() = tag
    fun toLanguageTag(): String = tag
    override fun toString(): String = tag
    override fun equals(other: Any?): Boolean = other is Locale && other.tag == tag
    override fun hashCode(): Int = tag.hashCode()

    companion object {
        val ROOT = Locale("", "")
        val US = Locale("en", "en-US")
        val UK = Locale("en", "en-GB")
        val ENGLISH = Locale("en", "en")
        fun getDefault(): Locale {
            val languages = platform.Foundation.NSUserDefaults.standardUserDefaults.arrayForKey("AppleLanguages")
            val tag = (languages?.firstOrNull() as? String)?.takeIf { it.isNotBlank() } ?: "en"
            return Locale(tag.substringBefore('-'), tag)
        }
        fun forLanguageTag(tag: String): Locale {
            val clean = tag.trim().replace('_', '-')
            return Locale(clean.substringBefore('-'), clean)
        }
    }
}

@HideFromSwift
class UUID private constructor(private val value: String) {
    override fun toString(): String = value
    override fun equals(other: Any?): Boolean = other is UUID && other.value == value
    override fun hashCode(): Int = value.hashCode()
    companion object {
        fun randomUUID(): UUID = UUID(NSUUID().UUIDString.lowercase())
        fun fromString(value: String): UUID = UUID(value)
    }
}

@HideFromSwift
class Date(private val millis: Long = System.currentTimeMillis()) {
    fun getTime(): Long = millis
    fun toInstant(): java.time.Instant = java.time.Instant.ofEpochMilli(millis)
    override fun toString(): String = millis.toString()
}

@HideFromSwift
class TimeZone private constructor(private val idValue: String) {
    fun getOffset(timeMs: Long): Int = NSTimeZone.localTimeZone.secondsFromGMTForDate(
        NSDate.dateWithTimeIntervalSince1970(timeMs / 1000.0)
    ).toInt() * 1000
    fun getID(): String = idValue
    fun getRawOffset(): Int = getOffset(0L)
    companion object {
        fun getDefault(): TimeZone = TimeZone(NSTimeZone.localTimeZone.name ?: "local")
        fun getTimeZone(id: String): TimeZone = TimeZone(id)
    }
}

@HideFromSwift
object Collections {
    fun <K, V> synchronizedMap(map: MutableMap<K, V>): MutableMap<K, V> = map
    fun <T> synchronizedSet(set: MutableSet<T>): MutableSet<T> = set
    fun <T> synchronizedList(list: MutableList<T>): MutableList<T> = list
    fun <T> synchronizedCollection(list: MutableCollection<T>): MutableCollection<T> = list
}

@HideFromSwift
object Base64 {
    const val DEFAULT = 0
    const val NO_PADDING = 1
    const val NO_WRAP = 2
    const val CRLF = 4
    const val URL_SAFE = 8

    @OptIn(ExperimentalEncodingApi::class)
    fun encodeToString(input: ByteArray, flags: Int): String {
        val padded = flags and NO_PADDING == 0
        val url = flags and URL_SAFE != 0
        val encoder = if (url) KotlinBase64.UrlSafe else KotlinBase64.Default
        val raw = encoder.encode(input)
        return if (padded) raw else raw.trimEnd('=')
    }

    @OptIn(ExperimentalEncodingApi::class)
    fun decode(str: String, flags: Int): ByteArray {
        val url = flags and URL_SAFE != 0
        val encoder = if (url) KotlinBase64.UrlSafe else KotlinBase64.Default
        val normalized = str.trim().let { s ->
            val pad = (4 - s.length % 4) % 4
            s + "=".repeat(pad)
        }
        return encoder.decode(normalized)
    }

    @OptIn(ExperimentalEncodingApi::class)
    fun encode(input: ByteArray, flags: Int): ByteArray = encodeToString(input, flags).encodeToByteArray()

    fun getEncoder(): Encoder = Encoder()
    fun getUrlEncoder(): Encoder = Encoder()
    fun getDecoder(): Decoder = Decoder()
    fun getUrlDecoder(): Decoder = Decoder()

    class Encoder {
        @OptIn(ExperimentalEncodingApi::class)
        fun encodeToString(input: ByteArray): String = KotlinBase64.Default.encode(input)
        @OptIn(ExperimentalEncodingApi::class)
        fun encode(input: ByteArray): ByteArray = KotlinBase64.Default.encode(input).encodeToByteArray()
        fun withoutPadding(): Encoder = this
    }

    class Decoder {
        @OptIn(ExperimentalEncodingApi::class)
        fun decode(input: String): ByteArray = KotlinBase64.Default.decode(input)
        @OptIn(ExperimentalEncodingApi::class)
        fun decode(input: ByteArray): ByteArray = decode(input.decodeToString())
    }

    object UrlSafe {
        @OptIn(ExperimentalEncodingApi::class)
        fun encode(input: ByteArray): String = KotlinBase64.UrlSafe.encode(input)
        @OptIn(ExperimentalEncodingApi::class)
        fun decode(input: String): ByteArray = KotlinBase64.UrlSafe.decode(input)
    }
}
