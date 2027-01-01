package com.nuvio.app.livetv.community

import android.app.Application
import com.nuvio.app.roads.ShareStatus
import com.nuvio.app.livetv.data.ChannelPlan
import com.nuvio.app.livetv.data.ChannelShare
import com.nuvio.app.livetv.data.ChannelSlot
import com.nuvio.app.livetv.data.CustomChannelDef
import com.nuvio.app.livetv.data.CustomChannelEntry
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

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [34])
class ChannelPackTest {
    private fun video(show: String, season: Int, n: Int, name: String = "Show $show") = CustomChannelEntry("series", show, name, "$show:$season:$n", season, n, "E$n", 30 * 60_000L)
    private val film = CustomChannelEntry("movie", "tt0000003", "Film", "tt0000003", null, null, "Film", 120 * 60_000L)
    private val a = "tt0000001"
    private val def = CustomChannelDef(
        "c", "My  Channel", "https://secret.example/poster.jpg", 0L, true, "",
        listOf(video(a, 2, 1), video(a, 2, 2), video(a, 2, 4), video(a, 3, 1), film, video("kitsu:9", 1, 1, "Unknown show")),
        plan = ChannelPlan(
            listOf(ChannelSlot("x", "series:$a", 480, setOf(0, 1), 2), ChannelSlot("y", ChannelSlot.MOVIES, 1200, setOf(5), 1), ChannelSlot("z", "series:kitsu:9", 60, setOf(2), 1)),
            slotOnly = setOf("movie:tt0000003")
        )
    )

    @Test fun `a channel survives being sent and read back`() {
        val (pack, left) = ChannelPack.of(def)
        assertEquals(listOf("Unknown show"), left)
        assertEquals("My Channel", pack!!.name)
        assertEquals(mapOf(2 to listOf(1..2, 4..4), 3 to listOf(1..1)), pack.titles[0].seasons)
        assertEquals(listOf(0, PackSlot.ANY_MOVIE), pack.slots.map { it.title })
        assertEquals(setOf(1), pack.slotOnly)
        assertEquals(pack, ChannelPack.parse(JSONObject(pack.toJson().toString())))
        assertEquals(pack.content(), ChannelPack.of(def.copy(id = "other", poster = "")).first!!.content())
        assertNotEquals(pack.content(), ChannelPack.of(def.copy(shuffle = false)).first!!.content())
    }

    @Test fun `nothing of the person's own setup is sent`() {
        val sent = ChannelPack.of(def).first!!.toJson().toString()
        assertFalse("secret" in sent)
        assertFalse("kitsu" in sent)
        assertFalse("http" in sent)
    }

    @Test fun `a channel with nothing others could look up can't be shared`() {
        assertNull(ChannelPack.of(def.copy(entries = listOf(video("kitsu:9", 1, 1)))).first)
    }

    @Test fun `adding keeps the picked episodes and leaves out what isn't found`() {
        val pack = ChannelPack.of(def).first!!
        val all = (1..3).flatMap { s -> (1..5).map { video(a, s, it) } }
        val (entries, plan) = pack.build(mapOf(0 to all))
        assertEquals(listOf("$a:2:1", "$a:2:2", "$a:2:4", "$a:3:1"), entries.map { it.videoId })
        assertEquals("series:$a", plan.slots.first().what)
        assertTrue(plan.slotOnly.isEmpty())
        assertTrue(pack.build(emptyMap()).first.isEmpty())
    }

    @Test fun `a day shows its set times and what plays between them`() {
        val pack = ChannelPack.of(def).first!!
        assertEquals(listOf(DayPart(0, 480, null), DayPart(480, 540, 0, 2), DayPart(540, 1440, null)), dayParts(pack, 0))
        assertEquals(listOf(DayPart(0, 1440, null)), dayParts(pack, 3))
        assertEquals(listOf(DayPart(0, 1200, null), DayPart(1200, 1320, -1), DayPart(1320, 1440, null)), dayParts(pack, 5))
        val busy = pack.copy(slots = (0 until 20).map { PackSlot(0, it * 60 + 25, setOf(0), 1, false, false) })
        assertEquals(20, dayParts(busy, 0).count { it.title != null })
        val late = pack.copy(slots = listOf(PackSlot(0, 1430, setOf(0), 5, false, false)))
        assertTrue(dayParts(late, 0).all { it.from < it.until && it.until <= 1440 })
    }

    private val id = "0123456789abcdef"
    private fun card(id: String) = """{"id":"$id","name":"N","by":"B","adds":3,"likes":4,"at":1,"shuffle":true,"shows":1,"movies":0,"videos":9,"pics":[["$a","S"]],"main":{"title":"S","at":480,"days":[0,1]},"why":1}"""

    @Test fun `answers are read and broken cards are skipped`() {
        val l = CommunityJson.listing(JSONObject("""{"channels":[${card(id)},${card("../bad")}],"more":true,"spot":[${card(id)}]}"""), "channels", CommunityJson::card)
        assertEquals(listOf(id), l.items.map { it.id })
        assertEquals(1, l.spot.single().why)
        assertEquals(MainTime("S", 480, setOf(0, 1)), l.items.single().main)
        assertTrue(l.more && !l.loading)
        val me = CommunityJson.me(JSONObject("""{"week":7,"maps":[],"channels":[{"id":"$id","name":"N","status":"waiting","live":true,"reason":null,"adds":1,"likes":2,"spot":false}],"liked":["x"]}"""))
        assertEquals(ShareStatus.WAITING, me.channels.single().status)
        assertNull(me.channels.single().reason)
    }

    @Test fun `your channels join what is here with what was shared`() {
        val link = ChannelShare(id, "me", "")
        val own = OwnShare(id, "N", ShareStatus.LIVE, true, null, 0, 0, false)
        val gone = own.copy(id = "f".repeat(16), name = "Gone")
        val me = CommunityMe(1, listOf(own, gone), emptyList(), emptySet())
        val shared = def.copy(share = link)
        assertEquals(listOf(own, gone), ownChannels(listOf(shared), me, "me").map { it.own })
        assertEquals(listOf("c", gone.id), ownChannels(listOf(shared), me, "me").map { it.key })
        assertTrue(ownChannels(listOf(shared), null, "me").single().unknown)
        assertFalse(ownChannels(listOf(shared), null, "someone else").single().unknown)
    }
}
