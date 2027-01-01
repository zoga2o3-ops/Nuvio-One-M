package com.nuvio.app.kids

import com.nuvio.app.features.kids.*
import com.nuvio.app.music.MusicPrefs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class KidsTimeTest {
    private val real = KidsWatch.clock
    private var now = at(18, 0)

    /** Wednesday unless said otherwise. */
    private fun at(h: Int, m: Int, day: Int = 30, weekday: Int = 3) = KidsMoment((day * 1440L + h * 60 + m) * 60_000, "2026-12-$day", h * 3600 + m * 60, weekday)

    @Before fun start() {
        MusicPrefs.initialize(RuntimeEnvironment.getApplication())
        KidsProfiles.forgetForTests()
        (2..6).forEach(KidsProfiles::remove)
        KidsWatch.forgetForTests()
        KidsWatch.clock = { now }
    }

    @After fun end() {
        KidsWatch.forgetForTests()
        KidsWatch.clock = real
    }

    private fun kid(time: KidsTime) {
        KidsProfiles.change(2) { it.copy(on = true, pin = "a:b", time = time) }
        KidsProfiles.setProfile(2)
    }

    @Test fun `the nearer of the two ends the day`() {
        val t = KidsTime(limit = true, week = 120, weekend = 0, hours = true)
        assertEquals(120 * 60, KidsClock.left(t, KidsDay(), at(17, 0)))
        assertEquals(30 * 60, KidsClock.left(t, KidsDay(), at(19, 30)))
        assertEquals(20 * 60, KidsClock.left(t, KidsDay(used = mapOf("a" to 3600, "b" to 2400)), at(12, 0)))
        assertEquals(0, KidsClock.left(t, KidsDay(), at(20, 0)))
        assertEquals(0, KidsClock.left(t, KidsDay(), at(6, 59)))
        assertEquals("no limit at weekends, only the hours", 60 * 60, KidsClock.left(t, KidsDay(used = mapOf("a" to 80_000)), at(20, 0, weekday = 6)))
        assertEquals(KidsClock.NO_LIMIT, KidsClock.left(KidsTime(), KidsDay(used = mapOf("a" to 80_000)), at(3, 0)))
        assertEquals(KidsClock.NO_LIMIT, KidsClock.left(t, KidsDay(added = mapOf("x" to KidsAdded("x", free = true))), at(23, 0)))
        assertEquals(7 * 60 to false, KidsClock.opens(t, at(5, 0)))
        assertEquals(7 * 60 to true, KidsClock.opens(t, at(21, 0)))
        assertEquals("tomorrow is Saturday", 8 * 60 to true, KidsClock.opens(t, at(21, 0, weekday = 5)))
        assertEquals("tomorrow is Monday", 7 * 60 to true, KidsClock.opens(t, at(22, 0, weekday = 7)))
    }

    @Test fun `added time is what the parent chose, whatever ran out`() {
        val t = KidsTime(limit = true, week = 60, hours = true)
        fun after(day: KidsDay, n: KidsMoment, m: Int) = KidsClock.left(t, day.copy(added = day.added + ("x" to KidsClock.add("x", m, t, day, n))), n)
        assertEquals(30 * 60, after(KidsDay(used = mapOf("a" to 3660)), at(12, 0), 30))
        assertEquals(30 * 60, after(KidsDay(), at(20, 0), 30))
        assertEquals(30 * 60, after(KidsDay(used = mapOf("a" to 3600)), at(21, 0), 30))
        assertEquals("on top of what was left", 40 * 60, after(KidsDay(used = mapOf("a" to 3000)), at(12, 0), 30))
        assertEquals(15 * 60, after(KidsDay(), at(6, 0), 15))
        assertEquals(KidsClock.NO_LIMIT, after(KidsDay(), at(23, 0), KidsTime.REST))
    }

    @Test fun `a new day starts at midnight, and time added just before it runs on`() {
        val late = at(23, 50)
        val t = KidsTime(limit = true, week = 60, hours = true)
        val day = KidsDay(late.day, mapOf("a" to 3600), mapOf("x" to KidsClock.add("x", 30, t, KidsDay(late.day, mapOf("a" to 3600)), late)))
        val next = day.at(at(0, 5, day = 31, weekday = 4))
        assertEquals(0, next.seconds)
        assertEquals(0, next.extra)
        assertEquals(15 * 60, KidsClock.left(t, next, at(0, 5, day = 31, weekday = 4)))
        assertTrue(day.at(at(8, 0, day = 31, weekday = 4)).added.isEmpty())
    }

    @Test fun `hours stay half an hour apart and odd values are not taken`() {
        assertEquals(19 * 60 + 30, KidsTime().moved(false, true, 5000).weekFrom)
        assertEquals(KidsTime.DAY, KidsTime().moved(true, false, 5000).weekendUntil)
        assertEquals(KidsTime(), KidsTime(weekFrom = 900, weekUntil = 100, weekendFrom = -5).sane())
        val rules = KidsRules(on = true, pin = "a:b", time = KidsTime(true, 90, 0, true, 390, 1140, 480, 1290), changed = 5)
        assertEquals(rules, KidsRules.decode(rules.encode()))
        assertEquals("rules from before there were limits", KidsTime(), KidsRules.decode("""{"on":true,"changed":3}""").time)
    }

    @Test fun `only playing counts, the child is told, and it ends`() {
        kid(KidsTime(limit = true, week = 30))
        repeat(60) { KidsWatch.step(1000) }
        assertEquals(0, KidsWatch.day(2).seconds)
        KidsWatch.playing(this, "Boat Film")
        repeat(24 * 60) { KidsWatch.step(1000) }
        assertNull(KidsWatch.note.value)
        repeat(60) { KidsWatch.step(1000) }
        assertEquals(5, KidsWatch.note.value)
        KidsWatch.noted()
        repeat(60) { KidsWatch.step(1000) }
        assertNull("told once", KidsWatch.note.value)
        assertFalse(KidsWatch.over.value)
        repeat(300) { KidsWatch.step(1000) }
        assertTrue(KidsWatch.over.value)
        assertTrue(KidsWatch.stopped)
        assertEquals("nothing more is counted", 1800, KidsWatch.day(2).seconds)
        KidsWatch.add(2, 15)
        assertFalse(KidsWatch.over.value)
        assertEquals(900, KidsWatch.left(2))
        KidsProfiles.setProfile(1)
        KidsWatch.step(1000)
        assertFalse("another profile has no limit", KidsWatch.over.value)
    }

    @Test fun `hours end while the page is open`() {
        kid(KidsTime(hours = true))
        assertFalse(KidsWatch.over.value)
        now = at(20, 0)
        KidsWatch.step(1000)
        assertTrue(KidsWatch.over.value)
        KidsProfiles.change(2) { it.copy(time = it.time.moved(false, false, 30)) }
        assertFalse(KidsWatch.over.value)
    }

    @Test fun `what other devices counted and a parent added there arrives`() = runBlocking {
        kid(KidsTime(limit = true, week = 60))
        KidsWatch.playing(this@KidsTimeTest, "Boat Film")
        repeat(600) { KidsWatch.step(1000) }
        var asked = ""
        KidsWatch.cloud = { body ->
            asked = body
            """{"devices":[{"id":"tv","seconds":3000,"age":5,"playing":{"title":"Reef","where":"Den TV"}},{"id":"${KidsWatch.device}","seconds":100,"age":1}],"added":[],"setup":4}"""
        }
        KidsWatch.exchange(2)
        assertTrue(""""seconds":600""" in asked && "Boat Film" in asked)
        assertTrue(KidsWatch.over.value)
        assertEquals(KidsOn("Reef", "Den TV"), KidsWatch.elsewhere.value[2])
        KidsWatch.cloud = { """{"devices":[],"added":[{"id":"p","extra":30,"open":0,"free":false}],"setup":4}""" }
        KidsWatch.exchange(2)
        assertFalse(KidsWatch.over.value)
        assertEquals(1800, KidsWatch.left(2))
        KidsWatch.exchange(2)
        assertEquals("counted once", 1800, KidsWatch.left(2))
        assertTrue(KidsWatch.shared.value)
        KidsWatch.cloud = { null }
        KidsWatch.exchange(2)
        assertFalse(KidsWatch.shared.value)
        assertEquals("kept without a connection", 1800, KidsWatch.left(2))
        KidsWatch.cloud = { "nonsense" }
        KidsWatch.exchange(2)
        assertEquals(1800, KidsWatch.left(2))
    }

    @Test fun `a parent's phone that played nothing sends no time`() {
        KidsProfiles.change(2) { it.copy(on = true, pin = "a:b", time = KidsTime(limit = true)) }
        KidsProfiles.setProfile(1)
        assertFalse("seconds" in KidsWatch.request(2))
        assertEquals(KidsWatch.day(2), KidsWatch.decode(KidsWatch.encode(KidsWatch.day(2)).toString()))
    }

    @Test fun `it asks often while playing and right after the end, seldom later`() {
        kid(KidsTime(limit = true, week = 30))
        fun asks(seconds: Int) = (1..seconds).count { KidsWatch.step(1000) }
        asks(1)
        KidsWatch.playing(this, "Boat Film")
        assertTrue(asks(600) in 9..11)
        asks(1200)
        assertTrue(KidsWatch.over.value)
        assertTrue(asks(300) in 19..21)
        asks(3600)
        assertTrue(asks(3600) in 11..13)
    }
}
