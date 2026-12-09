package com.nuvio.app.livetv.data

import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.livetv.model.LiveTvLoadReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.io.Writer
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.TreeMap

/**
 * An add-on list's own guide, as the TV app writes it (AddonChannels.writeGuide): each day in the guide window is
 * asked for with "date", paged with skip and limit, and written as XMLTV under the channel's own add-on id, so it goes
 * through the same storage and matching as any other guide. Days are UTC days; the start is no earlier than yesterday.
 */
internal object AddonGuide {
    /** The guide's address scheme in the guide list: "addon-epg://" then the list's id. Like the Stalker portal's. */
    const val SCHEME = "addon-epg://"

    /** Days asked for at most (an add-on usually has a day or two, a few have a week). */
    private const val MAX_GUIDE_DAYS = 9
    /** Pages read per day, for guides that come in pages. */
    private const val MAX_GUIDE_PAGES = 150
    /** Channels asked for per guide page, when the list takes a "limit" (as the TV app). */
    private const val GUIDE_PAGE_LIMIT = 1000
    private const val DAY_MS = 24L * 60 * 60_000L

    /**
     * Whether the list brings its own guide: it can be asked for a day ("date"). TV also needs the add-on to say it
     * is an EPG provider; the mobile catalog model does not keep that flag, so the day option decides here.
     */
    fun hasGuide(catalog: AddonCatalog): Boolean = "date" in addonExtraNames(catalog)

    private class Show(val start: Long, val stop: Long, val title: String, val desc: String?, val category: String?, val image: String?)

    /**
     * Writes the list's guide into [out] as XMLTV. Returns how many shows were written. Throws when no day could be read.
     */
    suspend fun write(
        manifestUrl: String,
        catalog: AddonCatalog,
        listName: String,
        fromMs: Long,
        toMs: Long,
        out: Writer,
    ): Int = coroutineScope {
        val utc = TimeZone.getTimeZone("UTC")
        val dayFormat = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = utc }
        val limit = if ("limit" in addonExtraNames(catalog)) GUIDE_PAGE_LIMIT else null
        val startMs = maxOf(fromMs, System.currentTimeMillis() - DAY_MS)
        var day = startMs - Math.floorMod(startMs, DAY_MS)
        val channels = LinkedHashMap<String, Pair<String, String?>>()
        val shows = HashMap<String, TreeMap<Long, Show>>()
        var answered = 0
        var lastError: Throwable? = null
        var emptyAhead = 0
        var days = 0
        while (day < toMs && days < MAX_GUIDE_DAYS) {
            val date = dayFormat.format(Date(day))
            val before = shows.values.sumOf { it.size }
            var skip = 0
            var gotDay = false
            val dayIds = HashSet<String>()
            for (page in 0 until MAX_GUIDE_PAGES) {
                val extras = buildList {
                    add("date" to date)
                    if (skip > 0 || limit != null) add("skip" to skip.toString())
                    limit?.let { add("limit" to it.toString()) }
                }
                val segment = extras.joinToString("&") { (k, v) -> "$k=${java.net.URLEncoder.encode(v, "UTF-8").replace("+", "%20")}" }
                val url = buildAddonResourceUrl(manifestUrl, "catalog", liveCatalogType(catalog.type), catalog.id, segment)
                val json = try {
                    JSONObject(AddonChannelRepository.fetchPaced(url, forceRefresh = page > 0))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                    if (page > 0) LiveTvLoadReport.add("Add-on guide \"$listName\" $date: page ${page + 1} couldn't be read; kept the pages before it")
                    break
                }
                gotDay = true
                val metas = json.optJSONArray("metasDetailed") ?: json.optJSONArray("metas") ?: JSONArray()
                if (metas.length() == 0) break
                var newIds = 0
                for (i in 0 until metas.length()) {
                    val m = metas.optJSONObject(i) ?: continue
                    val id = m.optString("id").trim().ifBlank { null } ?: continue
                    if (dayIds.add(id)) newIds++
                    val name = m.optString("name").trim()
                    if (id !in channels) {
                        channels[id] = name to m.optString("logo").ifBlank { m.optString("poster") }.trim().ifBlank { null }
                    }
                    val videos = m.optJSONArray("videos") ?: continue
                    val list = shows.getOrPut(id) { TreeMap() }
                    for (j in 0 until videos.length()) {
                        val v = videos.optJSONObject(j) ?: continue
                        val start = guideTime(v.opt("startTime")) ?: continue
                        val stop = guideTime(v.opt("endTime")) ?: continue
                        if (stop <= start) continue
                        val title = v.optString("title").trim().ifBlank { v.optString("name").trim() }.ifBlank { null } ?: continue
                        list[start] = Show(
                            start,
                            stop,
                            title,
                            v.optString("overview").trim().ifBlank { v.optString("description").trim() }.ifBlank { null },
                            v.optJSONArray("genres")?.optString(0)?.trim()?.ifBlank { null },
                            v.optString("thumbnail").trim().takeIf { it.startsWith("http://") || it.startsWith("https://") },
                        )
                    }
                }
                if (newIds == 0) break
                skip += metas.length()
            }
            if (gotDay) answered++
            // Past today, two days in a row with nothing: the add-on's guide ends there.
            val added = shows.values.sumOf { it.size } - before
            if (day > System.currentTimeMillis() && added == 0) {
                if (++emptyAhead >= 2) break
            } else {
                emptyAhead = 0
            }
            day += DAY_MS
            days++
        }
        if (answered == 0) {
            throw IllegalStateException("the add-on gave no guide for any day (${lastError?.message ?: "no answer"})")
        }
        val stamp = java.text.SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US).apply { timeZone = utc }
        fun ts(ms: Long): String = stamp.format(Date(ms))
        out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv>\n")
        for ((id, info) in channels) {
            out.write("<channel id=\"${xmlEscape(id)}\">")
            out.write("<display-name>${xmlEscape(info.first.ifBlank { id })}</display-name>")
            info.second?.takeIf { it.startsWith("http://") || it.startsWith("https://") }?.let {
                out.write("<icon src=\"${xmlEscape(it)}\"/>")
            }
            out.write("</channel>\n")
        }
        var count = 0
        for ((id, list) in shows) for (s in list.values) {
            out.write("<programme channel=\"${xmlEscape(id)}\" start=\"${ts(s.start)}\" stop=\"${ts(s.stop)}\">")
            out.write("<title>${xmlEscape(s.title)}</title>")
            s.desc?.let { out.write("<desc>${xmlEscape(it)}</desc>") }
            s.category?.let { out.write("<category>${xmlEscape(it)}</category>") }
            s.image?.let { out.write("<icon src=\"${xmlEscape(it)}\"/>") }
            out.write("</programme>\n")
            count++
        }
        out.write("</tv>\n")
        out.flush()
        count
    }

    /** An ISO 8601 time ("2026-09-12T18:00:00.000Z", "...+01:00") or epoch time (seconds or milliseconds). */
    private fun guideTime(v: Any?): Long? {
        when (v) {
            null, JSONObject.NULL -> return null
            is Number -> return v.toLong().let { if (it < 100_000_000_000L) it * 1000 else it }
        }
        val s = v.toString().trim().ifBlank { return null }
        s.toLongOrNull()?.let { return if (it < 100_000_000_000L) it * 1000 else it }
        return runCatching { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { java.time.Instant.parse(s).toEpochMilli() }.getOrNull()
            ?: runCatching { java.time.LocalDateTime.parse(s).toInstant(java.time.ZoneOffset.UTC).toEpochMilli() }.getOrNull()
    }

    private fun xmlEscape(value: String): String = buildString {
        for (c in value) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> append(c)
        }
    }
}
