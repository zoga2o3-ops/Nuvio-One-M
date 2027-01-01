package com.nuvio.app.music.next

import com.nuvio.app.music.next.compat.HideFromSwift

/** Minimal charset wrapper for the JVM-style text helpers used by the portable Music code. */
@HideFromSwift
class Charset(val name: String) {
    fun name(): String = name
    override fun toString(): String = name
    override fun equals(other: Any?): Boolean = other is Charset && other.name == name
    override fun hashCode(): Int = name.hashCode()
}

@HideFromSwift
object Charsets {
    val UTF_8 = Charset("UTF-8")
    val ISO_8859_1 = Charset("ISO-8859-1")
    val US_ASCII = Charset("US-ASCII")
    val UTF_16 = Charset("UTF-16")
    val UTF_16BE = Charset("UTF-16BE")
    val UTF_16LE = Charset("UTF-16LE")
}

internal fun musicEncode(text: String, charset: Charset): ByteArray = when (charset.name.uppercase()) {
    "ISO-8859-1", "LATIN1" -> ByteArray(text.length) { i -> text[i].code.coerceAtMost(0xFF).toByte() }
    "US-ASCII" -> ByteArray(text.length) { i -> text[i].code.coerceAtMost(0x7F).toByte() }
    "UTF-16", "UTF-16LE" -> {
        val out = ByteArray(text.length * 2)
        for (i in text.indices) {
            val c = text[i].code
            out[i * 2] = (c and 0xFF).toByte()
            out[i * 2 + 1] = ((c ushr 8) and 0xFF).toByte()
        }
        out
    }
    "UTF-16BE" -> {
        val out = ByteArray(text.length * 2)
        for (i in text.indices) {
            val c = text[i].code
            out[i * 2] = ((c ushr 8) and 0xFF).toByte()
            out[i * 2 + 1] = (c and 0xFF).toByte()
        }
        out
    }
    else -> text.encodeToByteArray()
}

internal fun musicDecode(bytes: ByteArray, charset: Charset, offset: Int = 0, length: Int = bytes.size - offset): String = when (charset.name.uppercase()) {
    "ISO-8859-1", "LATIN1" -> buildString(length) {
        for (i in offset until offset + length) append((bytes[i].toInt() and 0xFF).toChar())
    }
    "US-ASCII" -> buildString(length) {
        for (i in offset until offset + length) append((bytes[i].toInt() and 0x7F).toChar())
    }
    "UTF-16", "UTF-16LE" -> buildString(length / 2) {
        var i = offset
        while (i + 1 < offset + length) {
            append((((bytes[i + 1].toInt() and 0xFF) shl 8) or (bytes[i].toInt() and 0xFF)).toChar())
            i += 2
        }
    }
    "UTF-16BE" -> buildString(length / 2) {
        var i = offset
        while (i + 1 < offset + length) {
            append((((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)).toChar())
            i += 2
        }
    }
    else -> bytes.decodeToString(offset, offset + length)
}

@HideFromSwift
fun String.toByteArray(): ByteArray = encodeToByteArray()
@HideFromSwift
fun String.toByteArray(charset: Charset): ByteArray = musicEncode(this, charset)
@HideFromSwift
fun ByteArray.toString(charset: Charset): String = musicDecode(this, charset)
@HideFromSwift
fun String.toByteArray(charset: String): ByteArray = musicEncode(this, Charset(charset))
@HideFromSwift
fun ByteArray.toString(charset: String): String = musicDecode(this, Charset(charset))
