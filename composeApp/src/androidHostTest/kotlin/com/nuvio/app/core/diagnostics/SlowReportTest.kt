package com.nuvio.app.core.diagnostics

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.home.buildHomeNextUpSeedCandidates
import com.nuvio.app.features.watched.WatchedBadgeMemory
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watched.hasWatchedAllMainSeasonEpisodes
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.continueWatchingEntries
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SlowReportTest {
    @Test fun repeatedLinesAreCounted() {
        val lines = (1..50).flatMap { listOf("01-01 15:27:%02d.100 W/HWUI: same".format(it), "01-01 15:27:%02d.200 I/App: step $it".format(it)) }
        val out = LogLines.collapse(lines)
        assertEquals(52, out.size)
        assertTrue(out.single { "more times" in it }.endsWith("(and 48 more times, last at 01-01 15:27:50.100)"))
        assertEquals(50, out.count { "step" in it })
        assertEquals(listOf("a", "a"), LogLines.collapse(listOf("a", "a")))
    }

    @Test fun aFreezeSaysWhereAndHowOften() {
        val text = SlowLog.freeze(3081, "tab Home", listOf(listOf("a.b:1"), listOf("c.d:2"), listOf("a.b:1")))
        assertTrue(text.startsWith("screen stopped for 3081 ms on tab Home\n  seen 2 of 3: a.b:1"))
        assertEquals(24, (1..40).fold("") { all, n -> SlowLog.keep(all, "$n\n  x") }.split("\n\n").size)
    }

    @Test fun theBadgeCheckGoesOnWhereItStopped() {
        val memory = WatchedBadgeMemory()
        var seen = 1
        val state: (Set<String>) -> Int = { ids -> if ("tt1" in ids) seen else 0 }
        memory.keep("tmdb:5", "tt1", "series:tt1", true, true, "2027-01-01", state)
        assertNotNull(memory.recall("tmdb:5", "2027-01-01", 0, state))
        assertNull(memory.recall("tmdb:5", "2027-01-02", 0, state))
        seen = 2
        assertNull(memory.recall("tmdb:5", "2027-01-01", 0, state))
        memory.missed("x", "2027-01-01", 0, state)
        assertNull(assertNotNull(memory.recall("x", "2027-01-01", 1, state)).key)
        assertNull(memory.recall("x", "2027-01-01", WatchedBadgeMemory.TRY_AGAIN_MS, state))
    }

    @Test fun aLongShowIsCheckedOnce() {
        val meta = MetaDetails(id = "tt1", type = "series", name = "Long", videos = (1..900).map { MetaVideo(id = "tt1:${it / 30 + 1}:$it", title = "$it", released = "2010-01-01", season = it / 30 + 1, episode = it) })
        var asked = 0
        val start = System.nanoTime()
        assertTrue(meta.hasWatchedAllMainSeasonEpisodes("2027-01-01") { asked++; true })
        println("TIMING long show " + (System.nanoTime() - start) / 1_000_000 + " ms")
        assertEquals(900, asked)
        assertFalse(meta.hasWatchedAllMainSeasonEpisodes("2027-01-01") { it.episode != 500 })
    }

    @Test fun homeWithALongHistory() {
        val watched = (0 until 9_400).map { WatchedItem(id = "tt${it % 400}", type = "series", name = "Show", season = it / 400 % 9 + 1, episode = it / 400 + 1, markedAtEpochMs = 1_700_000_000_000 + it) }
        val progress = (0 until 1_000).map { WatchProgressEntry(contentType = "series", parentMetaId = "tt${it % 300}", parentMetaType = "series", videoId = "tt${it % 300}:1:$it", title = "Show", seasonNumber = 1, episodeNumber = it, episodeTitle = "E", lastPositionMs = 120_000, durationMs = 1_000_000, lastUpdatedEpochMs = 1_700_000_000_000 + it, isCompleted = it % 2 == 0) }
        repeat(4) {
            var t = System.nanoTime()
            val seeds = buildHomeNextUpSeedCandidates(progressEntries = progress, watchedItems = watched, providerOwnsCompletedHistory = false, preferFurthestEpisode = true, nowEpochMs = 1_800_000_000_000)
            println("TIMING seeds " + (System.nanoTime() - t) / 1_000_000 + " ms for ${seeds.size}")
            t = System.nanoTime(); progress.continueWatchingEntries(20)
            println("TIMING continue " + (System.nanoTime() - t) / 1_000_000 + " ms")
        }
    }
}
