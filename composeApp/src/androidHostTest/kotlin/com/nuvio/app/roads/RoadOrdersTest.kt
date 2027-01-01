package com.nuvio.app.roads

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The watch orders of a road map, and keeping road maps the same on every device. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class RoadOrdersTest {
    private val story = RoadStory(bundledPacks)
    private fun movie(n: Int, year: Int = 2000 + n, date: String? = null) = RoadItem.Stop("tt99999%02d".format(n), 9_000_000 + n, false, "M$n", year, date = date)
    private fun titles(l: List<RoadItem>) = l.joinToString(" ") { if (it is RoadItem.Stop) it.title else "#" + (it as RoadItem.Chapter).title }
    private fun parts(l: List<RoadItem.Stop>) = l.map { it.part }
    private fun map(vararg o: RoadOrder) = RoadMap("my-1", "Road", 0xFF112233.toInt(), "mask", emptyList()).with(o.toList(), 0)
    private fun own(vararg i: RoadItem, name: String = OrderKind.OWN.title) = RoadOrder(OrderKind.OWN, name, items = i.toList())

    @Test fun `every franchise's own story order is what sorting gives`() {
        bundledPacks.forEach { p ->
            val route = p.routes.firstOrNull { it.id == OrderKind.STORY.id } ?: return@forEach
            val right = RoadMap.of(p, "my-1", "x", route).stops
            // One title twice with the same part can stand for either place.
            if (right.distinctBy { it.part }.size != right.size) return@forEach
            assertEquals(p.id, parts(right), parts(story.sort(right.shuffled(java.util.Random(7)))))
            assertTrue(p.id, story.unknown(right).isEmpty())
        }
    }

    @Test fun `copying a franchise moves nothing`() {
        bundledPacks.forEach { p ->
            p.routes.forEach { r ->
                val m = RoadMap.of(p, "my-1", "x", r)
                // The finale joins the end by itself, in the last chapter.
                val n = r.keys.size
                assertEquals("${p.id} ${r.id}", p.nodesOf(r).map { it.title to it.group }.take(n), m.nodes().map { it.title to it.group }.take(n))
                assertEquals("${p.id} ${r.id}", parts(m.stops), parts(RoadOrders.settle(m, story).stops))
            }
        }
    }

    @Test fun `unknown titles go last by year and are pointed out`() {
        val rings = RoadMap.of(bundledPacks.first { it.id == "middle-earth" }, "my-1", "x").stops
        val l = story.sort(listOf(movie(2)) + rings + movie(1))
        assertEquals(listOf("M1", "M2"), l.takeLast(2).map { it.title })
        assertEquals(2, story.unknown(l).size)
    }

    @Test fun `days sort within a year only when all of them are known`() {
        val a = movie(1, 2001, "2001-12-01"); val b = movie(2, 2001, "2001-03-01"); val c = movie(3, 2001)
        assertEquals("M2 M1", titles(RoadOrders.byRelease(listOf(a, b))))
        assertEquals("M1 M2 M3", titles(RoadOrders.byRelease(listOf(a, b, c))))
    }

    @Test fun `a chapter stays in front of its title when sorting`() {
        val o = RoadOrder(OrderKind.RELEASE, items = listOf(RoadItem.Chapter("Late"), movie(3), movie(4), RoadItem.Chapter("Early"), movie(1)))
        assertEquals("#Early M1 #Late M3 M4", titles(RoadOrders.sorted(o, story).items))
    }

    @Test fun `adding goes everywhere but Essentials, and taking off goes everywhere`() {
        var m = map(own(movie(5)), RoadOrder(OrderKind.RELEASE, items = listOf(movie(5))), RoadOrder(OrderKind.SHORT, items = listOf(movie(5))))
        m = RoadOrders.toggle(m, listOf(movie(1), movie(5)), story)
        assertEquals(listOf("M5 M1", "M1 M5", "M5"), m.all().map { titles(it.items) })
        assertEquals(m.all().flatMap { it.items }.size, m.all().flatMap { it.items }.distinctBy { it.uid }.size)
        // In Essentials, OK again only takes it off there.
        val short = RoadOrders.toggle(m.opened(2), listOf(movie(5)), story)
        assertEquals(listOf("M5 M1", "M1 M5", ""), short.all().map { titles(it.items) })
        m = RoadOrders.toggle(m, listOf(movie(5)), story)
        assertEquals(listOf("M1", "M1", ""), m.all().map { titles(it.items) })
        assertEquals(2, RoadOrders.tidy(m, "Chapter", "Mine").orders.size)
    }

    @Test fun `orders are made, put first and removed`() {
        var m = map(own(RoadItem.Chapter("A"), movie(2), movie(1)))
        assertEquals(listOf(OrderKind.RELEASE, OrderKind.STORY, OrderKind.SHORT), RoadOrders.left(m))
        m = RoadOrders.make(m, OrderKind.RELEASE, story)
        assertEquals(1, m.open)
        assertEquals("M1 M2", titles(m.items))
        assertEquals("#A M2 M1", titles(m.first))
        m = RoadOrders.first(m, 1)
        assertEquals("M1 M2", titles(m.first))
        assertEquals(listOf(OrderKind.RELEASE, OrderKind.OWN), m.orders.map { it.kind })
        m = RoadOrders.remove(m.opened(1), 1)
        assertEquals(listOf(OrderKind.RELEASE), m.orders.map { it.kind })
        assertEquals("M1 M2", titles(m.items))
    }

    @Test fun `every order comes back from being saved, and from the pack others get`() {
        val show = RoadItem.Stop("tt0903747", 1396, true, "Show", 2008, listOf(1), 1, 3, "2008-01-20")
        val rest = show.copy(episodeFrom = 4, episodeTo = null, uid = RoadItem.nextUid())
        val m = map(
            own(RoadItem.Chapter("One"), movie(1), show, RoadItem.Chapter("Two"), rest, movie(1), name = "First time"),
            RoadOrder(OrderKind.STORY, auto = false, items = listOf(rest, RoadItem.Chapter("Then"), show, movie(1))), RoadOrder(OrderKind.SHORT, items = listOf(show))
        ).copy(changed = 77, keptBy = "me")
        val back = RoadMap.fromJson(JSONObject(m.toJson().toString()))!!
        assertEquals(m.all().map { listOf(it.kind, it.name, it.auto, titles(it.items), parts(it.stops)) }, back.all().map { listOf(it.kind, it.name, it.auto, titles(it.items), parts(it.stops)) })
        assertEquals(listOf(77L, "me", "2008-01-20"), listOf(back.changed, back.keptBy, back.stops[1].date))
        assertEquals(m.content(), back.content())
        val pack = m.pack()!!
        assertEquals(4, pack.nodes.size)
        assertEquals(listOf("order", "chronological", "essentials"), pack.routes.map { it.id })
        assertEquals(listOf("", "Then", "Then"), pack.nodesOf(pack.routes[1]).map { it.group })
        assertEquals(listOf(""), pack.nodesOf(pack.routes[2]).map { it.group })
        assertEquals(m.all().map { titles(it.items) }, RoadMap.every(pack, "my-2", "Copy").all().map { titles(it.items) })
    }

    @Test fun `a road map from before orders is the same as ever`() {
        val m = map(own(RoadItem.Chapter("One"), movie(1), movie(2)))
        assertFalse(m.content().contains("order:"))
        val o = m.packJson()
        assertEquals("{\"order\":{\"name\":\"Watch order\",\"keys\":[\"n1\",\"n2\"]}}", o.getJSONObject("routes").toString())
        assertNotEquals(m.content(), RoadOrders.make(m, OrderKind.RELEASE, story).content())
    }

    // ---- the same on every device

    private fun at(id: String, changed: Long, keptBy: String? = "me", name: String = "Road") = map(own(movie(1))).copy(id = id, changed = changed, keptBy = keptBy, name = name)
    private fun there(m: RoadMap, at: Long) = RoadKept(m.id, at, m.forAccount())

    @Test fun `the newest version of each road map wins`() {
        val here = listOf(at("my-old", 1), at("my-new", 9), at("my-same", 5, null), at("my-gone", 3), at("my-back", 8), at("my-first", 0, null), at("my-theirs", 4, "other"))
        val plan = RoadSync.plan(
            here, listOf(RoadGone("my-del", "me", 6), RoadGone("my-again", "me", 2), RoadGone("my-far", "other", 6)),
            listOf(there(at("my-old", 0, name = "Newer"), 7), there(at("my-new", 0), 2), there(at("my-same", 0), 5), RoadKept("my-gone", 4, null), RoadKept("my-back", 4, null), there(at("my-del", 0), 5), there(at("my-again", 0), 3), there(at("my-only", 0), 1)), "me"
        )
        val by = plan.maps.associateBy { it.id }
        assertEquals(setOf("my-old", "my-new", "my-same", "my-back", "my-first", "my-theirs", "my-again", "my-only"), by.keys)
        assertEquals(listOf("Newer", 7L, "me"), by.getValue("my-old").let { listOf(it.name, it.changed, it.keptBy) })
        assertEquals("me", by.getValue("my-same").keptBy)
        assertEquals(listOf("my-new", "my-back", "my-first"), plan.send.map { it.id })
        assertTrue(plan.send.last().changed > 0)
        assertEquals(listOf("my-del", "my-far"), plan.gone.map { it.id })
        // What only this TV needs to know isn't sent.
        assertFalse(at("my-1", 5).forAccount().toString().contains("keptBy"))
        assertNull(RoadMap.fromJson(at("my-1", 5).forAccount())!!.keptBy)
        assertEquals(plan.gone, RoadSync.gone(RoadSync.gone(plan.gone)))
    }
}
