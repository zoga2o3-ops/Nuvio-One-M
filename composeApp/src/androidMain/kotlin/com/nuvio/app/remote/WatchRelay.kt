package com.nuvio.app.remote

import android.content.Context
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.nuvio.one.link.*
import com.nuvio.one.link.Channel
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/**
 * The phone's one connection to the TV. The TV keeps a single line for each phone, so while the remote is on
 * screen the watch uses the remote's line instead of opening another, which would end it.
 */
internal object TvShare {
    /** The remote is on screen, connected or not. */
    val screen = MutableStateFlow(false)
    private var bar = false
    /** This phone uses the line itself: for the remote, or for something it sent to the TV. */
    val showing = MutableStateFlow(false)
    fun screen(on: Boolean) { screen.value = on; showing.value = on || bar }
    fun bar(on: Boolean) { bar = on; showing.value = on || screen.value }
    /** Its line, once the TV has answered on it. */
    val line = MutableStateFlow<((Msg) -> Boolean)?>(null)
    /** Everything the TV says on that line. */
    val news = MutableSharedFlow<Msg>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
}

internal sealed interface LineEnd {
    data object Lost : LineEnd
    /** The TV no longer lets this phone in. */
    data object Refused : LineEnd
}

/** Passes messages between the watch and the TV. Everything here runs on one thread. */
internal class WatchRelay(
    private val scope: CoroutineScope,
    private val setUp: () -> Boolean,
    /** Connects to the saved TV and stays until that ends. The first argument is called when messages can be sent. */
    private val connect: suspend (opened: ((Msg) -> Boolean) -> Unit, receive: (Msg) -> Unit) -> LineEnd,
    private val tell: (node: String, message: Msg) -> Unit,
    private val clock: () -> Long = android.os.SystemClock::elapsedRealtime
) {
    private var node = ""
    private var heard = 0L
    private var job: Job? = null
    private var line: ((Msg) -> Boolean)? = null
    private var last: State? = null
    /** What the TV shows, while there is a line to it. */
    val shown: State? get() = last.takeIf { line != null }
    private val waiting = ArrayDeque<kotlin.Pair<Long, Msg>>()
    /** Pictures the watch asked for. The remote on screen gets its own over the same line. */
    private val pictures = mutableSetOf<kotlin.Pair<String, Int>>()

    fun from(source: String, message: Msg) {
        if (message is Close) {
            if (source == node) stop()
            return
        }
        if (source != node) {
            stop()
            node = source
        }
        heard = clock()
        when (message) {
            is Ping -> if (line != null) tell(node, Pong)
            is Open -> pass(message)
            is Key, is Volume, is Play, is Channel, is Song, is NextEpisode, is Track, is Stop, is Find,
            is GetGames, is GetGame, is GameDo, is PanePick -> pass(message)
            is Art -> {
                if (pictures.size > 200) pictures.clear()
                pictures += message.id to message.px
                pass(message)
            }
            // A watch asking for a key of its own, and anything only a TV or phone sends.
            else -> return
        }
        if (job?.isActive != true) job = scope.launch { keep() }
    }

    /** The watch can't be reached any more. */
    fun gone(source: String) {
        if (source == node) stop()
    }

    private fun stop() {
        job?.cancel()
        job = null
        line = null
        waiting.clear()
        pictures.clear()
    }

    private fun pass(message: Msg) {
        // Opening a line asks the TV for its state already.
        if (line?.invoke(message) != true && message !is Open) {
            waiting += clock() to message
            if (waiting.size > 20) waiting.removeFirst()
        }
    }

    private fun opened(send: (Msg) -> Boolean) {
        line = send
        // A press from longer ago would be a surprise by now.
        while (waiting.isNotEmpty()) waiting.removeFirst().let { (at, m) -> if (clock() - at < FRESH_MS) send(m) }
    }

    private fun take(message: Msg) {
        when (message) {
            is State -> { last = message; tell(node, message) }
            is Picks, is Found, is Notice, is Sports, is GameInfo, Pong -> tell(node, message)
            is Picture -> if (pictures.remove(message.id to message.px)) tell(node, message)
            else -> Unit
        }
    }

    private suspend fun keep() = coroutineScope {
        val calm = launch {
            // Lets the watch wait for a TV that is slow to answer. It gives up after a few quiet seconds.
            while (true) {
                if (clock() - heard > QUIET_MS) this@WatchRelay.stop()
                if (setUp() && line == null) tell(node, PhoneStatus(setUp = true, tvOn = true))
                delay(CALM_MS)
            }
        }
        try {
            while (true) {
                if (!setUp()) return@coroutineScope tell(node, PhoneStatus(setUp = false, tvOn = false))
                val end = if (TvShare.showing.value) shared() else own()
                val worked = line != null
                line = null
                if (end == null) continue
                if (end == LineEnd.Refused) return@coroutineScope tell(node, PhoneStatus(setUp = false, tvOn = false))
                if (!worked) return@coroutineScope tell(node, PhoneStatus(setUp = true, tvOn = false))
                delay(300)
            }
        } finally {
            calm.cancel()
        }
    }

    /** Over the remote's line. Null when the remote left the screen. */
    private suspend fun shared(): LineEnd? = whileShowing(true) {
        val send = withTimeoutOrNull(SCREEN_MS) { TvShare.line.first { it != null } } ?: return@whileShowing LineEnd.Lost
        coroutineScope {
            val ear = launch(start = CoroutineStart.UNDISPATCHED) { TvShare.news.collect(::take) }
            opened(send)
            send(Open(LINK_VERSION))
            TvShare.line.first { it !== send }
            ear.cancel()
        }
        LineEnd.Lost
    }

    /** Over a line of its own. Null when the remote came on screen and needs it. */
    private suspend fun own(): LineEnd? = whileShowing(false) {
        try { connect(::opened, ::take) } catch (_: java.io.IOException) { LineEnd.Lost }
    }

    private suspend fun whileShowing(value: Boolean, block: suspend () -> LineEnd): LineEnd? = coroutineScope {
        val work = async { block() }
        val change = launch { TvShare.showing.first { it != value }; work.cancel() }
        try {
            work.await()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } finally {
            change.cancel()
        }
    }

    private companion object {
        const val FRESH_MS = 5_000L
        const val CALM_MS = 2_500L
        const val SCREEN_MS = 4_000L
        /** A watch that says nothing for this long has gone. It asks again by itself if it hasn't. */
        const val QUIET_MS = 10 * 60_000L
    }
}

/** The watch's messages. Android starts this when one arrives, also with the app closed. */
class WatchRelayService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WEAR_PATH && event.path != SPORTS_PATH && event.path != WatchMusic.PATH) return
        val message = Wire.read(event.data.decodeToString()) ?: return
        val app = applicationContext
        if (event.path == WatchMusic.PATH) { main.launch { WatchMusic.get(app).from(event.sourceNodeId, message) }; return }
        // About games: those come from this phone itself.
        if (event.path == SPORTS_PATH) { main.launch { WatchGames.get(app).from(event.sourceNodeId, message) }; return }
        main.launch { relay(app).from(event.sourceNodeId, message) }
    }

    internal companion object {
        /** What the TV shows right now, over a line that is already there or else a short one of its own. Null when it doesn't answer. */
        suspend fun tvNow(app: Context): State? {
            one?.shown?.let { return it }
            TvShare.line.value?.let { send ->
                return coroutineScope {
                    val state = async(start = CoroutineStart.UNDISPATCHED) { TvShare.news.first { it is State } as State }
                    send(Open(LINK_VERSION))
                    withTimeoutOrNull(2_000) { state.await() }.also { state.cancel() }
                }
            }
            if (TvShare.showing.value || RemoteStore.get(app).last() == null) return null
            val state = CompletableDeferred<State>()
            return coroutineScope {
                val line = launch { runCatching { connect(app, {}) { if (it is State) state.complete(it) } } }
                withTimeoutOrNull(4_000) { state.await() }.also { line.cancel() }
            }
        }

        /** For sending titles to the TV from the app's own pages. */
        internal fun sender(app: Context): TvSend {
            val store by lazy { RemoteStore.get(app) }
            val visible = MutableStateFlow(false)
            main.launch {
                com.nuvio.app.core.sync.AppForegroundMonitor.events().collect { visible.value = it == com.nuvio.app.core.sync.AppVisibility.Foreground }
            }
            return TvSend(
                main,
                { TvSend.offered(store.tvs().map { com.nuvio.app.features.playontv.TvPlace(it.id, it.name) }) },
                { id, opened, receive, told ->
                    val tv = store.tvs().firstOrNull { it.id == id }
                    if (tv == null) LineEnd.Refused
                    else connect(app, tv, opened, receive, told, use = true).also { if (it == LineEnd.Refused) runCatching { store.forget(id) } }
                },
                visible,
                {
                    val nameless = store.tvs().filter { it.name.isBlank() }.map { it.id }.toSet()
                    if (nameless.isNotEmpty()) homeNetwork(app)?.let { network ->
                        sweep(app, network) { address, tv -> if (tv.id in nameless) runCatching { store.met(tv.id, address, tv.name.ifBlank { address }) } }
                    }
                }
            )
        }

        private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private var one: WatchRelay? = null

        private fun relay(app: Context): WatchRelay = one ?: run {
            val messages = Wearable.getMessageClient(app)
            WatchRelay(main, { RemoteStore.get(app).last() != null }, { opened, receive -> connect(app, opened, receive) }, { node, m ->
                messages.sendMessage(node, WEAR_PATH, Wire.write(m).encodeToByteArray())
                    .addOnFailureListener { main.launch { one?.gone(node) } }
            }).also { one = it }
        }

        private suspend fun connect(app: Context, opened: ((Msg) -> Boolean) -> Unit, receive: (Msg) -> Unit): LineEnd =
            connect(app, RemoteStore.get(app).last() ?: return LineEnd.Refused, { opened(it.send) }, receive)

        internal suspend fun connect(
            app: Context, saved: SavedTv, opened: (TvLine) -> Unit, receive: (Msg) -> Unit,
            told: (String) -> Unit = {}, use: Boolean = false
        ): LineEnd {
            val store = RemoteStore.get(app)
            var host = saved.host
            fun clientFor(address: String) = socketsTo(app, address)?.let { tvClient.newBuilder().socketFactory(it).build() }
            var client = clientFor(host)
            var tv = client?.takeIf { validHost(host) }?.let { hello(it, host) }?.takeIf { it.id == saved.id }
            if (tv == null) {
                val network = homeNetwork(app) ?: return LineEnd.Lost
                // The router may have given the TV another address.
                var there: kotlin.Pair<String, Hello>? = null
                sweep(app, network) { address, h -> if (h.id == saved.id) there = address to h }
                val (address, h) = there ?: return LineEnd.Lost
                host = address
                tv = h
                client = clientFor(host)
                if (store.json.optString("last") == saved.id) {
                    store.json.put("host", host)
                    runCatching { store.persist() }
                }
            }
            var end: LineEnd = LineEnd.Lost
            var open = false
            val session = TvSession(store.installId(), android.os.Build.MODEL)
            session.run(client ?: return LineEnd.Lost, host, tv, saved.key, {}, {}, told) { m ->
                if (m == Denied) end = LineEnd.Refused
                if (!open && m is State) {
                    open = true
                    if (use) runCatching { store.used(saved.id, host, m.name) }
                    opened(TvLine(session::send, session::tell))
                }
                receive(m)
            }
            return end
        }
    }
}
