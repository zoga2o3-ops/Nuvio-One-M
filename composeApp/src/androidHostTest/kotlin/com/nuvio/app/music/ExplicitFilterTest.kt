package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Test

class ExplicitFilterTest {

    private fun song(id: String, isExplicit: Boolean?) = Song(
        videoId = id,
        title = "Song $id",
        artist = "Artist",
        thumbnailUrl = null,
        isExplicit = isExplicit,
    )

    @Test
    fun filterOffKeepsEverySong() {
        val songs = listOf(song("a", true), song("b", false), song("c", null))
        assertEquals(songs, keepForExplicitFilter(songs, filterOn = false))
    }

    @Test
    fun filterOnDropsOnlySongsMarkedExplicit() {
        val songs = listOf(song("a", true), song("b", false), song("c", null))
        assertEquals(listOf("b", "c"), keepForExplicitFilter(songs, filterOn = true).map { it.videoId })
    }

    @Test
    fun songsWithNoExplicitFlagAreNotTreatedAsExplicit() {
        val songs = listOf(song("a", null), song("b", null))
        assertEquals(songs, keepForExplicitFilter(songs, filterOn = true))
    }
}
