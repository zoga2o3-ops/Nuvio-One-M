package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicSearchQueueTest {
    private fun song(id: String, title: String) = Song(videoId = id, title = title, artist = "Someone", thumbnailUrl = null)

    @Test fun `a picked song plays alone, so similar ones follow and not the results`() {
        val picked = song("aaaaaaaaaaa", "First")
        assertEquals(listOf(picked), MusicFilters.searchQueue(listOf(song("bbbbbbbbbbb", "Second"), picked), picked))
    }

    @Test fun `a song autoplay can't grow from goes on through the results`() {
        val picked = song("navidrome:1", "First")
        val other = song("bbbbbbbbbbb", "Second")
        assertEquals(listOf(picked, other), MusicFilters.searchQueue(listOf(picked, other), picked))
    }
}
