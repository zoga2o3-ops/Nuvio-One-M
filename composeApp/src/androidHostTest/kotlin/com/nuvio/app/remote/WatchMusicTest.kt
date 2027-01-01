package com.nuvio.app.remote

import com.nuvio.app.music.MusicPlayer
import com.nuvio.one.link.Sound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchMusicTest {
    private val sound = Sound("tv", 5, 15)
    private val song = com.nuvio.app.music.engine.data.model.Song("v1", "Song", "Artist", "https://example.com/cover.jpg")
    private val on = MusicPlayer.State(song = song, isPlaying = true, positionMs = 10_000, durationMs = 200_000)

    @Test fun `the watch gets the song and an id for its cover, never the address`() {
        val p = musicForWatch(on, "Phone", sound).play!!
        assertEquals(listOf("Song", "Artist", "music", "phone:v1"), listOf(p.title, p.sub, p.kind, p.art)); assertFalse(p.paused)
        assertNull(musicForWatch(MusicPlayer.State(), "Phone", sound).play)
    }

    @Test fun `it is only told what it can't work out`() {
        val a = musicForWatch(on, "Phone", sound)
        assertFalse(worthTelling(a, musicForWatch(on.copy(positionMs = 15_000), "Phone", sound), 5_000))
        assertTrue(worthTelling(a, musicForWatch(on.copy(positionMs = 90_000), "Phone", sound), 5_000))
        assertTrue(worthTelling(a, musicForWatch(on.copy(isPlaying = false), "Phone", sound), 0))
        assertTrue(worthTelling(a, musicForWatch(on, "Phone", sound.copy(level = 6)), 0))
        assertTrue(worthTelling(null, musicForWatch(on, "Phone", sound), 0))
    }

    @Test fun `the watch hears about a start, a new song and the end, not about songs while it is quiet`() {
        val playing = beatOf(on); val paused = beatOf(on.copy(isPlaying = false))
        assertTrue(worthAnnouncing(null, playing)); assertFalse(worthAnnouncing(null, paused)); assertFalse(worthAnnouncing(null, beatOf(MusicPlayer.State())))
        assertTrue(worthAnnouncing(playing, paused)); assertTrue(worthAnnouncing(playing, beatOf(on.copy(song = song.copy(videoId = "v2")))))
        assertTrue(worthAnnouncing(playing, beatOf(MusicPlayer.State())))
        assertFalse(worthAnnouncing(paused, paused.copy(song = "v2")))
        assertEquals("loading the next song is not a pause", playing, beatOf(on.copy(isPlaying = false, isBuffering = true)))
    }

    @org.junit.Test
    fun aCoverIsSentWithoutItsBars() {
        val none = { _: Int, _: Boolean -> false }
        org.junit.Assert.assertEquals(480, coverSide(480, 480, none))
        org.junit.Assert.assertEquals(360, coverSide(640, 360, none))
        org.junit.Assert.assertEquals("a wide picture in a 4:3 one", 270, coverSide(480, 360, none))
        org.junit.Assert.assertEquals("a frame all around", 400, coverSide(480, 480) { at, _ -> at < 40 || at >= 440 })
        org.junit.Assert.assertEquals("never less than half", 240, coverSide(480, 480) { _, _ -> true })
    }
}
