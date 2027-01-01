package com.nuvio.app.livetv.community

import com.nuvio.app.roads.RoadNames
import java.util.Locale
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class RoadFinderTest {
    private val before = Locale.getDefault()
    @Before fun english() = Locale.setDefault(Locale.US)
    @After fun back() = Locale.setDefault(before)

    private fun map(n: Int, name: String, by: String, lang: String?, genres: String, shows: Int, movies: Int, adds: Int, likes: Int, titles: String, more: String = "") =
        """{"id":"${"%016x".format(n)}","name":"$name","by":"$by","accent":"#112233","emblem":"star","count":${shows + movies},"adds":$adds,"likes":$likes,"at":$n,"lang":${lang?.let { "\"$it\"" }},"genres":[$genres],"shows":$shows,"movies":$movies,"titles":[$titles]$more}"""
    private val finder = RoadFinder.parse(JSONObject("""{"maps":[
        ${map(1, "Batman", "gearhead", "en", "\"superhero\",\"action\"", 0, 6, 5, 1, "\"Batman\",\"The Dark Knight\",\"The Dark Knight Rises\"")},
        ${map(2, "Spider-Man", "gearhead", "en", "\"superhero\",\"brandnew\"", 0, 3, 9, 2, "\"Spider-Man\"")},
        ${map(3, "Pokémon", "Ash", "es", "\"animation\"", 1, 12, 20, 9, "\"Pokémon\"")},
        ${map(4, "Gru", "Batfan", null, "\"animation\",\"comedy\"", 0, 4, 1, 4, "\"Minions\"", ",\"title\":\"Despicable Me\"")},
        ${map(5, "Dark", "Ulrich", "de", "", 1, 0, 2, 0, "\"Dark\"")},
        {"id":"nonsense"}]}"""))
    private fun find(q: String = "", f: RoadFilters = RoadFilters(), sort: RoadSort = RoadSort.POPULAR, added: Set<String> = emptySet()) = RoadSearch(finder, q, f, sort, added, RoadNames())
    private fun names(s: RoadSearch) = s.cards.map { it.name }

    @Test fun `a name goes before a title on it, and that before the maker`() {
        val dark = find("dark")
        assertEquals(listOf("Dark", "Batman"), names(dark))
        assertEquals(RoadHit(1, "The Dark Knight", 1), dark.hit(dark.cards[1].id))
        assertEquals(listOf("Batman", "Gru"), names(find("bat")))
        assertEquals("Batfan", find("bat").let { it.hit(it.cards[1].id) }?.by)
        assertEquals(listOf("Spider-Man", "Batman"), names(find("GEARhead")))
    }

    @Test fun `signs, accents and spaces don't matter`() {
        for (q in listOf("spiderman", "spider man", " Spider-Man ", "SPIDER")) assertEquals(q, listOf("Spider-Man"), names(find(q)))
        assertEquals(listOf("Pokémon"), names(find("pokemon")))
        assertEquals(listOf("Gru"), names(find("despicable")))
        assertEquals(5, find("  ").cards.size)
        assertEquals(0, find("zzz").cards.size)
    }

    @Test fun `any choice in a group, and every group at once`() {
        assertEquals(listOf("Spider-Man", "Batman"), names(find(f = RoadFilters(genres = setOf(RoadGenre.SUPERHERO)))))
        assertEquals(listOf("Spider-Man", "Batman", "Gru", "Pokémon"), names(find(f = RoadFilters(genres = setOf(RoadGenre.SUPERHERO, RoadGenre.ANIMATION)))))
        assertEquals(listOf("Batman"), names(find(f = RoadFilters(genres = setOf(RoadGenre.SUPERHERO), sizes = setOf(RoadSize.MEDIUM)))))
        assertEquals(listOf("Pokémon"), names(find(f = RoadFilters(kinds = setOf(RoadKind.BOTH)))))
        assertEquals(listOf("Pokémon", "Dark"), names(find(f = RoadFilters(languages = setOf("es", "de")))))
        assertEquals(4, find(f = RoadFilters(hideAdded = true), added = setOf("%016x".format(2))).cards.size)
    }

    @Test fun `each choice says how many it would show`() {
        val s = find(f = RoadFilters(genres = setOf(RoadGenre.SUPERHERO)))
        assertEquals(2, s.count(RoadGenre.ANIMATION))
        assertEquals(1, s.count(RoadSize.SHORT))
        assertEquals(0, s.count(RoadKind.SHOWS))
        assertEquals(1, find("dark", RoadFilters(genres = setOf(RoadGenre.SUPERHERO))).count("en"))
        assertEquals(0, find("dark", RoadFilters(genres = setOf(RoadGenre.SUPERHERO))).count("de"))
    }

    @Test fun `your own language comes first, except by name`() {
        assertEquals(listOf("Spider-Man", "Batman", "Gru", "Pokémon", "Dark"), names(find()))
        assertEquals(listOf("Batman", "Dark", "Gru", "Pokémon", "Spider-Man").sorted(), names(find(sort = RoadSort.NAME)).sorted())
        assertEquals("Batman", names(find(sort = RoadSort.NAME)).first())
        assertEquals("Spider-Man", names(find(sort = RoadSort.NEWEST)).first())
        assertEquals("Spider-Man", names(find(sort = RoadSort.LIKED)).first())
    }

    @Test fun `only choices there are any of, and taking one off again`() {
        assertEquals(listOf(RoadGenre.ACTION, RoadGenre.ANIMATION, RoadGenre.COMEDY, RoadGenre.SUPERHERO), finder.genres)
        assertEquals("en", finder.languages.first())
        assertEquals(setOf("en", "es", "de"), finder.languages.toSet())
        val all = listOf(RoadGenre.ACTION, RoadKind.SHOWS, RoadSize.LONG, "es", RoadFilters.NotAdded)
        val on = all.fold(RoadFilters(), RoadFilters::flip)
        assertEquals(all, on.picked)
        assertEquals(RoadFilters(), all.fold(on, RoadFilters::flip))
        assertEquals(5, finder.all.size)
        assertNull(finder.all.first { it.card.name == "Gru" }.card.lang)
    }
}
