package com.nuvio.app.livetv.data

/**
 * Reads valid UTF-8 bytes as a [CharSequence] without decoding the whole file into a String.
 * Big provider guides (50–200 MB) used to need a full decoded copy just to be parsed; the
 * parser only asks for small pieces (tags, attribute values, text) at a time. Pure ASCII stays
 * a direct byte view; non-ASCII characters are mapped once and decoded on demand. Invalid
 * UTF-8 falls back to the platform decoder so behaviour stays identical.
 */
internal fun ByteArray.asUtf8CharSequence(): CharSequence {
    if (isEmpty()) return ""
    var nonAscii = false
    for (b in this) {
        if ((b.toInt() and 0x80) != 0) {
            nonAscii = true
            break
        }
    }
    if (!nonAscii) return Utf8ByteCharSequence(this, size, EMPTY_INTS, EMPTY_INTS)
    return buildUtf8ByteCharSequence(this)
}

private val EMPTY_INTS = IntArray(0)

private fun buildUtf8ByteCharSequence(bytes: ByteArray): CharSequence {
    var segChars = IntArray(16)
    var segBytes = IntArray(16)
    var segments = 0
    var chars = 0
    var i = 0
    val n = bytes.size
    while (i < n) {
        val b = bytes[i].toInt() and 0xFF
        if (b < 0x80) {
            i++
            chars++
            continue
        }
        val len = utf8Length(b)
        if (len == 0) return bytes.decodeToString()
        val cp = utf8CodePoint(bytes, i, len) ?: return bytes.decodeToString()
        if (segments == segChars.size) {
            segChars = segChars.copyOf(segments * 2)
            segBytes = segBytes.copyOf(segments * 2)
        }
        segChars[segments] = chars
        segBytes[segments] = i
        segments++
        chars += if (cp >= 0x10000) 2 else 1
        i += len
    }
    return Utf8ByteCharSequence(bytes, chars, segChars.copyOf(segments), segBytes.copyOf(segments))
}

private fun utf8Length(lead: Int): Int = when (lead) {
    in 0xC2..0xDF -> 2
    in 0xE0..0xEF -> 3
    in 0xF0..0xF4 -> 4
    else -> 0
}

/** Strict UTF-8 decode of a validated sequence at [at], or null when malformed. */
private fun utf8CodePoint(bytes: ByteArray, at: Int, len: Int): Int? {
    if (at + len > bytes.size) return null
    val b0 = bytes[at].toInt() and 0xFF
    return when (len) {
        2 -> {
            val b1 = bytes[at + 1].toInt() and 0xFF
            if ((b1 and 0xC0) != 0x80) return null
            ((b0 and 0x1F) shl 6) or (b1 and 0x3F)
        }
        3 -> {
            val b1 = bytes[at + 1].toInt() and 0xFF
            val b2 = bytes[at + 2].toInt() and 0xFF
            if ((b1 and 0xC0) != 0x80 || (b2 and 0xC0) != 0x80) return null
            if (b0 == 0xE0 && b1 < 0xA0) return null
            if (b0 == 0xED && b1 >= 0xA0) return null
            ((b0 and 0x0F) shl 12) or ((b1 and 0x3F) shl 6) or (b2 and 0x3F)
        }
        4 -> {
            val b1 = bytes[at + 1].toInt() and 0xFF
            val b2 = bytes[at + 2].toInt() and 0xFF
            val b3 = bytes[at + 3].toInt() and 0xFF
            if ((b1 and 0xC0) != 0x80 || (b2 and 0xC0) != 0x80 || (b3 and 0xC0) != 0x80) return null
            if (b0 == 0xF0 && b1 < 0x90) return null
            if (b0 == 0xF4 && b1 >= 0x90) return null
            val cp = ((b0 and 0x07) shl 18) or ((b1 and 0x3F) shl 12) or ((b2 and 0x3F) shl 6) or (b3 and 0x3F)
            if (cp !in 0x10000..0x10FFFF) null else cp
        }
        else -> null
    }
}

private class Utf8ByteCharSequence(
    private val bytes: ByteArray,
    override val length: Int,
    private val segCharStarts: IntArray,
    private val segByteStarts: IntArray,
) : CharSequence {
    private val hasSegments = segCharStarts.isNotEmpty()

    private var lastIndex = -1
    private var lastChar = '\u0000'
    private var lastSeqByteStart = 0
    private var lastSeqByteLen = 1
    private var lastSeqCharLen = 1
    private var lastSeqOffset = 0
    private var lastCodePoint = 0
    private var segmentHint = 0

    override fun get(index: Int): Char {
        if (index < 0 || index >= length) throw IndexOutOfBoundsException("index $index, length $length")
        if (!hasSegments) return (bytes[index].toInt() and 0xFF).toChar()
        if (index == lastIndex) return lastChar
        if (lastIndex >= 0 && index == lastIndex + 1) {
            if (lastSeqOffset + 1 < lastSeqCharLen) {
                lastIndex = index
                lastSeqOffset++
                lastChar = charAtOffset(lastCodePoint, lastSeqOffset)
                return lastChar
            }
            val nextByte = lastSeqByteStart + lastSeqByteLen
            if (nextByte < bytes.size) {
                val b = bytes[nextByte].toInt() and 0xFF
                if (b < 0x80) return setAscii(index, nextByte)
                val seg = findSegmentAtByte(nextByte)
                if (seg < segByteStarts.size && segByteStarts[seg] == nextByte) {
                    val len = utf8Length(b)
                    val cp = utf8CodePoint(bytes, nextByte, len) ?: return resolve(index)
                    segmentHint = seg
                    return setNonAscii(index, nextByte, len, cp, 0)
                }
            }
        }
        return resolve(index)
    }

    private fun resolve(index: Int): Char {
        var lo = 0
        var hi = segCharStarts.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (segCharStarts[mid] <= index) lo = mid + 1 else hi = mid
        }
        val seg = lo - 1
        if (seg >= 0) {
            segmentHint = seg
            val cs = segCharStarts[seg]
            val bs = segByteStarts[seg]
            val b = bytes[bs].toInt() and 0xFF
            val bl = utf8Length(b)
            val cp = utf8CodePoint(bytes, bs, bl) ?: return setAscii(index, index)
            val sc = if (cp >= 0x10000) 2 else 1
            if (index < cs + sc) return setNonAscii(index, bs, bl, cp, index - cs)
            return setAscii(index, bs + bl + (index - cs - sc))
        }
        return setAscii(index, index)
    }

    private fun findSegmentAtByte(bytePos: Int): Int {
        var i = segmentHint.coerceIn(0, segByteStarts.size)
        while (i < segByteStarts.size && segByteStarts[i] < bytePos) i++
        if (i < segByteStarts.size && segByteStarts[i] == bytePos) return i
        var lo = 0
        var hi = segByteStarts.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (segByteStarts[mid] < bytePos) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun setAscii(index: Int, bytePos: Int): Char {
        val c = (bytes[bytePos].toInt() and 0xFF).toChar()
        lastIndex = index
        lastChar = c
        lastSeqByteStart = bytePos
        lastSeqByteLen = 1
        lastSeqCharLen = 1
        lastSeqOffset = 0
        lastCodePoint = 0
        return c
    }

    private fun setNonAscii(index: Int, byteStart: Int, byteLen: Int, cp: Int, offset: Int): Char {
        val c = charAtOffset(cp, offset)
        lastIndex = index
        lastChar = c
        lastSeqByteStart = byteStart
        lastSeqByteLen = byteLen
        lastSeqCharLen = if (cp >= 0x10000) 2 else 1
        lastSeqOffset = offset
        lastCodePoint = cp
        return c
    }

    private fun charAtOffset(cp: Int, offset: Int): Char {
        if (cp < 0x10000) return cp.toChar()
        val v = cp - 0x10000
        return if (offset == 0) (0xD800 + (v shr 10)).toChar() else (0xDC00 + (v and 0x3FF)).toChar()
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
        if (startIndex < 0 || endIndex > length || startIndex > endIndex) {
            throw IndexOutOfBoundsException("start $startIndex, end $endIndex, length $length")
        }
        if (startIndex == endIndex) return ""
        if (!hasSegments) return bytes.decodeToString(startIndex, endIndex)
        val byteStart = byteIndexForChar(startIndex)
        val byteEnd = byteIndexForChar(endIndex)
        if (byteStart >= 0 && byteEnd >= 0) return bytes.decodeToString(byteStart, byteEnd)
        val sb = StringBuilder(endIndex - startIndex)
        for (i in startIndex until endIndex) sb.append(get(i))
        return sb.toString()
    }

    private fun byteIndexForChar(index: Int): Int {
        if (index <= 0) return 0
        if (index >= length) return bytes.size
        var lo = 0
        var hi = segCharStarts.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (segCharStarts[mid] <= index) lo = mid + 1 else hi = mid
        }
        val seg = lo - 1
        if (seg < 0) return index
        val cs = segCharStarts[seg]
        val bs = segByteStarts[seg]
        val b = bytes[bs].toInt() and 0xFF
        val bl = utf8Length(b)
        val sc = if (b >= 0xF0) 2 else 1
        if (index < cs + sc) return if (index == cs) bs else -1
        return bs + bl + (index - cs - sc)
    }

    override fun toString(): String = bytes.decodeToString()
}
