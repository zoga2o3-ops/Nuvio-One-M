package com.nuvio.app.roads

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject

/** What a title is called: [local] is its official name in the viewer's language, when it has one, and [known] everything else it goes by. */
@Immutable
data class TitleNames(val local: String?, val known: Set<String>, val at: Long)

/**
 * The official names of titles in the viewer's language, by [keyOf]. A road map uses them for its titles, and
 * for a name or chapter of it that is simply what one of its titles is called. Never a translation made here.
 */
@Immutable
class RoadNames(private val all: Map<String, TitleNames> = emptyMap()) {
    operator fun get(key: String): TitleNames? = all[key]
    fun plus(more: Map<String, TitleNames>) = if (more.isEmpty()) this else RoadNames(all + more)

    /** [pack] with its titles' official names, and those of its chapters and its own name that are one. The same pack when nothing changes. */
    fun of(pack: FranchisePack): FranchisePack {
        if (all.isEmpty()) return pack
        val nodes = pack.nodes.map { titled(it, pack.origin) }
        // What someone wrote in the viewer's language, or for themself, is how they want it.
        val names = pack.origin == RoadOrigin.APP || pack.origin == RoadOrigin.COMMUNITY && pack.written != RoadLanguage.current
        fun name(s: String) = if (names) official(s, pack.nodes) ?: s else s
        val new = pack.copy(
            name = name(pack.name), shortName = name(pack.shortName),
            nodes = if (!names) nodes else nodes.map { n -> name(n.group).let { if (it == n.group) n else n.copy(group = it) } },
            routes = if (!names) pack.routes else pack.routes.map { r -> r.chapters?.let { c -> r.copy(chapters = c.mapValues { name(it.value) }) } ?: r },
            finale = pack.finale?.let { f -> f.node?.let { titled(it, pack.origin).title }?.let { if (it == f.title) f else f.copy(title = it) } ?: f }
        )
        return if (new == pack) pack else new
    }

    private fun titled(n: FranchiseNode, origin: RoadOrigin): FranchiseNode {
        val t = all[keyOf(n)] ?: return n
        val local = t.local ?: return n
        // The app's own road maps call some stops by what happens in them.
        if (origin == RoadOrigin.APP && t.known.none { bare(it) == bare(n.saved) }) return n
        return if (local == n.title) n else n.copy(title = local, saved = n.saved)
    }

    /** What [text] is officially called, when it is the name of one of [nodes] or of the series it is in ("Pirates of the Caribbean"). Null when it is something else. */
    fun official(text: String, nodes: List<FranchiseNode>): String? = named(text, nodes.asSequence().mapNotNull { n -> all[keyOf(n)]?.let { it to n.saved } })

    /** The same, for [titles] by their IMDb ids: what a channel plays. */
    fun titled(text: String, titles: List<Pair<String, String>>): String? = named(text, titles.asSequence().mapNotNull { (id, saved) -> all[id]?.let { it to saved } })

    /** The official name of the title [imdb], or [saved] without one. */
    fun title(imdb: String, saved: String): String = all[imdb]?.local ?: saved

    /** The name to list [card] under. */
    fun of(card: SharedCard): String {
        if (card.lang == RoadLanguage.current) return card.name
        return card.first?.let { all[it] }?.let { named(card.name, sequenceOf(it to "")) } ?: card.local ?: card.name
    }

    private fun named(text: String, titles: Sequence<Pair<TitleNames, String>>): String? {
        val b = bare(text)
        if (b.isEmpty()) return null
        var series: String? = null
        for ((t, saved) in titles) {
            val local = t.local ?: continue
            val known = t.known.asSequence() + saved
            if (known.any { bare(it) == b }) return local
            if (series == null && ':' in local && known.any { ':' in it && bare(it.substringBefore(':')) == b }) series = local.substringBefore(':').trim()
        }
        return series
    }

    fun toJson(tag: String): String = JSONObject().put("for", tag).put("names", JSONObject().apply {
        all.forEach { (k, t) -> put(k, JSONObject().put("at", t.at).put("known", JSONArray(t.known)).apply { if (t.local != null) put("local", t.local) }) }
    }).toString()

    companion object {
        fun keyOf(n: FranchiseNode): String = n.imdb ?: "${if (n.tv) "t" else "m"}:${n.tmdb}"

        /** Those saved for [tag], the viewer's language and country. Another language starts over. */
        fun fromJson(json: String, tag: String): RoadNames = runCatching {
            val o = JSONObject(json)
            if (o.getString("for") != tag) return RoadNames()
            val names = o.getJSONObject("names")
            RoadNames(names.keys().asSequence().associateWith { k ->
                val t = names.getJSONObject(k)
                val known = t.getJSONArray("known")
                TitleNames(t.optString("local").ifEmpty { null }, (0 until known.length()).mapTo(LinkedHashSet()) { known.getString(it) }, t.getLong("at"))
            })
        }.getOrDefault(RoadNames())

        /** Without case, accents, spaces and signs, and without a leading "The": how names are compared. */
        internal fun bare(s: String): String = buildString {
            java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKD).forEach { if (it.isLetterOrDigit()) append(it.lowercaseChar()) }
        }.let { if (it.length > 3 && it.startsWith("the")) it.substring(3) else it }

        /** One name TMDB has for a title. */
        data class Listed(val lang: String, val country: String, val title: String)

        /**
         * The names of a title in [lang], as it is said in [country] (empty when that isn't known). [title] is
         * its English name, [original] the one it was made under.
         */
        fun pick(title: String?, original: String?, originalLang: String?, listed: List<Listed>, lang: String, country: String, now: Long): TitleNames {
            val names = listed.filter { it.title.isNotBlank() }
            val codes = when (lang) { "no" -> setOf("no", "nb", "nn"); "he" -> setOf("he", "iw"); "id" -> setOf("id", "in"); else -> setOf(lang) }
            val mine = names.filter { it.lang in codes }
            // Latin America shares its titles, and so do the places that write Chinese the same way.
            val near = when (lang) {
                "es" -> if (country.isEmpty() || country == "ES") "ES" else "MX"
                "pt" -> if (country == "BR") "BR" else "PT"
                "zh" -> if (country == "TW" || country == "HK" || country == "MO") "TW" else "CN"
                else -> ""
            }
            val local = mine.firstOrNull { it.country == country }?.title
                ?: original?.takeIf { it.isNotBlank() && originalLang in codes }
                ?: (mine.firstOrNull { it.country == near } ?: mine.firstOrNull())?.title
                ?: title?.takeIf { it.isNotBlank() && lang == "en" }
            val known = LinkedHashSet<String>()
            listOfNotNull(title, original).plus(names.map { it.title }).filter { it.isNotBlank() }.forEach { n -> if (known.none { it.equals(n, ignoreCase = true) }) known += n.trim().take(200) }
            return TitleNames(local?.trim()?.take(200), known, now)
        }
    }
}
