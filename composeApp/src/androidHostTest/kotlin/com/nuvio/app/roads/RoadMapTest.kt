package com.nuvio.app.roads

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34], application = android.app.Application::class)
class RoadMapTest {
    private fun movie(id: Int, year: Int = 2000 + id) = RoadItem.Stop("tt000000$id", id, false, "Movie $id", year)
    private val show = RoadItem.Stop("tt0000100", 100, true, "Show", 2010)
    private val seasons = listOf(SeasonInfo(1, 10, 2010), SeasonInfo(2, 8, 2011), SeasonInfo(3, 12, 2013))
    private fun map(vararg items: RoadItem) = RoadMap("my-1", "Mine", 0xFF2FBF71.toInt(), "mask", items.toList())
    private fun List<RoadItem>.text() = joinToString(" ") { x ->
        when (x) {
            is RoadItem.Chapter -> "#${x.title}"
            is RoadItem.Stop -> x.title.replace(" ", "") + (x.seasons.joinToString("+").let { if (it.isEmpty()) "" else ":$it" }) + (x.episodeFrom?.let { "e$it-${x.episodeTo}" }.orEmpty())
        }
    }

    @Test
    fun `a saved road map comes back the same`() {
        val m = map(
            movie(1), RoadItem.Chapter("Two heroes"), show.copy(seasons = listOf(1), episodeFrom = 1, episodeTo = 4), movie(2),
            show.copy(seasons = listOf(1), episodeFrom = 5, episodeTo = 10), RoadItem.Chapter("After"), show.copy(seasons = listOf(2, 3))
        ).copy(asked = true, share = RoadShare("0123456789abcdef", "me", ShareStatus.DENIED, true, "Why", 3, "x"))
        val back = checkNotNull(RoadMap.fromJson(JSONObject(m.toJson().toString())))
        assertEquals(m.items.text(), back.items.text())
        assertEquals(m.content(), back.content())
        assertEquals(m.copy(items = emptyList()), back.copy(items = emptyList()))
        val pack = checkNotNull(m.pack())
        assertEquals(listOf("", "Two heroes", "Two heroes", "Two heroes", "After"), pack.nodesOf(pack.routes.first()).map { it.group })
    }

    @Test
    fun `every road map in the app can be copied`() = bundledPacks.forEach { p ->
        val m = RoadMap.of(p, "my-1", "My " + p.shortName)
        val pack = checkNotNull(m.pack()) { p.id }
        assertEquals(p.id, p.nodesOf(p.routes.first()).map { listOf(it.contentId, it.partLabel) }, pack.nodesOf(pack.routes.first()).map { listOf(it.contentId, it.partLabel) })
    }

    @Test
    fun `a season splits, moves apart and joins again`() {
        val first = show.copy(seasons = listOf(1))
        val split = RoadEdit.split(listOf(first, movie(1)), first, seasons[0], 4)
        assertEquals("Show:1e1-4 Show:1e5-10 Movie1", split.text())
        val apart = RoadEdit.move(split, 1, 1)
        assertEquals("Show:1e1-4 Movie1 Show:1e5-10", apart.text())
        val again = RoadEdit.split(apart, apart[2] as RoadItem.Stop, seasons[0], 7)
        assertEquals("Show:1e1-4 Movie1 Show:1e5-7 Show:1e8-10", again.text())
        assertNull(RoadEdit.joinable(again, again[1] as RoadItem.Stop))
        val joined = RoadEdit.join(apart, apart[2] as RoadItem.Stop, seasons[0])
        assertEquals("Show:1 Movie1", joined.text())
        // The last episode can't be the end of a first part.
        assertEquals("Show:1 Movie1", RoadEdit.split(joined, joined[0] as RoadItem.Stop, seasons[0], 10).text())
    }

    @Test
    fun `seasons follow the show and set the year`() {
        val two = RoadEdit.withSeasons(show, listOf(3, 2), seasons)
        assertEquals(listOf(2, 3) to 2011, two.seasons to two.year)
        assertEquals(emptyList<Int>() to 2010, RoadEdit.withSeasons(two, listOf(1, 2, 3), seasons).let { it.seasons to it.year })
        val each = RoadEdit.perSeason(listOf(movie(1), show), show, seasons)
        assertEquals("Movie1 Show:1 Show:2 Show:3", each.text())
        assertEquals(listOf(2010, 2011, 2013), each.drop(1).map { (it as RoadItem.Stop).year })
        assertEquals(4, each.map { it.uid }.distinct().size)
        assertEquals("Show:1 Show:2 Movie1 Show:3", RoadEdit.byYear(listOf(RoadItem.Chapter("x"), movie(1, 2012)) + each.drop(1)).text())
    }

    @Test
    fun `specials are chosen on their own`() {
        val all = seasons + SeasonInfo(0, 20, 2009)
        // The whole show is still its seasons only.
        assertEquals(listOf(1, 2, 3), RoadEdit.chosen(show, all))
        assertEquals(emptyList<Int>(), RoadEdit.withSeasons(show, listOf(1, 2, 3), all).seasons)
        val both = RoadEdit.withSeasons(show, listOf(1, 2, 3, 0), all)
        assertEquals(listOf(0, 1, 2, 3) to 2010, both.seasons to both.year)
        assertEquals("S1–3 + Specials", both.node().partLabel)
        assertEquals(listOf(0) to 2009, RoadEdit.withSeasons(show, listOf(0), all).let { it.seasons to it.year })
        val each = RoadEdit.perSeason(listOf(show), show, all)
        assertEquals("Show:1 Show:2 Show:3 Show:0", each.text())
        val split = RoadEdit.split(each, each[3] as RoadItem.Stop, all[3], 5)
        assertEquals("Show:1 Show:2 Show:3 Show:0e1-5 Show:0e6-20", split.text())
        assertEquals("Specials E1–5", (split[3] as RoadItem.Stop).node().partLabel)
        // A show with one season can still be split when it has specials.
        assertEquals(1, RoadEdit.oneSeason(show, listOf(seasons[0], all[3]))?.number)
    }

    @Test
    fun `chapters without titles are dropped when saving`() {
        val l = listOf(RoadItem.Chapter("Empty"), RoadItem.Chapter(" "), movie(1), RoadItem.Chapter("End"))
        assertEquals("#Chapter Movie1", RoadEdit.tidy(l, "Chapter").text())
    }

    @Test
    fun `a shared road map that isn't valid is left out`() {
        val card = JSONObject().put("id", "0123456789abcdef").put("name", "Neon").put("by", "Fox").put("accent", "#22c7d6").put("emblem", "mask").put("count", 1).put("adds", 2).put("at", 5L)
        assertEquals("Neon", RoadShareJson.card(card)?.name)
        assertNull(RoadShareJson.card(JSONObject(card.toString()).put("emblem", "../x")))
        assertNull(RoadShareJson.card(JSONObject(card.toString()).put("id", "../../x")))
        assertNull(RoadShareJson.road(JSONObject(card.toString()).put("pack", JSONObject())))
        val road = checkNotNull(RoadShareJson.road(JSONObject(card.toString()).put("pack", map(movie(1)).packJson())))
        assertEquals("by-0123456789abcdef", road.pack.id)
        val kept = checkNotNull(AddedRoad.fromJson(JSONObject(road.added().toJson().toString())))
        assertNotNull(kept.pack())
        assertEquals(RoadOrigin.COMMUNITY to "Fox", kept.pack()!!.let { it.origin to it.by })
        val mine = RoadShareJson.mine(JSONObject("""{"maps":[{"id":"a","adds":1,"live":true,"reason":null,"status":"waiting"}]}"""))
        assertEquals(RoadShare("a", "", ShareStatus.WAITING, true, null, 1), mine["a"])
        assertTrue(RoadMap.newId().matches(Regex("[a-z0-9-]{1,80}")))
    }

    @Test fun `chapters come in the viewer's language`() {
        val o = JSONObject("""{"id":"0123456789abcdef","name":"Gru","by":"Ana","accent":"#e8a51a","emblem":"star","count":2,"at":5,"lang":"es",
            "pack":{"id":"x","name":"Gru","theme":{"accent":"#e8a51a","emblem":"star"},"nodes":[{"key":"n1","type":"movie","imdb":"tt2293640","title":"Minions","year":2015,"group":"Antes"},{"key":"n2","type":"movie","imdb":"tt1323594","title":"Despicable Me","year":2010,"group":"La familia"}],"routes":{"order":{"name":"Watch order","keys":["n1","n2"]}}},
            "words":{"Antes":"Before","La familia":"The family"}}""")
        val road = RoadShareJson.road(o)!!
        assertEquals("es", road.card.lang)
        assertEquals(listOf("Before", "The family"), road.translated().pack.nodes.map { it.group })
        assertEquals(true, road.translated().packJson.contains("The family"))
        assertEquals(listOf("Antes", "La familia"), road.pack.nodes.map { it.group })
        assertEquals(true, RoadShareJson.road(o.put("words", false))!!.noWords)
        o.remove("words"); o.remove("lang")
        assertEquals(road.pack.nodes.map { it.group }, RoadShareJson.road(o)!!.translated().pack.nodes.map { it.group })
    }
}
