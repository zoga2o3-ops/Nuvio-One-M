package com.nuvio.app.roads

import com.nuvio.app.roads.RoadNames.Companion.Listed
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RoadNamesTest {
    private val before = Locale.getDefault()
    @Before fun spanish() = Locale.setDefault(Locale("es", "MX"))
    @After fun back() = Locale.setDefault(before)

    private val hangover = listOf(Listed("es", "ES", "Resacón en Las Vegas"), Listed("es", "MX", "¿Qué pasó ayer?"), Listed("de", "DE", "Hangover"), Listed("fr", "FR", ""))
    private fun pick(lang: String, country: String, listed: List<Listed> = hangover, title: String = "The Hangover", original: String = title, from: String = "en") =
        RoadNames.pick(title, original, from, listed, lang, country, 1).local

    @Test fun `each country gets its own title, and one without a title gets none`() {
        assertEquals("¿Qué pasó ayer?", pick("es", "MX"))
        assertEquals("¿Qué pasó ayer?", pick("es", "AR"))
        assertEquals("Resacón en Las Vegas", pick("es", "ES"))
        assertEquals("Resacón en Las Vegas", pick("es", ""))
        assertEquals("The Hangover", pick("en", "US"))
        assertNull(pick("fr", "FR"))
        assertNull(pick("it", "IT"))
        // One made in the viewer's language goes by its own name.
        assertEquals("La casa de papel", pick("es", "ES", emptyList(), "Money Heist", "La casa de papel", "es"))
        assertEquals("Money Heist", pick("en", "GB", emptyList(), "Money Heist", "La casa de papel", "es"))
    }

    private fun title(id: Int, name: String, tv: Boolean = false, group: String = "") = FranchiseNode("n$id", id, "tt000000$id", tv, name, 2000, group, emptyList(), null, null, emptyList())
    private fun pack(name: String, origin: RoadOrigin, vararg n: FranchiseNode, written: String? = "en") =
        FranchisePack("x", name, name, "other", 0, 0, "mask", n.toList(), listOf(FranchiseRoute("order", "Watch order", n.map { it.key }, mapOf(n[0].key to "Despicable me"))), null, origin, written = written)
    private fun names(vararg t: Pair<Int, TitleNames>) = RoadNames(t.associate { "tt000000${it.first}" to it.second })
    private fun known(local: String?, vararg names: String) = TitleNames(local, names.toSet(), 1)
    private val some = names(
        1 to known("Piratas del Caribe: La maldición", "Pirates of the Caribbean: The Curse", "Fluch der Karibik"),
        2 to known("Mi villano favorito", "Despicable Me", "Ich – Einfach unverbesserlich"), 3 to known(null, "Turist Ömer")
    )

    @Test fun `titles, and names that are one, become the official ones and the rest stays`() {
        val nodes = arrayOf(title(1, "Pirates of the Caribbean: The Curse", group = "The beginning"), title(2, "Despicable Me", group = "FLUCH DER KARIBIK"), title(3, "Turist Omer"))
        val p = some.of(pack("Pirates Of The Caribbean", RoadOrigin.COMMUNITY, *nodes))
        assertEquals(listOf("Piratas del Caribe: La maldición", "Mi villano favorito", "Turist Omer"), p.nodes.map { it.title })
        assertEquals(nodes.map { it.title }, p.nodes.map { it.saved })
        assertEquals("Piratas del Caribe", p.name)
        assertEquals(listOf("The beginning", "Piratas del Caribe: La maldición", ""), p.nodes.map { it.group })
        assertEquals("Mi villano favorito", p.routes[0].chapters!!["n1"])
        assertEquals(p, some.of(p))
        // Making your own version of it saves the titles as they were.
        assertEquals("Despicable Me", RoadMap.of(p, "my-1", "Mine").stops[1].title)
    }

    @Test fun `your own names and those in your language stay as they were written`() {
        val n = title(2, "Despicable Me", group = "Despicable Me")
        for (p in listOf(pack("Despicable Me", RoadOrigin.MINE, n, written = null), pack("Despicable Me", RoadOrigin.COMMUNITY, n, written = "es")))
            some.of(p).let { assertEquals(listOf("Despicable Me", "Despicable Me", "Mi villano favorito"), listOf(it.name, it.nodes[0].group, it.nodes[0].title)) }
        val plain = pack("Custom", RoadOrigin.COMMUNITY, title(9, "Else"))
        assertSame(plain, some.of(plain))
    }

    @Test fun `a stop of the app's own that is called something else keeps that`() {
        assertEquals("The heist, part one", some.of(pack("X", RoadOrigin.APP, title(2, "The heist, part one", tv = true))).nodes[0].title)
        assertEquals("Mi villano favorito", some.of(pack("X", RoadOrigin.APP, title(2, "Despicable me!"))).nodes[0].title)
    }

    @Test fun `an official name goes before a translation, in the list and on the page`() {
        fun card(name: String, lang: String?, title: String? = null) = SharedCard("1", name, "", 0, "", 1, 0, 0, lang = lang, local = title, first = "tt0000002")
        assertEquals("Mi villano favorito", some.of(card("Despicable Me", "en", "Yo detestable")))
        assertEquals("Mi villano favorito", some.of(card("despicable me", null)))
        assertEquals("Antes de Gru", some.of(card("Before Gru", "en", "Antes de Gru")))
        assertEquals("Before Gru", some.of(card("Before Gru", "en")))
        assertEquals("Despicable Me", some.of(card("Despicable Me", "es")))

        val json = JSONObject().put("id", "x").put("name", "Before Gru").put("written", "en")
            .put("nodes", JSONArray().put(JSONObject().put("key", "n1").put("type", "movie").put("imdb", "tt0000002").put("title", "Despicable Me").put("year", 2010).put("group", "Despicable me")))
            .put("routes", JSONObject().put("order", JSONObject().put("name", "First time").put("keys", JSONArray().put("n1"))))
        val road = SharedRoad(card("Before Gru", "en"), FranchisePackParser.parse(json)!!.copy(origin = RoadOrigin.COMMUNITY), json.toString(), mapOf("Before Gru" to "Antes de Gru", "First time" to "Primera vez", "Despicable me" to "Yo detestable"))
        for (p in listOf(road.translated(some).pack, FranchisePackParser.parse(road.translated(some).packJson)!!))
            assertEquals(listOf("Antes de Gru", "Primera vez", "Mi villano favorito", "Despicable Me", "en"), listOf(p.name, p.routes[0].name, p.nodes[0].group, p.nodes[0].title, p.written))
        assertEquals("Yo detestable", road.translated().pack.nodes[0].group)
    }

    @Test fun `they are kept for one language and country`() {
        val json = some.toJson("es-MX")
        val back = RoadNames.fromJson(json, "es-MX")
        assertEquals(some["tt0000001"], back["tt0000001"])
        assertNull(back["tt0000003"]!!.local)
        assertNull(RoadNames.fromJson(json, "es-ES")["tt0000001"])
        assertNull(RoadNames.fromJson("broken", "es-MX")["tt0000001"])
    }
}
