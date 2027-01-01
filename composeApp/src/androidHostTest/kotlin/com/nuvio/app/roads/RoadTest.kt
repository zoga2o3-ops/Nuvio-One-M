package com.nuvio.app.roads

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RoadTest {
    @Test fun `every stop of every road map is in one chapter`() = bundledPacks.forEach { p ->
        p.routes.forEach { r ->
            val stops = p.nodesOf(r).map { FranchiseProgress.resolve(it, WatchedSnapshot()) }
            val chapters = Road.chapters(stops, "", p.finale)
            assertEquals(stops, chapters.flatMap { it.stops })
            chapters.forEach { assertEquals(it.stops.first(), stops[it.offset]) }
        }
    }

    @Test fun `the road is unbroken`() {
        val seg = Road.segments(listOf(RoadPoint(0f, 0f), RoadPoint(76f, 100f), RoadPoint(300f, 278f), RoadPoint(76f, 456f)))
        assertEquals(3, seg.size)
        seg.zipWithNext { a, b -> assertEquals(a.to, b.from) }
    }
}
