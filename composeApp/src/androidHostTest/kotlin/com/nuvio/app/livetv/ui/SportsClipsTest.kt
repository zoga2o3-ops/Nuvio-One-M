package com.nuvio.app.livetv.ui

import com.nuvio.app.livetv.sports.SportsVideo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class SportsClipsTest {
    private fun video(id: String, url: String, source: String) = SportsVideo(id, "Game", SportsVideo.Kind.HIGHLIGHTS, source, 90, url)

    @Test fun `a video from OneTube says so, also from a list saved before`() {
        assertEquals("OneTube", video("yt:1", "https://www.youtube.com/watch?v=abcdefghijk", "YouTube").shownSource)
        assertEquals("ESPN", video("e:1", "https://media.example/clip.m3u8", "ESPN").shownSource)
    }

    @Test fun `a second press while one is being looked up does nothing`() = runTest {
        val gate = CompletableDeferred<Boolean>(); val asked = mutableListOf<String>()
        val clips = ClipPlayer(this) { asked += it.id; gate.await() }
        clips.play(video("a", "https://media.example/a.m3u8", "ESPN")); clips.play(video("b", "https://media.example/b.m3u8", "ESPN"))
        advanceUntilIdle()
        assertEquals("a", clips.opening)
        gate.complete(true); advanceUntilIdle()
        assertNull(clips.opening); assertEquals(listOf("a"), asked)
    }
}
