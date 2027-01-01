package com.nuvio.app.roads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class FranchisePackTest {
    @Test fun everyBundledPackIsWhole() {
        assertEquals(33, bundledPacks.size)
        assertEquals(33, bundledPacks.map { it.id }.toSet().size)
        bundledPacks.forEach { p ->
            assertTrue(p.id, p.category in FranchisePackParser.categories)
            assertTrue(p.id + " emblem", File(assets, "emblems/${p.emblem}.svg").exists())
            assertTrue(p.id, p.routes.isNotEmpty())
            p.routes.forEach { r -> assertEquals("${p.id}/${r.id}", r.keys.size, p.nodesOf(r, "2000-01-01").size) }
        }
    }

    @Test fun doomsdayIsTheLastStopOnceItIsOut() {
        val mcu = bundledPacks.first { it.id == "mcu" }
        mcu.routes.forEach { r ->
            assertEquals(r.keys.size, mcu.nodesOf(r, "2026-12-17").size)
            val out = mcu.nodesOf(r, "2026-12-18")
            assertEquals(r.keys.size + 1, out.size)
            assertEquals("tt21357150", out.last().contentId)
            val stops = out.map { FranchiseProgress.resolve(it, WatchedSnapshot()) }
            val chapters = Road.chapters(stops, "Saga", mcu.finale)
            assertEquals(mcu.finale, chapters.last().finale)
            assertEquals(1, chapters.last().stops.size)
        }
    }

    @Test fun everyBundledPackHasALogo() {
        val own = FranchiseRepository.ownLogos
        assertEquals(bundledPacks.map { it.id }.toSet(), own + FranchiseRepository.titleLogos.keys)
        own.forEach { assertTrue(it, File(assets, "logos/$it.webp").exists()) }
    }

    @Test fun badPacksAreRefused() {
        assertNull(FranchisePackParser.parse("not json", "x"))
        assertNull(FranchisePackParser.parse("{}", "x"))
        assertNull(FranchisePackParser.parse("""{"id":"other","name":"X","nodes":[],"routes":[]}""", "x"))
    }

    @Test fun choicesSurviveSaving() {
        val c = FranchiseChoices(setOf("a"), setOf("b"), mapOf("a" to "r"))
        assertEquals(c, FranchiseChoices.decode(c.encode()))
        assertEquals(FranchiseChoices(), FranchiseChoices.decode("broken"))
    }

    @Test fun homeOrdersUnderWayThenNewThenPopular() {
        val byRank = bundledPacks.sortedByDescending { it.popularity }
        val seenIn = byRank.last { p -> p.nodesOf(p.route(null)).size > 2 && !p.nodesOf(p.route(null))[0].tv }
        val movie = seenIn.nodesOf(seenIn.route(null))[0]
        val fresh = byRank[10].id
        val s = FranchiseState(
            byRank, FranchiseChoices(hidden = setOf(byRank[0].id)), WatchedSnapshot(movies = setOf(movie.ids.first().lowercase())),
            emptyMap(), setOf(fresh), null
        )
        val covers = s.covers()
        assertEquals(32, covers.size)
        val underWay = covers.takeWhile { it.underWay }
        assertTrue(underWay.any { it.pack.id == seenIn.id })
        assertEquals(fresh, covers[underWay.size].pack.id)
    }

    @Test fun switchingTheRowOffIsKeptWithTheOtherChoices() {
        val off = FranchiseChoices(hidden = setOf("a"), routes = mapOf("b" to "release"), off = true)
        assertEquals(off, FranchiseChoices.decode(off.encode()))
        assertEquals(false, FranchiseChoices.decode("{\"hidden\":[\"a\"]}").off)
    }
}
