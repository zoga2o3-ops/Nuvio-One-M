@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package java.util.zip

import com.nuvio.app.music.next.compat.HideFromSwift

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.zlib.Z_BUF_ERROR
import platform.zlib.Z_DEFAULT_COMPRESSION
import platform.zlib.Z_DEFAULT_STRATEGY
import platform.zlib.Z_DEFLATED
import platform.zlib.Z_FINISH
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.deflate
import platform.zlib.deflateEnd
import platform.zlib.deflateInit2
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2
import platform.zlib.z_stream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

@HideFromSwift
class ZipException(message: String? = null) : java.io.IOException(message)

@HideFromSwift
class CRC32 {
    private var crc = 0xFFFFFFFFL
    fun update(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
        var c = crc
        for (i in offset until offset + length) {
            c = c xor (bytes[i].toLong() and 0xFF)
            for (bit in 0 until 8) {
                c = if (c and 1L != 0L) (c ushr 1) xor 0xEDB88320L else c ushr 1
            }
        }
        crc = c
    }
    fun update(value: Int) { update(byteArrayOf(value.toByte())) }
    val value: Long get() = crc xor 0xFFFFFFFFL
    fun getValue(): Long = value
    fun reset() { crc = 0xFFFFFFFFL }
}

internal fun zlibInflate(data: ByteArray, windowBits: Int): ByteArray {
    if (data.isEmpty()) return ByteArray(0)
    var out = ByteArray(maxOf(256, data.size * 2))
    var total = 0
    memScoped {
        val stream = alloc<z_stream>()
        stream.zalloc = null
        stream.zfree = null
        stream.opaque = null
        stream.next_in = null
        stream.avail_in = 0u
        stream.next_out = null
        stream.avail_out = 0u
        val init = inflateInit2(stream.ptr, windowBits)
        check(init == Z_OK) { "inflateInit2 failed: $init" }
        try {
            data.usePinned { pinIn ->
                stream.next_in = pinIn.addressOf(0).reinterpret()
                stream.avail_in = data.size.toUInt()
                var status = Z_OK
                while (status == Z_OK) {
                    if (total == out.size) out = out.copyOf(out.size * 2)
                    val space = (out.size - total).coerceAtMost(1 shl 20)
                    val buf = out
                    buf.usePinned { pinOut ->
                        stream.next_out = pinOut.addressOf(total).reinterpret()
                        stream.avail_out = space.toUInt()
                        status = inflate(stream.ptr, Z_NO_FLUSH)
                        val produced = space - stream.avail_out.toInt()
                        total += produced
                        if (status == Z_OK && produced == 0 && stream.avail_in == 0u) status = Z_BUF_ERROR
                    }
                }
                check(status == Z_STREAM_END) { "inflate failed: $status" }
            }
        } finally {
            inflateEnd(stream.ptr)
        }
    }
    return if (total == out.size) out else out.copyOf(total)
}

internal fun zlibDeflate(data: ByteArray, windowBits: Int, level: Int = Z_DEFAULT_COMPRESSION): ByteArray {
    var out = ByteArray(maxOf(256, data.size + 64))
    var total = 0
    memScoped {
        val stream = alloc<z_stream>()
        stream.zalloc = null
        stream.zfree = null
        stream.opaque = null
        stream.next_in = null
        stream.avail_in = 0u
        stream.next_out = null
        stream.avail_out = 0u
        val init = deflateInit2(stream.ptr, level, Z_DEFLATED, windowBits, 8, Z_DEFAULT_STRATEGY)
        check(init == Z_OK) { "deflateInit2 failed: $init" }
        try {
            val input = if (data.isEmpty()) ByteArray(1) else data
            input.usePinned { pinIn ->
                stream.next_in = pinIn.addressOf(0).reinterpret()
                stream.avail_in = data.size.toUInt()
                var status = Z_OK
                while (status == Z_OK) {
                    if (total == out.size) out = out.copyOf(out.size * 2)
                    val space = (out.size - total).coerceAtMost(1 shl 20)
                    val buf = out
                    buf.usePinned { pinOut ->
                        stream.next_out = pinOut.addressOf(total).reinterpret()
                        stream.avail_out = space.toUInt()
                        status = deflate(stream.ptr, Z_FINISH)
                        val produced = space - stream.avail_out.toInt()
                        total += produced
                        if (status == Z_OK && produced == 0) status = Z_BUF_ERROR
                    }
                }
                check(status == Z_STREAM_END) { "deflate failed: $status" }
            }
        } finally {
            deflateEnd(stream.ptr)
        }
    }
    return out.copyOf(total)
}

@HideFromSwift
class GZIPOutputStream(out: OutputStream, private val bufferSize: Int = 8192) : OutputStream() {
    private val sink = out
    private val collected = ByteArrayOutputStream()
    private var closed = false
    override fun write(b: Int) = collected.write(b)
    override fun write(b: ByteArray, off: Int, len: Int) = collected.write(b, off, len)
    override fun flush() { sink.flush() }
    override fun close() {
        if (closed) return
        closed = true
        val compressed = zlibDeflate(collected.toByteArray(), 15 + 16)
        sink.write(compressed)
        sink.flush()
        sink.close()
    }
}

@HideFromSwift
class GZIPInputStream(private val input: InputStream) : InputStream() {
    private val data: ByteArray = run {
        val raw = input.readBytes()
        val isGzip = raw.size >= 2 && (raw[0].toInt() and 0xFF) == 0x1F && (raw[1].toInt() and 0xFF) == 0x8B
        if (isGzip) zlibInflate(raw, 47) else raw
    }
    private var pos = 0
    override fun read(): Int = if (pos >= data.size) -1 else data[pos++].toInt() and 0xFF
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (pos >= data.size) return -1
        val n = minOf(len, data.size - pos)
        data.copyInto(b, off, pos, pos + n)
        pos += n
        return n
    }
    override fun close() = input.close()
}

@HideFromSwift
class ZipEntry(val name: String) {
    var size: Long = 0
    var compressedSize: Long = 0
    var crc: Long = 0
    var time: Long = 0
    var isDirectory: Boolean = name.endsWith("/")
    val method: Int get() = 0
    fun setTime(time: Long) { this.time = time }
}

@HideFromSwift
class ZipInputStream(private val input: InputStream) : InputStream() {
    private data class EntryData(val entry: ZipEntry, val bytes: ByteArray)
    private val entries: List<EntryData>
    private var index = -1
    private var current: ByteArrayInputStream? = null

    init {
        val raw = input.readBytes()
        entries = parseZip(raw)
    }

    fun nextEntry(): ZipEntry? {
        index++
        if (index >= entries.size) { current = null; return null }
        val data = entries[index]
        current = ByteArrayInputStream(data.bytes)
        return data.entry
    }

    override fun read(): Int = current?.read() ?: -1
    override fun read(b: ByteArray, off: Int, len: Int): Int = current?.read(b, off, len) ?: -1
    fun closeEntry() { current = null }
    override fun close() = input.close()

    companion object {
        private fun u16(b: ByteArray, at: Int): Int = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)
        private fun u32(b: ByteArray, at: Int): Int = u16(b, at) or (u16(b, at + 2) shl 16)
        private fun parseZip(raw: ByteArray): List<EntryData> {
            var eocd = -1
            var i = raw.size - 22
            while (i >= 0) {
                if (raw[i] == 0x50.toByte() && raw[i + 1] == 0x4B.toByte() && raw[i + 2] == 0x05.toByte() && raw[i + 3] == 0x06.toByte()) { eocd = i; break }
                i--
            }
            if (eocd < 0) throw ZipException("Not a zip file")
            val count = u16(raw, eocd + 10)
            var offset = u32(raw, eocd + 16)
            val out = ArrayList<EntryData>()
            repeat(count) {
                if (offset + 46 > raw.size || u32(raw, offset) != 0x02014b50) throw ZipException("Bad central directory")
                val method = u16(raw, offset + 10)
                val crc = u32(raw, offset + 16).toLong() and 0xFFFFFFFFL
                val compSize = u32(raw, offset + 20)
                val uncompSize = u32(raw, offset + 24)
                val nameLen = u16(raw, offset + 28)
                val extraLen = u16(raw, offset + 30)
                val commentLen = u16(raw, offset + 32)
                val localOffset = u32(raw, offset + 42)
                val name = raw.decodeToString(offset + 46, offset + 46 + nameLen)
                offset += 46 + nameLen + extraLen + commentLen
                if (localOffset + 30 > raw.size || u32(raw, localOffset) != 0x04034b50) throw ZipException("Bad local header")
                val localNameLen = u16(raw, localOffset + 26)
                val localExtraLen = u16(raw, localOffset + 28)
                val dataStart = localOffset + 30 + localNameLen + localExtraLen
                if (dataStart + compSize > raw.size) throw ZipException("Truncated zip entry")
                val compressed = raw.copyOfRange(dataStart, dataStart + compSize)
                val bytes = when (method) {
                    0 -> compressed
                    8 -> zlibInflate(compressed, -15)
                    else -> throw ZipException("Unsupported zip method $method")
                }
                if (bytes.size.toLong() != (uncompSize.toLong() and 0xFFFFFFFFL) && uncompSize != 0) {
                    // allow entries whose size only lives in the data descriptor
                }
                val entry = ZipEntry(name).apply {
                    size = uncompSize.toLong() and 0xFFFFFFFFL
                    compressedSize = compSize.toLong() and 0xFFFFFFFFL
                    this.crc = crc
                }
                out.add(EntryData(entry, bytes))
            }
            return out
        }
    }
}

@HideFromSwift
class ZipOutputStream(private val out: OutputStream) : OutputStream() {
    private class Pending(val name: String, val bytes: ByteArray, val crc: Long)
    private val pending = ArrayList<Pending>()
    private var currentName: String? = null
    private val current = ByteArrayOutputStream()
    private var closed = false

    fun putNextEntry(entry: ZipEntry) {
        closeEntry()
        currentName = entry.name
        current.reset()
    }

    fun closeEntry() {
        val name = currentName ?: return
        val bytes = current.toByteArray()
        val crc = CRC32().apply { update(bytes) }.getValue()
        pending.add(Pending(name, bytes, crc))
        currentName = null
        current.reset()
    }

    override fun write(b: Int) = current.write(b)
    override fun write(b: ByteArray, off: Int, len: Int) = current.write(b, off, len)
    fun finish() {
        closeEntry()
        writeArchive()
    }
    override fun close() {
        if (closed) return
        closed = true
        finish()
        out.flush()
        out.close()
    }
    private fun writeArchive() {
        fun u16(value: Int) {
            out.write(value and 0xFF); out.write((value ushr 8) and 0xFF)
        }
        fun u32(value: Int) {
            out.write(value and 0xFF); out.write((value ushr 8) and 0xFF)
            out.write((value ushr 16) and 0xFF); out.write((value ushr 24) and 0xFF)
        }
        val offsets = IntArray(pending.size)
        for ((idx, entry) in pending.withIndex()) {
            offsets[idx] = currentOffset
            val name = entry.name.encodeToByteArray()
            u32(0x04034b50); u16(20); u16(0x0800); u16(0); u16(0); u16(0)
            u32(entry.crc.toInt()); u32(entry.bytes.size); u32(entry.bytes.size)
            u16(name.size); u16(0)
            out.write(name)
            out.write(entry.bytes)
            currentOffset += 30 + name.size + entry.bytes.size
        }
        val centralStart = currentOffset
        for ((idx, entry) in pending.withIndex()) {
            val name = entry.name.encodeToByteArray()
            u32(0x02014b50); u16(20); u16(20); u16(0x0800); u16(0); u16(0); u16(0)
            u32(entry.crc.toInt()); u32(entry.bytes.size); u32(entry.bytes.size)
            u16(name.size); u16(0); u16(0); u16(0); u16(0); u32(0); u32(offsets[idx])
            out.write(name)
            currentOffset += 46 + name.size
        }
        val centralSize = currentOffset - centralStart
        u32(0x06054b50); u16(0); u16(0); u16(pending.size); u16(pending.size)
        u32(centralSize); u32(centralStart); u16(0)
        currentOffset += 22
    }
    private var currentOffset = 0
}

@HideFromSwift
object Deflater {
    const val BEST_COMPRESSION = 9
    const val BEST_SPEED = 1
    const val DEFAULT_COMPRESSION = -1
}
