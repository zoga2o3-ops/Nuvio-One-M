package android.net

import com.nuvio.app.music.next.compat.HideFromSwift

import java.net.URI
import java.net.URLDecoder

@HideFromSwift
class Uri private constructor(private val raw: String) {
    val scheme: String?
    val host: String?
    val port: Int
    val path: String?
    val query: String?
    val fragment: String?
    val rawAuthority: String?
    val rawPath: String?
    val authority: String?
    val isHierarchical: Boolean

    init {
        var work = raw
        val hash = work.indexOf('#')
        if (hash >= 0) {
            fragment = work.substring(hash + 1)
            work = work.substring(0, hash)
        } else fragment = null
        val q = work.indexOf('?')
        if (q >= 0) {
            query = work.substring(q + 1)
            work = work.substring(0, q)
        } else query = null
        val colon = work.indexOf(':')
        if (colon > 0 && (colon < work.indexOf('/') || work.indexOf('/') < 0)) {
            scheme = work.substring(0, colon).lowercase()
            work = work.substring(colon + 1)
        } else scheme = null
        isHierarchical = work.startsWith("//") || work.startsWith("/")
        if (work.startsWith("//")) {
            val body = work.substring(2)
            val slash = body.indexOf('/')
            val auth = if (slash >= 0) body.substring(0, slash) else body
            rawAuthority = auth
            authority = auth
            rawPath = if (slash >= 0) body.substring(slash) else ""
            path = rawPath
            var hostPart = auth
            val at = hostPart.lastIndexOf('@')
            if (at >= 0) hostPart = hostPart.substring(at + 1)
            if (hostPart.startsWith("[") && hostPart.contains(']')) {
                val end = hostPart.indexOf(']')
                host = hostPart.substring(1, end)
                val tail = hostPart.substring(end + 1)
                port = if (tail.startsWith(":")) tail.substring(1).toIntOrNull() ?: -1 else -1
            } else {
                val pc = hostPart.lastIndexOf(':')
                if (pc >= 0) {
                    host = hostPart.substring(0, pc)
                    port = hostPart.substring(pc + 1).toIntOrNull() ?: -1
                } else {
                    host = hostPart.ifEmpty { null }
                    port = -1
                }
            }
        } else {
            rawAuthority = null
            authority = null
            host = null
            port = -1
            rawPath = if (work.startsWith("/")) work else null
            path = work.ifEmpty { null }
        }
    }

    val lastPathSegment: String?
        get() = path?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotEmpty() }

    val pathSegments: List<String>
        get() = path.orEmpty().split('/').filter { it.isNotEmpty() }

    val schemeSpecificPart: String
        get() = raw.substringAfter(':', "")

    override fun toString(): String = raw
    override fun equals(other: Any?): Boolean = other is Uri && other.raw == raw
    override fun hashCode(): Int = raw.hashCode()

    companion object {
        fun parse(uriString: String): Uri = Uri(uriString)
        fun fromFile(file: java.io.File): Uri = Uri("file://${file.absolutePath}")
        fun decode(value: String): String = URLDecoder.decode(value, "UTF-8")
    }
}

@HideFromSwift
class Network

@HideFromSwift
class NetworkCapabilities {
    var metered: Boolean = false
    var cellular: Boolean = false
    fun hasCapability(capability: Int): Boolean = when (capability) {
        NET_CAPABILITY_NOT_METERED -> !metered
        NET_CAPABILITY_INTERNET -> true
        else -> false
    }
    fun hasTransport(transport: Int): Boolean = when (transport) {
        TRANSPORT_CELLULAR -> cellular
        TRANSPORT_WIFI -> !cellular
        else -> false
    }
    companion object {
        const val NET_CAPABILITY_NOT_METERED = 11
        const val NET_CAPABILITY_INTERNET = 12
        const val TRANSPORT_CELLULAR = 0
        const val TRANSPORT_WIFI = 1
    }
}

@HideFromSwift
class ConnectivityManager(context: android.content.Context) {
    private val network = Network()
    val activeNetwork: Network get() = network

    fun getNetworkCapabilities(network: Network?): NetworkCapabilities? =
        if (network == null) null else NetworkCapabilities()

    open class NetworkCallback {
        open fun onAvailable(network: Network) {}
        open fun onLost(network: Network) {}
        open fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {}
    }

    fun registerDefaultNetworkCallback(callback: NetworkCallback) {
        callback.onCapabilitiesChanged(network, NetworkCapabilities())
    }
    fun registerNetworkCallback(request: Any?, callback: NetworkCallback) {
        callback.onCapabilitiesChanged(network, NetworkCapabilities())
    }
    fun unregisterNetworkCallback(callback: NetworkCallback) {}
    companion object {
        const val TYPE_WIFI = 1
        const val TYPE_MOBILE = 0
    }
}
