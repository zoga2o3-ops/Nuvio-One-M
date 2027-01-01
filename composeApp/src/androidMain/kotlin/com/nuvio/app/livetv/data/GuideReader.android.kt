package com.nuvio.app.livetv.data

import java.io.File
import java.io.InputStream
import java.util.zip.GZIPInputStream

internal actual fun openGuideReader(path: String, progress: ((Long) -> Unit)?): GuideReader? =
    File(path).inputStream().guideReader(progress)

internal fun InputStream.guideReader(progress: ((Long) -> Unit)? = null): GuideReader {
    val raw = buffered(32 * 1024)
    try {
        raw.mark(2)
        val compressed = raw.read() == 0x1f && raw.read() == 0x8b
        raw.reset()
        val counted = object : java.io.FilterInputStream(raw) {
            var total = 0L
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = super.read(b, off, len)
                if (n > 0) {
                    total += n
                    progress?.invoke(total)
                }
                return n
            }
        }
        val decoded = if (compressed) GZIPInputStream(counted, 32 * 1024) else counted
        val utf8 = decoded.reader(Charsets.UTF_8)
        return object : GuideReader {
            override fun read(chars: CharArray, offset: Int, count: Int) = utf8.read(chars, offset, count)
            override fun close() = utf8.close()
        }
    } catch (e: Throwable) {
        raw.close()
        throw e
    }
}
