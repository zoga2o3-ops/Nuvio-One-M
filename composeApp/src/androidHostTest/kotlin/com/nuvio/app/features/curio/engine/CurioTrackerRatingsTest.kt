package com.nuvio.app.features.curio.engine

import com.nuvio.app.features.tracking.TrackingMediaKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** How a Curio title key becomes the reference the other trackers rate against. */
class CurioTrackerRatingsTest {

    @Test
    fun anImdbMovieKeyBecomesAMovieReferenceWithThatId() {
        val media = assertNotNull(curioRatingTarget("movie:tt0133093"))
        assertEquals(TrackingMediaKind.MOVIE, media.kind)
        assertEquals("tt0133093", media.ids.imdb)
    }

    @Test
    fun aTmdbSeriesKeyBecomesAShowReferenceWithTheTmdbId() {
        val media = assertNotNull(curioRatingTarget("series:tmdb:1396"))
        assertEquals(TrackingMediaKind.SHOW, media.kind)
        assertEquals(1396L, media.ids.tmdb)
    }

    @Test
    fun aKeyWithNoUsableIdGivesNothingToSend() {
        assertNull(curioRatingTarget("movie:something-else"))
        assertNull(curioRatingTarget("tmdb:1396"))
        assertNull(curioRatingTarget("series:tmdb:abc"))
    }

    @Test
    fun theStarsSentToOtherTrackersAreTheSameAsTheOnesSentToTrakt() {
        assertEquals(9, TraktRatingMap.toTrakt(CurioRating.Loved))
        assertEquals(7, TraktRatingMap.toTrakt(CurioRating.Liked))
        assertEquals(3, TraktRatingMap.toTrakt(CurioRating.NotForMe))
    }
}
