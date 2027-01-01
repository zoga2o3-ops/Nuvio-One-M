package com.nuvio.app.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import java.net.Inet4Address
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What the TV remote did lately, for the debug report: the network it used, what its searches met and how
 * far each connection got. Never an address, a TV's name, a code or a key.
 */
internal object RemoteLog {
    private class Entry(val what: String, var last: Long, var times: Int = 1)

    private const val MOST = 24
    private val entries = ArrayDeque<Entry>()

    fun note(what: String, now: Long = System.currentTimeMillis()) = synchronized(entries) {
        entries.lastOrNull()?.takeIf { it.what == what }?.let { it.last = now; it.times++; return@synchronized }
        entries.addLast(Entry(what, now))
        if (entries.size > MOST) entries.removeFirst()
    }

    internal fun clear() = synchronized(entries) { entries.clear() }

    fun text(context: Context): String = buildString {
        appendLine(runCatching { network(context) }.getOrDefault("network=unknown"))
        appendLine("tvsSaved=" + runCatching { RemoteStore.get(context.applicationContext).tvs().size.toString() }.getOrDefault("unknown"))
        append(steps())
    }

    fun steps(): String = synchronized(entries) {
        val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
        if (entries.isEmpty()) "(the remote wasn't used since the app started)"
        else entries.joinToString("\n") { clock.format(Date(it.last)) + " " + it.what + if (it.times > 1) " (${it.times} times)" else "" }
    }

    /** Why an address gave nothing. */
    enum class Miss { REFUSED, BLOCKED, SILENT }

    fun missOf(e: Throwable): Miss {
        val said = generateSequence(e) { it.cause }.take(5).joinToString(" ") { it.message.orEmpty() }.lowercase()
        return when {
            "refused" in said -> Miss.REFUSED
            // The phone itself didn't let it out: a VPN that allows nothing around it, or a missing permission.
            "eperm" in said || "eacces" in said || "not permitted" in said || "permission denied" in said -> Miss.BLOCKED
            else -> Miss.SILENT
        }
    }

    /** One search, counted from many threads at once. */
    class Search(private val addresses: Int, private val network: Int) {
        private val met = java.util.concurrent.ConcurrentHashMap<Any, Int>()
        fun tv() { met.merge("tv", 1, Int::plus) }
        fun miss(why: Miss) { met.merge(why, 1, Int::plus) }
        private fun of(what: Any) = met[what] ?: 0

        fun line(finished: Boolean): String =
            (if (finished) "searched" else "search stopped early") + ": $addresses addresses, TVs=${of("tv")}" +
                ", other devices that answered=${of(Miss.REFUSED)}, no answer=${of(Miss.SILENT)}, blocked on this phone=${of(Miss.BLOCKED)}" +
                if (network < 24) ", only part of this large network (/$network)" else ""
    }

    /** Whether [host] is in the network this phone is in, in words. */
    fun whereIs(context: Context, host: String): String = runCatching {
        if (inTailnet(host)) return "private VPN address"
        val own = homeNetwork(context)?.let { manager(context).getLinkProperties(it) }?.linkAddresses
            ?.firstOrNull { it.address is Inet4Address } ?: return "this phone has no Wi-Fi"
        if (sameNetwork(own.address, InetAddress.getByName(host), own.prefixLength)) "same network as this phone" else "another network than this phone"
    }.getOrDefault("unknown network")

    internal fun sameNetwork(a: InetAddress, b: InetAddress, prefix: Int): Boolean {
        val x = a.address
        val y = b.address
        return x.size == y.size && (0 until prefix).all { i -> (x[i / 8].toInt() xor y[i / 8].toInt()) shr (7 - i % 8) and 1 == 0 }
    }

    private fun manager(context: Context) = context.getSystemService(ConnectivityManager::class.java)

    @Suppress("DEPRECATION")
    private fun network(context: Context): String {
        val app = context.applicationContext
        val manager = manager(app)
        val active = manager.getNetworkCapabilities(manager.activeNetwork)
        val home = homeNetwork(app)
        val caps = home?.let(manager::getNetworkCapabilities)
        val links = home?.let(manager::getLinkProperties)
        val kind = when {
            caps == null -> "none"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                val mhz = runCatching { (app.getSystemService(Context.WIFI_SERVICE) as WifiManager).connectionInfo.frequency }.getOrDefault(0)
                "Wi-Fi" + when (mhz) { in 2_400..2_500 -> " 2.4 GHz"; in 4_900..5_924 -> " 5 GHz"; in 5_925..7_125 -> " 6 GHz"; else -> "" }
            }
            else -> "cable"
        }
        fun yes(on: Boolean?) = when (on) { true -> "yes"; false -> "no"; null -> "unknown" }
        val vpn = manager.allNetworks.any { manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
        val dns = if (android.os.Build.VERSION.SDK_INT >= 28) links?.isPrivateDnsActive else null
        return listOf(
            "homeNetwork=$kind",
            "mobileDataInUse=" + yes(active?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ?: false),
            "vpn=" + yes(vpn),
            "privateDns=" + yes(dns),
            "networkSize=" + (links?.linkAddresses?.firstOrNull { it.address is Inet4Address }?.let { "/" + it.prefixLength } ?: "unknown"),
        ).joinToString("\n")
    }
}
