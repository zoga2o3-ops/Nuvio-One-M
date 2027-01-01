package com.nuvio.app.livetv.community

import androidx.compose.runtime.Immutable
import com.nuvio.app.roads.RoadLanguage
import com.nuvio.app.roads.RoadNames
import com.nuvio.app.roads.RoadShareJson
import com.nuvio.app.roads.SharedCard
import java.text.Normalizer
import org.json.JSONObject

/** How road maps can be listed. */
internal enum class RoadSort { POPULAR, NEWEST, LIKED, NAME }

/** What a road map can be about, by the service's own words. */
internal enum class RoadGenre { ACTION, ADVENTURE, ANIMATION, COMEDY, CRIME, DOCUMENTARY, DRAMA, FAMILY, FANTASY, HISTORY, HORROR, MUSIC, MYSTERY, ROMANCE, SCIFI, SPORTS, SUPERHERO, THRILLER, WAR, WESTERN }

internal enum class RoadKind { MOVIES, SHOWS, BOTH }

/** By how many titles are on it. */
internal enum class RoadSize(val from: Int, val to: Int) {
    SHORT(1, 5), MEDIUM(6, 10), LONG(11, Int.MAX_VALUE);

    companion object { fun of(count: Int) = entries.firstOrNull { count <= it.to } ?: LONG }
}

/** A shared road map with what it can be found by. */
@Immutable
internal data class RoadEntry(val card: SharedCard, val genres: Set<RoadGenre>, val kind: RoadKind, val titles: List<String>) {
    private val name = Plain(card.name)
    private val local = card.local?.let(::Plain)
    private val by = Plain(card.by)
    private val named = titles.map { it to Plain(it) }

    /** Why it is found for [q], or null when it isn't. [shown] is what it is called on screen. */
    fun hit(q: Plain, shown: String): RoadHit? {
        if (q.words.isEmpty()) return RoadHit(0)
        if (q in name || local != null && q in local || shown != card.name && q in Plain(shown)) return RoadHit(0)
        val on = named.filter { q in it.second }
        if (on.isNotEmpty()) return RoadHit(1, on.first().first, on.size - 1)
        return if (q in by) RoadHit(2, by = card.by) else null
    }
}

/** Its own name comes first, then a [title] on it (and [more]), then who made it. */
@Immutable
internal data class RoadHit(val rank: Int, val title: String? = null, val more: Int = 0, val by: String? = null)

/** Text without case, accents and signs, to look things up by: "spiderman" finds Spider-Man. */
internal class Plain(text: String) {
    val words: String = buildString {
        Normalizer.normalize(text, Normalizer.Form.NFKD).forEach { c ->
            when {
                c.isLetterOrDigit() -> append(c.lowercaseChar())
                Character.getType(c) == Character.NON_SPACING_MARK.toInt() -> Unit
                isNotEmpty() && last() != ' ' -> append(' ')
            }
        }
    }.trim()
    private val tight = words.replace(" ", "")

    // Letters run together only count from three on: "at" isn't in "a time".
    operator fun contains(q: Plain): Boolean = q.words in words || q.tight.length > 2 && q.tight in tight
}

/** What is picked under Filters. Any of the choices in one group, and every group at once. */
@Immutable
internal data class RoadFilters(
    val genres: Set<RoadGenre> = emptySet(), val kinds: Set<RoadKind> = emptySet(), val sizes: Set<RoadSize> = emptySet(), val languages: Set<String> = emptySet(),
    /** Leaves out the ones on this device already. */
    val hideAdded: Boolean = false
) : java.io.Serializable {
    /** Every choice that is on, one by one. */
    val picked: List<Any> get() = genres.sorted() + kinds.sorted() + sizes.sorted() + languages + if (hideAdded) listOf(NotAdded) else emptyList()

    /** With [choice] the other way around. */
    fun flip(choice: Any): RoadFilters = when (choice) {
        is RoadGenre -> copy(genres = genres.flip(choice))
        is RoadKind -> copy(kinds = kinds.flip(choice))
        is RoadSize -> copy(sizes = sizes.flip(choice))
        is String -> copy(languages = languages.flip(choice))
        else -> copy(hideAdded = !hideAdded)
    }

    /** With only [choice] in its own group: what is left is how many it would show. */
    fun only(choice: Any): RoadFilters = when (choice) {
        is RoadGenre -> copy(genres = setOf(choice))
        is RoadKind -> copy(kinds = setOf(choice))
        is RoadSize -> copy(sizes = setOf(choice))
        is String -> copy(languages = setOf(choice))
        else -> copy(hideAdded = true)
    }

    fun fits(e: RoadEntry, added: Set<String>): Boolean =
        (genres.isEmpty() || e.genres.any(genres::contains)) && (kinds.isEmpty() || e.kind in kinds) && (sizes.isEmpty() || RoadSize.of(e.card.count) in sizes) &&
            (languages.isEmpty() || e.card.lang in languages) && (!hideAdded || e.card.id !in added)

    private fun <T> Set<T>.flip(x: T) = if (x in this) this - x else this + x

    data object NotAdded
}

/** Every road map people share, searched and filtered on this device. */
@Immutable
internal class RoadFinder(val all: List<RoadEntry>) {
    /** The choices any road map has at all. */
    val genres: List<RoadGenre> = all.flatMapTo(HashSet()) { it.genres }.sorted()
    val kinds: List<RoadKind> = all.mapTo(HashSet()) { it.kind }.sorted()
    val sizes: List<RoadSize> = all.mapTo(HashSet()) { RoadSize.of(it.card.count) }.sorted()
    val languages: List<String> = all.mapNotNullTo(HashSet()) { it.card.lang }.let { l -> l.sortedWith(compareBy({ it != RoadLanguage.current }, RoadLanguage::ownName)) }

    fun each(change: (SharedCard) -> SharedCard) = RoadFinder(all.map { e -> change(e.card).let { if (it === e.card) e else e.copy(card = it) } })

    /** What [query] finds, whatever the filters. */
    fun matching(query: String, names: RoadNames): List<Pair<RoadEntry, RoadHit>> = Plain(query).let { q -> all.mapNotNull { e -> e.hit(q, names.of(e.card))?.let { e to it } } }

    companion object {
        fun parse(o: JSONObject): RoadFinder = RoadFinder(o.getJSONArray("maps").objects().mapNotNull { m ->
            val card = RoadShareJson.card(m) ?: return@mapNotNull null
            val titles = m.optJSONArray("titles")
            val genres = m.optJSONArray("genres")
            RoadEntry(
                card, genres?.let { g -> (0 until g.length()).mapNotNullTo(LinkedHashSet()) { i -> RoadGenre.entries.firstOrNull { it.name.equals(g.optString(i), ignoreCase = true) } } }.orEmpty(),
                when { m.optInt("shows") == 0 -> RoadKind.MOVIES; m.optInt("movies") == 0 -> RoadKind.SHOWS; else -> RoadKind.BOTH },
                titles?.let { t -> (0 until t.length()).map(t::optString).filter(String::isNotBlank) }.orEmpty()
            )
        }.distinctBy { it.card.id })

        /** The better matches first, then the viewer's own language, then as [sort] says. */
        fun sorted(found: List<Pair<RoadEntry, RoadHit>>, sort: RoadSort, byLanguage: Boolean, names: RoadNames): List<Pair<RoadEntry, RoadHit>> {
            val order: Comparator<Pair<RoadEntry, RoadHit>> = when (sort) {
                RoadSort.POPULAR -> compareByDescending { it.first.card.adds }
                RoadSort.NEWEST -> compareByDescending { it.first.card.at }
                RoadSort.LIKED -> compareByDescending { it.first.card.likes }
                RoadSort.NAME -> java.text.Collator.getInstance().let { c -> Comparator { a, b -> c.compare(names.of(a.first.card), names.of(b.first.card)) } }
            }
            val mine = RoadLanguage.current
            return found.sortedWith(
                compareBy<Pair<RoadEntry, RoadHit>> { it.second.rank }
                    .thenBy { val l = it.first.card.lang; if (!byLanguage || l == mine) 0 else if (l == null) 1 else 2 }
                    .then(order).thenByDescending { it.first.card.at }
            )
        }
    }
}

/** What is searched and picked now, and what that finds. */
@Immutable
internal class RoadSearch(private val finder: RoadFinder, query: String, val filters: RoadFilters, sort: RoadSort, private val added: Set<String>, names: RoadNames) {
    private val matching = finder.matching(query, names)
    val found: List<Pair<RoadEntry, RoadHit>> = RoadFinder.sorted(matching.filter { filters.fits(it.first, added) }, sort, byLanguage = filters.languages.isEmpty() && sort != RoadSort.NAME, names)
    val cards: List<SharedCard> = found.map { it.first.card }
    private val hits = found.associate { it.first.card.id to it.second }

    fun hit(id: String): RoadHit? = hits[id]
    /** How many there are with [choice], as far as the other groups leave them. */
    fun count(choice: Any): Int = filters.only(choice).let { f -> matching.count { f.fits(it.first, added) } }
}
