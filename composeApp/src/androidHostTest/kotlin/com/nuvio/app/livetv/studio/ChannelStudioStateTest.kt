package com.nuvio.app.livetv.studio

import com.nuvio.app.livetv.data.ChannelPlan
import com.nuvio.app.livetv.data.ChannelSlot
import com.nuvio.app.livetv.data.CustomChannelDef
import com.nuvio.app.livetv.data.CustomChannelEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelStudioStateTest {
    private fun video(show: String, season: Int, n: Int, id: String = "$show:$season:$n") = CustomChannelEntry(
        parentType = "series", parentId = show, parentTitle = show, videoId = id,
        season = season, episode = n, title = "E$n", durationMs = 30 * 60_000L
    )

    private fun title(show: String) = StudioTitle("series:$show", show, null, (1..2).flatMap { s -> (1..4).map { video(show, s, it) } })
    private val film = CustomChannelEntry("movie", "film", "Film", "film", null, null, "Film", 120 * 60_000L)
    private val def = CustomChannelDef(
        "c", "Chan", "", 0L, true, "", listOf(video("a", 1, 2), film, video("b", 1, 1))
    )

    private fun slot(id: String, at: Int, day: Int, what: String = "series:a", eps: Int = 1) =
        ChannelSlot(id, what, at, setOf(day), eps)

    @Test fun `picked episodes stay in order and in the title's place`() {
        val all = title("b")
        val more = def.withVideos(all, listOf(video("b", 1, 3), video("b", 1, 2)), on = true)
        assertEquals(listOf("a:1:2", "film", "b:1:1", "b:1:2", "b:1:3"), more.entries.map { it.videoId })
        val a = more.withVideos(title("a"), title("a").entries.filter { it.season == 1 }, on = true)
        assertEquals(listOf("a:1:1", "a:1:2", "a:1:3", "a:1:4", "film"), a.entries.take(5).map { it.videoId })
        assertEquals(3, a.withVideos(title("a"), title("a").entries, on = false).entries.count { it.parentId == "b" })
    }

    @Test fun `an episode saved under another video id is not added twice`() {
        val other = title("a").copy(entries = (1..4).map { video("a", 1, it, "kitsu:$it") })
        val picked = def.withVideos(other, other.entries, on = true).entries.filter { it.parentId == "a" }
        assertEquals(listOf("kitsu:1", "a:1:2", "kitsu:3", "kitsu:4"), picked.map { it.videoId })
    }

    @Test fun `overlaps are found both ways, across midnight and across the week`() {
        val long = slot("x", 23 * 60, 6, "movie:film")
        val monday = slot("y", 30, 0)
        val plan = def.copy(plan = ChannelPlan(listOf(long, monday)))
        assertEquals("x" to "y", plan.clashOf(monday)?.let { it.first.id to it.second.id })
        assertEquals("x" to "y", plan.clashOf(long)?.let { it.first.id to it.second.id })
        assertNull(plan.copy(plan = ChannelPlan(listOf(long, slot("y", 60, 0)))).clashOf(long))
    }

    @Test fun `a title found for a slot joins the channel only when the slot is added`() {
        val s = ChannelStudioState(def, def)
        s.newSlot(title("new"))
        assertEquals("series:new", s.slot!!.what)
        assertTrue("series:new" in s.working().titleKeys)
        s.back()
        assertEquals(def, s.def)
        s.newSlot(title("new"))
        s.keepSlot()
        assertTrue("series:new" in s.def.titleKeys)
        assertFalse(s.def.playsAnyTime("series:new"))
        assertNull(s.slot)
    }

    @Test fun `only a change is worth asking about`() {
        val s = ChannelStudioState(def, def)
        assertFalse(s.back())
        assertFalse(s.changed)
        s.def = s.def.withAnyTime("series:a", false)
        assertTrue(s.changed)
        // Picks carried in from the quick card count as changes.
        assertTrue(ChannelStudioState(def, def.copy(entries = def.entries.take(1))).changed)
    }

    @Test fun `a slot needs a day and a title`() {
        val s = ChannelStudioState(def.copy(entries = emptyList()), null)
        s.newSlot()
        assertNull(s.slot)
        val t = ChannelStudioState(def, def)
        t.newSlot()
        t.toggleSlotDay(t.day)
        assertFalse(t.keepSlot())
        assertTrue(t.slot != null && t.def.plan.slots.isEmpty())
    }


    @Test fun `removing a title takes its slots and leaves the rest`() {
        val s = ChannelStudioState(def.copy(plan = ChannelPlan(listOf(slot("x", 0, 0), slot("y", 60, 0, "series:b")))), null)
        s.removeTitle("series:a")
        assertEquals(listOf("y"), s.def.plan.slots.map { it.id })
    }

    private fun release(addon: String, name: String, group: String? = null) = com.nuvio.app.features.streams.StreamItem(
        name = name, url = "https://cdn.example/$addon/$name", addonName = addon, addonId = addon,
        behaviorHints = com.nuvio.app.features.streams.StreamBehaviorHints(bingeGroup = group, filename = name)
    )

    @Test fun `sources name what people look for, one of each kind`() {
        val found = StudioRelease.kindsOf(
            listOf(
                release("A", "Film.2024.1080p.WEB-DL.x264.mkv"),
                release("A", "Film.2024.2160p.BluRay.REMUX.DV.HDR10.HEVC.mkv"),
                release("A", "Film.2024.2160p.WEB-DL.HDR10+.x265.mkv"),
                release("A", "Film.2024.2160p.WEB-DL.HDR10+.x265-OTHER.mkv"),
                release("B", "Film.2024.2160p.BluRay.HDR.x265.mkv")
            ), perAddon = 40
        )
        assertEquals(
            listOf(
                listOf("4K", "Remux", "DV"), listOf("4K", "Blu-ray", "HDR"),
                listOf("4K", "WEB", "HDR10+"), listOf("1080p", "WEB")
            ),
            found.map { it.pin.traits }
        )
    }

    @Test fun `a picked remux is looked for before a web release of the same group`() {
        val remux = release("A", "Film.2024.2160p.BluRay.REMUX.HDR.mkv", "g")
        val web = release("A", "Film.2024.2160p.WEB-DL.HDR.mkv", "g")
        val sources = com.nuvio.app.livetv.data.ChannelSources(
            pins = mapOf("movie:film" to com.nuvio.app.livetv.data.ChannelSources.pinOf(remux))
        )
        val again = com.nuvio.app.livetv.data.ChannelSources.fromJson(sources.toJson())
        assertEquals(sources, again)
        val exact = com.nuvio.app.livetv.data.ChannelSources.pinOf(remux)
        assertTrue(exact.remux && !com.nuvio.app.livetv.data.ChannelSources.pinOf(web).remux)
    }

    @Test fun `sources name their sound, and each sound is its own choice`() {
        fun sound(name: String) = com.nuvio.app.livetv.data.ChannelSources.soundOf(release("A", name))
        assertEquals("Atmos", sound("Film.2160p.REMUX.TrueHD.7.1.Atmos.mkv"))
        assertEquals("DTS:X", sound("Film.2160p.REMUX.DTS-X.7.1.mkv"))
        assertEquals("DTS", sound("Film.1080p.BluRay.DTS.x264.mkv"))
        assertEquals("DTS", sound("Film.1080p.BluRay.DTS.x265-GRP.mkv"))
        assertEquals("DTS-HD", sound("Film.1080p.BluRay.DTS-HD.MA.5.1.mkv"))
        assertEquals("TrueHD", sound("Film.1080p.BluRay.TrueHD.5.1.mkv"))
        assertEquals("DD+", sound("Film.1080p.WEB-DL.DDP5.1.H.264.mkv"))
        assertEquals("DD", sound("Film.1080p.BluRay.DD5.1.x264.mkv"))
        assertEquals("AAC", sound("Film.1080p.WEB-DL.AAC2.0.mkv"))
        assertEquals("", sound("Film.1080p.WEB-DL.mkv"))

        val found = StudioRelease.kindsOf(
            listOf(release("A", "Film.1080p.WEB-DL.AAC.mkv"), release("A", "Film.1080p.WEB-DL.DDP5.1.Atmos.mkv")), perAddon = 40
        )
        assertEquals(listOf("Atmos", "AAC"), found.map { it.pin.sound })
    }

    @Test fun `a name stays on one line and within its length`() {
        val s = ChannelStudioState(def, def)
        s.rename("Night\nshift")
        assertEquals("Night shift", s.def.name)
        s.rename("x".repeat(99))
        assertEquals(ChannelStudioState.MAX_NAME, s.def.name.length)
    }
}
