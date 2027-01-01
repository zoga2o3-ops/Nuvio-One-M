package com.nuvio.app.kids

import com.nuvio.app.features.kids.KidsTubeChannel
import java.io.IOException
import java.io.StringReader
import java.time.OffsetDateTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/** A video of an approved channel. [published] is 0 when it isn't known. */
data class KidsVideo(val id: String, val channelId: String, val title: String, val channel: String, val published: Long) {
    val image: String get() = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
}

/** The newest videos of the approved channels, from the public feed each channel has. No account is used. */
internal object KidsFeeds {
    private const val KEEP_MS = 15 * 60 * 1000L
    private val known = ConcurrentHashMap<String, Pair<Long, List<KidsVideo>>>()
    private val http by lazy { OkHttpClient.Builder().callTimeout(12, TimeUnit.SECONDS).build() }

    /** The newest first. [other] is asked for a channel whose feed doesn't answer. Fails only when none could be read. */
    suspend fun newest(
        channels: List<KidsTubeChannel>, ask: (KidsTubeChannel) -> List<KidsVideo> = ::fetch, other: (KidsTubeChannel) -> List<KidsVideo>,
    ): List<KidsVideo> = coroutineScope {
        val slots = Semaphore(8)
        val answers = channels.map { c -> async { slots.withPermit { withContext(Dispatchers.IO) { runCatching { of(c, ask, other) } } } } }.awaitAll()
        if (answers.isNotEmpty() && answers.all { it.isFailure }) throw answers.first().exceptionOrNull()!!
        answers.flatMap { it.getOrDefault(emptyList()) }.sortedByDescending { it.published }.distinctBy { it.id }
    }

    private fun of(c: KidsTubeChannel, ask: (KidsTubeChannel) -> List<KidsVideo>, other: (KidsTubeChannel) -> List<KidsVideo>): List<KidsVideo> {
        val now = System.currentTimeMillis()
        known[c.id]?.takeIf { now - it.first < KEEP_MS }?.let { return it.second }
        val found = runCatching { ask(c) }.getOrElse { problem -> runCatching { other(c) }.getOrDefault(emptyList()).ifEmpty { throw problem } }
        known[c.id] = now to found
        return found
    }

    private fun fetch(c: KidsTubeChannel): List<KidsVideo> =
        http.newCall(Request.Builder().url("https://www.youtube.com/feeds/videos.xml?channel_id=${c.id}").build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("The channel's feed answered ${r.code}")
            parse(r.body?.string().orEmpty(), c)
        }

    /** Shorts are left out. */
    internal fun parse(xml: String, c: KidsTubeChannel): List<KidsVideo> {
        val p = XmlPullParserFactory.newInstance().newPullParser().apply { setInput(StringReader(xml)) }
        val out = ArrayList<KidsVideo>()
        var inEntry = false
        var id = ""
        var title = ""
        var at = 0L
        var short = false
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.END_TAG && p.name == "entry") {
                if (id.isNotEmpty() && !short) out += KidsVideo(id, c.id, title, c.name, at)
                inEntry = false
            }
            if (p.eventType != XmlPullParser.START_TAG) continue
            if (p.name == "entry") {
                inEntry = true
                id = ""
                title = ""
                at = 0L
                short = false
            } else if (inEntry) when (p.name) {
                "yt:videoId" -> id = p.nextText()
                "title" -> title = p.nextText()
                "published" -> at = runCatching { OffsetDateTime.parse(p.nextText()).toInstant().toEpochMilli() }.getOrDefault(0L)
                "link" -> short = "/shorts/" in p.getAttributeValue(null, "href").orEmpty()
            }
        }
        return out
    }
}
