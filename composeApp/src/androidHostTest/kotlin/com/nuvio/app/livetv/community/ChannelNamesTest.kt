package com.nuvio.app.livetv.community

import com.nuvio.app.roads.RoadNames
import com.nuvio.app.roads.TitleNames
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertSame

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ChannelNamesTest {
    private val before = Locale.getDefault()
    @Before fun spanish() = Locale.setDefault(Locale("es", "MX"))
    @After fun back() = Locale.setDefault(before)

    private val names = RoadNames(mapOf("tt0000001" to TitleNames("Los Simpson", setOf("The Simpsons", "Les Simpson"), 1)))
    private fun card(name: String, lang: String?, title: String? = null) = CommunityJson.card(JSONObject(
        """{"id":"00000000000000aa","name":"x","by":"Fox","at":1,"shows":2,"movies":0,"videos":9,"pics":[["tt0000001","The Simpsons"],["tt0000002","Friends"]],"main":{"title":"The Simpsons","at":60,"days":[1]}}"""
    ).put("name", name).apply { if (lang != null) put("lang", lang); if (title != null) put("title", title) })!!

    @Test fun `a channel gets its show's official name, or else the translation`() {
        assertEquals("Los Simpson", names.of(card("Les Simpson", "fr", "Los Simpsones")).name)
        assertEquals("Mi canal", names.of(card("Ma chaîne", "fr", "Mi canal")).name)
        assertEquals("Ma chaîne", names.of(card("Ma chaîne", "fr")).name)
        assertEquals("The Simpsons", names.of(card("The Simpsons", "es")).name)
    }

    @Test fun `what it plays has its official names, and what has none stays`() {
        val c = names.of(card("Mix", null))
        assertEquals(listOf("Los Simpson", "Friends"), c.pics.map { it.second })
        assertEquals("Los Simpson", c.main!!.title)
        val plain = card("Mix", null)
        assertSame(plain, RoadNames().of(plain))
    }
}
