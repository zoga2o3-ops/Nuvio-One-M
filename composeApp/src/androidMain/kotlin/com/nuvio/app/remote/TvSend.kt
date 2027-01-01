package com.nuvio.app.remote

import com.nuvio.app.features.playontv.*
import com.nuvio.one.link.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import org.json.JSONObject

/** A line to a TV, once it is open. */
internal class TvLine(val send: (Msg) -> Boolean, val tell: (String) -> Boolean)

/**
 * Sends a title to the TV, and stays connected while it plays there. Everything here runs on one thread.
 * The TV keeps one line for each phone: while the remote is on screen that one is the remote's.
 */
internal class TvSend(
    private val scope: CoroutineScope,
    private val known: () -> List<TvPlace>,
    /** Connects to the TV with that id and stays until that ends. */
    private val connect: suspend (id: String, opened: (TvLine) -> Unit, receive: (Msg) -> Unit, told: (String) -> Unit) -> LineEnd,
    /** The app is open. */
    private val visible: StateFlow<Boolean>,
    /** Looks for the names of TVs that were connected before names were kept. */
    private val findNames: suspend () -> Unit = {},
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) : TvSender {
    private val _tvs = MutableStateFlow<List<TvPlace>>(emptyList())
    override val tvs: StateFlow<List<TvPlace>> = _tvs.asStateFlow()
    private val _now = MutableStateFlow<TvNow?>(null)
    override val now: StateFlow<TvNow?> = _now.asStateFlow()
    private val _ask = MutableStateFlow<TvAsk?>(null)
    override val ask: StateFlow<TvAsk?> = _ask.asStateFlow()

    private val _sources = MutableStateFlow<TvSources?>(null)
    override val sources: StateFlow<TvSources?> = _sources.asStateFlow()

    private var job: Job? = null
    private var answer: CompletableDeferred<Unit>? = null
    private var line: TvLine? = null
    private var lookedAt: Long? = null

    init { scope.launch { TvShare.screen.drop(1).collect { on -> if (!on) refresh() } } }

    override fun refresh() {
        _tvs.value = known()
        // The TV may have been off the last time, so it looks again later.
        if (lookedAt?.let { clock() - it < LOOK_AGAIN_MS } == true) return
        lookedAt = clock()
        scope.launch { findNames(); _tvs.value = known() }
    }

    override fun send(title: TvTitle, tv: TvPlace?) {
        refresh()
        val all = _tvs.value
        val to = tv ?: all.singleOrNull() ?: run {
            if (all.isNotEmpty()) _ask.value = TvAsk.Which(title)
            return
        }
        val before = job
        _ask.value = null
        job = scope.launch {
            before?.cancelAndJoin()
            try { play(title, to) } finally {
                line = null
                answer = null
                if (_ask.value is TvAsk.Busy) _ask.value = null
                _now.value = null
                _sources.value = null
                TvShare.bar(false)
            }
        }
    }

    override fun goOn() {
        _ask.value = null
        answer?.complete(Unit)
    }

    /** Also gives up on a title that was waiting for an answer. */
    override fun dismiss() {
        _ask.value = null
        if (answer != null) job?.cancel()
    }

    override fun choose(source: TvSource?) {
        val now = _sources.value?.takeIf { !it.starting } ?: return
        if (line?.send?.invoke(if (source == null) Do(SOURCES, "best") else Do(source.id, "play")) == true) _sources.value = now.copy(starting = true, failed = false)
    }

    override fun chooseNothing() {
        val now = _sources.value ?: return
        _sources.value = null
        // It is opening already: only the list goes away.
        if (now.starting) return
        line?.send?.invoke(Do(SOURCES, "stop"))
        val playing = job
        // The line closes with it, so that has to be on its way first.
        scope.launch { delay(300); playing?.cancel() }
    }

    override fun pause() { line?.send?.invoke(Key("pp")) }

    private class Round(title: String) {
        var able = false
        /** The source can be chosen on this phone. */
        var chooses = false
        var sent = false
        /** It has been on the TV. */
        var played = false
        /** What was on before it. */
        var before = ""
        /** What the TV calls it: that can be in another language. */
        var name = title
        var over = false
        var quietSince: Job? = null
    }

    private suspend fun play(title: TvTitle, tv: TvPlace) = coroutineScope {
        val round = Round(title.name)
        val end = CompletableDeferred<TvAsk?>()
        fun show(step: TvStep) { _now.value = TvNow(tv.name, title, step) }
        fun fire() {
            round.sent = true
            show(TvStep.OPENING)
            if (line?.tell?.invoke(wire(title, round.chooses)) != true) end.complete(TvAsk.Away(title, tv))
        }
        fun on(state: State) {
            val play = state.play
            if (!round.sent) {
                round.before = play?.id.orEmpty()
                // What it can do was told before this.
                if (answer != null) return
                if (!round.able) { end.complete(TvAsk.Old(title, tv)); return }
                if (play == null || play.kind == "music" && play.paused) return fire()
                _ask.value = TvAsk.Busy(title, tv, play.title)
                val yes = CompletableDeferred<Unit>().also { answer = it }
                launch { yes.await(); answer = null; fire() }
                return
            }
            val first = play != null && !round.played && play.kind in TITLES && play.id != round.before
            if (play != null && (first || play.title == round.name)) {
                round.played = true
                _sources.value = null
                round.name = play.title
                round.quietSince?.cancel()
                round.quietSince = null
                show(if (play.loading) TvStep.OPENING else if (play.paused) TvStep.PAUSED else TvStep.PLAYING)
            } else if (round.played) {
                // Somebody put something else on, or it has ended. Between two episodes nothing is on for a moment.
                if (play != null) end.complete(null)
                else if (round.quietSince == null) round.quietSince = launch { delay(QUIET_MS); end.complete(null) }
            }
        }
        fun told(text: String) {
            val m = runCatching { JSONObject(text) }.getOrNull() ?: return
            when (m.optString("t")) {
                "webTv" -> {
                    round.able = m.optBoolean("play")
                    round.chooses = m.optBoolean("choose")
                }
                "webPlay" -> when (m.optString("step")) {
                    "pick" -> if (!round.played) show(TvStep.PICK)
                    "who" -> end.complete(TvAsk.Who(title, tv))
                    "no" -> end.complete(TvAsk.Away(title, tv))
                }
            }
        }
        fun found(page: Page) {
            if (!round.sent || round.played) return
            when (page.title) {
                "@starting" -> _sources.value = null
                // Somebody took the TV's own remote.
                "@gone" -> {
                    _sources.value = null
                    show(TvStep.PICK)
                }
                else -> _sources.value = TvSources(
                    title, tv.name, page.rows.flatMap { it.items }.map { TvSource(it.id, it.title, it.sub, it.note, it.at) },
                    page.loading, starting = _sources.value?.starting == true && page.title != "@failed", failed = page.title == "@failed",
                )
            }
        }
        show(TvStep.CONNECTING)
        val tooLong = launch {
            delay(START_MS)
            if (!round.played) end.complete(null)
        }
        val work = launch {
            while (true) {
                combine(visible, TvShare.screen) { app, remote -> app && !remote }.first { it }
                TvShare.bar(true)
                val how = whileFree {
                    var opened: ((Msg) -> Boolean)? = null
                    try {
                        connect(tv.id, {
                            line = it
                            opened = it.send
                            TvShare.line.value = it.send
                        }, { m ->
                            TvShare.news.tryEmit(m)
                            if (m is State) on(m)
                            if (m is Page && m.id == SOURCES) found(m)
                        }, ::told)
                    } catch (_: java.io.IOException) { LineEnd.Lost } finally {
                        line = null
                        opened?.let { TvShare.line.compareAndSet(it, null) }
                    }
                }
                if (how == null) {
                    if (!visible.value) TvShare.bar(false)
                    continue
                }
                if (how == LineEnd.Refused) { end.complete(TvAsk.Forgotten(title, tv)); return@launch }
                // Before the title was there, that is all there is to it. After that, the Wi-Fi may be back in a moment.
                if (!round.sent) { end.complete(TvAsk.Away(title, tv)); return@launch }
                if (round.over) { end.complete(null); return@launch }
                round.over = true
                launch { delay(AGAIN_MS * 20); round.over = false }
                delay(AGAIN_MS)
            }
        }
        val last = end.await()
        work.cancelAndJoin()
        tooLong.cancel()
        coroutineContext.cancelChildren()
        if (last != null) _ask.value = last
        refresh()
    }

    /** Null when the app was put away or the remote came on screen first. */
    private suspend fun whileFree(block: suspend () -> LineEnd): LineEnd? = coroutineScope {
        val work = async { block() }
        val change = launch {
            combine(visible, TvShare.screen) { app, remote -> app && !remote }.distinctUntilChanged().first { !it }
            work.cancel()
        }
        try {
            work.await()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } finally {
            change.cancel()
        }
    }

    internal companion object {
        private const val SOURCES = "sources"
        private val TITLES = setOf("movie", "show")
        const val QUIET_MS = 15_000L
        /** A list of sources can stay open for a while. */
        const val START_MS = 5 * 60_000L
        const val AGAIN_MS = 1_500L
        const val LOOK_AGAIN_MS = 10 * 60_000L

        /**
         * The TVs to offer, the one used last first. TVs without a name can't be told apart, and some may be old, so
         * they stay out while there is one with a name. With none, the one used last is offered as just "TV".
         */
        fun offered(saved: List<TvPlace>): List<TvPlace> =
            saved.filter { it.name.isNotBlank() }.ifEmpty { saved.take(1).map { it.copy(name = "TV") } }

        /** No addresses: the TV has its own add-ons and finds its own pictures. */
        fun wire(t: TvTitle, choose: Boolean = false): String = JSONObject().put("t", "webPlay").put("id", t.id).put("type", t.type).put("video", t.videoId).put("name", t.name)
            .apply {
                if (choose) put("choose", true)
                t.season?.let { put("season", it) }
                t.episode?.let { put("episode", it) }
                t.episodeName?.takeIf { it.isNotBlank() }?.let { put("episodeName", it.take(300)) }
            }.toString()
    }
}
