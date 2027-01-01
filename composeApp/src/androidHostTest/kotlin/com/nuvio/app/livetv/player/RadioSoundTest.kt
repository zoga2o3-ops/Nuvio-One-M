package com.nuvio.app.livetv.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class RadioSoundTest {
    @Test fun `reads the lines stations send`() {
        assertEquals(RadioSong("Low Tide", "Marlow & the Keys"), RadioSound.parse("Marlow & the Keys - Low Tide"))
        assertEquals(RadioSong("Low Tide - Live", "Marlow"), RadioSound.parse(" Marlow \u2013 Low Tide - Live "))
        assertEquals(RadioSong("Low Tide", "Marlow"), RadioSound.parse("Marlow - text=\"Low Tide\" song_spot=\"M\" MediaBaseId=\"0\""))
        assertEquals(RadioSong("The Evening Show"), RadioSound.parse("The Evening Show"))
        assertEquals(RadioSong("Up-Tempo", "T-Bird"), RadioSound.parse("T-Bird - Up-Tempo"))
    }
    @Test fun `lines without a song are no song`() {
        listOf(null, "", " - ", "-", "https://example.com/a", "Advertisement", "Marlow - text=\"\" song_spot=\"T\"").forEach { assertNull(it, RadioSound.parse(it)) }
    }
    @Test fun `only sound without any picture is radio`() {
        fun group(mime: String) = Tracks.Group(TrackGroup(Format.Builder().setSampleMimeType(mime).build()), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true))
        assertTrue(RadioSound.soundOnly(Tracks(listOf(group("audio/mpeg")))))
        assertFalse(RadioSound.soundOnly(Tracks(listOf(group("audio/mpeg"), group("video/avc")))))
        assertFalse(RadioSound.soundOnly(Tracks.EMPTY))
    }
    @Test fun `finds the station's own picture`() {
        assertEquals("https://a.example/x/512.png", RadioSound.pictureIn("https://a.example/x/512.png"))
        assertEquals("http://a.example/c.jpg?w=1", RadioSound.pictureIn("A - text=\"B\" artworkURL=\"http://a.example/c.jpg?w=1\" x=\"1\""))
        assertNull(RadioSound.pictureIn("https://a.example/station"))
    }
    @Test fun `takes the cover of the same song by the same artist`() {
        fun one(track: String, artist: String, n: Int) = """{"trackName":"$track","artistName":"$artist","artworkUrl100":"https://a.example/$n/100x100bb.jpg"}"""
        val answer = """{"results":[${one("Low Tide", "Somebody Else", 1)},${one("Low Tides", "Marlow", 2)},${one("Low Tide (Remastered)", "Marlow & the Keys", 3)}]}"""
        assertEquals("https://a.example/3/600x600bb.jpg", RadioCovers.match(answer, RadioSong("Low Tide [Radio Edit]", "Marlow feat. Ana")))
        assertNull(RadioCovers.match(answer, RadioSong("High Tide", "Marlow")))
        assertNull(RadioCovers.match("{}", RadioSong("Low Tide", "Marlow")))
    }
}
