package com.nuvio.app.youtube

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class YouTubeSignInCoordinatorTest {
    private class MemoryStore(var pending: PendingYouTubeSignIn? = null) : YouTubeSignInStore {
        var saves = 0
        override fun load(): PendingYouTubeSignIn? = pending
        override fun save(pending: PendingYouTubeSignIn) {
            this.pending = pending
            saves++
        }
        override fun clear() {
            pending = null
        }
    }

    private class FakeEngine(private val clock: () -> Long, private val prefix: String = "") : YouTubeSignInEngine {
        val results = ArrayDeque<YouTubeSignInPoll>()
        val pollTimes = mutableListOf<Long>()
        var codeRequests = 0
        var requestError: Exception? = null
        var onPoll: ((String) -> YouTubeSignInPoll?)? = null

        override fun requestCode(): YouTubeSignInCode {
            codeRequests++
            requestError?.let { throw it }
            return YouTubeSignInCode("ABCD-EFGH", "device-$prefix$codeRequests", 120, 5)
        }

        override fun poll(deviceCode: String, cancelled: () -> Boolean): YouTubeSignInPoll {
            pollTimes += clock()
            onPoll?.invoke(deviceCode)?.let { return it }
            return results.removeFirstOrNull() ?: YouTubeSignInPoll.Waiting
        }
    }

    private inner class Rig(
        scheduler: TestCoroutineScheduler,
        coroutineScope: CoroutineScope,
        val oneStore: MemoryStore = MemoryStore(),
        val musicStore: MemoryStore = MemoryStore(),
    ) {
        val now = { scheduler.currentTime }
        val oneEngine = FakeEngine(now, "one-")
        val musicEngine = FakeEngine(now, "music-")
        val logs = mutableListOf<String>()
        val shown = mutableListOf<AccountScope>()
        val succeeded = mutableListOf<AccountScope>()
        val stopped = mutableListOf<AccountScope>()
        var pendingChanges = 0

        val coordinator = YouTubeSignInCoordinator(
            coroutineScope = coroutineScope,
            engines = mapOf(AccountScope.ONETUBE to oneEngine, AccountScope.MUSIC to musicEngine),
            stores = mapOf(AccountScope.ONETUBE to oneStore, AccountScope.MUSIC to musicStore),
            clock = now,
            logger = { logs += it },
            onPendingChanged = { pendingChanges++ },
            onCodeReady = { scope, _ -> shown += scope },
            onSucceeded = { scope -> succeeded += scope },
            onStopped = { scope -> stopped += scope },
        )
    }

    private fun TestScope.advance(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun screenClosingAndReopeningDoesNotEndTheSignIn() = runTest {
        val rig = Rig(testScheduler, backgroundScope)
        rig.coordinator.start(AccountScope.ONETUBE)
        runCurrent()

        assertEquals("ABCD-EFGH", rig.coordinator.status(AccountScope.ONETUBE).value.code)
        assertEquals(listOf(AccountScope.ONETUBE), rig.shown)
        assertNotNull(rig.oneStore.pending)
        assertTrue(rig.coordinator.hasPending())

        // The screen goes away and comes back while the browser is open.
        rig.coordinator.screenClosed(AccountScope.ONETUBE)
        rig.coordinator.screenOpened(AccountScope.ONETUBE)
        assertEquals("ABCD-EFGH", rig.coordinator.status(AccountScope.ONETUBE).value.code)
        assertEquals(1, rig.oneEngine.codeRequests)
        assertTrue(rig.logs.contains("onetube: code shown"))
        assertTrue(rig.logs.contains("onetube: screen closed"))
        assertTrue(rig.logs.contains("onetube: screen reopened"))

        advance(5_000)
        assertEquals(listOf(5_000L), rig.oneEngine.pollTimes)
        assertTrue(rig.logs.contains("onetube: still waiting"))
        assertEquals("ABCD-EFGH", rig.coordinator.status(AccountScope.ONETUBE).value.code)

        rig.oneEngine.results += YouTubeSignInPoll.Approved
        advance(5_000)
        val status = rig.coordinator.status(AccountScope.ONETUBE).value
        assertNull(status.code)
        assertNull(status.error)
        assertEquals(1, status.completed)
        assertEquals(listOf(AccountScope.ONETUBE), rig.succeeded)
        assertNull(rig.oneStore.pending)
        assertFalse(rig.coordinator.hasPending())
        assertTrue(rig.logs.contains("onetube: approved"))
        assertTrue(rig.logs.contains("onetube: account saved"))
    }

    @Test
    fun savedSignInContinuesAfterTheProcessIsClosed() = runTest {
        val job = Job()
        val firstScope = CoroutineScope(StandardTestDispatcher(testScheduler) + job)
        val first = Rig(testScheduler, firstScope)
        first.coordinator.start(AccountScope.ONETUBE)
        runCurrent()
        assertEquals("ABCD-EFGH", first.oneStore.pending?.userCode)
        val savedDevice = first.oneStore.pending?.deviceCode
        assertEquals("device-one-1", savedDevice)

        // The whole process goes away before the first poll.
        job.cancel()

        val next = Rig(testScheduler, backgroundScope, oneStore = first.oneStore)
        next.coordinator.restore()
        runCurrent()
        val restored = next.coordinator.status(AccountScope.ONETUBE).value
        assertEquals("ABCD-EFGH", restored.code)
        assertNull(restored.error)
        assertEquals(0, next.oneEngine.codeRequests)
        assertTrue(next.shown.isEmpty(), "restoring must not open the browser again")
        assertTrue(next.logs.contains("onetube: resuming saved sign-in"))
        assertTrue(next.coordinator.hasPending())

        next.oneEngine.results += YouTubeSignInPoll.Approved
        advance(5_000)
        assertEquals(listOf(5_000L), next.oneEngine.pollTimes)
        val done = next.coordinator.status(AccountScope.ONETUBE).value
        assertEquals(1, done.completed)
        assertNull(done.code)
        assertNull(next.oneStore.pending)
    }

    @Test
    fun networkErrorsKeepWaitingUntilTheCodeIsApproved() = runTest {
        val rig = Rig(testScheduler, backgroundScope)
        rig.coordinator.start(AccountScope.ONETUBE)
        runCurrent()
        rig.oneEngine.results += YouTubeSignInPoll.NetworkError("UnknownHostException")
        rig.oneEngine.results += YouTubeSignInPoll.NetworkError("UnknownHostException")
        rig.oneEngine.results += YouTubeSignInPoll.NetworkError("SocketTimeoutException")
        rig.oneEngine.results += YouTubeSignInPoll.Waiting
        rig.oneEngine.results += YouTubeSignInPoll.Approved

        advance(5_000)
        assertEquals("ABCD-EFGH", rig.coordinator.status(AccountScope.ONETUBE).value.code)
        assertNull(rig.coordinator.status(AccountScope.ONETUBE).value.error)

        advance(5_000)
        advance(5_000) // third network failure in a row slows the next wait to 10 s
        assertEquals(10_000L, rig.oneStore.pending?.intervalMs)
        assertEquals(25_000L, rig.oneStore.pending?.nextPollAtMs)

        advance(9_999)
        assertEquals(3, rig.oneEngine.pollTimes.size, "the slower interval is respected")
        advance(1)
        assertEquals(25_000L, rig.oneEngine.pollTimes.last())
        assertEquals(10_000L, rig.oneStore.pending?.intervalMs)

        advance(10_000)
        assertEquals(35_000L, rig.oneEngine.pollTimes.last())
        assertEquals(1, rig.coordinator.status(AccountScope.ONETUBE).value.completed)
        assertEquals(
            listOf(
                "onetube: network error (UnknownHostException)",
                "onetube: network error (UnknownHostException)",
                "onetube: network error (SocketTimeoutException)",
            ),
            rig.logs.filter { it.contains("network error") },
        )
        assertTrue(rig.logs.contains("onetube: still waiting"))
    }

    @Test
    fun slowDownReplyMakesTheWaitLongerAndIsSaved() = runTest {
        val rig = Rig(testScheduler, backgroundScope)
        rig.coordinator.start(AccountScope.ONETUBE)
        runCurrent()
        rig.oneEngine.results += YouTubeSignInPoll.SlowDown
        rig.oneEngine.results += YouTubeSignInPoll.Waiting
        rig.oneEngine.results += YouTubeSignInPoll.Approved

        advance(5_000)
        assertEquals(10_000L, rig.oneStore.pending?.intervalMs)
        assertEquals(15_000L, rig.oneStore.pending?.nextPollAtMs)
        assertTrue(rig.logs.contains("onetube: slow down; waiting longer"))
        assertEquals("ABCD-EFGH", rig.coordinator.status(AccountScope.ONETUBE).value.code)

        advance(9_999)
        assertEquals(1, rig.oneEngine.pollTimes.size, "no earlier poll after slow_down")
        advance(1)
        assertEquals(listOf(5_000L, 15_000L), rig.oneEngine.pollTimes)
        assertEquals(25_000L, rig.oneStore.pending?.nextPollAtMs)

        advance(9_999)
        assertEquals(2, rig.oneEngine.pollTimes.size, "the longer wait stays in place")
        advance(1)
        assertEquals(25_000L, rig.oneEngine.pollTimes.last())
        assertEquals(1, rig.coordinator.status(AccountScope.ONETUBE).value.completed)
    }

    @Test
    fun codeExpiryStopsWithAPlainReason() = runTest {
        val rig = Rig(testScheduler, backgroundScope)
        val shortEngine = object : YouTubeSignInEngine {
            override fun requestCode() = YouTubeSignInCode("SHORT-CODE", "device-short", 12, 5)
            override fun poll(deviceCode: String, cancelled: () -> Boolean): YouTubeSignInPoll = YouTubeSignInPoll.Waiting
        }
        val store = MemoryStore()
        val logs = mutableListOf<String>()
        val stopped = mutableListOf<AccountScope>()
        val coordinator = YouTubeSignInCoordinator(
            coroutineScope = backgroundScope,
            engines = mapOf(AccountScope.ONETUBE to shortEngine, AccountScope.MUSIC to rig.musicEngine),
            stores = mapOf(AccountScope.ONETUBE to store, AccountScope.MUSIC to rig.musicStore),
            clock = { testScheduler.currentTime },
            logger = { logs += it },
            onStopped = { stopped += it },
        )
        coordinator.start(AccountScope.ONETUBE)
        runCurrent()
        assertEquals("SHORT-CODE", coordinator.status(AccountScope.ONETUBE).value.code)

        advance(10_000) // polls at 5 s and 10 s are still waiting
        assertEquals("SHORT-CODE", coordinator.status(AccountScope.ONETUBE).value.code)

        advance(2_000) // expires at 12 s, before the next poll at 15 s
        val status = coordinator.status(AccountScope.ONETUBE).value
        assertNull(status.code)
        assertEquals(YouTubeSignInMessages.EXPIRED, status.error)
        assertEquals(0, status.completed)
        assertNull(store.pending)
        assertEquals(listOf(AccountScope.ONETUBE), stopped)
        assertTrue(logs.contains("onetube: expired"))

        advance(30_000)
        assertNull(coordinator.status(AccountScope.ONETUBE).value.code, "nothing restarts on its own")
        assertNotNull(coordinator.status(AccountScope.ONETUBE).value.error)
    }

    @Test
    fun expiredSignInSavedBeforeCloseIsClearedOnRestore() = runTest {
        val store = MemoryStore(
            PendingYouTubeSignIn("OLD-CODE", "device-old", expiresAtMs = 0, intervalMs = 5_000, nextPollAtMs = 5_000),
        )
        val rig = Rig(testScheduler, backgroundScope, oneStore = store)
        rig.coordinator.restore()
        runCurrent()
        val status = rig.coordinator.status(AccountScope.ONETUBE).value
        assertNull(status.code)
        assertEquals(YouTubeSignInMessages.EXPIRED, status.error)
        assertNull(store.pending)
        assertTrue(rig.logs.contains("onetube: expired"))
        assertTrue(rig.oneEngine.pollTimes.isEmpty())
    }

    @Test
    fun cancelEndsTheSignInAndALateApprovalIsIgnored() = runTest {
        val rig = Rig(testScheduler, backgroundScope)
        rig.coordinator.start(AccountScope.ONETUBE)
        runCurrent()
        rig.oneEngine.onPoll = {
            // Cancel arrives while the network request is already on its way.
            rig.coordinator.cancel(AccountScope.ONETUBE)
            YouTubeSignInPoll.Approved
        }
        advance(5_000)

        val status = rig.coordinator.status(AccountScope.ONETUBE).value
        assertNull(status.code)
        assertNull(status.error)
        assertEquals(0, status.completed)
        assertNull(rig.oneStore.pending)
        assertFalse(rig.coordinator.hasPending())
        assertTrue(rig.succeeded.isEmpty())
        assertTrue(rig.logs.contains("onetube: cancelled"))
        assertEquals(listOf(AccountScope.ONETUBE), rig.stopped)

        advance(20_000)
        assertEquals(1, rig.oneEngine.pollTimes.size, "no more polls after cancel")

        // Dismissing a stopped sign-in's message clears it without logging another cancel.
        rig.coordinator.start(AccountScope.ONETUBE)
        runCurrent()
        rig.oneEngine.onPoll = null
        rig.oneEngine.results += YouTubeSignInPoll.Denied
        advance(5_000)
        assertNotNull(rig.coordinator.status(AccountScope.ONETUBE).value.error)
        val cancelsBefore = rig.logs.count { it == "onetube: cancelled" }
        rig.coordinator.cancel(AccountScope.ONETUBE)
        assertNull(rig.coordinator.status(AccountScope.ONETUBE).value.error)
        assertEquals(cancelsBefore, rig.logs.count { it == "onetube: cancelled" })
    }

    @Test
    fun oneTubeAndMusicSignInAtTheSameTimeAndStaySeparate() = runTest {
        val rig = Rig(testScheduler, backgroundScope)
        rig.coordinator.start(AccountScope.ONETUBE)
        rig.coordinator.start(AccountScope.MUSIC)
        runCurrent()

        assertEquals("ABCD-EFGH", rig.coordinator.status(AccountScope.ONETUBE).value.code)
        assertEquals("ABCD-EFGH", rig.coordinator.status(AccountScope.MUSIC).value.code)
        assertEquals(listOf(AccountScope.ONETUBE, AccountScope.MUSIC), rig.shown)
        assertNotNull(rig.oneStore.pending)
        assertNotNull(rig.musicStore.pending)
        assertTrue(rig.oneStore.pending?.deviceCode != rig.musicStore.pending?.deviceCode)

        advance(5_000)
        assertEquals(listOf(5_000L), rig.oneEngine.pollTimes)
        assertEquals(listOf(5_000L), rig.musicEngine.pollTimes)

        // Cancelling OneTube leaves Music waiting.
        rig.coordinator.cancel(AccountScope.ONETUBE)
        assertNull(rig.coordinator.status(AccountScope.ONETUBE).value.code)
        assertEquals("ABCD-EFGH", rig.coordinator.status(AccountScope.MUSIC).value.code)
        assertTrue(rig.coordinator.hasPending())
        assertNull(rig.oneStore.pending)
        assertNotNull(rig.musicStore.pending)

        rig.musicEngine.results += YouTubeSignInPoll.Approved
        advance(5_000)
        val music = rig.coordinator.status(AccountScope.MUSIC).value
        assertEquals(1, music.completed)
        assertNull(music.code)
        assertEquals(0, rig.coordinator.status(AccountScope.ONETUBE).value.completed)
        assertEquals(listOf(AccountScope.MUSIC), rig.succeeded)
        assertNull(rig.musicStore.pending)
        assertFalse(rig.coordinator.hasPending())
        assertTrue(rig.logs.contains("onetube: cancelled"))
        assertTrue(rig.logs.contains("music: approved"))
    }

    @Test
    fun returningToTheAppChecksRightAwayThenRespectsTheInterval() = runTest {
        val rig = Rig(testScheduler, backgroundScope)
        rig.coordinator.start(AccountScope.ONETUBE)
        runCurrent()

        advance(1_000)
        rig.coordinator.checkNow(AccountScope.ONETUBE)
        runCurrent()
        assertEquals(listOf(1_000L), rig.oneEngine.pollTimes)
        assertEquals(6_000L, rig.oneStore.pending?.nextPollAtMs)

        advance(4_999)
        assertEquals(1, rig.oneEngine.pollTimes.size)
        advance(1)
        assertEquals(listOf(1_000L, 6_000L), rig.oneEngine.pollTimes)
    }

    @Test
    fun startFailureShowsPlainTextAndCanBeRetriedWithoutLeakingTheError() = runTest {
        val rig = Rig(testScheduler, backgroundScope)
        rig.oneEngine.requestError = IllegalStateException("secret detail that must not be logged")
        rig.coordinator.start(AccountScope.ONETUBE)
        runCurrent()

        val failed = rig.coordinator.status(AccountScope.ONETUBE).value
        assertNull(failed.code)
        assertEquals(YouTubeSignInMessages.START_FAILED, failed.error)
        assertEquals(0, failed.completed)
        assertFalse(rig.coordinator.hasPending())
        assertEquals(listOf("onetube: start failed (IllegalStateException)"), rig.logs)
        assertTrue(rig.logs.none { it.contains("secret detail") })
        assertEquals(listOf(AccountScope.ONETUBE), rig.stopped)

        rig.oneEngine.requestError = null
        rig.coordinator.start(AccountScope.ONETUBE)
        runCurrent()
        assertNull(rig.coordinator.status(AccountScope.ONETUBE).value.error)
        assertEquals("ABCD-EFGH", rig.coordinator.status(AccountScope.ONETUBE).value.code)
    }

    @Test
    fun refusalAndUnsavedAccountSayWhy() = runTest {
        val rig = Rig(testScheduler, backgroundScope)
        rig.coordinator.start(AccountScope.ONETUBE)
        runCurrent()
        rig.oneEngine.results += YouTubeSignInPoll.Denied
        advance(5_000)
        var status = rig.coordinator.status(AccountScope.ONETUBE).value
        assertNull(status.code)
        assertEquals(YouTubeSignInMessages.DENIED, status.error)
        assertTrue(rig.logs.contains("onetube: refused"))
        assertNull(rig.oneStore.pending)

        rig.coordinator.start(AccountScope.ONETUBE)
        runCurrent()
        rig.oneEngine.results += YouTubeSignInPoll.Failed("not saved")
        advance(5_000)
        status = rig.coordinator.status(AccountScope.ONETUBE).value
        assertNull(status.code)
        assertEquals(YouTubeSignInMessages.NOT_SAVED, status.error)
        assertTrue(rig.logs.contains("onetube: account not saved"))
        assertNull(rig.oneStore.pending)
        assertEquals(2, rig.stopped.size)
    }
}
