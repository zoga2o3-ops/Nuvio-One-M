package com.nuvio.app.features.discord

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject

/**
 * One connection to Discord, which shows a card for as long as it is open. All of it runs on [scope]'s single thread.
 * [onEnd] gets Discord's code, 0 when the network was the reason.
 */
internal class DiscordLine(
    http: OkHttpClient, private val token: String, private val scope: CoroutineScope,
    private val onReady: (name: String) -> Unit, private val onEnd: (code: Int) -> Unit,
    url: String = "wss://gateway.discord.gg/?v=10&encoding=json"
) {
    private var beat: Job? = null
    private var last: Int? = null
    private var answered = true
    private var over = false
    var ready = false
        private set

    private val socket: WebSocket = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) { scope.launch { hear(text) } }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); scope.launch { end(code) } }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { scope.launch { end(code) } }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { scope.launch { end(0) } }
    })

    private fun say(op: Int, d: Any?) { socket.send(JSONObject().put("op", op).put("d", d ?: JSONObject.NULL).toString()) }

    private fun hear(text: String) {
        if (over) return
        val m = runCatching { JSONObject(text) }.getOrNull() ?: return
        if (!m.isNull("s")) last = m.optInt("s")
        when (m.optInt("op", -1)) {
            HELLO -> {
                val every = m.optJSONObject("d")?.optLong("heartbeat_interval")?.takeIf { it > 0 } ?: 41_250L
                beat = scope.launch {
                    delay(every / 2)
                    while (isActive) {
                        // No answer to the last one: the line is dead although nobody closed it.
                        if (!answered) { socket.cancel(); end(0); return@launch }
                        answered = false
                        say(BEAT, last)
                        delay(every)
                    }
                }
                say(
                    IDENTIFY, JSONObject().put("token", "Bearer $token").put("intents", 0)
                        .put("properties", JSONObject().put("os", "Android").put("browser", "Nuvio One").put("device", "Nuvio One"))
                )
            }
            BEAT -> say(BEAT, last)
            BEAT_HEARD -> answered = true
            MOVE, NOT_VALID -> { socket.close(1000, null); end(0) }
            0 -> if (m.optString("t") == "READY") {
                ready = true
                val u = m.optJSONObject("d")?.optJSONObject("user")
                fun of(key: String) = if (u == null || u.isNull(key)) "" else u.optString(key)
                onReady(of("global_name").ifEmpty { of("username") })
            }
        }
    }

    private fun end(code: Int) {
        if (over) return
        over = true
        ready = false
        beat?.cancel()
        onEnd(code)
    }

    /** Null takes the card away. */
    fun show(activity: JSONObject?, status: String = "online") {
        if (ready && !over) say(
            SHOW, JSONObject().put("since", 0).put("afk", false).put("status", status)
                .put("activities", JSONArray().apply { if (activity != null) put(activity) })
        )
    }

    fun close() {
        if (over) return
        show(null)
        over = true
        ready = false
        beat?.cancel()
        socket.close(1000, null)
    }

    private companion object {
        const val BEAT = 1
        const val IDENTIFY = 2
        const val SHOW = 3
        const val MOVE = 7
        const val NOT_VALID = 9
        const val HELLO = 10
        const val BEAT_HEARD = 11
    }
}
