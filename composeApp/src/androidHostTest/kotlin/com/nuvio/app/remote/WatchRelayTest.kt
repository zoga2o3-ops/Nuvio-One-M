package com.nuvio.app.remote

import com.nuvio.one.link.*
import com.nuvio.one.link.Channel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceTimeBy
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WatchRelayTest {
    private val told = mutableListOf<Msg>()
    private val toTv = mutableListOf<Msg>()
    private var connects = 0
    private var closed = 0
    private var saved = true
    private var end = CompletableDeferred<LineEnd>()
    private var receive: (Msg) -> Unit = {}
    private var open: () -> Unit = {}
    private val state = State("Living Room")

    private fun TestScope.relay(opens: Boolean = true) = WatchRelay(backgroundScope, { saved }, { opened, take ->
        connects++
        receive = take
        open = { opened { toTv += it; true }; take(state) }
        if (opens) open()
        try { end.await() } finally { closed++ }
    }, { _, m -> told += m }, { currentTime })

    @AfterTest fun clean() { TvShare.showing.value = false; TvShare.line.value = null }

    @Test fun passesBothWaysAndClosesWithTheWatch() = runTest {
        val r = relay()
        r.from("w", WhoAmI("id", "Watch"))
        runCurrent()
        assertEquals(0, connects)
        r.from("w", Open(LINK_VERSION))
        runCurrent()
        assertEquals(state, told.last())
        r.from("w", Key("pp"))
        r.from("w", Ping)
        assertEquals<List<Msg>>(listOf(Key("pp")), toTv)
        assertEquals(Pong, told.last())
        r.from("w", Close)
        runCurrent()
        assertEquals(1, closed)
    }

    @Test fun aPhoneWithoutATvSaysSo() = runTest {
        saved = false
        relay().from("w", Open(LINK_VERSION))
        runCurrent()
        assertEquals<List<Msg>>(listOf(PhoneStatus(setUp = false, tvOn = false)), told)
        assertEquals(0, connects)
    }

    @Test fun aTvThatIsOffSaysSo() = runTest {
        end.complete(LineEnd.Lost)
        relay(opens = false).from("w", Open(LINK_VERSION))
        runCurrent()
        assertEquals(PhoneStatus(setUp = true, tvOn = false), told.last())
        assertEquals(1, connects)
    }

    @Test fun waitsForASlowTvAndDropsOldPresses() = runTest {
        val r = relay(opens = false)
        r.from("w", Open(LINK_VERSION))
        r.from("w", Key("up"))
        advanceTimeBy(6_000)
        assertTrue(told.count { it == PhoneStatus(setUp = true, tvOn = true) } >= 2)
        r.from("w", Key("ok"))
        open()
        runCurrent()
        assertEquals<List<Msg>>(listOf(Key("ok")), toTv)
        assertEquals(1, connects)
    }

    @Test fun reconnectsOnceTheLineDrops() = runTest {
        val r = relay()
        r.from("w", Open(LINK_VERSION))
        runCurrent()
        val first = end
        end = CompletableDeferred()
        first.complete(LineEnd.Lost)
        advanceTimeBy(400)
        assertEquals(2, connects)
        // Taken off the TV's list: not again.
        end.complete(LineEnd.Refused)
        advanceTimeBy(1_000)
        assertEquals(PhoneStatus(setUp = false, tvOn = false), told.last())
        assertEquals(2, connects)
    }

    @Test fun onlyPicturesTheWatchAskedFor() = runTest {
        val r = relay()
        r.from("w", Open(LINK_VERSION))
        runCurrent()
        r.from("w", Art("a", 200))
        receive(Picture("a", 960, "x"))
        receive(Picture("a", 200, "y"))
        receive(Picture("a", 200, "y"))
        assertEquals<List<Msg>>(listOf(Picture("a", 200, "y")), told.filterIsInstance<Picture>())
    }

    @Test fun sharesTheRemotesLineAndTakesOverAfterIt() = runTest {
        val r = relay()
        r.from("w", Open(LINK_VERSION))
        runCurrent()
        assertEquals(1, connects)
        // The remote opens: the TV allows this phone one line, so the watch gives its own up.
        TvShare.showing.value = true
        runCurrent()
        assertEquals(1, closed)
        val remote = mutableListOf<Msg>()
        TvShare.line.value = { remote += it; true }
        runCurrent()
        assertEquals<List<Msg>>(listOf(Open(LINK_VERSION)), remote)
        r.from("w", Key("left"))
        assertEquals(Key("left"), remote.last())
        TvShare.news.tryEmit(state.copy(name = "Shared"))
        runCurrent()
        assertEquals(State("Shared"), told.last())
        assertEquals(1, connects)
        TvShare.showing.value = false
        TvShare.line.value = null
        advanceTimeBy(500)
        assertEquals(2, connects)
        r.from("w", Key("right"))
        assertEquals(Key("right"), toTv.last())
        assertFalse(Key("right") in remote)
    }

    @Test fun aRemoteThatCannotConnectMeansTheTvIsOff() = runTest {
        TvShare.showing.value = true
        relay().from("w", Open(LINK_VERSION))
        advanceTimeBy(4_100)
        assertEquals(PhoneStatus(setUp = true, tvOn = false), told.last())
        assertEquals(0, connects)
    }

    @Test fun aWatchThatWentAwayIsLetGo() = runTest {
        val r = relay()
        r.from("w", Open(LINK_VERSION))
        runCurrent()
        r.gone("other")
        runCurrent()
        assertEquals(0, closed)
        r.gone("w")
        runCurrent()
        assertEquals(1, closed)
        r.from("w", Open(LINK_VERSION))
        advanceTimeBy(11 * 60_000L)
        assertEquals(2, closed)
    }
}
