package com.nuvio.app.livetv.data

import android.app.Application
import com.nuvio.app.features.streams.StreamBehaviorHints
import com.nuvio.app.features.streams.StreamItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [34])
class ChannelPlanTest {
    private val before = TimeZone.getDefault()
    private val zone = ZoneId.of("America/New_York")
    private val minute = 60_000L
    private val everyDay = (0..6).toSet()

    @Before fun zone() = TimeZone.setDefault(TimeZone.getTimeZone(zone))
    @After fun restore() = TimeZone.setDefault(before)

    // Monday, March 3 2025. The clocks go forward on Sunday, March 9.
    private fun time(day: Int, hour: Int, min: Int = 0) =
        LocalDateTime.of(2025, 3, day, hour, min).atZone(zone).toInstant().toEpochMilli()

    private fun item(show: String, n: Int, minutes: Int, type: String = "series") = CustomChannelEntry(
        parentType = type, parentId = show, parentTitle = show, videoId = "$show:1:$n",
        season = if (type == "movie") null else 1, episode = if (type == "movie") null else n,
        title = "$show $n", durationMs = minutes * minute
    )

    private val entries = (1..20).map { item("mix", it, 23) } + (1..5).map { item("night", it, 47) } +
        listOf(item("film", 1, 110, "movie"), item("film2", 1, 95, "movie"))

    private fun channel(vararg slots: ChannelSlot, only: Set<String> = setOf("series:night"), shuffle: Boolean = true) =
        CustomChannelDef("chan", "Chan", "", time(3, 10), shuffle, "", entries, ChannelPlan(slots.toList(), only))

    private fun night(vararg days: Int, wait: Boolean = false, eps: Int = 1, shuffled: Boolean = false) =
        ChannelSlot("n", "series:night", 20 * 60, if (days.isEmpty()) everyDay else days.toSet(), eps, shuffled, wait)

    private fun scheduleOf(def: CustomChannelDef) = CustomChannels.scheduleFor(def)

    @Test fun `a slot starts on time each day and carries on with the next episode`() {
        val schedule = scheduleOf(channel(night()))
        (3..14).forEachIndexed { i, day ->
            val slot = schedule.at(time(day, 20))!!
            assertEquals("night:1:${i % 5 + 1}", slot.episode.videoId)
            assertTrue("day $day", time(day, 20) - slot.startsMs in 0 until 3 * minute)
        }
    }

    @Test fun `slot only titles stay out of the mix and days off are respected`() {
        val schedule = scheduleOf(channel(night(0, 2)))
        val shown = schedule.planned()!!.between(time(3, 0), time(10, 0)).filter { schedule.episodes[it.index].parentId == "night" }
        assertEquals(2, shown.size)
        assertTrue(shown.all { it.slotId == "n" })
    }

    @Test fun `every moment is covered once and lookups agree with the guide`() {
        val def = channel(night(eps = 3), ChannelSlot("m", ChannelSlot.MOVIES, 23 * 60 + 15, everyDay, shuffled = true))
        val schedule = scheduleOf(def)
        val shows = schedule.planned()!!.between(time(3, 0), time(17, 0))
        shows.zipWithNext().forEach { (a, b) -> assertEquals(a.endMs, b.startMs) }
        val fresh = scheduleOf(def)
        // Asked in the opposite order, a new copy still gives the same answers.
        shows.reversed().forEach { show ->
            val slot = fresh.at(show.startMs)!!
            assertEquals(show.startMs, slot.startsMs)
            assertEquals(show.durationMs, slot.episode.durationMs)
            assertEquals(show.cut, slot.cut)
            assertEquals(slot, fresh.at(show.endMs - 1)!!.copy(offsetMs = 0))
        }
        val programs = schedule.programsInWindow(time(4, 0), time(5, 0), "Chan")
        programs.zipWithNext().forEach { (a, b) -> assertEquals(a.stopMs, b.startMs) }
    }

    @Test fun `letting the show finish starts late and cuts nothing`() {
        val schedule = scheduleOf(channel(night(wait = true)))
        val shows = schedule.planned()!!.between(time(3, 0), time(10, 0))
        assertFalse(shows.any { it.cut })
        shows.filter { it.slotId == "n" }.forEach { show ->
            val local = java.time.Instant.ofEpochMilli(show.startMs).atZone(zone)
            assertTrue(local.toString(), local.hour * 60 + local.minute in 19 * 60 + 57..21 * 60 + 50)
        }
    }

    @Test fun `a slot can run past midnight`() {
        val schedule = scheduleOf(channel(ChannelSlot("m", "movie:film", 23 * 60 + 30, setOf(0))))
        assertEquals("film", schedule.at(time(4, 0, 30))!!.episode.parentId)
    }

    @Test fun `an edit carries each slot on from where it was`() {
        val def = channel(night())
        val carried = scheduleOf(def).planCarriedTo(time(6, 12))
        assertEquals("night:1:4", carried.slots.single().next)
        assertTrue(carried.played > 0)
        val edited = scheduleOf(def.copy(anchorMs = time(6, 12), plan = carried))
        assertEquals("night:1:4", edited.at(time(6, 20, 5))!!.episode.videoId)
    }

    @Test fun `a film longer than every gap still gets its turn`() {
        val def = CustomChannelDef("c", "C", "", time(3, 0), false, "",
            listOf(item("long", 1, 400, "movie"), item("night", 1, 30), item("mix", 1, 23)),
            ChannelPlan((0..3).map { ChannelSlot("s$it", "series:night", it * 360, everyDay) }))
        val shown = scheduleOf(def).planned()!!.between(time(3, 0), time(6, 0)).map { it.index }.toSet()
        assertEquals(setOf(0, 1, 2), shown)
    }

    @Test fun `with every title in a slot the gaps still play something`() {
        val def = channel(night(), only = setOf("series:night", "series:mix", "movie:film", "movie:film2"))
        assertNotNull(scheduleOf(def).at(time(3, 12)))
    }

    @Test fun `plans and rules are saved, and plain channels are written as before`() {
        val sources = ChannelSources(true, listOf("B", "*", "A"), setOf("C"), 1080, 5, true,
            mapOf("series:night" to ChannelPin("B", 1080, "WEB", "g")))
        val def = channel(night(0, 4, eps = 2, wait = true)).copy(sources = sources)
        assertEquals(def, CustomChannels.decode(CustomChannels.encode(listOf(def))).single())
        val plain = def.copy(plan = ChannelPlan.NONE, sources = ChannelSources.NONE)
        val text = CustomChannels.encode(listOf(plain))
        assertFalse(text.contains("\"plan\"") || text.contains("\"sources\""))
        assertEquals(plain, CustomChannels.decode(text).single())
    }

    @Test fun `removing a title drops its slots and picks`() {
        val def = channel(night(), ChannelSlot("m", ChannelSlot.MOVIES, 0, everyDay)).copy(
            entries = entries.filter { it.parentId == "mix" },
            sources = ChannelSources(pins = mapOf("series:night|1x1" to ChannelPin("A"), "series:mix" to ChannelPin("A")))
        ).tidied()
        assertTrue(def.plan.slots.isEmpty() && def.plan.slotOnly.isEmpty())
        assertEquals(setOf("series:mix"), def.sources.pins.keys)
    }

    private fun stream(addon: String, name: String, path: String, gb: Double = 0.0) = StreamItem(
        name = name, url = "https://streams.test/$path", addonName = addon, addonId = addon,
        behaviorHints = StreamBehaviorHints(videoSize = (gb * 1e9).toLong())
    )

    private fun links(rules: ChannelSources, vararg streams: StreamItem) =
        SeriesChannels.playableLinks(streams.toList(), entries.first().toSeriesEpisode(), 0, sources = rules).map { it.url.substringAfterLast('/') }

    @Test fun `source rules filter and order links`() {
        val all = arrayOf(stream("A", "1080p WEB-DL", "a", 3.0), stream("B", "720p", "b", 1.0),
            stream("B", "2160p BluRay", "b4k", 20.0), stream("C", "1080p", "c"))
        assertEquals(setOf("a", "b", "b4k", "c"), links(ChannelSources.NONE, *all).toSet())
        assertEquals(listOf("b", "a"),
            links(ChannelSources(true, listOf("B", "A"), setOf("C"), maxHeight = 1080, maxGb = 5), *all))
        assertEquals(listOf("a"), links(ChannelSources(true, listOf("A"), setOf("*")), *all))
        assertEquals("b4k", links(ChannelSources(pins = mapOf("series:mix" to ChannelPin("B", 2160, "BluRay"))), *all).first())
    }

    @Test fun `a picked remux beats another release of the same group`() {
        fun grouped(name: String, id: String) = stream("B", name, id, 20.0).let {
            it.copy(behaviorHints = it.behaviorHints.copy(bingeGroup = "g"))
        }
        val web = grouped("2160p WEB-DL HDR", "web")
        val remux = grouped("2160p BluRay REMUX HDR", "remux")
        listOf(web to "web", remux to "remux").forEach { (picked, id) ->
            val rules = ChannelSources(pins = mapOf("series:mix" to ChannelSources.pinOf(picked)))
            assertEquals(id, links(rules, web, remux).first())
            assertEquals(id, links(rules, remux, web).first())
        }
    }

    @Test fun `the guide file keeps the plan`() {
        val def = channel(night(eps = 2))
        assertEquals(def.plan, SeriesChannels.readScheduleText(SeriesChannels.writeScheduleText(scheduleOf(def)))!!.plan)
    }
}
