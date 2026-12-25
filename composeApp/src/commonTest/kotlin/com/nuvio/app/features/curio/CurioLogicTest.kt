package com.nuvio.app.features.curio

import com.nuvio.app.features.curio.engine.CurioHistoryReader
import com.nuvio.app.features.curio.engine.CurioRating
import com.nuvio.app.features.curio.engine.TitleKind
import com.nuvio.app.features.watched.WatchedItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CurioLogicTest {

    @Test
    fun reactionsReplaceEachOtherAndHidingClearsLoveAndLike() {
        val loved = CurioReactions().withReaction("movie:a", CurioReaction.Loved)
        assertTrue("movie:a" in loved.loved)
        val liked = loved.withReaction("movie:a", CurioReaction.Liked)
        assertFalse("movie:a" in liked.loved)
        assertTrue("movie:a" in liked.liked)
        val hidden = liked.withReaction("movie:a", CurioReaction.Hidden)
        assertTrue("movie:a" in hidden.hidden)
        assertFalse("movie:a" in hidden.liked)
        val cleared = hidden.withReaction("movie:a", CurioReaction.Cleared)
        assertFalse("movie:a" in cleared.hidden)
    }

    @Test
    fun curioKindMapsMoviesAndSeriesLikeTheTvApp() {
        assertEquals(CurioKind.Movie, curioKindOf("movie"))
        assertEquals(CurioKind.Movie, curioKindOf("film"))
        assertEquals(CurioKind.Series, curioKindOf("series"))
        assertEquals(CurioKind.Series, curioKindOf("anime"))
        assertNull(curioKindOf("channel"))
    }

    @Test
    fun levelsGetCostlierAndTheTitleLadderFollowsTheLevel() {
        assertEquals(0L, CurioLevels.xpToReach(1))
        assertTrue(CurioLevels.xpToReach(3) > CurioLevels.xpToReach(2))
        assertEquals(1, CurioLevels.levelFor(0L))
        assertEquals(curioLevelTitleIndex(1), 0)
        assertEquals(curioLevelTitleIndex(10), 3)
    }

    @Test
    fun ratingsKeepTheTimeTheyWereGivenAndLoseItWhenCleared() {
        val rated = CurioStoredState(liked = listOf("movie:tt0000001")).withRating("movie:tt0000002", CurioReaction.Loved, at = 500L)
        assertEquals(500L, rated.ratedAt?.get("movie:tt0000002"))
        val raw = rated.rawRatings(nowMs = 9_000L).associateBy { it.key }
        assertEquals(CurioRating.Loved, raw.getValue("movie:tt0000002").rating)
        // One from before times were kept is as old as the day they started.
        assertEquals(500L, raw.getValue("movie:tt0000001").ratedAtMs)
        val cleared = rated.withRating("movie:tt0000002", CurioReaction.Cleared, at = 600L)
        assertFalse("movie:tt0000002" in cleared.ratedAt.orEmpty())
        assertTrue(cleared.loved.isEmpty())
    }

    @Test
    fun ratingsSavedByAnOlderVersionStillLoad() {
        val state = CurioStateCodec.decode("""{"dismissed":["movie:a"],"loved":["series:b"],"mood":"cozy"}""")
        assertEquals(listOf("series:b"), state.loved)
        assertEquals(CurioMood.Cozy, state.mood())
        assertNull(state.traktQueue)
    }

    @Test
    fun everyAddonsNameForASeriesGivesTheSameKey() {
        assertEquals("series:tt1234567", curioKeyFor("tv", " TT1234567 "))
        assertEquals("series:tt1234567", curioKeyFor("anime", "tt1234567:1:2"))
        assertEquals("movie:tmdb:603", curioKeyFor("movie", "tmdb:603"))
    }

    @Test
    fun watchedMarksCountAsHistoryWithNoPlaybackProgress() {
        fun mark(id: String, type: String, season: Int? = null, episode: Int? = null) =
            WatchedItem(id = id, type = type, name = id, season = season, episode = episode, markedAtEpochMs = 1L)
        val rows = CurioHistoryReader.historyOf(
            progress = emptyList(),
            watched = listOf(
                mark("tt0000001", "movie"),
                mark("tt0000002", "series", 1, 1),
                mark("tt0000002", "series", 1, 2),
                mark("tt0000002", "series", 1, 2),
                mark("tt0000003", "series"),
                mark("channel", "channel"),
            ),
            nowMs = 1_800_000_000_000L,
        ).associateBy { it.id }
        assertEquals(setOf("tt0000001", "tt0000002", "tt0000003"), rows.keys)
        assertEquals(TitleKind.Movie, rows.getValue("tt0000001").kind)
        assertEquals(2, rows.getValue("tt0000002").episodes)
        assertTrue(rows.values.all { it.progress == 1f })
    }

    @Test
    fun fullyWatchedSeriesKeysGiveTheShowsId() {
        assertEquals(setOf("tt1", "tmdb:5"), curioSeriesIdsOf(setOf("series:tt1:-1:-1", "series:tmdb:5:-1:-1")))
    }
}
