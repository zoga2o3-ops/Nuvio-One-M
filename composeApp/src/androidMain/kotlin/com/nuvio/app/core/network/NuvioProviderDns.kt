package com.nuvio.app.core.network

import okhttp3.Dns
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap

/**
 * The phone's version of TV's ForkDns.provider: the phone's own lookup first. When that can't find an IPTV
 * provider's server, or a home filter answers with a dead address (0.0.0.0), it is asked once more over HTTPS, Cloudflare then Google, the same as on TV. Only provider
 * hosts get that retry; a host the phone's lookup and the HTTPS services can't find still fails as before.
 * A user who picked an HTTPS lookup in settings keeps that choice.
 */
internal object NuvioProviderDns {
    private const val MAX_PROVIDER_HOSTS = 500
    private const val CACHE_MS = 3 * 60_000L
    private val ipv4Literal = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    private class Answer(val addresses: List<InetAddress>, val expiresAtMs: Long)

    private val providerHosts = ConcurrentHashMap.newKeySet<String>()
    private val cache = ConcurrentHashMap<String, Answer>()

    /** The lookup used by add-on and Live TV requests. Every host looked up is remembered as a provider's. */
    val dns: Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (!hostname.isIpLiteral() && providerHosts.size < MAX_PROVIDER_HOSTS) providerHosts.add(hostname.lowercase())
            return resolve(hostname)
        }
    }

    private fun resolve(hostname: String): List<InetAddress> {
        if (hostname.isIpLiteral() || hostname.equals("localhost", ignoreCase = true)) return Dns.SYSTEM.lookup(hostname)
        if (NuvioDns.provider != DnsProvider.SYSTEM) return NuvioDns.lookup(hostname)
        val key = hostname.lowercase()
        val now = System.currentTimeMillis()
        cache[key]?.takeIf { it.expiresAtMs > now }?.let { return it.addresses }
        var notFound: UnknownHostException? = null
        val normal = try {
            Dns.SYSTEM.lookup(hostname)
        } catch (error: UnknownHostException) {
            notFound = error
            emptyList()
        }
        val answered = normal.isNotEmpty() && !normal.isOnlyDeadAddresses()
        if (!answered && key in providerHosts) {
            for (provider in listOf(DnsProvider.CLOUDFLARE, DnsProvider.GOOGLE)) {
                val endpoint = DohEndpoint.forProvider(provider) ?: continue
                val found = runCatching { DohClient.resolve(endpoint, hostname).addresses }.getOrNull()
                if (!found.isNullOrEmpty()) {
                    cache[key] = Answer(found, now + CACHE_MS)
                    return found
                }
            }
        }
        notFound?.let { throw it }
        return normal
    }

    /** What a home filter answers for a name it blocks: 0.0.0.0, 127.0.0.1 or the same for IPv6. */
    internal fun List<InetAddress>.isOnlyDeadAddresses(): Boolean =
        isNotEmpty() && all { it.isAnyLocalAddress || it.isLoopbackAddress }

    private fun String.isIpLiteral(): Boolean = contains(':') || ipv4Literal.matches(this)
}
