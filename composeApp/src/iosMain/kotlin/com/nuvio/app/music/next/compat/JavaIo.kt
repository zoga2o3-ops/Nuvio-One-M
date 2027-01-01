@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package java.io

import com.nuvio.app.music.next.compat.HideFromSwift

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.posix.FILE
import platform.Foundation.NSFileManager
import platform.Foundation.NSDate
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeIntervalSince1970
import com.nuvio.app.music.next.Charset
import com.nuvio.app.music.next.Charsets
import com.nuvio.app.music.next.musicDecode
import com.nuvio.app.music.next.musicEncode
import platform.posix.SEEK_CUR
import platform.posix.SEEK_END
import platform.posix.SEEK_SET
import platform.posix.fclose
import platform.posix.fflush
import platform.posix.fgetc
import platform.posix.fileno
import platform.posix.fopen
import platform.posix.fputc
import platform.posix.fread
import platform.posix.fseek
import platform.posix.ftell
import platform.posix.ftruncate
import platform.posix.fwrite
import platform.posix.remove
import platform.posix.rename
import platform.posix.rewind

@HideFromSwift
open class IOException(message: String? = null, cause: Throwable? = null) : Exception(message, cause)
@HideFromSwift
open class EOFException(message: String? = null) : IOException(message)
@HideFromSwift
open class InterruptedIOException(message: String? = null) : IOException(message)

private fun normalizePath(raw: String): String {
    if (raw.isEmpty()) return raw
    var s = raw.replace('\\', '/')
    val absolute = s.startsWith("/")
    val trailing = s.length > 1 && s.endsWith("/")
    val parts = ArrayList<String>()
    for (part in s.split('/')) {
        when (part) {
            "", "." -> Unit
            ".." -> if (parts.isNotEmpty() && parts.last() != "..") parts.removeAt(parts.lastIndex) else if (!absolute) parts.add("..")
            else -> parts.add(part)
        }
    }
    s = (if (absolute) "/" else "") + parts.joinToString("/")
    if (s.isEmpty()) s = if (absolute) "/" else ""
    if (trailing && s.length > 1 && !s.endsWith("/")) s += "/"
    return s
}

@HideFromSwift
fun interface FileFilter {
    fun accept(pathname: File): Boolean
}

@HideFromSwift
open class File {
    val path: String

    constructor(pathname: String) {
        path = normalizePath(pathname)
    }

    constructor(parent: String?, child: String) {
        path = normalizePath(if (parent.isNullOrEmpty()) child else parent.trimEnd('/', '\\') + "/" + child)
    }

    constructor(parent: File?, child: String) : this(parent?.path, child)

    val name: String get() = path.trimEnd('/').substringAfterLast('/')
    val parent: String? get() {
        val trimmed = path.trimEnd('/')
        val idx = trimmed.lastIndexOf('/')
        return when {
            idx < 0 -> null
            idx == 0 -> "/"
            else -> trimmed.substring(0, idx)
        }
    }
    val parentFile: File? get() = parent?.let { File(it) }
    val absolutePath: String get() = path
    val canonicalPath: String get() = path
    val canonicalFile: File get() = File(canonicalPath)
    val absoluteFile: File get() = File(absolutePath)
    val isAbsolute: Boolean get() = path.startsWith("/")

    private fun attrs(): Map<Any?, *>? = runCatching {
        NSFileManager.defaultManager.attributesOfItemAtPath(path, error = null)
    }.getOrNull()

    val exists: Boolean get() = runCatching { NSFileManager.defaultManager.fileExistsAtPath(path) }.getOrDefault(false)
    fun exists(): Boolean = exists
    val isDirectory: Boolean get() = (attrs()?.get("NSFileType") as? String) == "NSFileTypeDirectory"
    val isFile: Boolean get() = (attrs()?.get("NSFileType") as? String) == "NSFileTypeRegular"
    val canRead: Boolean get() = exists
    val canWrite: Boolean get() = exists

    fun length(): Long = runCatching {
        when (val value = attrs()?.get("NSFileSize")) {
            is Long -> value
            is Number -> value.toLong()
            else -> 0L
        }
    }.getOrDefault(0L)

    fun lastModified(): Long = runCatching {
        val date = attrs()?.get("NSFileModificationDate") as? NSDate ?: return@runCatching 0L
        (date.timeIntervalSince1970 * 1000.0).toLong()
    }.getOrDefault(0L)

    fun setLastModified(time: Long): Boolean = runCatching {
        val date = NSDate.dateWithTimeIntervalSince1970(time / 1000.0)
        NSFileManager.defaultManager.setAttributes(mapOf<Any?, Any?>("NSFileModificationDate" to date), ofItemAtPath = path, error = null)
    }.getOrDefault(false)

    fun mkdir(): Boolean = runCatching {
        NSFileManager.defaultManager.createDirectoryAtPath(path, withIntermediateDirectories = false, attributes = null, error = null)
    }.getOrDefault(false)

    fun mkdirs(): Boolean {
        if (exists && isDirectory) return true
        return runCatching {
            NSFileManager.defaultManager.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
        }.getOrDefault(false) || (exists && isDirectory)
    }

    fun delete(): Boolean = runCatching { NSFileManager.defaultManager.removeItemAtPath(path, error = null) }.getOrDefault(false)

    fun createNewFile(): Boolean {
        if (exists) return false
        parentFile?.mkdirs()
        return runCatching {
            val created = NSFileManager.defaultManager.createFileAtPath(path, contents = null, attributes = null)
            created
        }.getOrDefault(false)
    }

    fun renameTo(dest: File): Boolean {
        if (path == dest.path) return true
        runCatching { NSFileManager.defaultManager.removeItemAtPath(dest.path, error = null) }
        return runCatching { NSFileManager.defaultManager.moveItemAtPath(path, toPath = dest.path, error = null) }.isSuccess
    }

    fun list(): Array<String>? = runCatching {
        val names = NSFileManager.defaultManager.contentsOfDirectoryAtPath(path, error = null)
            ?.filterIsInstance<String>()
            ?: return@runCatching null
        names.toTypedArray()
    }.getOrNull()

    fun listFiles(): Array<File>? = list()?.map { File(this, it) }?.toTypedArray()
    fun listFiles(filter: FileFilter?): Array<File>? = listFiles()?.filter { filter == null || filter.accept(it) }?.toTypedArray()

    fun readBytes(): ByteArray {
        val file = fopen(path, "rb") ?: throw IOException("Cannot open $path")
        try {
            if (fseek(file, 0, SEEK_END) != 0) throw IOException("Cannot seek $path")
            val size = ftell(file)
            if (size < 0L || size > Int.MAX_VALUE) throw IOException("Invalid size for $path")
            rewind(file)
            if (size == 0L) return ByteArray(0)
            val result = ByteArray(size.toInt())
            val read = result.usePinned { fread(it.addressOf(0), 1.convert(), result.size.convert(), file) }
            if (read.toLong() != result.size.toLong()) throw IOException("Short read for $path")
            return result
        } finally {
            fclose(file)
        }
    }

    fun writeBytes(bytes: ByteArray) {
        parentFile?.mkdirs()
        val file = fopen(path, "wb") ?: throw IOException("Cannot open $path for writing")
        try {
            if (bytes.isNotEmpty()) {
                val wrote = bytes.usePinned { fwrite(it.addressOf(0), 1.convert(), bytes.size.convert(), file) }
                if (wrote.toLong() != bytes.size.toLong()) throw IOException("Short write for $path")
            }
        } finally {
            fclose(file)
        }
    }

    fun appendBytes(bytes: ByteArray) {
        parentFile?.mkdirs()
        val file = fopen(path, "ab") ?: throw IOException("Cannot append $path")
        try {
            if (bytes.isNotEmpty()) {
                bytes.usePinned { fwrite(it.addressOf(0), 1.convert(), bytes.size.convert(), file) }
            }
        } finally {
            fclose(file)
        }
    }

    fun readText(charset: Charset = Charsets.UTF_8): String = musicDecode(readBytes(), charset)
    fun writeText(text: String, charset: Charset = Charsets.UTF_8) = writeBytes(musicEncode(text, charset))
    fun appendText(text: String, charset: Charset = Charsets.UTF_8) = appendBytes(musicEncode(text, charset))

    fun inputStream(): FileInputStream = FileInputStream(this)
    fun outputStream(): FileOutputStream = FileOutputStream(this, append = false)
    fun outputStream(append: Boolean): FileOutputStream = FileOutputStream(this, append)
    fun bufferedReader(charset: Charset = Charsets.UTF_8): BufferedReader = inputStream().bufferedReader(charset)
    fun bufferedWriter(charset: Charset = Charsets.UTF_8): BufferedWriter = outputStream().bufferedWriter(charset)

    override fun toString(): String = path
    override fun equals(other: Any?): Boolean = other is File && other.path == path
    override fun hashCode(): Int = path.hashCode()

    companion object {
        val separator: String = "/"
        const val separatorChar: Char = '/'
        fun createTempFile(prefix: String, suffix: String?, directory: File?): File {
            val dir = directory ?: File(platform.Foundation.NSHomeDirectory().trimEnd('/') + "/tmp")
            dir.mkdirs()
            var attempt = 0
            while (true) {
                val candidate = File(dir, prefix + kotlin.random.Random.nextLong().toULong().toString(16) + attempt + (suffix ?: ".tmp"))
                if (candidate.createNewFile()) return candidate
                attempt++
            }
        }
    }
}

@HideFromSwift
open class InputStream : Closeable {
    open fun read(): Int = -1
    open fun read(b: ByteArray, off: Int = 0, len: Int = b.size - off): Int {
        if (len == 0) return 0
        val first = read()
        if (first < 0) return -1
        b[off] = first.toByte()
        var count = 1
        while (count < len) {
            val next = read()
            if (next < 0) break
            b[off + count] = next.toByte()
            count++
        }
        return count
    }
    open fun skip(n: Long): Long {
        var remaining = n
        var skipped = 0L
        val buffer = ByteArray(4096)
        while (remaining > 0) {
            val read = read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
            if (read <= 0) break
            skipped += read
            remaining -= read
        }
        return skipped
    }
    open fun available(): Int = 0
    override fun close() {}
    fun readBytes(): ByteArray {
        val out = ByteArrayOutputStream()
        copyTo(out)
        return out.toByteArray()
    }
    fun copyTo(out: OutputStream, bufferSize: Int = 8192): Long {
        val buffer = ByteArray(bufferSize.coerceAtLeast(1))
        var total = 0L
        while (true) {
            val read = read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            total += read
        }
        return total
    }
    fun buffered(size: Int = 8192): BufferedInputStream = BufferedInputStream(this, size)
    fun bufferedReader(charset: Charset = Charsets.UTF_8): BufferedReader = BufferedReader(this, charset)
}

@HideFromSwift
interface Closeable {
    fun close()
}

@HideFromSwift
open class OutputStream : Closeable {
    open fun write(b: Int) {}
    open fun write(b: ByteArray, off: Int = 0, len: Int = b.size - off) {
        for (i in off until off + len) write(b[i].toInt())
    }
    open fun flush() {}
    override fun close() {}
    fun buffered(size: Int = 8192): BufferedOutputStream = BufferedOutputStream(this, size)
    fun bufferedWriter(charset: Charset = Charsets.UTF_8): BufferedWriter = BufferedWriter(this, charset)
}

@HideFromSwift
class ByteArrayInputStream(private val data: ByteArray, private val offset: Int = 0, private val length: Int = data.size - offset) : InputStream() {
    private var pos = offset
    private val end = offset + length
    private var markPos = offset
    override fun read(): Int = if (pos >= end) -1 else data[pos++].toInt() and 0xFF
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (pos >= end) return -1
        val n = minOf(len, end - pos)
        data.copyInto(b, off, pos, pos + n)
        pos += n
        return n
    }
    override fun available(): Int = end - pos
    override fun skip(n: Long): Long {
        val skipped = minOf(n, (end - pos).toLong()).coerceAtLeast(0L)
        pos += skipped.toInt()
        return skipped
    }
    fun mark(readAheadLimit: Int) { markPos = pos }
    fun reset() { pos = markPos }
}

@HideFromSwift
class ByteArrayOutputStream(initial: Int = 32) : OutputStream() {
    private var buffer = ByteArray(initial.coerceAtLeast(1))
    private var count = 0
    override fun write(b: Int) {
        ensure(count + 1)
        buffer[count++] = b.toByte()
    }
    override fun write(b: ByteArray, off: Int, len: Int) {
        if (len <= 0) return
        ensure(count + len)
        b.copyInto(buffer, count, off, off + len)
        count += len
    }
    private fun ensure(capacity: Int) {
        if (capacity <= buffer.size) return
        var next = buffer.size * 2
        while (next < capacity) next *= 2
        buffer = buffer.copyOf(next)
    }
    fun size(): Int = count
    fun toByteArray(): ByteArray = buffer.copyOf(count)
    fun reset() { count = 0 }
    fun toString(charset: Charset): String = musicDecode(toByteArray(), charset)
    override fun toString(): String = toString(Charsets.UTF_8)
    fun writeTo(out: OutputStream) { out.write(buffer, 0, count) }
}

@HideFromSwift
class BufferedInputStream(private val input: InputStream, private val size: Int = 8192) : InputStream() {
    private val buffer = ByteArray(size)
    private var pos = 0
    private var limit = 0
    private var markPos = -1
    private var markLimit = 0
    private fun fill(): Boolean {
        if (pos < limit) return true
        pos = 0
        limit = input.read(buffer, 0, buffer.size)
        if (limit <= 0) { limit = 0; return false }
        return true
    }
    override fun read(): Int = if (!fill()) -1 else buffer[pos++].toInt() and 0xFF
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!fill()) return -1
        val n = minOf(len, limit - pos)
        buffer.copyInto(b, off, pos, pos + n)
        pos += n
        return n
    }
    fun mark(readlimit: Int) { markPos = pos; markLimit = readlimit }
    fun reset() {
        if (markPos < 0) throw IOException("mark not set")
        pos = markPos
    }
    override fun available(): Int = (limit - pos) + input.available()
    override fun skip(n: Long): Long {
        var remaining = n
        while (remaining > 0) {
            if (!fill()) break
            val skipped = minOf(remaining, (limit - pos).toLong()).toInt()
            pos += skipped
            remaining -= skipped
        }
        return n - remaining
    }
    override fun close() = input.close()
}

@HideFromSwift
class BufferedOutputStream(private val output: OutputStream, size: Int = 8192) : OutputStream() {
    private val buffer = ByteArray(size.coerceAtLeast(1))
    private var count = 0
    override fun write(b: Int) {
        if (count >= buffer.size) flush()
        buffer[count++] = b.toByte()
    }
    override fun write(b: ByteArray, off: Int, len: Int) {
        if (len >= buffer.size) {
            flush()
            output.write(b, off, len)
            return
        }
        if (count + len > buffer.size) flush()
        b.copyInto(buffer, count, off, off + len)
        count += len
    }
    override fun flush() {
        if (count > 0) {
            output.write(buffer, 0, count)
            count = 0
        }
        output.flush()
    }
    override fun close() {
        flush()
        output.close()
    }
}

@HideFromSwift
class FileInputStream(file: File) : InputStream() {
    private val inner = ByteArrayInputStream(file.readBytes())
    override fun read(): Int = inner.read()
    override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len)
    override fun available(): Int = inner.available()
    override fun skip(n: Long): Long = inner.skip(n)
}

@HideFromSwift
class FileOutputStream(file: File, append: Boolean = false) : OutputStream() {
    private val file = file
    private val append = append
    private val inner = ByteArrayOutputStream()
    override fun write(b: Int) = inner.write(b)
    override fun write(b: ByteArray, off: Int, len: Int) = inner.write(b, off, len)
    override fun close() {
        if (append) file.appendBytes(inner.toByteArray()) else file.writeBytes(inner.toByteArray())
    }
}

@HideFromSwift
class BufferedReader(private val input: InputStream, private val charset: Charset = Charsets.UTF_8) : Closeable {
    private val text: String by lazy {
        var line: String? = null
        val raw = input.readBytes()
        musicDecode(raw, charset)
    }
    private var pos = 0
    fun readLine(): String? {
        if (pos >= text.length) return null
        val nl = text.indexOf('\n', pos)
        val end = if (nl < 0) text.length else nl
        var line = text.substring(pos, end)
        if (line.endsWith("\r")) line = line.dropLast(1)
        pos = if (nl < 0) text.length else nl + 1
        return line
    }
    fun readText(): String {
        if (pos == 0) return text
        val rest = text.substring(pos)
        pos = text.length
        return rest
    }
    override fun close() = input.close()
}

@HideFromSwift
class BufferedWriter(private val output: OutputStream, private val charset: Charset = Charsets.UTF_8) : Closeable {
    private val builder = StringBuilder()
    fun write(text: String) { builder.append(text) }
    fun newLine() { builder.append('\n') }
    fun flush() { output.write(musicEncode(builder.toString(), charset)); builder.clear(); output.flush() }
    override fun close() {
        flush()
        output.close()
    }
}

@HideFromSwift
class StringReader(private val text: String) : Closeable {
    private var pos = 0
    fun read(): Int = if (pos >= text.length) -1 else text[pos++].code
    fun read(cbuf: CharArray, off: Int, len: Int): Int {
        if (pos >= text.length) return -1
        val n = minOf(len, text.length - pos)
        for (i in 0 until n) cbuf[off + i] = text[pos + i]
        pos += n
        return n
    }
    fun readAll(): String = text
    override fun close() {}
}

@HideFromSwift
class DataInputStream(private val input: InputStream) : Closeable {
    private fun readByteOrThrow(): Int {
        val value = input.read()
        if (value < 0) throw EOFException()
        return value
    }
    fun readBoolean(): Boolean = readByteOrThrow() != 0
    fun readByte(): Byte = readByteOrThrow().toByte()
    fun readUnsignedByte(): Int = readByteOrThrow()
    fun readShort(): Short = ((readByteOrThrow() shl 8) or readByteOrThrow()).toShort()
    fun readUnsignedShort(): Int = (readByteOrThrow() shl 8) or readByteOrThrow()
    fun readInt(): Int = (readByteOrThrow() shl 24) or (readByteOrThrow() shl 16) or (readByteOrThrow() shl 8) or readByteOrThrow()
    fun readLong(): Long {
        var value = 0L
        repeat(8) { value = (value shl 8) or readByteOrThrow().toLong() }
        return value
    }
    fun readFloat(): Float = Float.fromBits(readInt())
    fun readDouble(): Double = Double.fromBits(readLong())
    fun readFully(b: ByteArray) {
        var offset = 0
        while (offset < b.size) {
            val read = input.read(b, offset, b.size - offset)
            if (read < 0) throw EOFException()
            offset += read
        }
    }
    fun readUTF(): String {
        val length = readUnsignedShort()
        val bytes = ByteArray(length)
        readFully(bytes)
        return musicDecode(bytes, Charsets.UTF_8)
    }
    override fun close() = input.close()
}

@HideFromSwift
class DataOutputStream(private val output: OutputStream) : Closeable {
    fun writeBoolean(value: Boolean) = output.write(if (value) 1 else 0)
    fun writeByte(value: Int) = output.write(value)
    fun writeShort(value: Int) {
        output.write((value ushr 8) and 0xFF)
        output.write(value and 0xFF)
    }
    fun writeInt(value: Int) {
        output.write((value ushr 24) and 0xFF)
        output.write((value ushr 16) and 0xFF)
        output.write((value ushr 8) and 0xFF)
        output.write(value and 0xFF)
    }
    fun writeLong(value: Long) {
        for (shift in 56 downTo 0 step 8) output.write(((value ushr shift) and 0xFF).toInt())
    }
    fun writeFloat(value: Float) = writeInt(value.toRawBits())
    fun writeDouble(value: Double) = writeLong(value.toRawBits())
    fun writeBytes(text: String) = output.write(musicEncode(text, Charsets.ISO_8859_1))
    fun writeChars(text: String) {
        for (ch in text) writeShort(ch.code)
    }
    fun writeUTF(text: String) {
        val bytes = musicEncode(text, Charsets.UTF_8)
        writeShort(bytes.size)
        output.write(bytes)
    }
    fun flush() = output.flush()
    override fun close() = output.close()
}

@HideFromSwift
class RandomAccessFile(private val file: File, mode: String) : Closeable {
    private var handle: CPointer<FILE>? = null
    private var pointer: Long = 0L
    private var closed = false
    private val canWrite = mode.contains("w") || mode.contains("+")

    init {
        file.parentFile?.mkdirs()
        val open = fopen(file.path, if (canWrite) "r+b" else "rb")
        handle = open ?: if (canWrite) fopen(file.path, "w+b") else null
        if (handle == null) throw IOException("Cannot open ${file.path}")
    }

    private fun requireOpen(): CPointer<FILE> = handle ?: throw IOException("closed")

    fun length(): Long {
        val f = requireOpen()
        val saved = ftell(f)
        fseek(f, 0, SEEK_END)
        val end = ftell(f)
        fseek(f, saved, SEEK_SET)
        return end.coerceAtLeast(0L)
    }

    fun seek(position: Long) {
        pointer = position
        fseek(requireOpen(), position, SEEK_SET)
    }

    fun getFilePointer(): Long = pointer

    private fun readFullyBytes(size: Int): ByteArray {
        val result = ByteArray(size)
        val f = requireOpen()
        if (size > 0) {
            val read = result.usePinned { fread(it.addressOf(0), 1.convert(), size.convert(), f) }
            if (read.toInt() != size) throw EOFException()
        }
        pointer += size
        return result
    }

    fun read(): Int {
        val value = fgetc(requireOpen())
        if (value < 0) return -1
        pointer++
        return value
    }

    fun readFully(b: ByteArray) {
        val f = requireOpen()
        if (b.isNotEmpty()) {
            val read = b.usePinned { fread(it.addressOf(0), 1.convert(), b.size.convert(), f) }
            if (read.toInt() != b.size) throw EOFException()
        }
        pointer += b.size
    }

    fun readInt(): Int {
        val b = readFullyBytes(4)
        return ((b[0].toInt() and 0xFF) shl 24) or ((b[1].toInt() and 0xFF) shl 16) or
            ((b[2].toInt() and 0xFF) shl 8) or (b[3].toInt() and 0xFF)
    }

    fun readLong(): Long {
        val b = readFullyBytes(8)
        var value = 0L
        for (byte in b) value = (value shl 8) or (byte.toInt() and 0xFF).toLong()
        return value
    }

    fun write(b: ByteArray) {
        val f = requireOpen()
        if (b.isNotEmpty()) {
            b.usePinned { fwrite(it.addressOf(0), 1.convert(), b.size.convert(), f) }
            pointer += b.size
        }
        fflush(f)
    }

    fun write(b: Int) {
        val f = requireOpen()
        fputc(b and 0xFF, f)
        pointer++
        fflush(f)
    }

    fun writeInt(value: Int) {
        write(byteArrayOf(
            ((value ushr 24) and 0xFF).toByte(),
            ((value ushr 16) and 0xFF).toByte(),
            ((value ushr 8) and 0xFF).toByte(),
            (value and 0xFF).toByte(),
        ))
    }

    fun setLength(length: Long) {
        val f = requireOpen()
        fflush(f)
        if (ftruncate(fileno(f), length.convert()) != 0) throw IOException("Cannot resize ${file.path}")
        pointer = minOf(pointer, length)
        fseek(f, pointer, SEEK_SET)
    }

    override fun close() {
        if (closed) return
        closed = true
        handle?.let { fclose(it) }
        handle = null
    }
}

@HideFromSwift
class PipedOutputStream(private var sink: PipedInputStream? = null) : OutputStream() {
    private val buffer = ByteArrayOutputStream()
    fun connect(input: PipedInputStream) { sink = input; input.connect(this) }
    override fun write(b: Int) = buffer.write(b)
    override fun write(b: ByteArray, off: Int, len: Int) = buffer.write(b, off, len)
    override fun close() {
        sink?.receive(buffer.toByteArray())
    }
}

@HideFromSwift
class PipedInputStream(private val size: Int = 8192) : InputStream() {
    private var source: PipedOutputStream? = null
    private var data: ByteArray = ByteArray(0)
    private var pos = 0
    private var closed = false
    fun connect(output: PipedOutputStream) { source = output }
    fun receive(bytes: ByteArray) {
        data = bytes
        pos = 0
        closed = true
    }
    override fun read(): Int {
        if (pos >= data.size) return -1
        return data[pos++].toInt() and 0xFF
    }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (pos >= data.size) return -1
        val n = minOf(len, data.size - pos)
        data.copyInto(b, off, pos, pos + n)
        pos += n
        return n
    }
    override fun close() {
        if (!closed) {
            runCatching { source?.close() }
        }
    }
}



