package com.nuvio.app.roads

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.atomic.AtomicInteger

/** One line of a road map somebody builds: a chapter's name, or a stop. */
@Immutable
sealed interface RoadItem {
    /** Tells lines apart while editing; never saved. */
    val uid: Int

    @Immutable
    data class Chapter(val title: String, override val uid: Int = nextUid()) : RoadItem

    @Immutable
    data class Stop(
        val imdb: String?,
        val tmdb: Int?,
        val tv: Boolean,
        val title: String,
        val year: Int,
        /** Empty = every season (or a movie). */
        val seasons: List<Int> = emptyList(),
        val episodeFrom: Int? = null,
        /** Null with [episodeFrom] set = from there to the end of the season. */
        val episodeTo: Int? = null,
        /** The day it came out, when that is known. Only used to sort, and not shared. */
        val date: String? = null,
        override val uid: Int = nextUid()
    ) : RoadItem {
        fun isSame(other: Stop): Boolean = tv == other.tv && (tmdb != null && tmdb == other.tmdb || imdb != null && imdb == other.imdb)

        fun node(key: String = "n", group: String = "") = FranchiseNode(
            key = key, tmdb = tmdb, imdb = imdb, tv = tv, title = title, year = year, group = group, seasons = seasons,
            episodeFrom = episodeFrom, episodeTo = episodeTo, introduces = emptyList()
        )

        /** The same title and the same part of it. */
        internal val part: String get() = "$tv:${tmdb ?: imdb}:$seasons:$episodeFrom-$episodeTo"
    }

    companion object {
        private val last = AtomicInteger()
        fun nextUid(): Int = last.incrementAndGet()
    }
}

enum class ShareStatus { WAITING, LIVE, DENIED }

/** A road map being shared: which one it is on the server, and how it is doing there. */
@Immutable
data class RoadShare(
    val id: String,
    /** Which account sent it, as a short hash. */
    val account: String,
    val status: ShareStatus,
    /** The version people see is still up (a changed one may be waiting, or was turned down). */
    val live: Boolean = false,
    val reason: String? = null,
    val adds: Int = 0,
    /** What was sent, to know whether it has changed since. */
    val sent: String = ""
)

/** A season as TMDB lists it. */
@Immutable
data class SeasonInfo(val number: Int, val episodes: Int, val year: Int?, val date: String? = null)

/** A road map made on this phone. */
@Immutable
data class RoadMap(
    val id: String,
    val name: String,
    /** 0xFFRRGGBB. */
    val accent: Int,
    val emblem: String,
    /** The chapters and titles of the open order. */
    val items: List<RoadItem>,
    /** The question whether to share it has been asked. */
    val asked: Boolean = false,
    val share: RoadShare? = null,
    /** The logo on its poster, as [RoadLogo] keeps it; null follows the first title. */
    val logo: String? = null,
    val cast: RoadCastChoice = RoadCastChoice(),
    /** What the cast was last looked over for ([RoadCasting.checked]). Stays on this phone. */
    val castChecked: String = "",
    /** Its watch orders. People see the first one first. */
    val orders: List<RoadOrder> = listOf(RoadOrder(OrderKind.OWN, OrderKind.OWN.title)),
    /** Which of [orders] is open. A saved road map always has its first one open. */
    val open: Int = 0,
    /** When it was last changed, to know which device has the newest one. */
    val changed: Long = 0,
    /** The account it is kept on, as a short hash; null while it is only on this phone. */
    val keptBy: String? = null
) {
    /** Every order with its own titles. */
    fun all(): List<RoadOrder> = orders.mapIndexed { i, o -> if (i == open) o.copy(items = items) else o }

    /** The same road map with these orders, the one at [at] open. */
    fun with(list: List<RoadOrder>, at: Int = open): RoadMap =
        copy(orders = list.mapIndexed { i, o -> if (i == at) o.copy(items = emptyList()) else o }, open = at, items = list[at].items)
    fun opened(at: Int): RoadMap = with(all(), at)

    /** What the first order goes through, which is also what its poster and its cast follow. */
    val first: List<RoadItem> get() = if (open == 0) items else orders[0].items
    val stops: List<RoadItem.Stop> get() = items.filterIsInstance<RoadItem.Stop>()
    val chapters: Int get() = items.count { it is RoadItem.Chapter }

    /** The first order's titles as the road shows them, each with its chapter's name. */
    fun nodes(): List<FranchiseNode> {
        var group = ""
        var n = 0
        return first.mapNotNull { x ->
            when (x) {
                is RoadItem.Chapter -> { group = x.title; null }
                is RoadItem.Stop -> x.node("n${++n}", group)
            }
        }
    }

    /** The pack format the road maps are read from, which is also what is shared. */
    fun packJson(): JSONObject {
        val nodes = JSONArray()
        val keys = HashMap<String, String>()
        val routes = JSONObject()
        all().forEachIndexed { at, o ->
            var group = ""
            var starts: String? = null
            val times = HashMap<String, Int>()
            val list = JSONArray()
            val chapters = JSONObject()
            o.items.forEach { x ->
                when (x) {
                    is RoadItem.Chapter -> { group = x.title; starts = x.title }
                    is RoadItem.Stop -> {
                        // A title is written once, however many orders it is in. Twice in one order is two titles.
                        val time = times.merge(x.part, 1, Int::plus)
                        val key = keys.getOrPut("${x.part}#$time") { "n${nodes.length() + 1}".also { nodes.put(x.json(it, group)) } }
                        list.put(key)
                        starts?.let { chapters.put(key, it) }
                        starts = null
                    }
                }
            }
            routes.put(o.kind.id, JSONObject().put("name", if (o.kind == OrderKind.OWN) o.name.ifBlank { OrderKind.OWN.title } else o.kind.title).put("keys", list).apply {
                // The first order's chapters are on the titles, where every version of the app looks for them.
                if (at > 0) put("chapters", chapters)
                if (o.auto) put("auto", true)
            })
        }
        return JSONObject().put("id", id).put("name", name)
            .put("theme", JSONObject().put("accent", "#%06x".format(accent and 0xFFFFFF)).put("emblem", emblem))
            .put("nodes", nodes)
            .put("routes", routes)
            .apply {
                logo?.let { put("logo", it) }
                if (!cast.isDefault) put("cast", cast.toJson())
            }
    }

    private fun RoadItem.Stop.json(key: String, group: String) = JSONObject().apply {
        put("key", key).put("type", if (tv) "tv" else "movie").put("title", title).put("year", year)
        imdb?.let { put("imdb", it) }
        tmdb?.let { put("tmdb", it) }
        date?.let { put("date", it) }
        if (group.isNotEmpty()) put("group", group)
        if (seasons.isNotEmpty()) put("seasons", JSONArray(seasons))
        episodeFrom?.let { from -> put("episodeRange", JSONObject().put("from", from).apply { episodeTo?.let { put("to", it) } }) }
    }

    /** How many different titles its orders have together. */
    val size: Int get() = all().flatMap { it.stops }.distinctBy { it.part }.size

    /** What others would see, as one line: two versions with the same one are the same road map. */
    fun content(): String = buildString {
        fun lines(items: List<RoadItem>) = items.forEach { x ->
            when (x) {
                is RoadItem.Chapter -> append("|#").append(x.title)
                is RoadItem.Stop -> append('|').append(x.tv).append(x.imdb ?: x.tmdb).append(x.seasons).append(x.episodeFrom).append('-').append(x.episodeTo)
            }
        }
        append(name).append('|').append(accent).append('|').append(emblem)
        lines(first)
        // One order called what they all used to be: the same as before there were more.
        val list = all()
        if (list.size > 1 || list[0].kind != OrderKind.OWN || list[0].name != OrderKind.OWN.title) list.forEachIndexed { i, o ->
            append("|order:").append(o.kind.id).append(o.name)
            if (i > 0) lines(o.items)
        }
        // Only when chosen, so a road map shared before these existed hasn't changed.
        logo?.let { append("|logo:").append(it) }
        if (!cast.isDefault) append("|cast:").append(cast.off).append(cast.out.sorted()).append(cast.into.sorted())
    }.hashCode().toString(36)

    fun pack(): FranchisePack? = FranchisePackParser.parse(packJson(), id)?.copy(origin = RoadOrigin.MINE)

    fun toJson(): JSONObject = JSONObject().put("pack", packJson()).put("asked", asked).apply {
        if (changed > 0) put("changed", changed)
        keptBy?.let { put("keptBy", it) }
        if (castChecked.isNotEmpty()) put("castChecked", castChecked)
        share?.let { s ->
            put("share", JSONObject().put("id", s.id).put("account", s.account).put("status", s.status.name).put("live", s.live)
                .put("reason", s.reason.orEmpty()).put("adds", s.adds).put("sent", s.sent))
        }
    }

    companion object {
        const val MAX_NAME = 40
        const val MAX_CHAPTER = 30
        const val MAX_STOPS = 1_000

        fun fromJson(o: JSONObject): RoadMap? = runCatching {
            val pack = FranchisePackParser.parse(o.getJSONObject("pack")) ?: return null
            every(pack, pack.id, pack.name).copy(
                changed = o.optLong("changed"),
                keptBy = o.optString("keptBy").ifEmpty { null },
                asked = o.optBoolean("asked"),
                castChecked = o.optString("castChecked"),
                share = o.optJSONObject("share")?.let { s ->
                    RoadShare(
                        s.getString("id"), s.optString("account"), ShareStatus.valueOf(s.getString("status")), s.optBoolean("live"),
                        s.optString("reason").ifEmpty { null }, s.optInt("adds"), s.optString("sent")
                    )
                }
            )
        }.getOrNull()

        private fun items(pack: FranchisePack, route: FranchiseRoute): List<RoadItem> {
            val items = ArrayList<RoadItem>()
            var group = ""
            pack.nodesOf(route).forEach { n ->
                if (n.group.isNotBlank() && n.group != group) {
                    group = n.group
                    items += RoadItem.Chapter(n.group.take(MAX_CHAPTER))
                }
                items += RoadItem.Stop(n.imdb, n.tmdb, n.tv, n.saved, n.year, n.seasons, n.episodeFrom, n.episodeTo, n.date)
            }
            return items
        }

        private fun of(pack: FranchisePack, id: String, name: String, orders: List<RoadOrder>): RoadMap =
            RoadMap(id, name.take(MAX_NAME), pack.accent, pack.emblem, emptyList(), logo = if (pack.origin == RoadOrigin.APP) pack.logo ?: RoadLogo.ofPack(pack.id) else pack.logo, cast = pack.cast)
                .with(orders, 0)

        /** A road map that starts as a copy of one of the app's own, in the order of its [route]. */
        fun of(pack: FranchisePack, id: String, name: String, route: FranchiseRoute = pack.routes.first()): RoadMap {
            val items = items(pack, route)
            val stops = items.filterIsInstance<RoadItem.Stop>()
            val kind = when (route.id) {
                // Only one that is in release order already: copying it must not move anything.
                OrderKind.RELEASE.id -> if (RoadOrders.byRelease(stops) == stops) OrderKind.RELEASE else OrderKind.OWN
                OrderKind.STORY.id -> OrderKind.STORY
                else -> OrderKind.OWN
            }
            return of(pack, id, name, listOf(RoadOrder(kind, if (kind == OrderKind.OWN) route.name.take(RoadOrder.MAX_NAME) else "", items = items)))
        }

        /** The same with every order of one that somebody made. */
        fun every(pack: FranchisePack, id: String, name: String): RoadMap = of(pack, id, name, pack.routes.map { r ->
            val kind = OrderKind.of(r.id)
            RoadOrder(kind, if (kind == OrderKind.OWN) r.name.take(RoadOrder.MAX_NAME) else "", kind == OrderKind.RELEASE || kind == OrderKind.STORY && r.auto, items(pack, r))
        }.distinctBy { it.kind })

        fun newId(): String = "my-" + java.util.UUID.randomUUID().toString().take(12)
    }
}

/** Somebody else's road map, kept on this phone. */
@Immutable
data class AddedRoad(val id: String, val by: String, val at: Long, val packJson: String) {
    fun pack(): FranchisePack? = FranchisePackParser.parse(packJson)?.copy(id = packId(id), origin = RoadOrigin.COMMUNITY, by = by)
    fun toJson(): JSONObject = JSONObject().put("id", id).put("by", by).put("at", at).put("pack", packJson)

    companion object {
        fun packId(id: String) = "by-$id"
        fun fromJson(o: JSONObject): AddedRoad? =
            runCatching { AddedRoad(o.getString("id"), o.getString("by"), o.getLong("at"), o.getString("pack")) }.getOrNull()
    }
}

/** What the builder does to a road map's lines. Every change gives a new list. */
internal object RoadEdit {
    /** Release order. Chapters go: the titles in them no longer belong together. */
    fun byYear(items: List<RoadItem>): List<RoadItem> = RoadOrders.byRelease(items.filterIsInstance<RoadItem.Stop>())

    fun move(items: List<RoadItem>, from: Int, by: Int): List<RoadItem> {
        val to = from + by
        if (from !in items.indices || to !in items.indices) return items
        return items.toMutableList().apply { add(to, removeAt(from)) }
    }

    private fun regular(all: List<SeasonInfo>): List<Int> = all.map { it.number }.filter { it > 0 }.sorted()

    /** The seasons this stop has now. A whole show doesn't have its specials, they are chosen on their own. */
    fun chosen(stop: RoadItem.Stop, all: List<SeasonInfo>): List<Int> = stop.seasons.ifEmpty { regular(all) }

    /** [chosen] of [all] seasons at this stop; all of them but the specials is the whole show. */
    fun withSeasons(stop: RoadItem.Stop, chosen: Collection<Int>, all: List<SeasonInfo>): RoadItem.Stop {
        val list = chosen.distinct().sorted()
        // The whole show is its seasons without the specials, as everywhere else in the app.
        val whole = list == regular(all)
        val first = all.firstOrNull { it.number == (list.firstOrNull { n -> n > 0 } ?: list.first()) }
        return stop.copy(seasons = if (whole) emptyList() else list, year = first?.year ?: stop.year, date = first?.date, episodeFrom = null, episodeTo = null)
    }

    /** The one season this stop is about, when it is only one. */
    fun oneSeason(stop: RoadItem.Stop, all: List<SeasonInfo>): SeasonInfo? {
        val number = stop.seasons.singleOrNull() ?: if (stop.seasons.isEmpty()) regular(all).singleOrNull() else null
        return all.firstOrNull { it.number == number }
    }

    fun episodes(stop: RoadItem.Stop, season: SeasonInfo): IntRange = (stop.episodeFrom ?: 1)..maxOf(stop.episodeTo ?: season.episodes, stop.episodeFrom ?: 1)

    /** One stop for each season. Out of a whole show the specials get one too, after the seasons. */
    fun perSeason(items: List<RoadItem>, stop: RoadItem.Stop, all: List<SeasonInfo>): List<RoadItem> = items.flatMap { x ->
        if (x.uid != stop.uid) listOf(x)
        else stop.seasons.ifEmpty { all.map { it.number } }.mapIndexed { i, n ->
            val season = all.firstOrNull { it.number == n }
            stop.copy(seasons = listOf(n), year = season?.year ?: stop.year, date = season?.date, uid = if (i == 0) stop.uid else RoadItem.nextUid())
        }
    }

    /** Two stops out of one: up to and including episode [last], and the rest. */
    fun split(items: List<RoadItem>, stop: RoadItem.Stop, season: SeasonInfo, last: Int): List<RoadItem> {
        val range = episodes(stop, season)
        if (last < range.first || last >= range.last) return items
        return items.flatMap { x ->
            if (x.uid != stop.uid) listOf(x) else listOf(
                stop.copy(seasons = listOf(season.number), episodeFrom = range.first, episodeTo = last),
                stop.copy(seasons = listOf(season.number), episodeFrom = last + 1, episodeTo = range.last, uid = RoadItem.nextUid())
            )
        }
    }

    /** The part of the same season that ends where [stop] starts, or the other way around. */
    fun joinable(items: List<RoadItem>, stop: RoadItem.Stop): RoadItem.Stop? {
        val from = stop.episodeFrom ?: return null
        return items.filterIsInstance<RoadItem.Stop>().firstOrNull { x ->
            x.uid != stop.uid && x.isSame(stop) && x.seasons == stop.seasons && x.episodeFrom != null &&
                (x.episodeTo?.let { it + 1 == from } == true || stop.episodeTo?.let { it + 1 == x.episodeFrom } == true)
        }
    }

    fun join(items: List<RoadItem>, stop: RoadItem.Stop, season: SeasonInfo?): List<RoadItem> {
        val other = joinable(items, stop) ?: return items
        val (a, b) = if (stop.episodeFrom!! < other.episodeFrom!!) stop to other else other to stop
        val whole = a.episodeFrom == 1 && (b.episodeTo == null || season != null && b.episodeTo >= season.episodes)
        val joined = a.copy(episodeFrom = if (whole) null else a.episodeFrom, episodeTo = if (whole) null else b.episodeTo)
        // It stays where the first of the two is on the road.
        val at = items.indexOfFirst { it.uid == a.uid || it.uid == b.uid }
        return items.mapIndexedNotNull { i, x -> if (i == at) joined else x.takeIf { it.uid != a.uid && it.uid != b.uid } }
    }

    /** Ready to save: no chapter without titles, and none without a name. */
    fun tidy(items: List<RoadItem>, unnamed: String): List<RoadItem> = items.filterIndexed { i, x -> x is RoadItem.Stop || items.getOrNull(i + 1) is RoadItem.Stop }
        .map { if (it is RoadItem.Chapter) it.copy(title = it.title.trim().ifEmpty { unnamed }) else it }

    /** A TMDB date, when it is a whole one. */
    fun dayOf(date: String?): String? = date?.takeIf { day.matches(it) }
    private val day = Regex("\\d{4}-\\d\\d-\\d\\d")

    /** The year of a TMDB date, or null for a title that has none yet. */
    fun yearOf(date: String?): Int? = date?.take(4)?.toIntOrNull()?.takeIf { it in 1870..Calendar.getInstance().get(Calendar.YEAR) + 20 }
}
