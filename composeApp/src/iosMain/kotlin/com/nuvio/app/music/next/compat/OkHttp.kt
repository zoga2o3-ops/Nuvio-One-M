package okhttp3

import com.nuvio.app.music.next.compat.HideFromSwift

import kotlin.concurrent.Volatile

import com.nuvio.app.music.next.Runnable
import com.nuvio.app.music.next.Thread
import com.nuvio.app.music.next.musicDecode
import com.nuvio.app.music.next.musicEncode
import com.nuvio.app.music.next.Charset
import com.nuvio.app.music.next.Charsets
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

@HideFromSwift
class MediaType internal constructor(val value: String) {
    override fun toString(): String = value
    override fun equals(other: Any?): Boolean = other is MediaType && other.value == value
    override fun hashCode(): Int = value.hashCode()
    companion object {
        fun String.toMediaType(): MediaType = MediaType(this)
    }
}

@HideFromSwift
class Headers internal constructor(private val values: List<Pair<String, String>>) {
    private fun find(name: String): List<String> =
        values.filter { it.first.equals(name, ignoreCase = true) }.map { it.second }

    operator fun get(name: String): String? = find(name).firstOrNull()
    fun values(name: String): List<String> = find(name)
    fun names(): Set<String> = values.map { it.first.lowercase() }.toSet()
    fun size(): Int = values.size
    fun toMultimap(): Map<String, List<String>> = values.groupBy({ it.first.lowercase() }, { it.second })

    class Builder {
        private val values = ArrayList<Pair<String, String>>()
        fun add(name: String, value: String): Builder { values.add(name to value); return this }
        fun set(name: String, value: String): Builder {
            values.removeAll { it.first.equals(name, ignoreCase = true) }
            values.add(name to value)
            return this
        }
        fun build(): Headers = Headers(values.toList())
    }
}

@HideFromSwift
class HttpUrl private constructor(
    val scheme: String,
    val host: String,
    val port: Int,
    val encodedPath: String,
    private val queryParams: List<Pair<String, String>>,
    val fragment: String?,
    val username: String,
    val password: String,
) {
    val isHttps: Boolean get() = scheme.equals("https", ignoreCase = true)
    val encodedPathSegments: List<String> get() = encodedPath.split('/').filter { it.isNotEmpty() }.map { URLDecoder.decode(it, "UTF-8") }
    val pathSegments: List<String> get() = encodedPathSegments
    val encodedQuery: String? get() = queryParams.takeIf { it.isNotEmpty() }?.joinToString("&") { "${enc(it.first)}=${enc(it.second)}" }
    val encodedFragment: String? get() = fragment?.let { enc(it) }
    val query: String? get() = encodedQuery

    fun queryParameter(name: String): String? = queryParams.lastOrNull { it.first == name }?.second

    fun newBuilder(): Builder = Builder().apply {
        scheme(scheme)
        host(host)
        port(port)
        encodedPath(this@HttpUrl.encodedPath)
        queryParams.forEach { (k, v) -> addQueryParameter(k, v) }
        fragment(fragment)
        username(username)
        password(password)
    }

    fun resolve(link: String): HttpUrl? {
        val trimmed = link.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return parseOrNull(trimmed)
        if (trimmed.startsWith("//")) return parseOrNull("$scheme:$trimmed")
        val absolute = URI(scheme, host, port, encodedPath, queryParams, fragment, username, password)
        return runCatching {
            val resolved = java.net.URI(absolute).resolve(trimmed).toString()
            parseOrNull(resolved)
        }.getOrNull()
    }

    private fun URI(scheme: String, host: String, port: Int, encodedPath: String, queryParams: List<Pair<String, String>>, fragment: String?, username: String, password: String): String {
        val auth = if (username.isNotEmpty() || password.isNotEmpty()) "${encUser(username)}:${encUser(password)}@" else ""
        val portPart = if ((scheme == "http" && port == 80) || (scheme == "https" && port == 443) || port == -1) "" else ":$port"
        val query = queryParams.takeIf { it.isNotEmpty() }?.joinToString("&") { "${enc(it.first)}=${enc(it.second)}" }
        return buildString {
            append(scheme).append("://").append(auth).append(host).append(portPart)
            append(if (encodedPath.isEmpty()) "/" else encodedPath)
            if (query != null) append('?').append(query)
            if (fragment != null) append('#').append(enc(fragment))
        }
    }

    override fun toString(): String = URI(scheme, host, port, encodedPath, queryParams, fragment, username, password)

    class Builder {
        private var scheme: String = "https"
        private var host: String = ""
        private var port: Int = -1
        private var encodedPath: String = "/"
        private val query = ArrayList<Pair<String, String>>()
        private var fragment: String? = null
        private var username: String = ""
        private var password: String = ""

        fun scheme(scheme: String): Builder { this.scheme = scheme.lowercase(); return this }
        fun host(host: String): Builder { this.host = host.lowercase().trim('[', ']'); return this }
        fun port(port: Int): Builder { this.port = if (port <= 0) defaultPort(this.scheme) else port; return this }
        fun encodedPath(path: String): Builder { this.encodedPath = if (path.startsWith("/")) path else "/$path"; return this }
        fun addPathSegment(segment: String): Builder {
            val base = this.encodedPath.trimEnd('/')
            this.encodedPath = (base + "/" + encSegment(segment)).ifEmpty { "/" }
            return this
        }
        fun addPathSegments(pathSegments: String): Builder {
            for (segment in pathSegments.split('/')) {
                if (segment.isNotEmpty()) addPathSegment(segment)
            }
            return this
        }
        fun addQueryParameter(name: String, value: String?): Builder {
            query.add(name to (value ?: ""))
            return this
        }
        fun fragment(fragment: String?): Builder { this.fragment = fragment; return this }
        fun username(username: String): Builder { this.username = username; return this }
        fun password(password: String): Builder { this.password = password; return this }
        fun build(): HttpUrl {
            val finalPort = if (port <= 0) defaultPort(scheme) else port
            return HttpUrl(scheme, host, finalPort, encodedPath.ifEmpty { "/" }, query.toList(), fragment, username, password)
        }
    }

    companion object {
        private fun defaultPort(scheme: String): Int = if (scheme == "http") 80 else 443
        private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
        private fun encUser(value: String): String = enc(value)
        private fun encSegment(value: String): String = enc(value)

        fun parseOrNull(url: String): HttpUrl? {
            val trimmed = url.trim()
            if (!trimmed.startsWith("http://", true) && !trimmed.startsWith("https://", true)) return null
            val schemeEnd = trimmed.indexOf("://")
            val scheme = trimmed.substring(0, schemeEnd).lowercase()
            var rest = trimmed.substring(schemeEnd + 3)
            var fragment: String? = null
            val hash = rest.indexOf('#')
            if (hash >= 0) { fragment = decodePart(rest.substring(hash + 1)); rest = rest.substring(0, hash) }
            var queryPart: String? = null
            val q = rest.indexOf('?')
            if (q >= 0) { queryPart = rest.substring(q + 1); rest = rest.substring(0, q) }
            val slash = rest.indexOf('/')
            val authority = if (slash >= 0) rest.substring(0, slash) else rest
            val path = if (slash >= 0) rest.substring(slash) else "/"
            if (authority.isBlank()) return null
            var user = ""
            var pass = ""
            var hostPort = authority
            val at = hostPort.lastIndexOf('@')
            if (at >= 0) {
                val userInfo = hostPort.substring(0, at)
                user = decodePart(userInfo.substringBefore(':'))
                pass = decodePart(userInfo.substringAfter(':', ""))
                hostPort = hostPort.substring(at + 1)
            }
            var host: String
            var port = defaultPort(scheme)
            if (hostPort.startsWith("[")) {
                val end = hostPort.indexOf(']')
                if (end < 0) return null
                host = hostPort.substring(1, end)
                val tail = hostPort.substring(end + 1)
                if (tail.startsWith(":")) port = tail.substring(1).toIntOrNull() ?: defaultPort(scheme)
            } else {
                val colon = hostPort.lastIndexOf(':')
                if (colon >= 0) {
                    host = hostPort.substring(0, colon)
                    port = hostPort.substring(colon + 1).toIntOrNull() ?: defaultPort(scheme)
                } else host = hostPort
            }
            if (host.isBlank()) return null
            val params = ArrayList<Pair<String, String>>()
            if (queryPart != null && queryPart.isNotEmpty()) {
                for (pair in queryPart.split('&')) {
                    if (pair.isEmpty()) continue
                    val idx = pair.indexOf('=')
                    val key = if (idx >= 0) pair.substring(0, idx) else pair
                    val value = if (idx >= 0) pair.substring(idx + 1) else ""
                    params.add(decodePart(key) to decodePart(value))
                }
            }
            val encodedPath = path.ifEmpty { "/" }
            return HttpUrl(scheme, host.lowercase(), port, encodedPath, params, fragment, user, pass)
        }

        private fun decodePart(value: String): String = runCatching { URLDecoder.decode(value.replace("+", "%2B"), "UTF-8") }.getOrDefault(value)

        fun String.toHttpUrl(): HttpUrl = parseOrNull(this) ?: throw IllegalArgumentException("Invalid URL: $this")
        fun String.toHttpUrlOrNull(): HttpUrl? = parseOrNull(this)
    }
}

@HideFromSwift
interface CookieJar {
    fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>)
    fun loadForRequest(url: HttpUrl): List<Cookie>
    companion object {
        val NO_COOKIES: CookieJar = object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {}
            override fun loadForRequest(url: HttpUrl): List<Cookie> = emptyList()
        }
    }
}

@HideFromSwift
class Cookie(
    val name: String,
    val value: String,
    val domain: String = "",
    val path: String = "/",
    val secure: Boolean = false,
) {
    fun matches(url: HttpUrl): Boolean {
        if (secure && !url.isHttps) return false
        if (domain.isNotEmpty() && !url.host.equals(domain, ignoreCase = true) && !url.host.endsWith(".$domain", ignoreCase = true)) return false
        if (path.isNotEmpty() && !url.encodedPath.startsWith(path)) return false
        return true
    }
}

@HideFromSwift
interface Dns {
    fun lookup(hostname: String): List<InetAddress>
    companion object {
        val SYSTEM: Dns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = InetAddress.getAllByName(hostname).toList()
        }
    }
}

@HideFromSwift
enum class Protocol { HTTP_1_0, HTTP_1_1, HTTP_2, SPDY_3, QUIC, H2_PRIOR_KNOWLEDGE }

@HideFromSwift
class ConnectionPool(maxIdleConnections: Int = 5, keepAliveDuration: Long = 5, timeUnit: TimeUnit = TimeUnit.MINUTES)
@HideFromSwift
class Dispatcher {
    var maxRequests: Int = 64
    var maxRequestsPerHost: Int = 5
}

@HideFromSwift
object Credentials {
    fun basic(username: String, password: String): String {
        val encoded = musicEncode("$username:$password", Charsets.UTF_8)
        return "Basic " + Base64.getEncoder().encodeToString(encoded)
    }
}

@HideFromSwift
abstract class RequestBody {
    abstract fun contentType(): MediaType?
    open fun contentLength(): Long = -1L
    abstract fun writeTo(sink: okio.BufferedSink)
    internal open fun bytes(): ByteArray = ByteArray(0)
    companion object {
        fun String.toRequestBody(contentType: MediaType? = null): RequestBody = object : RequestBody() {
            override fun contentType(): MediaType? = contentType
            override fun contentLength(): Long = musicEncode(this@toRequestBody, Charsets.UTF_8).size.toLong()
            override fun writeTo(sink: okio.BufferedSink) { sink.write(this@toRequestBody.encodeToByteArray()) }
            override fun bytes(): ByteArray = this@toRequestBody.encodeToByteArray()
        }
        fun ByteArray.toRequestBody(contentType: MediaType? = null, offset: Int = 0, byteCount: Int = -1): RequestBody = object : RequestBody() {
            private val count: Int get() = if (byteCount < 0) this@toRequestBody.size - offset else byteCount
            override fun contentType(): MediaType? = contentType
            override fun contentLength(): Long = count.toLong()
            override fun writeTo(sink: okio.BufferedSink) { sink.write(this@toRequestBody, offset, count) }
            override fun bytes(): ByteArray = this@toRequestBody.copyOfRange(offset, offset + count)
        }
    }
}

@HideFromSwift
class FormBody private constructor(private val fields: List<Pair<String, String>>) : RequestBody() {
    override fun contentType(): MediaType = MediaType("application/x-www-form-urlencoded")
    override fun contentLength(): Long = encoded().encodeToByteArray().size.toLong()
    override fun writeTo(sink: okio.BufferedSink) { sink.write(encoded().encodeToByteArray()) }
    override fun bytes(): ByteArray = encoded().encodeToByteArray()
    private fun encoded(): String = fields.joinToString("&") {
        URLEncoder.encode(it.first, "UTF-8") + "=" + URLEncoder.encode(it.second, "UTF-8")
    }
    class Builder {
        private val fields = ArrayList<Pair<String, String>>()
        fun add(name: String, value: String): Builder { fields.add(name to value); return this }
        fun addEncoded(name: String, value: String): Builder { fields.add(name to value); return this }
        fun build(): FormBody = FormBody(fields.toList())
    }
}

@HideFromSwift
class Request internal constructor(
    val url: HttpUrl,
    val method: String,
    val headers: Headers,
    val body: RequestBody?,
) {
    fun header(name: String): String? = headers[name]
    fun newBuilder(): Builder = Builder().url(url).method(method, body).apply {
        headers.names().forEach { name -> headers.values(name).forEach { addHeader(name, it) } }
    }
    class Builder {
        private var url: HttpUrl? = null
        private var method: String = "GET"
        private var body: RequestBody? = null
        private val headerList = ArrayList<Pair<String, String>>()

        fun url(url: String): Builder { this.url = url.toHttpUrl(); return this }
        fun url(url: HttpUrl): Builder { this.url = url; return this }
        fun header(name: String, value: String): Builder {
            headerList.removeAll { it.first.equals(name, ignoreCase = true) }
            headerList.add(name to value)
            return this
        }
        fun addHeader(name: String, value: String): Builder { headerList.add(name to value); return this }
        fun removeHeader(name: String): Builder { headerList.removeAll { it.first.equals(name, ignoreCase = true) }; return this }
        fun headers(headers: Headers): Builder {
            headerList.clear()
            headers.names().forEach { name -> headers.values(name).forEach { headerList.add(name to it) } }
            return this
        }
        fun get(): Builder { method = "GET"; body = null; return this }
        fun head(): Builder { method = "HEAD"; body = null; return this }
        fun delete(): Builder { method = "DELETE"; body = null; return this }
        fun delete(body: RequestBody?): Builder { method = "DELETE"; this.body = body; return this }
        fun post(body: RequestBody): Builder { method = "POST"; this.body = body; return this }
        fun put(body: RequestBody): Builder { method = "PUT"; this.body = body; return this }
        fun patch(body: RequestBody): Builder { method = "PATCH"; this.body = body; return this }
        fun method(method: String, body: RequestBody?): Builder { this.method = method; this.body = body; return this }
        fun build(): Request = Request(url ?: throw IllegalStateException("url not set"), method, Headers(headerList.toList()), body)
    }
}

@HideFromSwift
class ResponseBody internal constructor(
    private val bytes: ByteArray,
    private val contentType: MediaType?,
) {
    fun string(): String = bytes.decodeToString()
    fun bytes(): ByteArray = bytes
    fun byteStream(): InputStream = ByteArrayInputStream(bytes)
    fun contentLength(): Long = bytes.size.toLong()
    fun contentType(): MediaType? = contentType
}

@HideFromSwift
class Response internal constructor(
    val request: Request,
    val code: Int,
    val message: String,
    val headers: Headers,
    val body: ResponseBody?,
) : java.io.Closeable {
    val isSuccessful: Boolean get() = code in 200..299
    fun header(name: String, defaultValue: String? = null): String? = headers[name] ?: defaultValue
    override fun close() {}
}

@HideFromSwift
interface Interceptor {
    fun intercept(chain: Chain): Response
    interface Chain {
        fun request(): Request
        fun proceed(request: Request): Response
    }
}

@HideFromSwift
class Call internal constructor(
    private val client: OkHttpClient,
    private val request: Request,
) {
    @Volatile private var canceled = false
    fun request(): Request = request
    fun isCanceled(): Boolean = canceled
    fun cancel() { canceled = true }
    fun execute(): Response {
        if (canceled) throw IOException("Canceled")
        return client.execute(request, this)
    }
    fun enqueue(callback: Callback) {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                val response = execute()
                callback.onResponse(this@Call, response)
            } catch (failure: Throwable) {
                callback.onFailure(this@Call, failure as? IOException ?: IOException(failure.message ?: "request failed", failure))
            }
        }
    }
}

@HideFromSwift
interface Callback {
    fun onFailure(call: Call, e: IOException)
    fun onResponse(call: Call, response: Response)
}

@HideFromSwift
class OkHttpClient private constructor(
    internal val connectTimeoutMs: Long,
    internal val readTimeoutMs: Long,
    internal val writeTimeoutMs: Long,
    internal val callTimeoutMs: Long,
    internal val cookieJar: CookieJar,
    internal val dns: Dns,
    internal val followRedirects: Boolean,
) {
    class Builder {
        private var connectTimeoutMs = 10_000L
        private var readTimeoutMs = 10_000L
        private var writeTimeoutMs = 10_000L
        private var callTimeoutMs = 0L
        private var cookieJar: CookieJar = CookieJar.NO_COOKIES
        private var dns: Dns = Dns.SYSTEM
        private var followRedirects = true

        fun connectTimeout(timeout: Long, unit: TimeUnit): Builder { connectTimeoutMs = unit.toMillis(timeout); return this }
        fun readTimeout(timeout: Long, unit: TimeUnit): Builder { readTimeoutMs = unit.toMillis(timeout); return this }
        fun writeTimeout(timeout: Long, unit: TimeUnit): Builder { writeTimeoutMs = unit.toMillis(timeout); return this }
        fun callTimeout(timeout: Long, unit: TimeUnit): Builder { callTimeoutMs = unit.toMillis(timeout); return this }
        fun retryOnConnectionFailure(retry: Boolean): Builder = this
        fun followRedirects(follow: Boolean): Builder { followRedirects = follow; return this }
        fun followSslRedirects(follow: Boolean): Builder { followRedirects = follow; return this }
        fun cookieJar(cookieJar: CookieJar): Builder { this.cookieJar = cookieJar; return this }
        fun dns(dns: Dns): Builder { this.dns = dns; return this }
        fun protocols(protocols: List<Protocol>): Builder = this
        fun dispatcher(dispatcher: Dispatcher): Builder = this
        fun connectionPool(pool: ConnectionPool): Builder = this
        fun addInterceptor(interceptor: Interceptor): Builder = this
        fun addNetworkInterceptor(interceptor: Interceptor): Builder = this
        fun build(): OkHttpClient = OkHttpClient(connectTimeoutMs, readTimeoutMs, writeTimeoutMs, callTimeoutMs, cookieJar, dns, followRedirects)
    }

    private val httpClient = HttpClient(com.nuvio.app.music.engine.data.createMusicHttpClientEngine()) {
        expectSuccess = false
        install(HttpTimeout)
    }

    fun newBuilder(): Builder = Builder()
        .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
        .writeTimeout(writeTimeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
        .cookieJar(cookieJar)
        .dns(dns)
        .followRedirects(followRedirects)

    fun newCall(request: Request): Call = Call(this, request)

    internal fun execute(request: Request, call: Call): Response {
        if (call.isCanceled()) throw IOException("Canceled")
        val url = request.url
        val jarCookies = runCatching { cookieJar.loadForRequest(url) }.getOrDefault(emptyList())
        val ktorResponse: HttpResponse = runBlocking {
            httpClient.request(url.toString()) {
                method = HttpMethod(request.method)
                request.headers.names().forEach { name ->
                    request.headers.values(name).forEach { value -> header(name, value) }
                }
                if (jarCookies.isNotEmpty() && request.headers["Cookie"] == null) {
                    header("Cookie", jarCookies.joinToString("; ") { "${it.name}=${it.value}" })
                }
                if (callTimeoutMs > 0) {
                    timeout { requestTimeoutMillis = callTimeoutMs }
                }
                val body = request.body
                if (body != null) {
                    body.contentType()?.let { contentType(io.ktor.http.ContentType.parse(it.value)) }
                    setBody(body.bytes())
                }
            }
        }
        val responseBytes = runBlocking { ktorResponse.body<ByteArray>() }
        val responseHeaders = ArrayList<Pair<String, String>>()
        ktorResponse.headers.forEach { name, values ->
            values.forEach { responseHeaders.add(name to it) }
        }
        val contentType = ktorResponse.headers["Content-Type"]?.let { MediaType(it) }
        val response = Response(
            request = request,
            code = ktorResponse.status.value,
            message = ktorResponse.status.description,
            headers = Headers(responseHeaders),
            body = ResponseBody(responseBytes, contentType),
        )
        val setCookies = ktorResponse.headers.getAll("Set-Cookie") ?: emptyList()
        if (setCookies.isNotEmpty()) {
            val parsed = setCookies.mapNotNull { parseCookie(it, url) }
            runCatching { cookieJar.saveFromResponse(url, parsed) }
        }
        return response
    }

    private fun parseCookie(header: String, url: HttpUrl): Cookie? {
        val parts = header.split(';').map { it.trim() }
        val first = parts.firstOrNull() ?: return null
        val eq = first.indexOf('=')
        if (eq <= 0) return null
        val name = first.substring(0, eq).trim()
        val value = first.substring(eq + 1).trim()
        var domain = url.host
        var path = url.encodedPath.substringBeforeLast('/', "/").ifEmpty { "/" }
        var secure = false
        for (part in parts.drop(1)) {
            val kv = part.split('=', limit = 2)
            when (kv[0].lowercase()) {
                "domain" -> domain = kv.getOrNull(1)?.trimStart('.') ?: domain
                "path" -> path = kv.getOrNull(1) ?: path
                "secure" -> secure = true
            }
        }
        return Cookie(name, value, domain, path, secure)
    }
}

@HideFromSwift
fun String.toHttpUrl(): HttpUrl = HttpUrl.parseOrNull(this) ?: throw IllegalArgumentException("Invalid URL: $this")
@HideFromSwift
fun String.toHttpUrlOrNull(): HttpUrl? = HttpUrl.parseOrNull(this)
