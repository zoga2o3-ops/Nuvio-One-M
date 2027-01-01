package com.nuvio.app.livetv.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaylistFilePickTest {
    private val dir = createTempDirectory("m3ufile").toFile()
    private val target = File(dir, "playlist_uploads/a-1.m3u")
    private val list = "#EXTM3U\n#EXTINF:-1 group-title=\"News\",One\nhttp://example.com/1.ts\n"

    @AfterTest fun clean() { dir.deleteRecursively() }

    private fun kept() = GZIPInputStream(target.inputStream()).use { it.readBytes().decodeToString() }
    private fun zip(text: String) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(text.encodeToByteArray()) } }.toByteArray()

    @Test fun plainFileIsKeptZipped() {
        assertTrue(PlaylistFilePick.keep(list.byteInputStream(), target))
        assertEquals(list, kept())
    }

    @Test fun zippedFileIsKeptAsItIs() {
        assertTrue(PlaylistFilePick.keep(zip(list).inputStream(), target))
        assertEquals(list, kept())
    }

    @Test fun aNewerFileTakesThePlaceOfTheOldOne() {
        PlaylistFilePick.keep(list.byteInputStream(), target)
        val newer = list.replace("One", "Two")
        assertTrue(PlaylistFilePick.keep(newer.byteInputStream(), target))
        assertEquals(newer, kept())
    }

    @Test fun otherFilesAreTurnedAwayAndTheGoodOneStays() {
        PlaylistFilePick.keep(list.byteInputStream(), target)
        assertFalse(PlaylistFilePick.keep("<html></html>".byteInputStream(), target))
        assertFalse(PlaylistFilePick.keep(ByteArray(0).inputStream(), target))
        assertEquals(list, kept())
        assertEquals(listOf("a-1.m3u"), target.parentFile!!.list()!!.toList())
    }

    @Test fun addressAndName() {
        assertTrue(PlaylistUploads.isUpload("upload:a-1"))
        assertFalse(PlaylistUploads.isUpload("http://example.com/upload:a"))
        assertEquals("a-1", PlaylistUploads.idOf("upload:../a-1"))
        assertEquals("My list", PlaylistUploads.nameFrom("My list.m3u8"))
        assertEquals("tv", PlaylistUploads.nameFrom("tv.M3U.gz"))
    }
}
