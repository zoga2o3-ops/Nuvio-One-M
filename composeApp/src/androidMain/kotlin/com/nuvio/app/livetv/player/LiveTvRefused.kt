package com.nuvio.app.livetv.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import com.nuvio.app.livetv.LiveTv
import com.nuvio.app.livetv.model.LiveChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * A channel the provider turned away. Some providers put a pass in every link of a playlist that stops working after
 * a while, so the playlist is downloaded again and the channel opened with its new link. What the provider answered
 * goes in the Live TV report too (never an address).
 */
@OptIn(UnstableApi::class)
object LiveTvRefused {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val AGAIN_AFTER_MS = 10 * 60_000L

    /** The answers that can mean a link has run out. */
    internal fun linkMayBeOld(code: Int?): Boolean = code == 401 || code == 403 || code == 404 || code == 410

    private val askedAt = HashMap<String, Long>()
    private var lastNote: Pair<String, Long>? = null

    private fun answer(error: Throwable): HttpDataSource.InvalidResponseCodeException? =
        generateSequence(error) { it.cause }.take(8).filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()

    /** Notes why [channelKey] didn't play, once a minute at most for the same reason. */
    fun note(context: Context, channelKey: String?, error: PlaybackException, where: String) {
        val answer = answer(error)
        val reason = answer?.let { "HTTP ${it.responseCode}" } ?: error.errorCodeName
        val now = System.currentTimeMillis()
        synchronized(askedAt) {
            val same = "$channelKey|$reason|$where"
            if (lastNote?.let { it.first == same && now - it.second < 60_000L } == true) return
            lastNote = same to now
        }
        val server = answer?.headerFields?.entries?.firstOrNull { it.key.equals("Server", ignoreCase = true) }
            ?.value?.firstOrNull()?.filter { it.isLetterOrDigit() || it in " .-/" }?.take(30)
        val app = context.applicationContext
        scope.launch {
            val vpn = runCatching {
                val net = app.getSystemService(ConnectivityManager::class.java)
                net.getNetworkCapabilities(net.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }.getOrDefault(false)
            LiveTv.get(app).repository.noteNotPlayed(
                channelKey,
                "didn't play ($where): $reason" + (server?.let { ", answered by $it" } ?: "") + ", VPN ${if (vpn) "on" else "off"}",
            )
        }
    }

    /** True once in a while per channel: its link was refused, and a new one is worth asking for. */
    fun worthNewLink(channelKey: String?, error: PlaybackException): Boolean {
        if (channelKey == null || !linkMayBeOld(answer(error)?.responseCode)) return false
        val now = System.currentTimeMillis()
        return synchronized(askedAt) {
            if (now - (askedAt[channelKey] ?: 0L) < AGAIN_AFTER_MS) false
            else { askedAt[channelKey] = now; true }
        }
    }

    /** The channel with a new link from its playlist, or null when there isn't one. */
    suspend fun newLink(context: Context, channelKey: String?, refusedUrl: String): LiveChannel? =
        channelKey?.let { LiveTv.get(context).repository.newLinkFor(it, refusedUrl) }
}
