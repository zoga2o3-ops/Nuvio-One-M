package com.nuvio.app.music

import androidx.compose.ui.state.ToggleableState
import com.nuvio.app.music.engine.data.model.Song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35], application = android.app.Application::class)
class MusicDownloadBatchTest {
    private fun song(id: String, length: String? = "3:20") = Song(id, "Title $id", "Artist", null, length)

    @Test
    fun theQueueComesBackAfterTheAppWasClosed() {
        val queue = MusicDownloadQueue().wait(listOf(song("a"), song("b"), song("c", null))).fail(song("b"))
        val back = MusicDownloadQueue.read(queue.write())
        assertEquals(listOf("a", "c"), back.waiting.keys.toList())
        assertEquals(listOf("b"), back.failed.keys.toList())
        assertEquals(song("c", null), back.waiting["c"])
    }

    @Test
    fun aDamagedQueueIsAnEmptyOne() {
        assertEquals(MusicDownloadQueue(), MusicDownloadQueue.read("{oops"))
        assertEquals(MusicDownloadQueue(), MusicDownloadQueue.read(null))
    }

    @Test
    fun askingAgainTakesASongOffTheFailedList() {
        val queue = MusicDownloadQueue().fail(song("a")).wait(listOf(song("a")))
        assertTrue(queue.failed.isEmpty() && "a" in queue.waiting)
        assertEquals(MusicDownloadQueue(), queue.drop(listOf("a")))
    }

    @Test
    fun songsThatAreHereOrOnTheirWayCannotBePicked() {
        val state = MusicDownloadsState(starting = mapOf("s" to song("s")))
        val status = mapOf("c" to MusicDownloadStatus.COMPLETE, "f" to MusicDownloadStatus.FAILED)
        assertFalse(MusicPick.canPick(song("s"), state, status))
        assertFalse(MusicPick.canPick(song("c"), state, status))
        assertTrue(MusicPick.canPick(song("f"), state, status))
        assertTrue(MusicPick.canPick(song("n"), state, status))
    }

    @Test
    fun aPlaylistIsPickedWholeOrNotAtAll() {
        val songs = listOf(song("a"), song("b"))
        val some = mapOf("a" to songs[0])
        assertEquals(ToggleableState.Indeterminate, MusicPick.state(some, songs))
        val all = MusicPick.toggleAll(some, songs)
        assertEquals(ToggleableState.On, MusicPick.state(all, songs))
        assertTrue(MusicPick.toggleAll(all, songs).isEmpty())
    }

    @Test
    fun theSizeIsAGuessFromTheLengths() {
        assertEquals(225, MusicPick.seconds("3:45"))
        assertEquals(0, MusicPick.seconds("live"))
        assertEquals(200L * 2 * 192 * 1000 / 8, MusicPick.bytes(listOf(song("a"), song("b", null)), 192))
        assertNull(MusicPick.bytes(listOf(song("a", null)), 192))
    }

    @Test
    fun aShortSwipeShowsDeleteAndALongOneDeletes() {
        assertEquals(MusicSwipeEnd.CLOSED, musicSwipeEnd(-20f, 1000f, 200f))
        assertEquals(MusicSwipeEnd.OPEN, musicSwipeEnd(-150f, 1000f, 200f))
        assertEquals(MusicSwipeEnd.DELETE, musicSwipeEnd(-600f, 1000f, 200f))
    }
}
