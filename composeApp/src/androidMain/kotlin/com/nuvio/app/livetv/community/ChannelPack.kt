package com.nuvio.app.livetv.community

import androidx.compose.runtime.Immutable
import com.nuvio.app.livetv.data.ChannelPlan
import com.nuvio.app.livetv.data.ChannelSlot
import com.nuvio.app.livetv.data.CustomChannelDef
import com.nuvio.app.livetv.data.CustomChannelEntry
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** A show or movie on a shared channel. [seasons] holds the episodes it plays of each, and is empty for a movie. */
@Immutable
data class PackTitle(val show: Boolean, val imdb: String, val title: String, val minutes: Int, val seasons: Map<Int, List<IntRange>>) {
    val videos: Int get() = if (show) seasons.values.sumOf { l -> l.sumOf { it.last - it.first + 1 } } else 1
    fun plays(e: CustomChannelEntry): Boolean = !show || seasons[e.season ?: return false].orEmpty().any { (e.episode ?: -1) in it }
}

/** A set time on a shared channel, for the title in place [title] ([ANY_MOVIE]: any of its movies). */
@Immutable
data class PackSlot(val title: Int, val atMinute: Int, val days: Set<Int>, val episodes: Int, val shuffled: Boolean, val letFinish: Boolean) {
    companion object { const val ANY_MOVIE = -1 }
}

/**
 * A 24/7 channel as it is shared: what it plays and when, and nothing about whoever made it. Add-ons,
 * sources, video links and the picture are never part of it.
 */
@Immutable
data class ChannelPack(
    val name: String, val shuffle: Boolean, val language: String,
    val titles: List<PackTitle>, val slots: List<PackSlot>,
    /** Places of the titles that play only at their set times. */
    val slotOnly: Set<Int>
) {
    val shows: Int get() = titles.count { it.show }
    val videos: Int get() = titles.sumOf { it.videos }

    fun toJson(): JSONObject {
        val o = JSONObject().put("name", name).put("shuffle", shuffle)
        if (language.isNotEmpty()) o.put("lang", language)
        o.put("titles", JSONArray(titles.map { t ->
            JSONObject().put("type", if (t.show) "tv" else "movie").put("imdb", t.imdb).put("title", t.title).put("min", t.minutes).also { j ->
                if (t.show) j.put("seasons", JSONObject().also { s -> t.seasons.forEach { (n, l) -> s.put("$n", JSONArray(l.map { JSONArray(listOf(it.first, it.last)) })) } })
            }
        }))
        o.put("slots", JSONArray(slots.map {
            JSONObject().put("t", it.title).put("at", it.atMinute).put("days", JSONArray(it.days.sorted())).put("eps", it.episodes)
                .put("shuffle", it.shuffled).put("wait", it.letFinish)
        }))
        return o.put("only", JSONArray(slotOnly.sorted()))
    }

    /** Tells whether the channel changed since it was sent. */
    fun content(): String = MessageDigest.getInstance("SHA-256").digest(toJson().toString().toByteArray()).take(8).joinToString("") { "%02x".format(it) }

    /** [found] is each title's entries on this phone, by its place; ones that couldn't be found are left out. */
    fun build(found: Map<Int, List<CustomChannelEntry>>): Pair<List<CustomChannelEntry>, ChannelPlan> {
        val kept = titles.indices.mapNotNull { i -> found[i]?.filter(titles[i]::plays)?.takeIf { it.isNotEmpty() }?.let { i to it } }.toMap()
        fun key(i: Int) = kept[i]?.first()?.let { "${it.parentType}:${it.parentId}" }
        val plan = ChannelPlan(
            slots = slots.mapIndexedNotNull { n, s ->
                val what = if (s.title == PackSlot.ANY_MOVIE) ChannelSlot.MOVIES else key(s.title) ?: return@mapIndexedNotNull null
                ChannelSlot("shared$n", what, s.atMinute, s.days, s.episodes, s.shuffled, s.letFinish)
            },
            slotOnly = slotOnly.mapNotNullTo(LinkedHashSet(), ::key)
        )
        return kept.values.flatten() to plan
    }

    companion object {
        const val MAX_NAME = 40
        const val MAX_TITLES = 200
        private const val MAX_SLOTS = 60
        private val imdbId = Regex("tt\\d{7,10}")
        private val lang = Regex("[a-z]{2,3}")

        fun isImdb(id: String?): Boolean = id != null && imdbId.matches(id)

        /** [def] ready to share, and the names of titles other people couldn't look up. Null when nothing is left. */
        fun of(def: CustomChannelDef): Pair<ChannelPack?, List<String>> {
            val left = ArrayList<String>()
            val keys = ArrayList<String>()
            val titles = ArrayList<PackTitle>()
            def.entries.groupBy { "${it.parentType}:${it.parentId}" }.forEach { (key, l) ->
                val first = l.first()
                val show = first.parentType != "movie"
                val seasons = if (!show) emptyMap() else l.filter { it.season in 0..9999 && it.episode in 0..9999 }.groupBy { it.season!! }.toSortedMap()
                    .mapValues { (_, e) -> ranges(e.map { it.episode!! }) }
                val name = clean(first.parentTitle.ifBlank { first.title }.ifBlank { def.name }, 200)
                if (!isImdb(first.parentId) || (show && seasons.isEmpty()) || titles.size >= MAX_TITLES) left += name
                else {
                    keys += key
                    titles += PackTitle(show, first.parentId, name, (l.sumOf { it.durationMs } / l.size / 60_000L).toInt().coerceIn(1, 1440), seasons)
                }
            }
            if (titles.isEmpty()) return null to left
            val slots = def.plan.slots.mapNotNull { s ->
                val at = if (s.what == ChannelSlot.MOVIES) PackSlot.ANY_MOVIE.takeIf { titles.any { !it.show } } else keys.indexOf(s.what).takeIf { it >= 0 }
                if (at == null || s.days.isEmpty()) null else PackSlot(at, s.atMinute, s.days, s.episodes, s.shuffled, s.letFinish)
            }.take(MAX_SLOTS)
            val only = def.plan.slotOnly.mapNotNullTo(LinkedHashSet()) { k -> keys.indexOf(k).takeIf { it >= 0 } }
            return ChannelPack(clean(def.name, MAX_NAME), def.shuffle, def.language.takeIf(lang::matches).orEmpty(), titles, slots, only) to left
        }

        /** Whatever isn't valid makes it null: the service only hands out what it checked itself. */
        fun parse(o: JSONObject): ChannelPack? = runCatching {
            val titles = o.getJSONArray("titles").objects().map { t ->
                val show = t.getString("type") == "tv"
                val seasons = if (!show) emptyMap() else t.getJSONObject("seasons").let { s ->
                    s.keys().asSequence().associate { n -> n.toInt() to s.getJSONArray(n).let { a -> (0 until a.length()).map { i -> a.getJSONArray(i).let { it.getInt(0)..it.getInt(1) } } } }.toSortedMap()
                }
                PackTitle(show, t.getString("imdb").also { require(isImdb(it)) }, t.getString("title"), t.getInt("min"), seasons)
            }
            require(titles.size in 1..MAX_TITLES)
            val slots = o.getJSONArray("slots").objects().map { s ->
                PackSlot(
                    s.getInt("t").also { require(it in -1..titles.lastIndex) }, s.getInt("at").also { require(it in 0..1439) },
                    s.getJSONArray("days").ints().filterTo(LinkedHashSet()) { it in 0..6 }, s.getInt("eps").coerceIn(1, ChannelSlot.MAX_EPISODES),
                    s.optBoolean("shuffle"), s.optBoolean("wait")
                )
            }
            ChannelPack(
                o.getString("name").also { require(it.isNotBlank()) }.take(MAX_NAME), o.optBoolean("shuffle"), o.optString("lang").takeIf(lang::matches).orEmpty(),
                titles, slots, o.optJSONArray("only")?.ints().orEmpty().filterTo(LinkedHashSet()) { it in titles.indices }
            )
        }.getOrNull()

        private fun clean(s: String, max: Int) = s.replace(Regex("\\s+"), " ").trim().take(max).trim()

        private fun ranges(l: List<Int>): List<IntRange> {
            val out = ArrayList<IntRange>()
            l.distinct().sorted().forEach { n -> if (out.lastOrNull()?.last == n - 1) out[out.lastIndex] = out.last().first..n else out += n..n }
            return out
        }
    }
}

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).map(::getJSONObject)
private fun JSONArray.ints(): List<Int> = (0 until length()).map(::getInt)
