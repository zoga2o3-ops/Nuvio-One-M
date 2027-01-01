package com.nuvio.app.livetv.sports

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Our own small service that asks ESPN for the app, for networks ESPN refuses (many VPNs). Asked only after ESPN
 * itself said no. Its daily requests are limited, so an answer is used for over a minute and one phone asks a
 * limited number of times a day; after that the shared copies are what is left, as before.
 *
 * [ask] opens an address and gives the status and the text.
 */
internal class SportsRelay(private val ask: suspend (String) -> Pair<Int, String>) {
    private val lock = Mutex()
    private val kept = LinkedHashMap<String, Pair<Long, String>>()
    private var restUntil = 0L
    private var windowAt = 0L
    private var asked = 0

    /** What [url] (one of ESPN's sports pages) answers through the service, or null. */
    suspend fun page(url: String, now: Long): String? {
        if (!url.startsWith(ESPN)) return null
        lock.withLock {
            kept[url]?.let { (at, raw) -> if (now - at < KEEP_MS) return raw }
            if (now < restUntil) return null
            if (now - windowAt > DAY_MS) { windowAt = now; asked = 0 }
            if (asked >= A_DAY) return null
            asked++
        }
        val (code, raw) = try {
            ask(address(url))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return null
        }
        return lock.withLock {
            // Too many requests, or the service's own daily limit: left alone for a while.
            if (code == 429 || code == 403 || code == 503) restUntil = now + REST_MS
            if (code != 200 || raw.isBlank()) return@withLock null
            kept.remove(url)
            kept[url] = now to raw
            while (kept.size > KEPT) kept.remove(kept.keys.first())
            raw
        }
    }

    companion object {
        private const val ESPN = "https://site.api.espn.com"
        private const val SERVICE = "https://nuvioone-scores.zoga2o3.workers.dev/v1/page?p="
        private const val KEEP_MS = 75_000L
        private const val REST_MS = 60 * 60_000L
        private const val DAY_MS = 24 * 3_600_000L
        private const val KEPT = 12
        const val A_DAY = 400
        val REFUSED = setOf(401, 403, 451)

        fun address(url: String): String = SERVICE + url.removePrefix(ESPN)
            .replace("%", "%25").replace("&", "%26").replace("?", "%3F").replace("=", "%3D").replace("+", "%2B").replace("#", "%23")
    }
}
