package com.nuvio.app.music

import android.app.Application
import androidx.media3.common.Metadata
import androidx.media3.extractor.metadata.id3.Id3Decoder
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, manifest = Config.NONE)
class SongFileTagsTest {
    private val cover = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)
    private val tags = SongTags("Na\u00EFve \u590F", "Ada", "First Light", cover)

    private fun atom(name: String, body: ByteArray) =
        ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(name.toByteArray(Charsets.ISO_8859_1)).put(body).array()

    private fun file(bytes: ByteArray) = File.createTempFile("tags", ".bin").apply { deleteOnExit(); writeBytes(bytes) }

    private val ftyp = atom("ftyp", "M4A \u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1))
    private val sound = atom("mdat", ByteArray(50) { it.toByte() })
    private val index = atom("mvhd", ByteArray(12)) + atom("trak", ByteArray(20) { 7 }) + atom("udta", ByteArray(6))

    /** Every atom in the file, by name, checking that the sizes add up. */
    private fun top(file: File): List<Pair<String, Pair<Long, ByteArray>>> = RandomAccessFile(file, "r").use { open ->
        buildList {
            while (open.filePointer < open.length()) {
                val start = open.filePointer
                val size = open.readInt()
                val name = ByteArray(4).also(open::readFully)
                add(String(name, Charsets.ISO_8859_1) to (start to ByteArray(size - 8).also(open::readFully)))
            }
        }
    }

    private fun assertTagged(moov: ByteArray) {
        val text = String(moov, Charsets.ISO_8859_1)
        assertTrue("trak" in text && "ilst" in text && "covr" in text)
        assertEquals(1, Regex("udta").findAll(text).count())
        assertTrue(String(moov, Charsets.UTF_8).contains(tags.title))
        assertTrue(text.contains(String(cover, Charsets.ISO_8859_1)))
    }

    @Test
    fun theSoundStaysWhereItWasWhenTheIndexComesFirst() {
        val made = file(ftyp + atom("moov", index) + sound)
        val before = top(made).first { it.first == "mdat" }.second
        SongFileTags.writeMp4(made, tags)
        val after = top(made)
        assertEquals(listOf("ftyp", "free", "mdat", "moov"), after.map { it.first })
        assertEquals(before.first, after[2].second.first)
        assertContentEquals(before.second, after[2].second.second)
        assertTagged(after[3].second.second)
    }

    @Test
    fun anIndexAtTheEndIsReplaced() {
        val made = file(ftyp + sound + atom("moov", index))
        SongFileTags.writeMp4(made, tags)
        val after = top(made)
        assertEquals(listOf("ftyp", "mdat", "moov"), after.map { it.first })
        assertTagged(after[2].second.second)
    }

    @Test
    fun anMp3GetsOneSetOfTags() {
        val music = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0) + ByteArray(40) { 9 }
        val first = file(ByteArray(0))
        SongFileTags.writeMp3(file(music), first, SongTags("Old", null, null, null))
        val made = file(ByteArray(0))
        SongFileTags.writeMp3(first, made, tags)
        val bytes = made.readBytes()
        val read: Metadata = Id3Decoder().decode(bytes, bytes.size)!!
        val all = (0 until read.length()).joinToString { read.get(it).toString() }
        assertTrue(tags.title in all && "Ada" in all && "First Light" in all && "Old" !in all, all)
        assertContentEquals(music, bytes.copyOfRange(bytes.size - music.size, bytes.size))
        val size = (6..9).fold(0) { sum, i -> (sum shl 7) or bytes[i].toInt() }
        assertEquals(bytes.size, 10 + size + music.size)
        assertEquals(SongContainer.MP3, SongFileTags.containerOf(made))
    }

    @Test
    fun aFileIsKnownByWhatItIs() {
        fun kind(vararg start: Int) = SongFileTags.containerOf(file(ByteArray(16) { (start.getOrNull(it) ?: 0).toByte() }))
        assertEquals(SongContainer.WEBM, kind(0x1A, 0x45, 0xDF, 0xA3))
        assertEquals(SongContainer.FLAC, kind(0x66, 0x4C, 0x61, 0x43))
        assertEquals(SongContainer.ADTS, kind(0xFF, 0xF1))
        assertEquals(SongContainer.MP3, kind(0xFF, 0xFB))
        assertEquals(SongContainer.MP4, SongFileTags.containerOf(file(ftyp)))
        assertEquals(null, kind(1, 2))
    }

    @Test
    fun onlyWhatOtherAppsSkipIsConverted() {
        assertTrue(MusicExporter.needsConverting(SongContainer.MP4, "audio/opus"))
        assertTrue(MusicExporter.needsConverting(SongContainer.WEBM, "audio/opus"))
        assertFalse(MusicExporter.needsConverting(SongContainer.MP4, "audio/mp4a-latm"))
        assertFalse(MusicExporter.needsConverting(SongContainer.FLAC, "audio/flac"))
    }

    @Test
    fun piecesAreNoticed() {
        assertTrue(SongFileTags.isFragmented(file(ftyp + atom("moov", index) + atom("moof", ByteArray(4)) + sound)))
        assertFalse(SongFileTags.isFragmented(file(ftyp + atom("moov", index) + sound)))
    }

    @Test
    fun theFolderIsFoundOnThePhoneAndOnACard() {
        assertEquals("/storage/emulated/0/Music/a.m4a", MusicExporter.pathOf("primary:Music/a.m4a", "/storage/emulated/0"))
        assertEquals("/storage/12AB-34CD/Songs/a.mp3", MusicExporter.pathOf("12AB-34CD:Songs/a.mp3", "/storage/emulated/0"))
        assertEquals(null, MusicExporter.pathOf("1234", "/storage/emulated/0"))
    }
}
