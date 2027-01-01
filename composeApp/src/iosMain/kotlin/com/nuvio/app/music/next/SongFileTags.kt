package com.nuvio.app.music.next
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/** What a saved song file says about itself, so other players can list it. */
internal class SongTags(
    val title: String,
    val artist: String?,
    val album: String?,
    /** JPEG bytes. */
    val cover: ByteArray?,
)

/** What a file really is, whatever its server called it. */
internal enum class SongContainer(val extension: String, val mimeType: String) {
    MP4("m4a", "audio/mp4"),
    MP3("mp3", "audio/mpeg"),
    FLAC("flac", "audio/flac"),
    WEBM("webm", "audio/webm"),
    OGG("ogg", "audio/ogg"),
    WAV("wav", "audio/x-wav"),
    /** Raw AAC, which has no place for a length or tags. */
    ADTS("aac", "audio/aac"),
}

/** Writes the title, artist, album and cover into M4A and MP3 files. */
internal object SongFileTags {
    fun containerOf(file: File): SongContainer? {
        val head = ByteArray(12)
        val read = file.inputStream().use { it.read(head) }
        if (read < head.size) return null
        fun at(offset: Int, text: String) = text.indices.all { head[offset + it] == text[it].code.toByte() }
        val first = head[0].toInt() and 0xFF
        val second = head[1].toInt() and 0xFF
        return when {
            at(4, "ftyp") -> SongContainer.MP4
            at(0, "ID3") -> SongContainer.MP3
            at(0, "fLaC") -> SongContainer.FLAC
            at(0, "OggS") -> SongContainer.OGG
            at(0, "RIFF") && at(8, "WAVE") -> SongContainer.WAV
            first == 0x1A && second == 0x45 -> SongContainer.WEBM
            // The same start as MP3, with the two layer bits at zero.
            first == 0xFF && second and 0xF6 == 0xF0 -> SongContainer.ADTS
            first == 0xFF && second and 0xE0 == 0xE0 -> SongContainer.MP3
            else -> null
        }
    }

    // ---------------------------------------------------------------- MP4

    private class Atom(val type: String, val start: Long, val size: Long, val header: Int)

    private fun atoms(file: RandomAccessFile): List<Atom> {
        val found = mutableListOf<Atom>()
        var at = 0L
        val end = file.length()
        while (at + 8 <= end) {
            file.seek(at)
            var size = file.readInt().toLong() and 0xFFFFFFFFL
            val name = ByteArray(4).also(file::readFully)
            var header = 8
            if (size == 1L) { size = file.readLong(); header = 16 }
            if (size == 0L) size = end - at
            require(size >= header && at + size <= end) { "broken MP4" }
            found += Atom(musicDecode(name, Charsets.ISO_8859_1), at, size, header)
            at += size
        }
        return found
    }

    /** Written in pieces, as for streaming. Many players show no length for such a file, or skip it. */
    fun isFragmented(file: File): Boolean =
        RandomAccessFile(file, "r").use { open -> atoms(open).any { it.type == "moof" } }

    /**
     * Puts [tags] in the file's index. The new index goes to the end and the old one is marked as
     * free space, so the sound itself stays where the index says it is.
     */
    fun writeMp4(file: File, tags: SongTags) {
        RandomAccessFile(file, "rw").use { open ->
            val all = atoms(open)
            val moov = all.firstOrNull { it.type == "moov" } ?: error("no index in this MP4")
            require(moov.header == 8 && moov.size < MAX_INDEX) { "unexpected MP4 index" }
            val body = ByteArray((moov.size - moov.header).toInt())
            open.seek(moov.start + moov.header)
            open.readFully(body)
            val index = atom("moov", withoutTags(body) + atom("udta", metadata(tags)))
            // An atom that runs to the end of the file needs its real size before anything follows it.
            val last = all.last()
            open.seek(last.start)
            if (last !== moov && open.readInt() == 0) {
                require(last.size <= Int.MAX_VALUE) { "too large" }
                open.seek(last.start)
                open.writeInt(last.size.toInt())
            }
            if (last === moov) {
                open.setLength(moov.start)
            }
            val at = open.length()
            open.seek(at)
            open.write(index)
            // Last, so a file cut short here still has its old index.
            if (last !== moov) {
                open.seek(moov.start + 4)
                open.write("free".toByteArray(Charsets.ISO_8859_1))
            }
        }
    }

    private fun withoutTags(moov: ByteArray): ByteArray {
        val kept = ByteArrayOutputStream()
        val read = ByteBuffer.wrap(moov)
        var at = 0
        while (at + 8 <= moov.size) {
            val size = read.getInt(at)
            require(size >= 8 && at + size <= moov.size) { "broken MP4 index" }
            if (musicDecode(moov, Charsets.ISO_8859_1, at + 4, 4) != "udta") kept.write(moov, at, size)
            at += size
        }
        return kept.toByteArray()
    }

    private fun metadata(tags: SongTags): ByteArray {
        val entries = ByteArrayOutputStream()
        fun text(name: String, value: String?) {
            if (!value.isNullOrBlank()) entries.write(atom(name, data(1, value.trim().toByteArray(Charsets.UTF_8))))
        }
        text("\u00A9nam", tags.title)
        text("\u00A9ART", tags.artist)
        text("aART", tags.artist)
        text("\u00A9alb", tags.album)
        tags.cover?.let { entries.write(atom("covr", data(13, it))) }
        val handler = ByteArray(8) + "mdirappl".toByteArray(Charsets.ISO_8859_1) + ByteArray(9)
        return atom("meta", ByteArray(4) + atom("hdlr", handler) + atom("ilst", entries.toByteArray()))
    }

    private fun data(kind: Int, value: ByteArray) = atom("data", int(kind) + int(0) + value)

    private fun atom(name: String, body: ByteArray) =
        int(body.size + 8) + name.toByteArray(Charsets.ISO_8859_1) + body

    private fun int(value: Int): ByteArray = ByteBuffer.allocate(4).putInt(value).array()

    private const val MAX_INDEX = 32L * 1024 * 1024

    // ---------------------------------------------------------------- MP3

    /** Writes [source] to [target] with [tags] in front, in place of any tags it began with. */
    fun writeMp3(source: File, target: File, tags: SongTags) {
        val frames = ByteArrayOutputStream()
        fun text(name: String, value: String?) {
            // UTF-16 with its byte order mark: the one encoding every ID3v2.3 reader knows for all languages.
            if (!value.isNullOrBlank()) frames.write(frame(name, byteArrayOf(1) + value.trim().toByteArray(Charsets.UTF_16)))
        }
        text("TIT2", tags.title)
        text("TPE1", tags.artist)
        text("TPE2", tags.artist)
        text("TALB", tags.album)
        tags.cover?.let {
            val start = byteArrayOf(0) + "image/jpeg".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(0, 3, 0)
            frames.write(frame("APIC", start + it))
        }
        val body = frames.toByteArray()
        source.inputStream().buffered().use { input ->
            var skip = 0L
            val head = ByteArray(10)
            input.mark(10)
            var read = 0
            while (read < 10) { val n = input.read(head, read, 10 - read); if (n < 0) break; read += n }
            if (read == 10 && musicDecode(head, Charsets.ISO_8859_1, 0, 3) == "ID3") {
                skip = (6..9).fold(0L) { size, i -> (size shl 7) or (head[i].toLong() and 0x7F) }
                if (head[5].toInt() and 0x10 != 0) skip += 10
            } else {
                input.reset()
            }
            while (skip > 0) { val n = input.skip(skip); if (n <= 0) break; skip -= n }
            target.outputStream().buffered().use { output ->
                output.write("ID3".toByteArray(Charsets.ISO_8859_1))
                output.write(byteArrayOf(3, 0, 0))
                for (shift in intArrayOf(21, 14, 7, 0)) output.write((body.size shr shift) and 0x7F)
                output.write(body)
                input.copyTo(output)
            }
        }
    }

    private fun frame(name: String, body: ByteArray) =
        name.toByteArray(Charsets.ISO_8859_1) + int(body.size) + byteArrayOf(0, 0) + body
}
