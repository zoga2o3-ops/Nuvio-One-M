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
import java.net.InetAddress
import java.net.Socket
import java.util.UUID
import javax.net.SocketFactory

/** The TV this phone used last, and the key it was given. */
internal data class SavedTv(val id: String, val host: String, val key: String, val name: String = "")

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
        return if (id.isEmpty() || key.isEmpty()) null else SavedTv(id, json.optString("host"), key, json.optString("name"))
    }

    /** Every TV that gave this phone a key, the last one first. One that was connected before names were kept has none. */
    fun tvs(): List<SavedTv> {
        val last = last()
        val rest = json.keys().asSequence().filter { it.startsWith("tv:") }.map { it.removePrefix("tv:") }.filter { it != last?.id }.toList()
        return listOfNotNull(last) + rest.map { id ->
            val about = json.optJSONObject("tvs")?.optJSONObject(id)
            SavedTv(id, about?.optString("host").orEmpty(), json.optString("tv:$id"), about?.optString("name").orEmpty())
        }.filter { it.key.isNotEmpty() }.sortedBy { it.name.lowercase() }
    }

    /** Where a TV is and what it is called. */
    fun met(id: String, host: String, name: String) {
        val all = json.optJSONObject("tvs") ?: JSONObject().also { json.put("tvs", it) }
        val had = all.optJSONObject(id)
        if (had != null && had.optString("host") == host && had.optString("name") == name) return
        all.put(id, JSONObject().put("host", host).put("name", name))
        persist()
    }

    fun used(id: String, host: String, name: String) {
        met(id, host, name)
        if (json.optString("last") == id && json.optString("host") == host && json.optString("name") == name) return
        json.put("last", id).put("host", host).put("name", name)
        persist()
    }

    /** It doesn't know this phone any more. */
    fun forget(id: String) {
        json.remove("tv:$id")
        json.optJSONObject("tvs")?.remove(id)
        if (json.optString("last") == id) json.remove("last")
        persist()
    }

    companion object {
        private var one: RemoteStore? = null
        fun get(context: Context) = one ?: RemoteStore(context.applicationContext).also { one = it }
    }
}

/** The Wi-Fi or cable itself. With a VPN on, that one is the active network, and it has addresses of its own. */
@Suppress("DEPRECATION")
internal fun homeNetwork(context: Context): Network? = context.getSystemService(ConnectivityManager::class.java).let { manager ->
    (listOfNotNull(manager.activeNetwork) + manager.allNetworks).firstOrNull { n ->
        val caps = manager.getNetworkCapabilities(n) ?: return@firstOrNull false
        !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
    }
}

/** Connections over the home network. A VPN can forbid going around it; they then go the way the phone sends them. */
internal fun Network.sockets(): SocketFactory = object : SocketFactory() {
    override fun createSocket() = Socket().also {
        try { bindSocket(it) } catch (_: java.io.IOException) { }
    }
    override fun createSocket(host: String, port: Int) = createSocket(InetAddress.getByName(host), port)
    override fun createSocket(host: String, port: Int, from: InetAddress, fromPort: Int) =
        createSocket(InetAddress.getByName(host), port, from, fromPort)
    override fun createSocket(host: InetAddress, port: Int) = createSocket().apply { connect(java.net.InetSocketAddress(host, port)) }
    override fun createSocket(host: InetAddress, port: Int, from: InetAddress, fromPort: Int) = createSocket().apply {
        bind(java.net.InetSocketAddress(from, fromPort))
        connect(java.net.InetSocketAddress(host, port))
    }
}

/** An address in a private VPN such as Tailscale: 100.64.0.0 to 100.127.255.255. */
internal fun inTailnet(host: String): Boolean = host.split('.').let { p ->
    p.size == 4 && p[0] == "100" && p[1].toIntOrNull() in 64..127
}

/** How to reach [host], null when this phone isn't on the network it is in. */
internal fun socketsTo(context: Context, host: String): SocketFactory? {
    if (!inTailnet(host)) return homeNetwork(context)?.sockets()
    // Mobile networks use these addresses too, so only with a VPN on.
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val vpn = manager.getNetworkCapabilities(manager.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    return if (vpn) SocketFactory.getDefault() else null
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
    val client = tvClient.newBuilder().socketFactory(network.sockets()).build()
    val met = RemoteLog.Search(size - 3, local.prefixLength)
    var finished = false
    try { coroutineScope {
        val gate = Semaphore(24)
        for (i in start + 1 until start + size - 1) {
            if (i == suffix) continue
            launch probe@{
                val address = own.substringBeforeLast('.') + "." + i
                val tv = gate.withPermit { hello(client, address, met::miss) } ?: return@probe
                met.tv()
                found(address, tv)
            }
        }
    }; finished = true } finally { RemoteLog.note(met.line(finished)) }
}
