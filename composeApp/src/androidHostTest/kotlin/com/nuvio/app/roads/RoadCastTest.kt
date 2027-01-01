package com.nuvio.app.roads

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34], application = android.app.Application::class)
class RoadCastTest {
    private fun who(name: String, actor: String = "Actor $name") = FranchiseCharacter(name, actor, null)
    private fun stop(id: Int) = RoadItem.Stop("tt000000$id", id, false, "Movie $id", 2000 + id)
    private fun map(vararg items: RoadItem) = RoadMap("my-1", "Mine", 0xFF2FBF71.toInt(), "mask", items.toList())
    private fun casts(vararg c: Pair<Int, List<FranchiseCharacter>>) = c.associate { (id, l) -> RoadCasting.castKey(stop(id).node()) to TitleCast(l) }
    private fun RoadIntro.on() = faces.filter { it.on }.map { it.who.name }

    @Test
    fun `a character counts once, where the road first meets them`() {
        val hero = who("John Wick", "Keanu Reeves")
        val m = map(RoadItem.Chapter("One"), stop(1), RoadItem.Chapter("Two"), stop(2))
        val l = RoadCasting.intros(m.nodes(), casts(1 to listOf(hero, who("Viggo")), 2 to listOf(hero, who("Santino"), who("Neo", "Keanu Reeves"))), RoadCastChoice())
        assertEquals(listOf("One" to listOf("John Wick", "Viggo"), "Two" to listOf("Santino", "Neo")), l.map { it.title to it.on() })
        assertTrue(RoadCasting.same(who("Tony Stark / Iron Man", "Robert Downey Jr."), who("Iron Man", "robert downey jr.")))
        assertFalse(RoadCasting.same(who("Batman", "One"), who("Batman", "Two")))
    }

    @Test
    fun `nine places are shared between a chapter's titles`() {
        val m = map(stop(1), stop(2))
        val l = RoadCasting.intros(m.nodes(), casts(1 to (1..12).map { who("A$it") }, 2 to (1..3).map { who("B$it") }), RoadCastChoice()).single()
        assertEquals((1..6).map { "A$it" } + (1..3).map { "B$it" }, l.on())
        assertEquals(15, l.faces.size)
        assertEquals("", l.title)
    }

    @Test
    fun `taking out and putting in is remembered, and never goes over nine`() {
        val m = map(stop(1))
        val c = casts(1 to (1..12).map { who("A$it") })
        fun now(choice: RoadCastChoice) = RoadCasting.intros(m.nodes(), c, choice).single()
        val first = now(RoadCastChoice())
        val out = RoadCasting.toggle(RoadCastChoice(), first.faces[0])
        assertEquals((2..9).map { "A$it" }, now(out).on())
        val put = RoadCasting.toggle(out, now(out).faces.first { it.who.name == "A12" })
        assertEquals((2..9).map { "A$it" } + "A12", now(put).on())
        // Back where it started, nothing is kept.
        val back = RoadCasting.toggle(RoadCasting.toggle(put, now(put).faces[11]), now(put).faces[0])
        assertTrue(back.isDefault)
        assertEquals(9, now(RoadCastChoice(into = setOf(RoadCasting.key(who("A11")), RoadCasting.key(who("A12"))))).chosen)
        assertEquals(m.nodes(), RoadCasting.fill(m.nodes(), c, put.copy(off = true)))
        assertEquals(now(put).on(), RoadCasting.fill(m.nodes(), c, put).single().introduces.map { it.name })
    }

    @Test
    fun `a copy of one of the app's road maps introduces the same people`() = bundledPacks.forEach { p ->
        val m = RoadMap.of(p, "my-1", "Copy")
        // TMDB also lists people we introduce later on, and some we never do.
        val all = p.nodes.flatMap { it.introduces }.take(6)
        val casts = m.nodes().associate { RoadCasting.castKey(it) to RoadCasting.titleCast(it, listOf(p), all + who("Extra ${it.key}")) }
        val expected = HashSet<String>()
        val titles = p.nodesOf(p.routes.first())
        val fresh = titles.flatMap { it.introduces }.filter { expected.add(RoadCasting.key(it)) }.map { RoadCasting.key(it) }.toSet()
        val got = RoadCasting.intros(m.nodes(), casts, RoadCastChoice()).flatMap { it.faces }
        assertEquals(p.id, got.size, got.map { it.key }.distinct().size)
        // Before our list introduces anybody there is nothing to go by, so those go by their main cast.
        val first = titles.indexOfFirst { it.introduces.isNotEmpty() }
        assertTrue(p.id, got.filter { it.auto && it.node.key.drop(1).toInt() > first }.all { it.key in fresh })
    }

    @Test
    fun `a road that starts later in a franchise still introduces its lead`() {
        val john = who("John Wick", "Keanu Reeves")
        val pack = checkNotNull(map(stop(1), stop(2)).pack()).let { p -> p.copy(nodes = listOf(p.nodes[0].copy(introduces = listOf(john)), p.nodes[1].copy(introduces = listOf(who("Santino"))))) }
        val billed = listOf(who("John Wick", "Keanu Reeves").copy(image = "a.jpg"), who("Doctor"))
        val c = RoadCasting.titleCast(stop(2).node(), listOf(pack), billed)
        assertEquals(listOf("John Wick", "Santino"), c.auto.map { it.name })
        assertEquals("a.jpg", c.auto[0].image)
        assertEquals(listOf("Doctor"), c.spare.map { it.name })
        // One that is on none of them goes by its main cast.
        assertEquals(billed, RoadCasting.titleCast(stop(3).node(), listOf(pack), billed).auto)
    }

    @Test
    fun `names are tidied and nobodies left out`() {
        assertEquals("Marlin", RoadCasting.character("Marlin  (voice)", "Albert Brooks", "/x.jpg")?.name)
        assertEquals("x.jpg", RoadCasting.character("Marlin", "Albert Brooks", "/x.jpg")?.image)
        listOf("Self", "Himself", "Narrator (voice)", "Guard (uncredited)", "", null).forEach { assertNull(it, RoadCasting.character(it, "Somebody", null)) }
        assertNull(RoadCasting.character("Neo", " ", null))
        assertEquals("Selfridge", RoadCasting.character("Selfridge", "Somebody", null)?.name)
    }

    @Test
    fun `the logo and cast come back with a road map, and count as changes`() {
        val plain = map(stop(1), stop(2))
        assertFalse(plain.packJson().has("logo") || plain.packJson().has("cast"))
        val m = plain.copy(logo = "tt0000002", cast = RoadCastChoice(out = setOf("a|b"), into = setOf("c|d")), castChecked = "x")
        val back = checkNotNull(RoadMap.fromJson(JSONObject(m.toJson().toString())))
        assertEquals(listOf(m.logo, m.cast, "x", m.content()), listOf(back.logo, back.cast, back.castChecked, back.content()))
        assertEquals(RoadLogo.NAME, RoadMap.fromJson(JSONObject(plain.copy(logo = RoadLogo.NAME).toJson().toString()))?.logo)
        assertNotEquals(plain.content(), m.content())
        assertEquals(plain.content(), plain.copy(castChecked = "y").content())
        assertFalse(m.packJson().toString().contains("castChecked"))
        // Anything else in there is dropped, and the road map still opens.
        val odd = plain.packJson().put("logo", "https://evil.test/x.png").put("cast", JSONObject().put("out", JSONArray(listOf(1, " ", "x".repeat(400), "ok|ok"))))
        assertEquals(null to setOf("1", "ok|ok"), FranchisePackParser.parse(odd)?.let { it.logo to it.cast.out })
    }

    @Test
    fun `the logo follows the first title unless one is chosen`() {
        val ids = listOf("tt0000011", "tt0000012")
        assertEquals("tt0000011", RoadLogo.of(null, ids))
        assertEquals("tt0000012", RoadLogo.of("tt0000012", ids))
        assertEquals("tt0000011", RoadLogo.of("tt0000099", ids))
        assertEquals("p:mcu", RoadLogo.of("p:mcu", ids))
        assertEquals("", RoadLogo.of(RoadLogo.NAME, ids))
        assertEquals("", RoadLogo.of(null, emptyList()))
        RoadLogo.markGone(RoadLogo.url("tt0000011")!!)
        assertEquals("tt0000012", RoadLogo.of(null, ids))
        assertEquals("tt0000012", RoadLogo.of("tt0000011", ids))
        assertNull(RoadLogo.parse("p:../x"))
        assertNull(RoadLogo.url(RoadLogo.NAME))
        // A copy keeps the franchise's own.
        assertEquals("p:mcu", RoadMap.of(bundledPacks.first { it.id == "mcu" }, "my-1", "Copy").logo)
    }

    @Test
    fun `the cast is looked over again only when the titles change`() {
        val a = listOf(RoadItem.Chapter("One"), stop(1), stop(2))
        assertEquals(RoadCasting.checked(a), RoadCasting.checked(listOf(RoadItem.Chapter("Renamed"), stop(1).copy(imdb = null), stop(2))))
        assertNotEquals(RoadCasting.checked(a), RoadCasting.checked(a + stop(3)))
        assertNotEquals(RoadCasting.checked(a), RoadCasting.checked(listOf(stop(1), stop(2))))
    }
}
