package com.nuvio.app.features.curio

import com.nuvio.app.features.home.MetaPreview
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CurioLogicTest {

    private fun movie(
        id: String,
        name: String = id,
        genres: List<String> = emptyList(),
        rating: String? = "7.5",
        language: String? = null,
        runtime: String? = null,
    ) = MetaPreview(
        id = id,
        type = "movie",
        name = name,
        genres = genres,
        imdbRating = rating,
        language = language,
        runtime = runtime,
    )

    private fun series(id: String, name: String = id, genres: List<String> = emptyList()) = MetaPreview(
        id = id,
        type = "series",
        name = name,
        genres = genres,
        imdbRating = "7.8",
    )

    private fun watched(id: String, name: String = id, type: String = "movie", at: Long = 100L) = CurioHistoryEntry(
        contentId = id,
        name = name,
        contentType = type,
        season = null,
        episode = null,
        lastWatched = at,
        progressFraction = 1f,
        position = 1L,
        completed = true,
    )

    @Test
    fun seedGenresComeFromTheCatalogAndTheSeedIsNeverSuggested() {
        val seed = movie("seed", genres = listOf("Comedy"))
        val catalog = listOf(seed, movie("pick", genres = listOf("Comedy")))
        val deck = CurioEngine.build(
            catalog = catalog,
            history = listOf(watched("seed")),
            watchedKeys = setOf(curioKeyFor(CurioKind.Movie, "seed")),
        )
        val picks = deck.movieRows.flatMap { it.picks }.map { it.item.id }
        assertTrue("pick" in picks)
        assertFalse("seed" in picks)
    }

    @Test
    fun moodIsAHardFilterSoScaryNeverTakesAComedy() {
        val catalog = listOf(
            movie("seed", genres = listOf("Drama")),
            movie("horror", genres = listOf("Horror")),
            movie("comedy", genres = listOf("Comedy")),
        )
        val scary = CurioEngine.build(
            catalog = catalog,
            history = listOf(watched("seed")),
            watchedKeys = setOf(curioKeyFor(CurioKind.Movie, "seed")),
            mood = CurioMood.Scary,
        )
        val ids = scary.movieRows.flatMap { it.picks }.map { it.item.id }
        assertTrue("horror" in ids)
        assertFalse("comedy" in ids)
    }

    @Test
    fun feelGoodTurnsAwayDarkTitlesAndLowRatedFilms() {
        val catalog = listOf(
            movie("seed", genres = listOf("Comedy")),
            movie("dark", genres = listOf("Comedy", "Horror")),
            movie("poor", genres = listOf("Comedy"), rating = "4.0"),
            movie("warm", genres = listOf("Comedy", "Romance")),
        )
        val deck = CurioEngine.build(
            catalog = catalog,
            history = listOf(watched("seed")),
            watchedKeys = setOf(curioKeyFor(CurioKind.Movie, "seed")),
            mood = CurioMood.FeelGood,
        )
        val ids = deck.movieRows.flatMap { it.picks }.map { it.item.id }
        assertTrue("warm" in ids)
        assertFalse("dark" in ids)
        assertFalse("poor" in ids)
    }

    @Test
    fun documentaryFilterKeepsOnlyDocumentaries() {
        val catalog = listOf(
            movie("seed", genres = listOf("Drama")),
            movie("doc", genres = listOf("Documentary")),
            movie("drama", genres = listOf("Drama")),
        )
        val deck = CurioEngine.build(
            catalog = catalog,
            history = listOf(watched("seed")),
            watchedKeys = setOf(curioKeyFor(CurioKind.Movie, "seed")),
            filter = CurioFilter.Documentary,
        )
        val ids = deck.rowsFor(null).flatMap { it.picks }.map { it.item.id }
        assertEquals(listOf("doc"), ids)
    }

    @Test
    fun animeFilterKeepsAnimeAndLeavesItOutOfAll() {
        val catalog = listOf(
            movie("seed", genres = listOf("Drama")),
            movie("anime", genres = listOf("Anime")),
            movie("plain", genres = listOf("Drama")),
        )
        val history = listOf(watched("seed"))
        val watchedKeys = setOf(curioKeyFor(CurioKind.Movie, "seed"))
        val anime = CurioEngine.build(catalog, history, watchedKeys = watchedKeys, filter = CurioFilter.Anime)
        assertEquals(listOf("anime"), anime.rowsFor(null).flatMap { it.picks }.map { it.item.id })

        val all = CurioEngine.build(catalog, history, watchedKeys = watchedKeys)
        assertFalse("anime" in all.rowsFor(null).flatMap { it.picks }.map { it.item.id })
    }

    @Test
    fun noTitleRepeatsWithinAMoodShelf() {
        // Shelves that run out of fresh titles are topped up from their own ranking, as on TV, so a title may appear
        // on two shelves when the catalogue is small. Within one shelf a title is never repeated.
        val titles = (1..40).map { movie("t$it", genres = if (it % 2 == 0) listOf("Comedy") else listOf("Horror")) }
        val catalog = listOf(movie("seed", genres = listOf("Comedy"))) + titles
        val shelves = CurioEngine.buildShelves(
            catalog = catalog,
            history = listOf(watched("seed")),
            watchedKeys = setOf(curioKeyFor(CurioKind.Movie, "seed")),
            capped = false,
        )
        shelves.values.forEach { deck ->
            val ids = deck.movieRows.flatMap { it.picks }.map { it.item.id }
            assertEquals(ids.size, ids.toSet().size)
        }
    }

    @Test
    fun dismissedTitlesAreNeverPicked() {
        val catalog = listOf(movie("seed", genres = listOf("Drama")), movie("hidden", genres = listOf("Drama")))
        val deck = CurioEngine.build(
            catalog = catalog,
            history = listOf(watched("seed")),
            watchedKeys = setOf(curioKeyFor(CurioKind.Movie, "seed")),
            dismissed = setOf(curioKeyFor(CurioKind.Movie, "hidden")),
        )
        assertFalse("hidden" in deck.movieRows.flatMap { it.picks }.map { it.item.id })
    }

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
    fun runtimeLabelsParseToMinutes() {
        assertEquals(102, runtimeMinutes("1h 42m"))
        assertEquals(102, runtimeMinutes("102 min"))
        assertEquals(102, runtimeMinutes("102"))
        assertNull(runtimeMinutes(null))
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
    fun moodWeekStartsOnMonday() {
        val monday = LocalDate(2026, 1, 5).toEpochDays().toLong() * 86_400_000L + 12L * 3_600_000L
        val sunday = monday + 6L * 86_400_000L
        val nextMonday = monday + 7L * 86_400_000L
        assertEquals(curioMoodWeek(monday, TimeZone.UTC), curioMoodWeek(sunday, TimeZone.UTC))
        assertEquals(curioMoodWeek(monday, TimeZone.UTC) + 7, curioMoodWeek(nextMonday, TimeZone.UTC))
    }

    @Test
    fun seasonsOfOneShowCollapseToOneTitle() {
        val collapsed = collapseSeasons(
            listOf(
                movie("a", name = "Boku no Hero Academia"),
                movie("b", name = "Boku no Hero Academia 2"),
                movie("c", name = "Boku no Hero Academia: The Final Season"),
            ),
        )
        assertEquals(1, collapsed.size)
    }

    @Test
    fun watchStatsCountFinishedTitlesAndSplitTheTasteDna() {
        val entries = listOf(
            CurioWatchEntry("a", "movie", null, null, positionMs = 6_000_000L, durationMs = 6_000_000L, fraction = 1f),
            CurioWatchEntry("b", "movie", null, null, positionMs = 6_000_000L, durationMs = 6_000_000L, fraction = 1f),
            CurioWatchEntry("c", "series", 1, 1, positionMs = 1_000_000L, durationMs = 1_000_000L, fraction = 1f),
            CurioWatchEntry("d", "movie", null, null, positionMs = 60_000L, durationMs = 6_000_000L, fraction = 0.01f),
        )
        val genres = mapOf("a" to listOf("Drama"), "b" to listOf("Drama", "Comedy"), "c" to listOf("Comedy"))
        val stats = buildCurioWatchStats(entries, genres)
        assertEquals(3, stats.titlesWatched)
        assertEquals(1, stats.episodesWatched)
        assertEquals(3, stats.titlesWithGenres)
        assertEquals("drama", stats.genres.first { it.genre == "drama" }.genre)
        assertEquals(2, stats.genres.first { it.genre == "drama" }.titles)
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
    fun everyMoodShowsTwelveDistinctTitlesFromALargeCatalogue() {
        val genreSets = listOf(
            listOf("Comedy", "Romance"), listOf("Horror"), listOf("Drama", "Thriller"),
            listOf("Family", "Animation"), listOf("Science Fiction", "Mystery"), listOf("Comedy"),
            listOf("Crime", "Drama"), listOf("Fantasy", "Adventure"), listOf("Action"),
            listOf("Drama", "Romance"), listOf("War", "Drama"), listOf("Documentary"),
        )
        val titles = (1..1500).map { i -> movie("t$i", genres = genreSets[i % genreSets.size], rating = "7.${i % 9}") }
        val catalog = listOf(movie("seed", genres = listOf("Drama"))) + titles
        val shelves = CurioEngine.buildShelves(
            catalog = catalog,
            history = listOf(watched("seed")),
            watchedKeys = setOf(curioKeyFor(CurioKind.Movie, "seed")),
            rotationSeed = 7,
        )
        assertEquals(CurioMood.entries.size, shelves.size)
        shelves.forEach { (mood, deck) ->
            assertEquals(12, deck.movieRows.sumOf { it.picks.size }, "mood $mood")
        }
        val all = shelves.values.flatMap { deck -> deck.movieRows.flatMap { it.picks }.map { it.item.id } }
        assertEquals(all.size, all.toSet().size)
    }
}
