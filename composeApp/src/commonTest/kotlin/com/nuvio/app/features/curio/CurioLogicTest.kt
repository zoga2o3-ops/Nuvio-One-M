package com.nuvio.app.features.curio

import com.nuvio.app.features.home.MetaPreview
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CurioLogicTest {
    @Test
    fun watchedTitlesAreExcludedBeforeRanking() {
        val watched = item("watched", genres = listOf("Drama"))
        val fresh = item("fresh", genres = listOf("Drama"))
        val candidates = listOf(CurioCandidate(watched), CurioCandidate(fresh))

        val visible = filterUnwatchedCurioCandidates(candidates) { it.id == "watched" }

        assertEquals(listOf("fresh"), visible.map { it.item.id })
    }

    @Test
    fun dismissedPicksAreOmitted() {
        val dismissed = item("dismissed", genres = listOf("Drama"))
        val remaining = item("remaining", genres = listOf("Comedy"))

        val picks = rankCurioPicks(
            candidates = listOf(CurioCandidate(dismissed), CurioCandidate(remaining)),
            seeds = emptyList(),
            dismissedKeys = setOf(dismissed.stableCurioKey()),
        )

        assertEquals(listOf("remaining"), picks.map { it.item.id })
    }

    @Test
    fun watchedTitleAndGenreAffinityAreExplained() {
        val direct = item("direct", genres = listOf("Drama"))
        val genreMatch = item("genre", genres = listOf("Drama"))
        val seeds = listOf(CurioSeed("Seed Show", "series", setOf("drama"), recency = 0))

        val picks = rankCurioPicks(
            candidates = listOf(
                CurioCandidate(direct, relatedTo = setOf("Seed Show")),
                CurioCandidate(genreMatch),
            ),
            seeds = seeds,
        )

        assertEquals("Seed Show", picks.first { it.item.id == "direct" }.reasonSeedName)
        assertEquals("drama", picks.first { it.item.id == "genre" }.reasonGenre)
    }

    @Test
    fun resultIsLimitedAndDiversifiesMatchingGenres() {
        val candidates = listOf(
            CurioCandidate(item("drama-1", genres = listOf("Drama"))),
            CurioCandidate(item("drama-2", genres = listOf("Drama"))),
            CurioCandidate(item("comedy", genres = listOf("Comedy"))),
        )
        val seeds = listOf(CurioSeed("Recent Drama", "movie", setOf("drama"), recency = 0))

        val picks = rankCurioPicks(candidates, seeds, limit = 2)

        assertEquals(2, picks.size)
        assertEquals("drama-1", picks.first().item.id)
        assertTrue(picks.any { it.item.id == "comedy" })
        assertFalse(picks.any { it.item.id == "drama-2" })
    }

    @Test
    fun nonPositiveLimitReturnsNoPicks() {
        assertTrue(rankCurioPicks(emptyList(), emptyList(), limit = 0).isEmpty())
    }

    @Test
    fun familyMoodLeavesOutHorrorAndAdultTitles() {
        val horror = item("horror", genres = listOf("Horror"), ageRating = "TV-MA")
        val family = item("family", genres = listOf("Family"), ageRating = "PG")

        val picks = rankCurioPicks(
            candidates = listOf(CurioCandidate(horror), CurioCandidate(family)),
            seeds = emptyList(),
            mood = CurioMood.Family,
        )

        assertEquals(listOf("family"), picks.map { it.item.id })
    }

    @Test
    fun hiddenGemsFavourHighRatingsWithFewVotes() {
        val obscure = item("obscure", genres = listOf("Drama"), rating = "8.4", votes = 1200)
        val blockbuster = item("blockbuster", genres = listOf("Comedy"), rating = "8.4", votes = 900_000)

        val picks = rankCurioPicks(
            candidates = listOf(CurioCandidate(blockbuster), CurioCandidate(obscure)),
            seeds = emptyList(),
            mood = CurioMood.HiddenGems,
        )

        assertEquals("obscure", picks.first().item.id)
        assertEquals(CurioReasonKind.HiddenGem, picks.first().reasonKind)
    }

    @Test
    fun lovedTitlesAreRankedHigher() {
        val loved = item("loved", genres = listOf("Drama"), rating = "6.0")
        val other = item("other", genres = listOf("Comedy"), rating = "8.0")

        val picks = rankCurioPicks(
            candidates = listOf(CurioCandidate(other), CurioCandidate(loved)),
            seeds = emptyList(),
            reactions = CurioReactions(loved = setOf(loved.stableCurioKey())),
        )

        assertEquals("loved", picks.first().item.id)
    }

    @Test
    fun dailyRotationOnlyAppliesWhenASeedIsSupplied() {
        val first = item("first", genres = listOf("Drama"))
        val second = item("second", genres = listOf("Comedy"))
        val candidates = listOf(CurioCandidate(first), CurioCandidate(second))

        val withoutRotation = rankCurioPicks(candidates, emptyList())
        val explicitZero = rankCurioPicks(candidates, emptyList(), rotationSeed = 0)
        val withRotation = rankCurioPicks(candidates, emptyList(), rotationSeed = 42)
        val repeated = rankCurioPicks(candidates, emptyList(), rotationSeed = 42)

        assertEquals(withoutRotation.map { it.item.id }, explicitZero.map { it.item.id })
        assertEquals(withRotation.map { it.item.id }, repeated.map { it.item.id })
        assertEquals(0.0, curioRotationValue("movie:first", 0))
    }

    @Test
    fun catalogTypesSplitIntoMoviesAndSeries() {
        assertEquals(CurioContentType.Movies, curioSectionType("movie"))
        assertEquals(CurioContentType.Movies, curioSectionType("film"))
        assertEquals(CurioContentType.Series, curioSectionType("series"))
        assertEquals(CurioContentType.Series, curioSectionType("anime"))
        assertNull(curioSectionType("channel"))
    }

    @Test
    fun runtimeParsingHandlesCommonFormats() {
        assertEquals(130, curioRuntimeMinutes("2h 10m"))
        assertEquals(120, curioRuntimeMinutes("120 min"))
        assertEquals(45, curioRuntimeMinutes("45m"))
        assertEquals(60, curioRuntimeMinutes("1h"))
        assertNull(curioRuntimeMinutes(null))
    }

    @Test
    fun releaseYearReadsIsoAndReleaseInfo() {
        assertEquals(2024, curioReleaseYear(item("iso", released = "2024-05-01")))
        assertEquals(2019, curioReleaseYear(item("info", releaseInfo = "2019-2020")))
        assertNull(curioReleaseYear(item("unknown")))
    }

    @Test
    fun namedRowsAreBuiltFromWatchAndCatalogSignals() {
        val seeds = listOf(CurioSeed("Seed Show", "series", setOf("drama"), recency = 0))
        val candidates = buildList {
            repeat(3) { index ->
                add(CurioCandidate(item("linked-$index"), relatedTo = setOf("Seed Show")))
            }
            repeat(3) { index ->
                add(
                    CurioCandidate(
                        item(
                            "gem-$index",
                            genres = listOf("Drama", "Mystery"),
                            rating = "8.6",
                            votes = 900,
                        ),
                    ),
                )
            }
            repeat(3) { index ->
                add(
                    CurioCandidate(
                        item(
                            "new-$index",
                            genres = listOf("Comedy"),
                            rating = "7.2",
                            released = "2025-06-01",
                        ),
                    ),
                )
            }
            repeat(3) { index ->
                add(
                    CurioCandidate(
                        item(
                            "trending-$index",
                            genres = listOf("Action"),
                            rating = "6.8",
                            popularity = 120.0,
                        ),
                    ),
                )
            }
        }

        val rows = buildCurioRows(
            candidates = candidates,
            seeds = seeds,
            rotationSeed = 7,
            nowYear = 2026,
        )

        val kinds = rows.map { it.kind }.toSet()
        assertTrue(CurioRowKind.PickedForYou in kinds)
        assertTrue(CurioRowKind.BecauseYouWatched in kinds)
        assertTrue(CurioRowKind.HiddenGems in kinds)
        assertTrue(CurioRowKind.NewForYou in kinds)
        assertTrue(CurioRowKind.TrendingForYou in kinds)
        assertEquals(
            "Seed Show",
            rows.first { it.kind == CurioRowKind.BecauseYouWatched }.seedName,
        )
    }

    @Test
    fun storedStateRoundTripsReactionsAndMood() {
        val state = CurioStoredState(
            dismissed = listOf("movie:hidden"),
            loved = listOf("movie:loved"),
            liked = listOf("series:liked"),
            mood = CurioMood.Darker.storageKey,
            prompted = listOf("series:asked"),
        )

        val decoded = CurioStateCodec.decode(CurioStateCodec.encode(state))

        assertEquals(state, decoded)
        assertEquals(CurioMood.Darker, decoded.mood())
        assertEquals(listOf("series:asked"), decoded.prompted)
        assertTrue(decoded.reactions().isHidden("movie:hidden"))
        assertEquals(1.5, decoded.reactions().strength("movie:loved"))
    }

    @Test
    fun ratingPromptAppearsOnlyAtMovieOrSeasonEnd() {
        assertTrue(
            shouldOfferCurioRating(
                isEnded = true,
                isLiveTv = false,
                isMovie = true,
                isSeries = false,
                activeSeasonNumber = null,
                nextEpisodeSeason = null,
                episodeListKnown = false,
            ),
        )
        assertFalse(
            shouldOfferCurioRating(
                isEnded = false,
                isLiveTv = false,
                isMovie = true,
                isSeries = false,
                activeSeasonNumber = null,
                nextEpisodeSeason = null,
                episodeListKnown = false,
            ),
        )
        assertFalse(
            shouldOfferCurioRating(
                isEnded = true,
                isLiveTv = true,
                isMovie = false,
                isSeries = true,
                activeSeasonNumber = 1,
                nextEpisodeSeason = 2,
                episodeListKnown = true,
            ),
        )
        assertFalse(
            shouldOfferCurioRating(
                isEnded = true,
                isLiveTv = false,
                isMovie = false,
                isSeries = true,
                activeSeasonNumber = 1,
                nextEpisodeSeason = 1,
                episodeListKnown = true,
            ),
        )
        assertTrue(
            shouldOfferCurioRating(
                isEnded = true,
                isLiveTv = false,
                isMovie = false,
                isSeries = true,
                activeSeasonNumber = 1,
                nextEpisodeSeason = 2,
                episodeListKnown = true,
            ),
        )
        assertTrue(
            shouldOfferCurioRating(
                isEnded = true,
                isLiveTv = false,
                isMovie = false,
                isSeries = true,
                activeSeasonNumber = 3,
                nextEpisodeSeason = null,
                episodeListKnown = true,
            ),
        )
        assertFalse(
            shouldOfferCurioRating(
                isEnded = true,
                isLiveTv = false,
                isMovie = false,
                isSeries = true,
                activeSeasonNumber = 3,
                nextEpisodeSeason = null,
                episodeListKnown = false,
            ),
        )
    }

    @Test
    fun ratingPromptIsRememberedPerTitle() {
        val state = CurioStoredState()

        assertTrue(state.isRatingPromptDue("movie:a"))
        assertFalse(state.copy(prompted = listOf("movie:a")).isRatingPromptDue("movie:a"))
        assertFalse(state.copy(loved = listOf("movie:a")).isRatingPromptDue("movie:a"))
        assertFalse(state.copy(liked = listOf("series:b")).isRatingPromptDue("series:b"))
        assertFalse(state.copy(dismissed = listOf("movie:c")).isRatingPromptDue("movie:c"))
    }

    @Test
    fun seriesPromptRecursEachSeasonButReactionsBelongToTheShow() {
        val state = CurioStoredState(prompted = listOf("series:a:season:1"))

        assertFalse(state.isRatingPromptDue("series:a:season:1", "series:a"))
        assertTrue(state.isRatingPromptDue("series:a:season:2", "series:a"))
        assertFalse(state.copy(loved = listOf("series:a")).isRatingPromptDue("series:a:season:2", "series:a"))
        assertEquals("series:a:season:2", CurioRatingTarget(1, "series", "a", "Show", true, 2).promptKey)
        assertEquals("series:a", CurioRatingTarget(1, "series", "a", "Show", true, 2).reactionKey)
    }

    @Test
    fun nearEndPromptTriggersOnlyCloseToTheEnd() {
        assertFalse(isCurioPromptNearEnd(positionMs = 0L, durationMs = 600_000L))
        assertFalse(isCurioPromptNearEnd(positionMs = 480_000L, durationMs = 600_000L))
        assertTrue(isCurioPromptNearEnd(positionMs = 540_000L, durationMs = 600_000L))
        assertTrue(isCurioPromptNearEnd(positionMs = 600_000L, durationMs = 600_000L))
        assertFalse(isCurioPromptNearEnd(positionMs = 100L, durationMs = 0L))
    }

    @Test
    fun reactionsToggleAndHide() {
        val state = CurioStoredState()
        val loved = state.withReaction("movie:a", CurioReactionAction.ToggleLove)
        val unliked = loved.withReaction("movie:a", CurioReactionAction.ToggleLike)
        val hidden = unliked.withReaction("movie:a", CurioReactionAction.Hide)

        assertEquals(listOf("movie:a"), loved.loved)
        assertEquals(emptyList(), unliked.loved)
        assertEquals(listOf("movie:a"), unliked.liked)
        assertEquals(listOf("movie:a"), hidden.dismissed)
        assertTrue(hidden.withReaction("movie:a", CurioReactionAction.Hide).dismissed.isNotEmpty())
    }

    private fun item(
        id: String,
        genres: List<String> = emptyList(),
        rating: String? = "8.0",
        popularity: Double? = null,
        votes: Int? = null,
        ageRating: String? = null,
        runtime: String? = null,
        released: String? = null,
        releaseInfo: String? = null,
    ) = MetaPreview(
        id = id,
        type = "movie",
        name = id,
        genres = genres,
        imdbRating = rating,
        popularity = popularity,
        voteCount = votes,
        ageRating = ageRating,
        runtime = runtime,
        rawReleaseDate = released,
        releaseInfo = releaseInfo,
    )
}
