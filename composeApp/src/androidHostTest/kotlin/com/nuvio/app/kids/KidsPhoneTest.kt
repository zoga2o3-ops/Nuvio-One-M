package com.nuvio.app.kids

import com.nuvio.app.features.kids.*
import com.nuvio.app.features.player.PlayerLaunch
import com.nuvio.app.features.player.PlayerLaunchStore
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.music.MusicPrefs
import com.nuvio.app.navigation.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class KidsPhoneTest {
    @Before fun start() {
        MusicPrefs.initialize(RuntimeEnvironment.getApplication())
        KidsProfiles.forgetForTests()
        KidsRatings.forgetForTests()
    }

    private fun kid(changed: Long, vararg live: String) = KidsRules(on = true, pin = "a:b", live = live.toSet(), changed = changed)

    @Test fun `rules saved by the TV are read and come back the same`() {
        val tv = """{"on":true,"pin":"5a:77","recovery":"9b:12","ratings":["G","PG"],"hideUnrated":false,"live":["p|a|Pip"],"tube":[{"id":"UC1","name":"Crafts"},{"id":"UC2","name":"Songs","image":"i"}],"roads":{"toy":{"name":"Toy","titles":["tt1","tmdb:movie:5"]}},"titles":{"Film":["tt9"]},"from":3,"changed":77}"""
        val r = KidsRules.decode(tv)
        assertEquals(KidsRules(true, "5a:77", "9b:12", setOf("G", "PG"), false, setOf("p|a|Pip"), listOf(KidsTubeChannel("UC1", "Crafts"), KidsTubeChannel("UC2", "Songs", "i")),
            mapOf("toy" to KidsRoad("Toy", setOf("tt1", "tmdb:movie:5"))), mapOf("Film" to setOf("tt9")), 3, changed = 77), r)
        assertEquals(r, KidsRules.decode(r.encode()))
    }

    @Test fun `the PIN and the recovery code are never stored as they are`() {
        val code = KidsSeal.newCode()
        val seal = KidsSeal.seal("4321")
        assertFalse("4321" in seal)
        assertTrue(KidsSeal.matches("4321", seal))
        assertFalse(KidsSeal.matches("4322", seal))
        assertTrue(KidsSeal.codeMatches(KidsSeal.shownCode(code), KidsSeal.seal(code)))
    }

    @Test fun `the newest rules win and a bad copy changes nothing`() {
        KidsProfiles.change(4) { it.copy(on = true, pin = "a:b", live = setOf("old")) }
        val mine = KidsProfiles.rules(4)
        assertFalse(KidsProfiles.take(4, kid(mine.changed - 1, "x").encode()))
        assertFalse(KidsProfiles.take(4, "{broken"))
        assertFalse(KidsProfiles.take(4, kid(mine.changed + 5).copy(pin = "").encode()))
        assertFalse(KidsProfiles.take(1, kid(9, "x").encode()))
        assertEquals(mine, KidsProfiles.rules(4))
        assertTrue(KidsProfiles.take(4, kid(mine.changed + 9, "new").encode()))
        assertEquals(setOf("new"), KidsProfiles.rules(4).live)
    }

    @Test fun `a kids profile is only left with its PIN`() {
        KidsProfiles.change(2) { it.copy(on = true, pin = KidsSeal.seal("1234")) }
        ProfileRepository.selectProfile(2)
        assertTrue(KidsProfiles.on)
        ProfileRepository.selectProfile(1)
        assertEquals(2, ProfileRepository.activeProfileId)
        assertTrue(KidsProfiles.check(2, "1234"))
        KidsProfiles.leave()
        KidsProfiles.stayed()
        ProfileRepository.selectProfile(1)
        assertEquals(2, ProfileRepository.activeProfileId)
        KidsProfiles.leave()
        ProfileRepository.selectProfile(1)
        assertEquals(1, ProfileRepository.activeProfileId)
        assertFalse(KidsProfiles.on)
    }

    private fun launch(type: String, id: String, video: String, vod: Boolean = false) =
        PlayerRoute(PlayerLaunchStore.put(PlayerLaunch(profileId = 2, title = "x", sourceUrl = "x", streamTitle = "x", providerName = "x", contentType = type, videoId = video, parentMetaId = id, parentMetaType = type, providerVod = vod)))

    @Test fun `only pages a child may use open`() {
        KidsProfiles.change(2) { it.copy(on = true, pin = "a:b", live = setOf("p|a"), roads = mapOf("toy" to KidsRoad("Toy", emptySet()))) }
        KidsProfiles.setProfile(2)
        assertEquals(KidsPage.Open, kidsPage(TabsRoute))
        assertEquals(KidsPage.Off, kidsPage(CurioRoute()))
        assertEquals(KidsPage.Off, kidsPage(HubRoute("community")))
        assertEquals(KidsPage.Open, kidsPage(HubRoute("road", "toy")))
        assertEquals(KidsPage.Off, kidsPage(HubRoute("road", "other")))
        assertEquals(KidsPage.Parent, kidsPage(AccountSettingsRoute()))
        assertTrue(kidsPage(DetailRoute("movie", "tt1")) is KidsPage.Title)
        assertEquals(KidsPage.Open, kidsPage(launch("livetv", "livetv:p|a", "p|a")))
        assertEquals(KidsPage.Open, kidsPage(launch("livetv-catchup", "livetv:ts:p|a", "ts:p|a")))
        assertEquals(KidsPage.Off, kidsPage(launch("livetv", "livetv:p|b", "p|b")))
        assertEquals(KidsPage.Off, kidsPage(launch("livetv", "livetv:p|a", "p|a", vod = true)))
        assertEquals(KidsPage.Off, kidsPage(launch("youtube", "youtube:v1", "v1")))
        KidsTube.approve("v1")
        assertEquals(KidsPage.Open, kidsPage(launch("youtube", "youtube:v1", "v1")))
        assertTrue(kidsPage(launch("movie", "tt1", "tt1")) is KidsPage.Title)
        assertEquals(KidsPage.Off, kidsPage(PlayerRoute(987654)))
    }

    @Test fun `the turning titles are filled up from the rows, made for children first`() {
        fun title(id: String, genre: String, art: String? = "art") =
            com.nuvio.app.features.home.MetaPreview(id = id, type = "movie", name = id, banner = art, genres = listOf(genre))
        val rows = listOf(com.nuvio.app.features.home.HomeCatalogSection(
            "k", "t", "s", "a", com.nuvio.app.features.catalog.CatalogTarget.Addon("m", "movie", "c", supportsPagination = false),
            listOf(title("cartoon", "Animation"), title("plain", "Drama"), title("no art", "Family", null), title("hero", "Drama"))))
        assertEquals(listOf("cartoon", "hero", "plain"), KidsRatings.hero(listOf(title("hero", "Drama")), rows).map { it.id })
        assertTrue(KidsRatings.hero(emptyList(), emptyList()).isEmpty())
    }

    @Test fun `titles go by their rating, and by what a parent allowed`() = runBlocking {
        KidsRatings.numberOf = { id, _, _ -> id.removePrefix("tt").toInt() }
        KidsRatings.lookUp = { n, _ -> when (n) { 1 -> mapOf("US" to listOf("PG")); 2 -> mapOf("US" to listOf("R")); 3 -> emptyMap(); else -> null } }
        KidsProfiles.change(2) { it.copy(on = true, pin = "a:b", titles = mapOf("Picked" to setOf("tt9"))) }
        assertTrue("another profile isn't limited", KidsRatings.allows("tt2", "movie"))
        KidsProfiles.setProfile(2)
        assertEquals(listOf("tt1", "tt9"), KidsRatings.keep(listOf("tt1", "tt2", "tt3", "tt4", "tt9")) { KidsRatings.allows(it, "movie") })
        KidsProfiles.allowOnce(listOf("tt2"))
        assertTrue(KidsRatings.allows("tt2", "movie"))
        KidsProfiles.setProfile(1)
        KidsProfiles.setProfile(2)
        assertFalse(KidsRatings.allows("tt2", "movie"))
    }

    @Test fun `Setup Sync keeps the newest rules`() {
        val ids = listOf(1, 2, 3)
        (2..6).forEach(KidsProfiles::remove)
        fun rules(text: String) = Json.parseToJsonElement(text).jsonObject.mapValues { KidsRules.decode((it.value as JsonPrimitive).content) }
        fun text(vararg r: Pair<Int, KidsRules>) = JsonObject(r.associate { (id, k) -> "$id" to JsonPrimitive(k.encode()) }).toString()
        assertEquals("", KidsSync.outgoing("me", "", ids))
        KidsProfiles.change(2) { it.copy(on = true, pin = "a:b", live = setOf("phone")) }
        KidsSync.take("me", "", ids)
        val first = KidsSync.outgoing("me", "", ids)
        assertEquals(setOf("phone"), rules(first).getValue("2").live)
        // The TV writes the same thing a little differently: that is not a change.
        val fromTv = first.replace("{\"2\"", "{ \"2\"")
        assertEquals(fromTv, KidsSync.outgoing("me", fromTv, ids))
        // The TV changed it later, and has a profile this phone doesn't know.
        val later = text(2 to kid(rules(first).getValue("2").changed + 1, "tv"), 5 to kid(4, "five"))
        KidsSync.take("me", later, ids)
        assertEquals(setOf("tv"), KidsProfiles.rules(2).live)
        assertEquals(later, KidsSync.outgoing("me", later, ids))
        KidsProfiles.change(2) { it.copy(hideUnrated = false) }
        assertEquals(setOf("2", "5"), rules(KidsSync.outgoing("me", later, ids)).keys)
        assertFalse(rules(KidsSync.outgoing("me", later, ids)).getValue("2").hideUnrated)
        // Profiles not known yet: nothing is decided.
        KidsSync.take("somebody", "", emptyList())
        assertTrue(KidsProfiles.rules(2).on)
        // Another account: its own choices, not these, and these are never sent there.
        assertEquals("", KidsSync.outgoing("somebody", "", ids))
        KidsSync.take("somebody", "", ids)
        assertFalse(KidsProfiles.rules(2).on)
    }

    @Test fun `Drive keeps the newest rules of each profile`() {
        KidsProfiles.change(6) { it.copy(on = true, pin = "a:b", live = setOf("here")) }
        val at = KidsProfiles.rules(6).changed
        val mine = KidsDrive.export(buildJsonObject { put("playlists", "[]") }, listOf(1, 6))
        fun saved(vararg r: Pair<Int, KidsRules>) = buildJsonObject { put(KidsDrive.KEY, JsonObject(r.associate { (id, k) -> "$id" to JsonPrimitive(k.encode()) }).toString()) }
        assertEquals("[]", (mine["playlists"] as JsonPrimitive).content)
        assertEquals(emptyList<Int>(), KidsDrive.import(KidsDrive.join(mine, mine, saved(6 to kid(at - 1, "older"), 3 to kid(7))), listOf(1, 6)))
        assertEquals(listOf(6), KidsDrive.import(KidsDrive.join(mine, mine, saved(6 to kid(at + 9, "newer"), 3 to kid(7))), listOf(1, 6)))
        assertEquals(setOf("newer"), KidsProfiles.rules(6).live)
    }

    @Test fun `a channel's feed gives its videos without the Shorts`() {
        fun entry(id: String, path: String) = "<entry><yt:videoId>$id</yt:videoId><title>T$id</title><link rel=\"alternate\" href=\"https://www.youtube.com/$path\"/><published>2026-12-30T10:00:00+00:00</published></entry>"
        val found = KidsFeeds.parse("<feed xmlns:yt=\"y\">${entry("a", "watch?v=a")}${entry("b", "shorts/b")}</feed>", KidsTubeChannel("UC1", "Crafts"))
        assertEquals(listOf("a"), found.map { it.id })
        assertEquals("UC1", found.single().channelId)
        assertTrue(found.single().published > 0)
    }
}
