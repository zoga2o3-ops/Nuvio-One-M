package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35], application = android.app.Application::class)
class MusicSongFilesTest {
    private fun file(id: String, extension: String = "m4a", uri: String = "content://media/$id.$extension") =
        MusicSongFile(Song(id, "Title $id", "Artist", null, "3:20"), uri, extension, 5_000_000, "Music/Nuvio One")

    @Test
    fun theListComesBackAfterTheAppWasClosed() {
        val list = MusicSongFileList(listOf(file("a"), file("a", "mp3"), file("b")), setOf("c", "d"))
        assertEquals(list, MusicSongFileList.read(list.write()))
    }

    @Test
    fun aDamagedListIsAnEmptyOne() {
        assertEquals(MusicSongFileList(), MusicSongFileList.read("{oops"))
        assertEquals(MusicSongFileList(), MusicSongFileList.read(null))
    }

    @Test
    fun aNewFileTakesThePlaceOfTheOneInTheSameFormat() {
        val list = MusicSongFileList(listOf(file("a"), file("a", "mp3")), setOf("a")).with(file("a", uri = "content://new"))
        assertEquals(setOf("content://new", "content://media/a.mp3"), list.files.map { it.uri }.toSet())
        assertTrue(list.wanted.isEmpty())
    }

    @Test
    fun deletingASongTakesAllItsFiles() {
        val list = MusicSongFileList(listOf(file("a"), file("a", "mp3"), file("b")), setOf("a")).without("a")
        assertEquals(MusicSongFileList(listOf(file("b"))), list)
    }

    @Test
    fun filesInTheMusicFolderAreNotCountedAsTheAppsOwnStore() {
        val entries = MusicStorageMath.entries(downloadedBytes = 100, folderBytes = 50, others = emptyMap(), storedBytes = 30)
        assertEquals(20, entries.first { it.kind == MusicStorageKind.STREAM }.bytes)
        assertEquals(100, entries.first { it.kind == MusicStorageKind.DOWNLOADS }.bytes)
    }
}
