package com.nuvio.app.roads

import androidx.compose.runtime.Immutable

/** The watch orders a road map can have, one of each at most. Only [OWN] is named by its maker. */
enum class OrderKind(
    /** What its route is called in the pack. [OWN] keeps the one every road map had before there were more. */
    val id: String,
    val title: String
) {
    RELEASE("release", "Release order"),
    STORY("chronological", "Chronological"),
    SHORT("essentials", "Essentials"),
    OWN("order", "Watch order");

    companion object {
        fun of(route: String): OrderKind = entries.firstOrNull { it.id == route } ?: OWN
    }
}

/** One way through a road map's titles. */
@Immutable
data class RoadOrder(
    val kind: OrderKind,
    /** Only for [OrderKind.OWN]; empty until it is named. */
    val name: String = "",
    /** It sorts itself. Release order always does; Chronological until something in it is moved by hand. */
    val auto: Boolean = kind == OrderKind.RELEASE || kind == OrderKind.STORY,
    /** Its chapters and titles. Empty for the open one: those are the road map's own [RoadMap.items]. */
    val items: List<RoadItem> = emptyList()
) {
    val stops: List<RoadItem.Stop> get() = items.filterIsInstance<RoadItem.Stop>()

    companion object {
        const val MAX_NAME = 24
    }
}

/** Where titles go in their stories, as far as the app's own road maps say. */
internal class RoadStory(packs: List<FranchisePack>) {
    private class Known(val nodes: List<FranchiseNode>) {
        val byId = HashMap<String, MutableList<Int>>().also { m ->
            nodes.forEachIndexed { i, n -> keys(n.tv, n.tmdb, n.imdb).forEach { m.getOrPut(it) { ArrayList() } += i } }
        }

        /** The place of [s] here: the same part of a show first, then one that has some of it, then the show at all. */
        fun spot(s: RoadItem.Stop): Int? {
            val at = keys(s.tv, s.tmdb, s.imdb).firstNotNullOfOrNull(byId::get) ?: return null
            return at.firstOrNull { i -> nodes[i].let { it.seasons == s.seasons && it.episodeFrom == s.episodeFrom && it.episodeTo == s.episodeTo } }
                ?: at.firstOrNull { covers(nodes[it], s) } ?: at.firstOrNull { nodes[it].seasons.isEmpty() || s.seasons.any(nodes[it].seasons::contains) } ?: at.first()
        }

        private fun covers(n: FranchiseNode, s: RoadItem.Stop): Boolean {
            if (n.seasons.isNotEmpty() && s.seasons.firstOrNull() !in n.seasons) return false
            val from = n.episodeFrom ?: return true
            val first = s.episodeFrom ?: 1
            return first >= from && first <= (n.episodeTo ?: Int.MAX_VALUE)
        }
    }

    private val known = packs.mapNotNull { p -> p.routes.firstOrNull { it.id == OrderKind.STORY.id }?.let { Known(p.nodesOf(it)) } }

    /** The road map and the place in it for each of [stops]. One that is in several goes with most of the others. */
    private fun places(stops: List<RoadItem.Stop>): Map<Int, Pair<Int, Int>> {
        val spots = known.map { k -> stops.mapNotNull { s -> k.spot(s)?.let { s.uid to it } }.toMap() }
        val best = spots.indices.filter { spots[it].isNotEmpty() }.sortedByDescending { spots[it].size }
        return stops.mapNotNull { s -> best.firstOrNull { s.uid in spots[it] }?.let { s.uid to (it to spots[it].getValue(s.uid)) } }.toMap()
    }

    /** The ones of [stops] nothing is known about. */
    fun unknown(stops: List<RoadItem.Stop>): Set<Int> = places(stops).let { p -> stops.map { it.uid }.filterTo(HashSet()) { it !in p } }

    /** One story after the other, the one that started first in front. What isn't known goes last, by year. */
    fun sort(stops: List<RoadItem.Stop>): List<RoadItem.Stop> {
        val at = places(stops)
        val start = stops.filter { it.uid in at }.groupBy { at.getValue(it.uid).first }.mapValues { (_, l) -> l.minOf { it.year } }
        return stops.filter { it.uid in at }.sortedWith(
            compareBy<RoadItem.Stop> { start.getValue(at.getValue(it.uid).first) }.thenBy { at.getValue(it.uid).first }.thenBy { at.getValue(it.uid).second }
        ) + RoadOrders.byRelease(stops.filter { it.uid !in at })
    }

    private companion object {
        fun keys(tv: Boolean, tmdb: Int?, imdb: String?) = listOfNotNull(tmdb?.let { "$tv:$it" }, imdb)
    }
}

/** What the builder does with a road map's orders. Every change gives a new road map. */
internal object RoadOrders {
    private val part = compareBy<RoadItem.Stop> { it.seasons.firstOrNull() ?: 1 }.thenBy { it.episodeFrom ?: 1 }

    /** The parts of one show follow each other, in the places those parts had. */
    private fun inTurn(l: List<RoadItem.Stop>): List<RoadItem.Stop> {
        val shows = l.filter { it.tv }.groupBy { it.tmdb ?: it.imdb }.mapValues { (_, s) -> s.sortedWith(part).iterator() }
        return l.map { if (it.tv) shows.getValue(it.tmdb ?: it.imdb).next() else it }
    }

    /** By year, and by day within a year when every title of that year has one. Otherwise they stay as they were. */
    fun byRelease(stops: List<RoadItem.Stop>): List<RoadItem.Stop> = stops.groupBy { it.year }.toSortedMap().flatMap { (_, l) ->
        if (l.all { it.date != null }) l.sortedWith(compareBy<RoadItem.Stop> { it.date }.then(part)) else inTurn(l)
    }

    /** [items] with its titles sorted by [sort]. Each chapter stays in front of the title it was in front of. */
    fun keepingChapters(items: List<RoadItem>, sort: (List<RoadItem.Stop>) -> List<RoadItem.Stop>): List<RoadItem> {
        val lead = HashMap<Int, List<RoadItem>>()
        var wait = ArrayList<RoadItem>()
        items.forEach { x -> if (x is RoadItem.Stop) { lead[x.uid] = wait; wait = ArrayList() } else wait += x }
        return sort(items.filterIsInstance<RoadItem.Stop>()).flatMap { lead[it.uid].orEmpty() + it } + wait
    }

    fun sorted(o: RoadOrder, story: RoadStory): RoadOrder =
        if (!o.auto) o else o.copy(items = keepingChapters(o.items, if (o.kind == OrderKind.STORY) story::sort else ::byRelease))

    private fun every(m: RoadMap, story: RoadStory, change: (RoadOrder, Boolean) -> List<RoadItem>): RoadMap =
        m.with(m.all().mapIndexed { i, o -> sorted(o.copy(items = change(o, i == m.open)), story) })

    /** Puts the orders that sort themselves in order again. */
    fun settle(m: RoadMap, story: RoadStory): RoadMap = every(m, story) { o, _ -> o.items }

    private fun List<RoadItem>.has(s: RoadItem.Stop) = any { it is RoadItem.Stop && it.isSame(s) }

    /** Adds [stops] to every order that hasn't got them. Essentials only gets what is added while it is open. */
    fun add(m: RoadMap, stops: List<RoadItem.Stop>, story: RoadStory): RoadMap = every(m, story) { o, open ->
        if (o.kind == OrderKind.SHORT && !open) o.items else o.items + stops.filterNot { o.items.has(it) }.map { it.copy(uid = RoadItem.nextUid()) }
    }

    /** Takes [stops] off every order. */
    fun drop(m: RoadMap, stops: List<RoadItem.Stop>, story: RoadStory): RoadMap = every(m, story) { o, _ -> o.items.filterNot { x -> x is RoadItem.Stop && stops.any(x::isSame) } }

    /** Adds what is missing of [stops] to the open order; with nothing missing, takes them all off. */
    fun toggle(m: RoadMap, stops: List<RoadItem.Stop>, story: RoadStory): RoadMap =
        if (!stops.all { m.items.has(it) }) add(m, stops, story)
        // Taking one off the essentials doesn't take it off the road.
        else if (m.orders[m.open].kind == OrderKind.SHORT) m.copy(items = m.items.filterNot { x -> x is RoadItem.Stop && stops.any(x::isSame) })
        else drop(m, stops, story)

    fun fresh(items: List<RoadItem>): List<RoadItem> = items.map { x ->
        when (x) {
            is RoadItem.Chapter -> x.copy(uid = RoadItem.nextUid())
            is RoadItem.Stop -> x.copy(uid = RoadItem.nextUid())
        }
    }

    /** The order that has all the titles, to start another one from. */
    fun full(m: RoadMap): RoadOrder = m.all().let { l -> l.getOrNull(m.open)?.takeIf { it.kind != OrderKind.SHORT } ?: l.firstOrNull { it.kind != OrderKind.SHORT } ?: l.first() }

    fun left(m: RoadMap): List<OrderKind> = OrderKind.entries.filter { k -> m.orders.none { it.kind == k } }

    /** One more order, open. [items] are the ones chosen for it; without, it starts with everything. */
    fun make(m: RoadMap, kind: OrderKind, story: RoadStory, items: List<RoadItem>? = null): RoadMap {
        val from = full(m)
        val start = items ?: if (kind == OrderKind.OWN) from.items else from.stops
        val l = m.all() + sorted(RoadOrder(kind, items = fresh(start)), story)
        return m.with(l, l.lastIndex)
    }

    fun remove(m: RoadMap, at: Int): RoadMap = m.with(m.all().filterIndexed { i, _ -> i != at }, (at - 1).coerceAtLeast(0))
    fun first(m: RoadMap, at: Int): RoadMap = m.all().let { l -> m.with(listOf(l[at]) + l.filterIndexed { i, _ -> i != at }, 0) }

    /** Changes the open order itself, not its titles. */
    fun set(m: RoadMap, change: (RoadOrder) -> RoadOrder): RoadMap = m.copy(orders = m.orders.mapIndexed { i, o -> if (i == m.open) change(o) else o })

    /** Ready to save: every order tidied, the ones without titles gone, and the first one open. */
    fun tidy(m: RoadMap, unnamed: String, unnamedOrder: String): RoadMap {
        val l = m.all().map { o -> o.copy(items = RoadEdit.tidy(o.items, unnamed), name = if (o.kind == OrderKind.OWN) o.name.trim().ifEmpty { unnamedOrder } else "") }
        return m.with(l.filter { it.items.isNotEmpty() }.ifEmpty { l.take(1) }, 0)
    }
}
