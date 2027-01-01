package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.platform.LiveTvSeries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnChannelGroupTest {
    private val id = "nuvio_one_247"
    private val group = "$id::Nuvio One 24/7"
    private fun move(names: List<String>, hidden: Set<String> = emptySet(), locked: Set<String> = emptySet(), order: List<String> = emptyList()) =
        OwnChannelGroup.move(names, id, group, hidden, locked, order)

    @Test
    fun everyChannelIsWrittenIntoTheSameGroup() {
        val text = "#EXTM3U\n" + LiveTvSeries.entryText("Ghost Hours", null, "http://a/1") + LiveTvSeries.entryText("Space \"Nights\"", null, "http://a/2")
        val entries = M3uParser.parse(text.lineSequence()) { true }.entries
        assertEquals(listOf("Ghost Hours", "Space \"Nights\""), entries.map { it.name })
        assertEquals(setOf("Nuvio One 24/7"), entries.map { it.group }.toSet())
    }

    @Test
    fun aHiddenChannelStaysHiddenByItself() {
        val moved = move(listOf("Ghost Hours", "Space Nights", "Cooking"), hidden = setOf("$id::Ghost Hours", "Cooking", "News"))
        assertEquals(setOf("$id||Ghost Hours", "$id||Cooking"), moved.hide)
        assertFalse(moved.lock)
    }

    @Test
    fun aLockedChannelLocksTheGroup() = assertTrue(move(listOf("Ghost Hours", "Space Nights"), locked = setOf("$id::Space Nights")).lock)

    @Test
    fun theGroupTakesThePlaceOfTheFirstOldOne() {
        assertEquals(
            listOf("News", group, "Sports"),
            move(listOf("Ghost Hours", "Space Nights"), order = listOf("News", "$id::Space Nights", "Sports", "$id::Ghost Hours")).order,
        )
        assertNull(move(listOf("Ghost Hours"), order = listOf("News", "Sports")).order)
    }
}
