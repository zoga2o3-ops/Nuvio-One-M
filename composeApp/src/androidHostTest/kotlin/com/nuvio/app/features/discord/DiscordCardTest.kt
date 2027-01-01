package com.nuvio.app.features.discord

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DiscordCardTest {
    private val words = DiscordWords("Paused", "Live", "Get Nuvio One", "View on IMDb", "Watch on YouTube", "Join my watch party")
    private val frasier = DiscordItem(DiscordItem.Kind.TITLE, "Frasier", episode = "S2 E3", name = "The Matchmaker", start = 1_000, end = 2_000, id = "tt0106004", about = "https://www.imdb.com/title/tt0106004/", road = "Comedy road map · 2 of 9")
    private fun card(c: DiscordChoices = DiscordChoices(), item: DiscordItem = frasier, party: String? = null) = DiscordCard.activity(item, c, null, "1", party, words).toString()

    @Test fun firstLineAndEpisode() {
        assertTrue("\"name\":\"Frasier on Nuvio One\"" in card() && "S2 E3 · The Matchmaker" in card() && "Comedy road map · 2 of 9" in card())
        val quiet = card(DiscordChoices(line = "app", episode = "number", road = false, time = false, type = "play"))
        assertTrue("\"name\":\"Nuvio One\"" in quiet && "\"state\":\"S2 E3\"" in quiet && "\"type\":0" in quiet)
        assertFalse("Matchmaker" in quiet || "road map" in quiet || "timestamps" in quiet)
        assertFalse("\"state\"" in card(DiscordChoices(episode = "none")))
    }

    @Test fun buttons() {
        fun of(c: DiscordChoices, item: DiscordItem = frasier, party: String? = null) = DiscordCard.buttons(item, c, party, words).map { it.first }
        assertEquals(listOf("Get Nuvio One", "View on IMDb"), of(DiscordChoices()))
        assertEquals(listOf("Get Nuvio One"), of(DiscordChoices(button2 = "get")))
        assertEquals(emptyList(), of(DiscordChoices(button1 = "none", button2 = "none")))
        val party = DiscordChoices(button1 = "party", button2 = "none")
        assertEquals(emptyList(), of(party))
        assertEquals(emptyList(), of(party, party = "nuvio://party/ABC234"))
        assertEquals(listOf("Join my watch party"), of(party, party = "https://nuvio.tv/party/ABC234"))
        assertEquals(listOf("Watch on YouTube"), of(DiscordChoices(button1 = "none"), DiscordItem(DiscordItem.Kind.TUBE, "A video", about = "https://www.youtube.com/watch?v=x")))
    }

    @Test fun onlyPublicPicturesLeaveThePhone() {
        assertEquals("https://image.tmdb.org/t/p/w500/a.jpg", DiscordCard.publicPicture("https://image.tmdb.org/t/p/w500/a.jpg"))
        listOf("http://image.tmdb.org/a.jpg", "https://image.tmdb.org/a.jpg?key=1", "https://user:pass@image.tmdb.org/a.jpg", "https://image.tmdb.org@evil.example/a.jpg", "https://provider.example/a.jpg", "")
            .forEach { assertNull(DiscordCard.publicPicture(it), it) }
    }

    @Test fun hiddenTitlesAndBreak() {
        val c = DiscordChoices().hiding("tt0106004:2:3", "Frasier", true)
        assertTrue(c.hides("tt0106004:5:1", "x") && c.hides("tmdb:3452", "frasier"))
        assertFalse(c.hides("tt0113277", "Heat") || c.hiding("tmdb:3452", "Frasier", false).hides("tt0106004", "Frasier"))
        val rest = DiscordChoices(until = 5_000)
        assertFalse(rest.shows(DiscordItem.Kind.MUSIC, 4_999))
        assertTrue(rest.shows(DiscordItem.Kind.MUSIC, 5_000))
        assertEquals(c, DiscordChoices.decode(c.encode()))
    }

    @Test fun theNewestChoicesWin() {
        val old = DiscordChoices(line = "app", changed = 10)
        val new = DiscordChoices(line = "title", changed = 20)
        val saved = DiscordSync.join("", mapOf(1 to old, 2 to DiscordChoices()))
        assertEquals(setOf(1), DiscordSync.decode(saved).keys)
        assertEquals(saved, DiscordSync.join(saved, mapOf(1 to old)))
        assertEquals(saved, DiscordSync.join(saved, mapOf(1 to new.copy(same = false))))
        assertEquals(mapOf(1 to old), DiscordSync.newer(saved, mapOf(1 to DiscordChoices())))
        assertTrue(DiscordSync.newer(saved, mapOf(1 to new)).isEmpty() && DiscordSync.newer(saved, mapOf(1 to DiscordChoices(same = false))).isEmpty())
        assertEquals(new, DiscordSync.newer(DiscordSync.join(saved, mapOf(1 to new)), mapOf(1 to old))[1])
    }
}
