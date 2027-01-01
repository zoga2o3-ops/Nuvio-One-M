package com.nuvio.app.remote

import com.nuvio.app.livetv.sports.FollowedTeam
import com.nuvio.app.livetv.sports.GameAlertPick
import com.nuvio.app.livetv.sports.GameState
import com.nuvio.app.livetv.sports.Side
import com.nuvio.app.livetv.sports.SportsEvent
import com.nuvio.app.livetv.sports.SportsFollows
import com.nuvio.app.livetv.sports.TeamInfo
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WatchGamesTest {
    private fun side(id: String, league: String, score: String?, home: Boolean) = Side(TeamInfo(league, id, id, id, id, null, null, null, null), score, null, false, home)
    private fun event(home: String?, away: String?, state: GameState = GameState.LIVE, league: String = "football/nfl", id: String = "g") =
        SportsEvent(id, league, 0L, true, state, "Away at Home", null, null, side("away", league, away, false), side("home", league, home, true))
    private val fan = SportsFollows(teams = listOf(FollowedTeam("football/nfl", "home", "Home", "HOM", null, null), FollowedTeam("basketball/nba", "home", "Home", "HOM", null, null)))
    private fun told(a: SportsEvent, b: SportsEvent, f: SportsFollows = fan) = whatScored(mapOf(a.id to a), listOf(b), f).map { it.kind to it.home }

    @Test fun aFollowedTeamScores() {
        assertEquals(listOf("goal" to true), told(event("0", "0"), event("7", "0")))
        assertEquals(emptyList(), told(event("0", "0"), event("0", "7")))
        // A score taken back is no goal.
        assertEquals(emptyList(), told(event("7", "0"), event("0", "0")))
    }
    @Test fun aChosenGameTellsBothTeams() {
        val f = SportsFollows(alertGames = listOf(GameAlertPick("g", "football/nfl", 0L)))
        assertEquals(listOf("goal" to false), told(event("0", "0"), event("0", "7"), f))
        assertEquals(emptyList(), told(event("0", "0", id = "x"), event("0", "7", id = "x"), f))
    }
    @Test fun theEndIsToldOnce() {
        assertEquals(listOf("final" to true), told(event("7", "0"), event("7", "0", GameState.POST)))
        assertEquals(emptyList(), told(event("7", "0", GameState.POST), event("7", "0", GameState.POST)))
    }
    @Test fun basketballOnlyTellsTheEnd() {
        assertEquals(emptyList(), told(event("80", "70", league = "basketball/nba"), event("82", "70", league = "basketball/nba")))
        assertEquals(listOf("final" to true), told(event("80", "70", league = "basketball/nba"), event("82", "70", GameState.POST, "basketball/nba")))
    }
    @Test fun nothingAboutAGameSeenForTheFirstTime() = assertEquals(emptyList(), whatScored(emptyMap(), listOf(event("7", "0")), fan))

    @Test fun theScorerHasToBeOfThisGoal() {
        assertTrue(WatchGames.near("61'", "62'")); assertTrue(WatchGames.near("45'+2'", "45'"))
        assertFalse(WatchGames.near("12'", "61'")); assertFalse(WatchGames.near("", null))
    }

    @Test fun aHeaderForEveryPieceOfSound() = assertContentEquals(
        byteArrayOf(0xFF.toByte(), 0xF1.toByte(), 0x4C, 0x80.toByte(), 0x0D, 0x7F, 0xFC.toByte()), AacPipe.adtsHeader(100, 48_000))

    private fun samples(vararg s: Int) = ByteBuffer.allocateDirect(s.size * 2).order(ByteOrder.nativeOrder()).apply { s.forEach { putShort(it.toShort()) }; flip() }
    private fun heard(b: ByteArray) = ByteBuffer.wrap(b).order(ByteOrder.nativeOrder()).asShortBuffer().let { s -> List(s.remaining()) { i -> s.get(i).toInt() } }
    @Test fun anySoundBecomesTwoChannels() {
        assertEquals(listOf(5, 5, 9, 9), heard(AacPipe.twoChannels(samples(5, 9), 1)))
        assertEquals(listOf(1, 2, 3, 4), heard(AacPipe.twoChannels(samples(1, 2, 3, 4), 2)))
        // In surround the commentary is in the middle: it has to be heard on both sides.
        assertEquals(listOf(700, 700), heard(AacPipe.twoChannels(samples(0, 0, 1000, 0, 0, 0), 6)))
        assertEquals(listOf(32767, 32767), heard(AacPipe.twoChannels(samples(32000, 32000, 32000, 0, 0, 0), 6)))
    }
}
