package com.nuvio.app.remote

import com.nuvio.app.features.playontv.*
import com.nuvio.one.link.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35], application = android.app.Application::class)
class TvSendTest {
    private val living = TvPlace("a", "Living Room")
    private val bedroom = TvPlace("b", "Bedroom")
    private var places = listOf(living)
    private val heat = TvTitle("tt1", "movie", "tt1", "Heat", poster = "https://example.com/key/p.jpg")
    private val visible = MutableStateFlow(true)
    private val told = mutableListOf<String>()
    private val sent = mutableListOf<Msg>()
    private val to = mutableListOf<String>()
    private var able = true
    private var chooses = false
    private var end = CompletableDeferred<LineEnd>()
    private var start = State("Living Room")
    private var state: (Msg) -> Unit = {}
    private var say: (String) -> Unit = {}

    private fun TestScope.sender() = TvSend(backgroundScope, { places }, { id, opened, receive, tell ->
        to += id
        state = receive
        say = tell
        tell("{\"t\":\"webTv\",\"play\":$able,\"choose\":$chooses}")
        opened(TvLine({ sent += it; true }, { told += it; true }))
        receive(start)
        end.await()
    }, visible)
    private fun on(title: String, paused: Boolean = false, kind: String = "movie") = State("Living Room", Playing("id$title", kind, title, paused = paused))

    @AfterTest fun clean() { TvShare.screen(false); TvShare.bar(false); TvShare.line.value = null }

    @Test fun playsAndFollowsItUntilItEnds() = runTest {
        val s = sender()
        s.send(heat)
        runCurrent()
        assertEquals(1, told.size)
        assertFalse("://" in told.single())
        assertEquals(TvStep.OPENING, s.now.value?.step)
        state(on("Heat"))
        assertEquals(TvStep.PLAYING, s.now.value?.step)
        s.pause()
        assertEquals<Msg>(Key("pp"), sent.last())
        state(on("Heat", paused = true))
        assertEquals(TvStep.PAUSED, s.now.value?.step)
        state(State("Living Room"))
        advanceTimeBy(TvSend.QUIET_MS + 100)
        assertNull(s.now.value)
        assertFalse(TvShare.showing.value)
    }

    @Test fun asksBeforeItStopsSomethingElse() = runTest {
        start = on("Alien")
        val s = sender()
        s.send(heat)
        runCurrent()
        assertEquals("Alien", assertIs<TvAsk.Busy>(s.ask.value).playing)
        assertTrue(told.isEmpty())
        s.goOn()
        runCurrent()
        assertEquals(1, told.size)
        // Still the old one for a moment.
        state(on("Alien"))
        assertEquals(TvStep.OPENING, s.now.value?.step)
        // The TV has its own language for it.
        state(on("Fuego contra fuego"))
        assertEquals(TvStep.PLAYING, s.now.value?.step)
        s.send(heat)
        runCurrent()
        s.dismiss()
        runCurrent()
        assertNull(s.now.value)
        assertEquals(1, told.size)
    }

    @Test fun withTwoItAsksWhich() = runTest {
        places = listOf(living, bedroom)
        val s = sender()
        s.send(heat)
        runCurrent()
        assertIs<TvAsk.Which>(s.ask.value)
        assertTrue(to.isEmpty())
        s.send(heat, bedroom)
        runCurrent()
        assertEquals(listOf("b"), to)
    }

    @Test fun saysWhyItCant() = runTest {
        able = false
        val s = sender()
        s.send(heat)
        runCurrent()
        assertIs<TvAsk.Old>(s.ask.value)
        able = true
        s.send(heat)
        runCurrent()
        say("{\"t\":\"webPlay\",\"step\":\"who\"}")
        runCurrent()
        assertIs<TvAsk.Who>(s.ask.value)
        end.complete(LineEnd.Lost)
        start = on("Alien")
        s.send(heat)
        runCurrent()
        assertIs<TvAsk.Away>(s.ask.value)
        assertNull(s.now.value)
    }

    @Test fun givesTheLineToTheRemoteAndTakesItBack() = runTest {
        val s = sender()
        s.send(heat)
        runCurrent()
        state(on("Heat"))
        TvShare.screen(true)
        runCurrent()
        assertNull(TvShare.line.value)
        start = on("Heat")
        TvShare.screen(false)
        runCurrent()
        assertEquals(2, to.size)
        assertEquals(1, told.size)
        assertEquals(TvStep.PLAYING, s.now.value?.step)
        visible.value = false
        runCurrent()
        assertFalse(TvShare.showing.value)
    }

    private val two = listOf(Shelf(look = "sources", items = listOf(Item("src0", "source", "4K", "Atmos", note = "One", at = 18_200_000_000), Item("src1", "source", "1080p", "Web", note = "Two"))))

    @Test fun theSourceIsChosenHere() = runTest {
        chooses = true
        val s = sender()
        s.send(heat)
        runCurrent()
        assertTrue("\"choose\":true" in told.single())
        state(Page("sources", loading = true))
        assertTrue(s.sources.value!!.loading)
        state(Page("sources", rows = two))
        assertEquals(listOf("4K", "1080p"), s.sources.value!!.list.map { it.quality })
        s.choose(s.sources.value!!.list[1])
        assertEquals<Msg>(Do("src1", "play"), sent.last())
        // A late list doesn't bring the choice back, one that doesn't play does.
        state(Page("sources", rows = two))
        assertTrue(s.sources.value!!.starting)
        state(Page("sources", title = "@failed", rows = two))
        assertTrue(s.sources.value!!.failed && !s.sources.value!!.starting)
        s.choose(null)
        assertEquals<Msg>(Do("sources", "best"), sent.last())
        state(Page("sources", title = "@starting"))
        assertNull(s.sources.value)
        state(on("Heat"))
        assertEquals(TvStep.PLAYING, s.now.value?.step)
    }

    @Test fun closingTheListStopsIt() = runTest {
        chooses = true
        val s = sender()
        s.send(heat)
        runCurrent()
        state(Page("sources", rows = two))
        s.chooseNothing()
        assertEquals<Msg>(Do("sources", "stop"), sent.last())
        assertNull(s.sources.value)
        advanceTimeBy(1_000)
        assertNull(s.now.value)
    }

    @Test fun anOlderTvIsNotAskedForItsList() = runTest {
        sender().send(heat)
        runCurrent()
        assertFalse("choose" in told.single())
    }

    @Test fun sizesAndSeasonsReadWell() {
        assertEquals(listOf("", "1 MB", "734 MB", "18.2 GB"), listOf(0L, 10L, 734_000_000L, 18_249_000_000L).map(::tvSize))
        fun ep(s: Int?) = TvEpisode(heat.copy(season = s), null, false)
        assertEquals(listOf(1, 2, 0), tvSeasons(listOf(ep(0), ep(1), ep(1), ep(2))))
    }

    @Test fun aTvWithoutANameIsStillOffered() {
        val old = TvPlace("c", "")
        assertEquals(listOf(living), TvSend.offered(listOf(old, living)))
        assertEquals(listOf(TvPlace("c", "TV")), TvSend.offered(listOf(old, TvPlace("d", ""))))
        assertEquals(emptyList(), TvSend.offered(emptyList()))
    }

    @Test fun looksForNamesAgainAfterAWhile() = runTest {
        var time = 0L
        var looked = 0
        val s = TvSend(backgroundScope, { places }, { _, _, _, _ -> LineEnd.Lost }, visible, { looked++ }, { time })
        s.refresh(); s.refresh(); runCurrent()
        assertEquals(1, looked)
        time = TvSend.LOOK_AGAIN_MS
        s.refresh(); runCurrent()
        assertEquals(2, looked)
    }
}
