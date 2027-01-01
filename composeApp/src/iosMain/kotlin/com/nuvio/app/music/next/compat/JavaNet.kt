@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package java.net

import com.nuvio.app.music.next.compat.HideFromSwift

import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import com.nuvio.app.music.next.musicDecode

@HideFromSwift
object URLEncoder {
    fun encode(value: String, charset: String): String {
        val bytes = value.encodeToByteArray()
        val out = StringBuilder()
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            val c = v.toChar()
            if (c.isLetterOrDigit() || c == '-' || c == '_' || c == '.' || c == '*') out.append(c)
            else if (c == ' ') out.append('+')
            else out.append('%').append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return out.toString()
    }
    private const val HEX = "0123456789ABCDEF"
}

@HideFromSwift
object URLDecoder {
    fun decode(value: String, charset: String): String {
        val out = ArrayList<Byte>(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '+') {
                out.add(' '.code.toByte())
                i++
            } else if (c == '%' && i + 2 < value.length) {
                val hi = value[i + 1].digitToIntOrNull(16)
                val lo = value[i + 2].digitToIntOrNull(16)
                if (hi != null && lo != null) {
                    out.add(((hi shl 4) or lo).toByte())
                    i += 3
                } else {
                    out.add(c.code.toByte())
                    i++
                }
            } else {
                val bytes = c.toString().encodeToByteArray()
                out.addAll(bytes.toList())
                i++
            }
        }
        return ByteArray(out.size) { out[it] }.decodeToString()
    }
}

@HideFromSwift
class URI(raw: String) {
    val raw: String = raw
    var scheme: String? = null
    var host: String? = null
    var port: Int = -1
    var path: String = ""
    val rawPath: String get() = path
    var query: String? = null
    val rawQuery: String? get() = query
    var fragment: String? = null
    val rawFragment: String? get() = fragment
    var userInfo: String? = null
    var rawAuthority: String? = null
    val authority: String? get() = rawAuthority

    init {
        val colon = raw.indexOf(':')
        var rest = raw
        val slash = raw.indexOf('/')
        val q = raw.indexOf('?')
        val hash = raw.indexOf('#')
        if (colon > 0 && (slash < 0 || colon < slash) && (q < 0 || colon < q) && (hash < 0 || colon < hash)) {
            scheme = raw.substring(0, colon).lowercase()
            rest = raw.substring(colon + 1)
        }
        val hashIdx = rest.indexOf('#')
        if (hashIdx >= 0) {
            fragment = rest.substring(hashIdx + 1)
            rest = rest.substring(0, hashIdx)
        }
        val qIdx = rest.indexOf('?')
        if (qIdx >= 0) {
            query = rest.substring(qIdx + 1)
            rest = rest.substring(0, qIdx)
        }
        if (rest.startsWith("//")) {
            val body = rest.substring(2)
            val slashIdx = body.indexOf('/')
            val authority = if (slashIdx >= 0) body.substring(0, slashIdx) else body
            rawAuthority = authority
            path = if (slashIdx >= 0) body.substring(slashIdx) else ""
            var hostPart = authority
            val at = hostPart.lastIndexOf('@')
            if (at >= 0) {
                userInfo = hostPart.substring(0, at)
                hostPart = hostPart.substring(at + 1)
            }
            if (hostPart.startsWith("[") && hostPart.contains(']')) {
                val end = hostPart.indexOf(']')
                host = hostPart.substring(1, end)
                val tail = hostPart.substring(end + 1)
                if (tail.startsWith(":")) port = tail.substring(1).toIntOrNull() ?: -1
            } else {
                val pc = hostPart.lastIndexOf(':')
                if (pc >= 0) {
                    host = hostPart.substring(0, pc)
                    port = hostPart.substring(pc + 1).toIntOrNull() ?: -1
                } else {
                    host = hostPart
                }
            }
        } else {
            path = rest
        }
    }

    fun resolve(base: URI): URI {
        val baseStr = base.raw
        if (raw.startsWith("/")) {
            val prefix = baseStr.substringBefore("://", "") + "://" + (baseStr.substringAfter("://", "").substringBefore('/'))
            return URI(prefix + raw)
        }
        if (scheme != null) return this
        val dir = baseStr.substringBefore('?').substringBefore('#').substringBeforeLast('/', baseStr)
        return URI(dir + "/" + raw)
    }

    fun resolve(relative: String): URI = URI(relative).resolve(this)

    override fun toString(): String = raw
}

@HideFromSwift
class URL(val spec: String) {
    val uri = URI(spec)
    val protocol: String get() = uri.scheme ?: ""
    val host: String get() = uri.host ?: ""
    val path: String get() = uri.path
    fun openConnection(): URLConnection = URLConnection(this)
    fun openStream(): java.io.InputStream = throw java.io.IOException("Network streams are not implemented by java.net.URL")
}

@HideFromSwift
open class URLConnection(val url: URL) {
    var connectTimeout: Int = 0
    var readTimeout: Int = 0
    open fun connect() {}
    open fun getInputStream(): java.io.InputStream = throw java.io.IOException("not connected")
    open fun getContentType(): String? = null
    companion object {
        fun guessContentTypeFromName(name: String): String? = when (name.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "mp3" -> "audio/mpeg"
            "m4a", "mp4" -> "audio/mp4"
            "html", "htm" -> "text/html"
            "json" -> "application/json"
            "txt" -> "text/plain"
            else -> null
        }
    }
}

@HideFromSwift
class HttpURLConnection(url: URL) : URLConnection(url) {
    var responseCode: Int = 0
    var requestMethod: String = "GET"
    fun setRequestProperty(key: String, value: String) {}
    fun disconnect() {}
    override fun getInputStream(): java.io.InputStream = throw java.io.IOException("not connected")
}

@HideFromSwift
open class InetAddress internal constructor(val hostAddress: String, val address: ByteArray) {
    val isAnyLocalAddress: Boolean get() = hostAddress == "0.0.0.0" || hostAddress == "::"
    val isLoopbackAddress: Boolean get() = hostAddress.startsWith("127.") || hostAddress == "::1" || hostAddress == "localhost"
    val isLinkLocalAddress: Boolean get() = hostAddress.startsWith("169.254.") || hostAddress.startsWith("fe80:", true)
    val isSiteLocalAddress: Boolean get() = hostAddress.startsWith("10.") || hostAddress.startsWith("192.168.") ||
        hostAddress.startsWith("172.16.") || hostAddress.startsWith("172.17.") || hostAddress.startsWith("172.18.") ||
        hostAddress.startsWith("172.19.") || hostAddress.startsWith("172.2") || hostAddress.startsWith("172.30.") ||
        hostAddress.startsWith("172.31.")
    val isMulticastAddress: Boolean get() = hostAddress.startsWith("224.") || hostAddress.startsWith("239.") || hostAddress.startsWith("ff", true)
    override fun toString(): String = hostAddress

    companion object {
        fun getByName(host: String): InetAddress = getByNameInternal(host)
        fun getAllByName(host: String): Array<InetAddress> = arrayOf(getByNameInternal(host))
        private fun getByNameInternal(host: String): InetAddress {
            val clean = host.trim().lowercase()
            if (clean == "localhost") return Inet4Address("127.0.0.1", byteArrayOf(127, 0, 0, 1))
            val parts = clean.split('.')
            if (parts.size == 4) {
                val nums = parts.mapNotNull { it.toIntOrNull()?.takeIf { n -> n in 0..255 } }
                if (nums.size == 4) return Inet4Address(clean, ByteArray(4) { nums[it].toByte() })
            }
            if (clean.contains(':')) return Inet6Address(clean, ByteArray(16))
            // No synchronous resolver is available without blocking on NSHost; return a placeholder 0.0.0.0
            // only for callers that just inspect the value. DNS-sensitive code checks the address class.
            return Inet4Address(clean, ByteArray(4))
        }
    }
}

@HideFromSwift
class Inet4Address(host: String, bytes: ByteArray) : InetAddress(host, bytes)
@HideFromSwift
class Inet6Address(host: String, bytes: ByteArray) : InetAddress(host, bytes)

@HideFromSwift
class NetworkInterface private constructor(
    val name: String,
    val inetAddresses: List<InetAddress>,
) {
    val isLoopbackAddress: Boolean get() = inetAddresses.all { it.isLoopbackAddress }
    companion object {
        fun getNetworkInterfaces(): List<NetworkInterface>? = emptyList()
    }
}
