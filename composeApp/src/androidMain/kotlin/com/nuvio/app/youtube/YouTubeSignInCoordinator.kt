package com.nuvio.app.youtube

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/** What the account screens show about a sign-in for one part of the app. */
internal data class YouTubeSignInStatus(
    /** The code to enter while a sign-in is waiting, or null when there is none. */
    val code: String? = null,
    /** Plain words about why the last sign-in stopped, until a new one starts or it is dismissed. */
    val error: String? = null,
    /** Goes up once each time a sign-in finishes and its account has been saved. */
    val completed: Int = 0,
)

/** A waiting sign-in as it is kept on disk, so it can continue after the app is closed. */
internal data class PendingYouTubeSignIn(
    val userCode: String,
    val deviceCode: String,
    val expiresAtMs: Long,
    val intervalMs: Long,
    val nextPollAtMs: Long,
    val failures: Int = 0,
)

internal data class YouTubeSignInCode(
    val userCode: String,
    val deviceCode: String,
    val expiresInSeconds: Int,
    val intervalSeconds: Int,
)

internal sealed class YouTubeSignInPoll {
    data object Waiting : YouTubeSignInPoll()
    data object SlowDown : YouTubeSignInPoll()
    data object Approved : YouTubeSignInPoll()
    data object Denied : YouTubeSignInPoll()
    data object Expired : YouTubeSignInPoll()
    data object Cancelled : YouTubeSignInPoll()
    data class NetworkError(val type: String) : YouTubeSignInPoll()
    data class Failed(val reason: String) : YouTubeSignInPoll()
}

/** The YouTube engine as the sign-in holder needs it. Every call can block; call it off the main thread. */
internal interface YouTubeSignInEngine {
    /** Asks YouTube for a fresh code. Throws when no code could be fetched. */
    fun requestCode(): YouTubeSignInCode

    /** Polls once. When it returns [YouTubeSignInPoll.Approved], the account is already saved. */
    fun poll(deviceCode: String, cancelled: () -> Boolean): YouTubeSignInPoll
}

/** Private storage for a waiting sign-in. */
internal interface YouTubeSignInStore {
    fun load(): PendingYouTubeSignIn?
    fun save(pending: PendingYouTubeSignIn)
    fun clear()
}

internal object YouTubeSignInMessages {
    const val START_FAILED = "Couldn't get a sign-in code. Check your connection and try again."
    const val EXPIRED = "The sign-in code expired. Get a new code to try again."
    const val DENIED = "YouTube didn't approve this sign-in. Get a new code to try again."
    const val NOT_SAVED = "YouTube approved this sign-in, but the account couldn't be saved. Get a new code and try again."
    const val FAILED = "YouTube sign-in couldn't finish. Get a new code and try again."
}

/**
 * Keeps OneTube's and Music's YouTube sign-ins out of the screens. Each part has its own waiting
 * sign-in, saved on disk, so closing a screen or the whole app does not end it. Only cancel, expiry,
 * refusal or success ends it. The engine and storage are injected so this can be unit tested.
 */
internal class YouTubeSignInCoordinator(
    private val coroutineScope: CoroutineScope,
    engines: Map<AccountScope, YouTubeSignInEngine>,
    stores: Map<AccountScope, YouTubeSignInStore>,
    private val clock: () -> Long = System::currentTimeMillis,
    private val logger: (String) -> Unit = {},
    private val onPendingChanged: () -> Unit = {},
    private val onCodeReady: (AccountScope, YouTubeSignInCode) -> Unit = { _, _ -> },
    private val onSucceeded: (AccountScope) -> Unit = {},
    private val onStopped: (AccountScope) -> Unit = {},
) {
    private val sessions: Map<AccountScope, Session> = AccountScope.entries.associateWith { scope ->
        Session(scope, engines.getValue(scope), stores.getValue(scope))
    }

    fun status(scope: AccountScope): StateFlow<YouTubeSignInStatus> = sessions.getValue(scope).status

    /** Picks up saved sign-ins from before the app was closed, if any. */
    fun restore() {
        for (session in sessions.values) session.restore()
    }

    /** Starts a sign-in, or keeps the one that is already waiting or starting. */
    fun start(scope: AccountScope) = sessions.getValue(scope).start()

    /** Ends a sign-in, or clears a stopped sign-in's message. */
    fun cancel(scope: AccountScope) = sessions.getValue(scope).cancel()

    /** Checks right away for any sign-in that has a code, such as when the app returns to the front. */
    fun checkNow(scope: AccountScope) = sessions.getValue(scope).checkNow()

    fun checkNowAll() {
        for (scope in sessions.keys) checkNow(scope)
    }

    fun screenOpened(scope: AccountScope) = sessions.getValue(scope).screenOpened()

    fun screenClosed(scope: AccountScope) = sessions.getValue(scope).screenClosed()

    fun hasPending(): Boolean = sessions.values.any { it.hasPending() }

    private class Run {
        val cancelled = AtomicBoolean(false)
        @Volatile var pending: PendingYouTubeSignIn? = null
        @Volatile var checkNow: Boolean = false
        @Volatile var job: Job? = null
    }

    private inner class Session(
        private val accountScope: AccountScope,
        private val engine: YouTubeSignInEngine,
        private val store: YouTubeSignInStore,
    ) {
        private val lock = Any()
        private val wake = Channel<Unit>(Channel.CONFLATED)
        private val _status = MutableStateFlow(YouTubeSignInStatus())
        val status: StateFlow<YouTubeSignInStatus> = _status.asStateFlow()

        @Volatile
        private var current: Run? = null

        private fun log(message: String) = logger("${accountScope.tag}: $message")

        fun hasPending(): Boolean = current?.pending != null

        private fun isCurrent(run: Run): Boolean = current === run && !run.cancelled.get()

        fun restore() {
            val loaded = runCatching { store.load() }.getOrNull() ?: return
            val now = clock()
            if (loaded.expiresAtMs <= now) {
                synchronized(lock) {
                    if (current != null) return
                    runCatching { store.clear() }
                    _status.update { it.copy(code = null, error = YouTubeSignInMessages.EXPIRED) }
                }
                log("expired")
                return
            }
            val run = Run()
            synchronized(lock) {
                if (current != null) return
                run.pending = loaded
                current = run
                _status.update { it.copy(code = loaded.userCode, error = null) }
            }
            log("resuming saved sign-in")
            onPendingChanged()
            launchLoop(run)
        }

        fun start() {
            val run = Run()
            synchronized(lock) {
                if (current != null) return
                current = run
                _status.update { it.copy(code = null, error = null) }
            }
            launchLoop(run)
        }

        private fun launchLoop(run: Run) {
            val job = coroutineScope.launch(start = CoroutineStart.LAZY) { runLoop(run) }
            run.job = job
            job.start()
        }

        fun cancel() {
            var ended = false
            synchronized(lock) {
                val run = current
                if (run != null) {
                    ended = true
                    current = null
                    run.cancelled.set(true)
                    run.pending = null
                    run.job?.cancel()
                    runCatching { store.clear() }
                    _status.update { it.copy(code = null, error = null) }
                } else {
                    _status.update { it.copy(code = null, error = null) }
                }
            }
            if (ended) {
                log("cancelled")
                onPendingChanged()
                onStopped(accountScope)
            }
        }

        fun checkNow() {
            val run = current ?: return
            if (run.pending == null) return
            run.checkNow = true
            wake.trySend(Unit)
        }

        fun screenOpened() {
            if (current != null) log("screen reopened")
        }

        fun screenClosed() {
            if (current != null) log("screen closed")
        }

        private suspend fun runLoop(run: Run) {
            while (wake.tryReceive().isSuccess) { /* drop a wake-up left from an earlier run */ }
            var pending = run.pending
            if (pending == null) {
                val code = try {
                    engine.requestCode()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (isCurrent(run)) startFailed(run, e.javaClass.simpleName)
                    return
                }
                if (!isCurrent(run)) return
                val now = clock()
                val lifetime = if (code.expiresInSeconds > 0) code.expiresInSeconds else 1800
                val interval = maxOf(5, code.intervalSeconds).toLong() * 1000L
                pending = PendingYouTubeSignIn(
                    userCode = code.userCode,
                    deviceCode = code.deviceCode,
                    expiresAtMs = now + lifetime * 1000L,
                    intervalMs = interval,
                    nextPollAtMs = now + interval,
                    failures = 0,
                )
                var shown = false
                synchronized(lock) {
                    if (current === run && !run.cancelled.get()) {
                        run.pending = pending
                        runCatching { store.save(pending) }
                        _status.update { it.copy(code = code.userCode, error = null) }
                        shown = true
                    }
                }
                if (!shown) return
                log("code shown")
                onPendingChanged()
                onCodeReady(accountScope, code)
            }

            while (true) {
                val p = run.pending ?: return
                val now = clock()
                if (now >= p.expiresAtMs) {
                    stop(run, YouTubeSignInMessages.EXPIRED, "expired")
                    return
                }
                val immediate = run.checkNow
                if (immediate) run.checkNow = false
                if (!immediate) {
                    val waitMs = minOf(p.nextPollAtMs - now, p.expiresAtMs - now)
                    if (waitMs > 0) {
                        withTimeoutOrNull(waitMs) { wake.receive() }
                        if (!isCurrent(run)) return
                        continue
                    }
                }
                if (!isCurrent(run)) return

                val outcome = try {
                    engine.poll(p.deviceCode) { !isCurrent(run) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!isCurrent(run)) return
                    YouTubeSignInPoll.NetworkError(e.javaClass.simpleName)
                }
                if (!isCurrent(run)) return
                val after = clock()

                when (outcome) {
                    YouTubeSignInPoll.Waiting -> {
                        updatePending(run, p.copy(failures = 0, nextPollAtMs = after + p.intervalMs))
                        log("still waiting")
                    }
                    YouTubeSignInPoll.SlowDown -> {
                        val interval = minOf(p.intervalMs + 5000L, 15000L)
                        updatePending(run, p.copy(intervalMs = interval, failures = 0, nextPollAtMs = after + interval))
                        log("slow down; waiting longer")
                    }
                    is YouTubeSignInPoll.NetworkError -> {
                        val failures = p.failures + 1
                        val slowed = failures >= 3
                        val interval = if (slowed) minOf(p.intervalMs + 5000L, 15000L) else p.intervalMs
                        updatePending(
                            run,
                            p.copy(
                                intervalMs = interval,
                                failures = if (slowed) 0 else failures,
                                nextPollAtMs = after + interval,
                            ),
                        )
                        log("network error (${outcome.type})")
                    }
                    YouTubeSignInPoll.Approved -> {
                        succeeded(run)
                        return
                    }
                    YouTubeSignInPoll.Denied -> {
                        stop(run, YouTubeSignInMessages.DENIED, "refused")
                        return
                    }
                    YouTubeSignInPoll.Expired -> {
                        stop(run, YouTubeSignInMessages.EXPIRED, "expired")
                        return
                    }
                    YouTubeSignInPoll.Cancelled -> return
                    is YouTubeSignInPoll.Failed -> {
                        if (outcome.reason == "not saved") {
                            stop(run, YouTubeSignInMessages.NOT_SAVED, "account not saved")
                        } else {
                            stop(run, YouTubeSignInMessages.FAILED, "failed")
                        }
                        return
                    }
                }
            }
        }

        private fun updatePending(run: Run, next: PendingYouTubeSignIn) {
            synchronized(lock) {
                if (current !== run || run.cancelled.get()) return
                run.pending = next
                runCatching { store.save(next) }
            }
        }

        private fun startFailed(run: Run, type: String) {
            synchronized(lock) {
                if (current !== run || run.cancelled.get()) return
                current = null
                run.pending = null
                runCatching { store.clear() }
                _status.update { it.copy(code = null, error = YouTubeSignInMessages.START_FAILED) }
            }
            log("start failed (${type.ifBlank { "error" }})")
            onPendingChanged()
            onStopped(accountScope)
        }

        private fun stop(run: Run, message: String, reason: String) {
            synchronized(lock) {
                if (current !== run) return
                current = null
                run.pending = null
                runCatching { store.clear() }
                _status.update { it.copy(code = null, error = message) }
            }
            log(reason)
            onPendingChanged()
            onStopped(accountScope)
        }

        private fun succeeded(run: Run) {
            synchronized(lock) {
                if (current !== run) return
                current = null
                run.pending = null
                runCatching { store.clear() }
                _status.update { it.copy(code = null, error = null, completed = it.completed + 1) }
            }
            log("approved")
            log("account saved")
            onPendingChanged()
            onSucceeded(accountScope)
        }
    }
}
