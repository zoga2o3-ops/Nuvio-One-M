package com.nuvio.app.livetv.data

internal interface GuideReader : AutoCloseable {
    fun read(chars: CharArray, offset: Int, count: Int): Int
}

// A platform without a streaming reader uses the existing text loader.
internal expect fun openGuideReader(path: String, progress: ((Long) -> Unit)?): GuideReader?

/** A download written to its file as it comes in, so a big guide is never in memory whole. */
internal interface DownloadFile : AutoCloseable {
    fun write(bytes: ByteArray, count: Int)
    /** Throws when the last of it couldn't be saved. Closing again does nothing. */
    override fun close()
}

/** Starts [path] over. Android zips what doesn't already arrive zipped. */
internal expect fun openDownloadFile(path: String): DownloadFile

/** Whether two files hold the same once unzipped. False when either can't be read. */
internal expect fun sameUnzipped(a: String, b: String): Boolean

/** The first [most] bytes of a file once unzipped, null when it can't be read. */
internal expect fun unzippedPrefix(path: String, most: Int): ByteArray?

/** The text's lines, read as they're asked for, so a big playlist is never in memory whole. Can be gone through once. */
internal fun GuideReader.lines(): Sequence<String> = sequence {
    val chars = CharArray(32 * 1024)
    val line = StringBuilder()
    var afterReturn = false
    while (true) {
        val n = read(chars, 0, chars.size)
        if (n < 0) break
        var from = 0
        for (i in 0 until n) {
            val c = chars[i]
            if (c != '\n' && c != '\r') { afterReturn = false; continue }
            // "\r\n" is one line end, also when it falls between two reads.
            if (c == '\n' && afterReturn) { afterReturn = false; from = i + 1; continue }
            line.appendRange(chars, from, i)
            yield(line.toString())
            line.setLength(0)
            from = i + 1
            afterReturn = c == '\r'
        }
        line.appendRange(chars, from, n)
    }
    yield(line.toString())
}

/** Indices are relative to the current window. Slide only between XML tokens. */
internal class GuideInput(
    private val text: CharSequence? = null,
    private val reader: GuideReader? = null,
) {
    private var chars = CharArray(if (reader == null) 0 else BLOCK)
    private var size = text?.length ?: 0
    private var eof = reader == null
    private var firstLine = 1
    var failed = false
        private set

    fun has(index: Int): Boolean {
        while (index >= size && !eof) {
            // The guide is broken here, not the read: what came before it is still good.
            if (size == chars.size) check(size < MAX_WINDOW) { "Guide XML token too large" }
            try {
                if (size == chars.size) chars = chars.copyOf(chars.size * 2)
                val n = reader!!.read(chars, size, minOf(BLOCK, chars.size - size))
                if (n < 0) eof = true else {
                    check(n > 0) { "Guide stream stalled" }
                    size += n
                }
            } catch (e: Exception) {
                failed = true
                throw e
            }
        }
        return index < size
    }

    operator fun get(index: Int): Char = text?.get(index) ?: chars[index]

    fun startsWith(marker: String, offset: Int): Boolean {
        if (this[offset] != marker[0] || !has(offset + marker.lastIndex)) return false
        for (i in 1 until marker.length) if (this[offset + i] != marker[i]) return false
        return true
    }

    fun subSequence(start: Int, end: Int): CharSequence =
        text?.subSequence(start, end) ?: chars.concatToString(start, end)

    fun lineAt(pos: Int): Int {
        var line = firstLine
        for (i in 0 until minOf(pos, size)) if (this[i] == '\n') line++
        return line
    }

    fun discardConsumed(pos: Int): Int {
        if (reader == null || pos < BLOCK / 2) return pos
        firstLine = lineAt(pos)
        chars.copyInto(chars, 0, pos, size)
        size -= pos
        return 0
    }

    private companion object {
        const val BLOCK = 32 * 1024
        const val MAX_WINDOW = 2 * 1024 * 1024
    }
}
