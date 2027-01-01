package com.nuvio.app.remote

import com.nuvio.one.link.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.Proxy
import java.util.concurrent.TimeUnit

internal val tvClient = OkHttpClient.Builder()
    .proxy(Proxy.NO_PROXY).followRedirects(false)
    .connectTimeout(900, TimeUnit.MILLISECONDS)
    .readTimeout(2, TimeUnit.SECONDS)
    .pingInterval(10, TimeUnit.SECONDS).build()

/** [refused] is told when something is on at that address, but nothing takes remotes there. [missed] is told why there was no answer. */
internal suspend fun hello(client: OkHttpClient, host: String, missed: (RemoteLog.Miss) -> Unit = {}, refused: () -> Unit = {}): Hello? = withContext(Dispatchers.IO) {
    try {
        val request = Request.Builder().url("http://$host:$LINK_PORT$HELLO_PATH").build()
        client.newCall(request).execute().use {
            val source = it.body?.source() ?: return@use null
            if (!it.isSuccessful || source.request(4097)) null
            else Wire.readHello(source.readUtf8())?.takeIf { h -> h.v == LINK_VERSION }
        }
    } catch (e: java.io.IOException) {
        val why = RemoteLog.missOf(e)
        missed(why)
        if (why == RemoteLog.Miss.REFUSED) refused()
        null
    }
}

// Each attempt owns its own input and socket. Nothing queues across reconnects.
internal class TvSession(private val installId: String, private val model: String) {
    private val digits = Channel<String>(1)
    private var line: WebSocket? = null
    fun type(value: String) = digits.trySend(value)
    fun send(message: Msg) = line?.send(Wire.write(message)) == true
    /** What only the page and its TV know, outside the shared messages. */
    fun tell(text: String) = line?.send(text) == true

    suspend fun run(
        client: OkHttpClient, host: String, tv: Hello, key: String?,
        save: (String) -> Unit, prompt: (Boolean) -> Unit, told: (String) -> Unit = {}, receive: (Msg) -> Unit
    ) {
        val inbox = Channel<Msg>(64)
        val opened = CompletableDeferred<Unit>()
        val request = Request.Builder().url("ws://$host:$LINK_PORT$SOCKET_PATH").build()
        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { opened.complete(Unit) }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val message = Wire.read(text) ?: return told(text)
                if (!inbox.trySend(message).isSuccess) webSocket.cancel()
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                inbox.close()
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                opened.complete(Unit)
                inbox.close()
            }
        })
        suspend fun ask(message: Msg): Msg? {
            if (!socket.send(Wire.write(message))) return null
            return withTimeoutOrNull(6000) { inbox.receiveCatching().getOrNull() }
                .also { if (it == Denied) receive(Denied) }
        }
        try {
            withTimeoutOrNull(6000) { opened.await() } ?: return
            if (key == null) {
                val pair = withContext(Dispatchers.Default) { PairingRemote(installId, model, "phone") }
                val start = ask(pair.start()) as? PairStart ?: return
                if (start.id != tv.id || !pair.started(start)) return
                prompt(false)
                while (true) {
                    val code = kotlinx.coroutines.selects.select<String?> {
                        digits.onReceive { it }
                        inbox.onReceiveCatching {
                            if (it.getOrNull() == Denied) receive(Denied)
                            null
                        }
                    } ?: return
                    when (val reply = ask(pair.code(code) ?: return)) {
                        is PairNo -> if (reply.left > 0) prompt(true) else {
                            receive(reply)
                            return
                        }
                        is PairOk -> {
                            save(pair.done(reply) ?: return)
                            break
                        }
                        else -> return
                    }
                }
            } else {
                val login = LoginRemote(installId, key)
                val challenge = ask(login.start()) as? Challenge ?: return
                if (!socket.send(Wire.write(login.answer(challenge) ?: return))) return
            }
            if (!socket.send(Wire.write(Open(LINK_VERSION)))) return
            // The TV may tell every remote something before it answers this one.
            val initial = withTimeoutOrNull(6000) {
                var first: State? = null
                for (message in inbox) {
                    if (message == Denied) receive(message)
                    if (message is State) first = message
                    if (message == Denied || message is State) break
                }
                first
            } ?: return
            line = socket
            receive(initial)
            for (message in inbox) {
                receive(message)
                if (message == Denied) return
            }
        } finally {
            line = null
            socket.close(1000, null)
        }
    }
}
