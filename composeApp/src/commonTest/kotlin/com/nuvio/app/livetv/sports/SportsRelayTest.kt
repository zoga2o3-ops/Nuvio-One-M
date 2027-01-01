package com.nuvio.app.livetv.sports

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SportsRelayTest {
    private val asked = mutableListOf<String>()
    private var answer = 200 to "{}"
    private val relay = SportsRelay { asked += it; answer }
    private val page = "https://site.api.espn.com/apis/site/v2/sports/football/nfl/scoreboard?dates=20261231&limit=1000"

    @Test fun keepsAnAnswerAndPassesTheWholeAddress() = runBlocking {
        assertEquals("{}", relay.page(page, 1_000))
        assertEquals("{}", relay.page(page, 60_000))
        assertEquals(1, asked.size)
        assertEquals("/apis/site/v2/sports/football/nfl/scoreboard%3Fdates%3D20261231%26limit%3D1000", asked[0].substringAfter("?p="))
        assertNull(relay.page("https://example.com/x", 1_000))
    }

    @Test fun restsWhenToldToAndStopsAtTheDaysLimit() = runBlocking {
        answer = 429 to ""
        assertNull(relay.page(page, 0))
        assertNull(relay.page(page, 60_000))
        assertEquals(1, asked.size)
        answer = 200 to "{}"
        repeat(1_000) { relay.page("$page&x=$it", 2 * 3_600_000L) }
        assertEquals(SportsRelay.A_DAY, asked.size)
    }
}
