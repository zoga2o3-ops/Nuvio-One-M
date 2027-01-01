package com.nuvio.app.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.AtomicFile
import com.nuvio.one.link.Hello
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import java.io.File
import java.net.Inet4Address
import java.util.UUID

/** The TV this phone used last, and the key it was given. */
internal data class SavedTv(val id: String, val host: String, val key: String)

/** What the remote keeps: its TVs with their keys, and its options. Stays out of backups. Use it on the main thread. */
internal class RemoteStore private constructor(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "remote.json"))
    val json: JSONObject = runCatching { JSONObject(file.readFully().decodeToString()) }.getOrElse { JSONObject() }

    fun persist() {
        val stream = file.startWrite()
        try {
            stream.write(json.toString().encodeToByteArray())
            file.finishWrite(stream)
        } catch (e: java.io.IOException) {
            file.failWrite(stream)
            throw e
        }
    }

    /** This phone's own id, made once. */
    fun installId(): String {
        if (!json.has("install")) {
            json.put("install", UUID.randomUUID().toString())
            persist()
        }
        return json.getString("install")
    }

    fun last(): SavedTv? {
        val id = json.optString("last")
        val key = json.optString("tv:$id")
        return if (id.isEmpty() || key.isEmpty()) null else SavedTv(id, json.optString("host"), key)
    }

    companion object {
        private var one: RemoteStore? = null
        fun get(context: Context) = one ?: RemoteStore(context.applicationContext).also { one = it }
    }
}

internal fun homeNetwork(context: Context): Network? = context.getSystemService(ConnectivityManager::class.java).let { manager ->
    manager.activeNetwork?.takeIf { n ->
        val caps = manager.getNetworkCapabilities(n)
        caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
    }
}

/** Asks every address on the home network whether it is a TV with Nuvio One open. Returns once all have been asked. */
internal suspend fun sweep(context: Context, network: Network, found: (address: String, tv: Hello) -> Unit) {
    val props = context.getSystemService(ConnectivityManager::class.java).getLinkProperties(network) ?: return
    val local = props.linkAddresses.firstOrNull {
        it.address is Inet4Address && it.address.isSiteLocalAddress
    } ?: return
    val own = local.address.hostAddress ?: return
    val suffix = own.substringAfterLast('.').toInt()
    val size = 1 shl (32 - local.prefixLength.coerceIn(24, 32))
    val start = suffix / size * size
    val client = tvClient.newBuilder().socketFactory(network.socketFactory).build()
    coroutineScope {
        val gate = Semaphore(24)
        for (i in start + 1 until start + size - 1) {
            if (i == suffix) continue
            launch probe@{
                val address = own.substringBeforeLast('.') + "." + i
                val tv = gate.withPermit { hello(client, address) } ?: return@probe
                found(address, tv)
            }
        }
    }
}
