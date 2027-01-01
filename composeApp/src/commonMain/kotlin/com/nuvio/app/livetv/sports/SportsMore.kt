package com.nuvio.app.livetv.sports

import com.nuvio.app.livetv.model.LiveChannel
import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * The parts of Sports around the games: a team's players, the leagues' own channels, college
 * rankings, the table as it stands with today's games counted in, held-back scores and pins.
 */

// ------------------------------------------------------------------ players

data class Player(
    val id: String, val name: String, val number: String?, val position: String?, val country: String?, val born: String?,
    val height: String?, val weight: String?, val photo: String?, val bio: String?
) {
    fun age(): Int? = runCatching {
        val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        (LocalDate.parse(born.orEmpty()).daysUntil(today) / 365.2425).toInt()
    }.getOrNull()?.takeIf { it in 10..70 }

    /** A smaller copy of the photo, where the photo's own site makes one. */
    fun smallPhoto(): String? = photo?.let { if (it.endsWith("/small") || it.endsWith("/medium") || it.endsWith("/tiny")) it else "$it/small" }
}

internal object SportsPlayers {
    data class Entry(val id: String, val name: String, val others: List<String>, val league: String)

    fun parseIndex(raw: String): List<Entry> = jsonObjectOf(raw).arr("teams").objs().mapNotNull { o ->
        val id = o.str("id"); val n = o.str("n")
        if (id.isBlank() || n.isBlank()) null else Entry(id, n, o.arr("a").strs(), o.str("l"))
    }

    fun parseRoster(raw: String): List<Player> = jsonObjectOf(raw).arr("players").objs().mapNotNull { o ->
        fun s(k: String) = o.str(k).trim().ifBlank { null }
        Player(s("id").orEmpty(), s("n") ?: return@mapNotNull null, s("num"), s("pos"), s("nat"), s("born"), s("h"), s("w"), s("img"), s("bio"))
    }

    /** The index entry for [team]: the same name, and the one in its league when there are several. */
    fun find(team: TeamInfo, index: List<Entry>): Entry? {
        val wanted = listOfNotNull(team.fullName.takeIf { it.isNotBlank() }, team.name, team.location?.takeIf { it.isNotBlank() }?.let { "$it ${team.name}" })
            .map { SportsCatalog.norm(it) }.distinct()
        val hits = index.filter { e -> (listOf(e.name) + e.others).any { SportsCatalog.norm(it) in wanted } }
        if (hits.size <= 1) return hits.firstOrNull()
        val league = SportsCatalog.norm(SportsCatalog.league(team.leagueId)?.name.orEmpty())
        return hits.firstOrNull { SportsCatalog.norm(it.league).let { l -> league.isNotBlank() && (l.contains(league) || league.contains(l)) } }
            ?: hits.firstOrNull { it.name.equals(team.fullName, ignoreCase = true) } ?: hits.first()
    }

    /** Goalkeepers first for football, otherwise by the position as written; by number within. */
    fun grouped(players: List<Player>): List<Pair<String?, List<Player>>> {
        val order = listOf("goalkeeper", "defender", "midfielder", "forward", "striker")
        fun rank(p: String?): Int = if (p == null) 100 else order.indexOfFirst { p.lowercase().contains(it) }.let { if (it < 0) 99 else it }
        return players.groupBy { it.position }.toList().sortedWith(compareBy({ rank(it.first) }, { it.first.orEmpty() }))
            .map { (k, v) -> k to v.sortedWith(compareBy({ it.number?.toIntOrNull() ?: 999 }, { it.name })) }
    }
}

// ------------------------------------------------------------------ the leagues' own channels

/** A league's own channel. [words]: what its name says; a name with any of [not] is another channel. */
class LeagueNetwork(val id: String, val sport: Sport, val name: String, val color: Long, val words: List<String>, val not: List<String> = emptyList())

/** A network: the channel it plays on now, and the other copies of it you have. */
class NetworkTile(val network: LeagueNetwork, val lead: LiveChannel?, val others: List<LiveChannel>, val picked: Boolean)

object LeagueNetworks {
    val all: List<LeagueNetwork> = listOf(
        LeagueNetwork("nfl", Sport.AMERICAN_FOOTBALL, "NFL Network", 0xFF1C4F9C, listOf("nfl network"), listOf("redzone", "red zone")),
        LeagueNetwork("redzone", Sport.AMERICAN_FOOTBALL, "NFL RedZone", 0xFFA8322D, listOf("redzone", "red zone")),
        LeagueNetwork("nbatv", Sport.BASKETBALL, "NBA TV", 0xFF8A3B1F, listOf("nba tv"), listOf("canada")),
        LeagueNetwork("nbatvca", Sport.BASKETBALL, "NBA TV Canada", 0xFF5A3A8F, listOf("nba tv canada")),
        LeagueNetwork("mlb", Sport.BASEBALL, "MLB Network", 0xFF1D6B5A, listOf("mlb network"), listOf("strike zone")),
        LeagueNetwork("strikezone", Sport.BASEBALL, "MLB Strike Zone", 0xFF4B5870, listOf("strike zone")),
        LeagueNetwork("nhl", Sport.HOCKEY, "NHL Network", 0xFF2F5D8A, listOf("nhl network")),
        LeagueNetwork("golf", Sport.GOLF, "Golf Channel", 0xFF2E7D4F, listOf("golf channel")),
        LeagueNetwork("tennis", Sport.TENNIS, "Tennis Channel", 0xFF7A8A22, listOf("tennis channel")),
        LeagueNetwork("laliga", Sport.FOOTBALL, "LaLiga TV", 0xFFB5372E, listOf("laliga tv", "la liga tv")),
        LeagueNetwork("ligue1", Sport.FOOTBALL, "Ligue 1+", 0xFF2A3F8F, listOf("ligue 1 plus"))
    )

    /** Names that are a replay or an archive of the channel, not the channel. */
    private val NOT_THE_CHANNEL = listOf("replay", "replays", "24 7", "classic", "vault", "encore", "highlights")

    /** Which of [channels] are each network, by name only. */
    fun find(channels: List<LiveChannel>): Map<String, List<LiveChannel>> {
        val out = LinkedHashMap<String, MutableList<LiveChannel>>()
        for (ch in channels) {
            if (SportsMatcher.isBanner(ch.name)) continue
            val n = SportsCatalog.norm(ch.name.replace("+", " plus "))
            fun has(w: String) = SportsCatalog.hasWord(n, w)
            for (net in all) if (net.words.any(::has) && net.not.none(::has) && NOT_THE_CHANNEL.none(::has)) out.getOrPut(net.id) { ArrayList() } += ch
        }
        return out
    }

    /** Every network. The channel you picked leads; otherwise your region and groups first, then the better picture. */
    fun tiles(found: Map<String, List<LiveChannel>>, settings: SportsSettings, byKey: (String) -> LiveChannel?): List<NetworkTile> {
        val rank = SportsMatcher.preferenceRank(settings)
        return all.map { net ->
            var list = found[net.id].orEmpty()
            if (settings.channelRegion.isNotBlank()) list = list.filter { ChannelRegions.includes(it, settings.channelRegion) }.ifEmpty { list }
            val sorted = list.sortedWith(compareByDescending<LiveChannel> { rank(it) }.thenByDescending { SportsMatcher.qualityRank(SportsMatcher.nameQuality(it.name)) })
            val pick = settings.leagueNetworkChannels[net.id]?.let(byKey)
            val lead = pick ?: sorted.firstOrNull()
            NetworkTile(net, lead, sorted.filter { it.key != lead?.key }, pick != null)
        }
    }
}

// ------------------------------------------------------------------ college rankings

/** Team id -> rank (1..25), by league id. */
typealias TeamRankings = Map<String, Map<String, Int>>

/** The college leagues with a Top 25, which can be followed by their ranked teams only. */
object SportsRankings {
    private const val FOOTBALL = "football/college-football"
    private const val MEN = "basketball/mens-college-basketball"
    private const val WOMEN = "basketball/womens-college-basketball"
    private const val VOLLEYBALL_WOMEN = "volleyball/womens-college-volleyball"
    private const val VOLLEYBALL_MEN = "volleyball/mens-college-volleyball"
    private const val BASEBALL = "baseball/college-baseball"
    val LEAGUES: Set<String> = setOf(FOOTBALL, MEN, WOMEN, VOLLEYBALL_WOMEN, VOLLEYBALL_MEN, BASEBALL)

    fun isRankedLeague(leagueId: String): Boolean = leagueId in LEAGUES

    /** A game of a league you follow; with Top 25 only, one of its teams is ranked. */
    fun followedLeagueGame(ev: SportsEvent, follows: SportsFollows, rankings: TeamRankings): Boolean {
        if (ev.leagueId !in follows.leagues && ev.leagueId !in follows.pins) return false
        if (!follows.isTop25Only(ev.leagueId)) return true
        val ranks = rankings[ev.leagueId] ?: return false
        return ev.sides.any { it.team.id in ranks }
    }

    /** The league's own poll out of the feed's answer, leaving out tournament seedings and other seasons. */
    fun parse(raw: String, leagueId: String): Map<String, Int>? {
        val root = runCatching { jsonObjectOf(raw) }.getOrNull() ?: return null
        fun year(o: JsonObject?) = o?.int("year", 0)?.takeIf { it > 0 }
        val wanted = year(root.obj("requestedSeason")) ?: year(root.obj("season"))
        return root.arr("rankings").objs().mapNotNull { poll ->
            val name = "${poll.str("name")} ${poll.str("shortName")}".trim()
            val type = poll.str("type")
            if (type.equals("tournament", true) || name.contains("seeding", true)) return@mapNotNull null
            val y = year(poll.obj("season"))
            if (wanted != null && y != null && y != wanted) return@mapNotNull null
            val order = order(leagueId, type.lowercase(), name.lowercase()) ?: return@mapNotNull null
            val ranks = HashMap<String, Int>()
            for (r in poll.arr("ranks").objs()) {
                val at = r.int("current", 0)
                val id = r.obj("team")?.strOrNull("id") ?: continue
                if (at in 1..25 && id !in ranks) ranks[id] = at
            }
            if (ranks.isEmpty()) null else order to ranks
        }.minByOrNull { it.first }?.second
    }

    private fun order(leagueId: String, t: String, n: String): Int? {
        val ap = t == "ap" || Regex("""\bap\b""").containsMatchIn(n)
        val avca = t == "ap" || n.contains("avca")
        val men = Regex("""\bmen'?s?\b""").containsMatchIn(n)
        return when (leagueId) {
            FOOTBALL -> if (t == "cfp" || n.contains("playoff committee") || n.contains("cfp rankings")) 0 else if (ap) 1 else null
            MEN -> if (ap) 0 else if (t == "usa" || n.contains("coaches")) 1 else null
            WOMEN -> if (ap) 0 else null
            VOLLEYBALL_WOMEN -> if (avca && !men) 0 else null
            VOLLEYBALL_MEN -> if (avca && men) 0 else null
            BASEBALL -> if (t == "d1baseballpoll" || n.contains("d1baseball")) 0 else null
            else -> null
        }
    }

    fun encode(ranks: Map<String, Int>): String = buildJsonObject { ranks.forEach { (id, at) -> put(id, at) } }.toString()
    fun decode(raw: String): Map<String, Int> = jsonObjectOf(raw).let { o -> o.keys.associateWith { o.int(it) }.filterValues { it in 1..25 } }
}

// ------------------------------------------------------------------ the live table

/** [move]: places up (+) or down (-) from the table before today's games. [score]: this team's game on now, its goals first. */
data class LiveTableRow(val row: StandingsRow, val pos: Int, val move: Int, val played: Int, val goalDiff: Int, val points: Int, val score: String?, val mine: Boolean, val zone: StandingsZone?)

/** The table as it would be if every game on now ended as it stands. Only for points tables (3 for a win, 1 for a draw). */
object SportsLiveTable {
    fun supports(sport: Sport?, table: Standings?): Boolean = sport == Sport.FOOTBALL && table?.kind == StandingsKind.TABLE

    fun build(table: Standings, events: List<SportsEvent>, watching: SportsEvent): List<LiveTableRow>? {
        val sides = watching.sides
        if (sides.size != 2) return null
        fun norm(s: String) = SportsCatalog.norm(s).trim()
        fun rowFor(rows: List<StandingsRow>, t: TeamInfo) = rows.firstOrNull { it.id == t.id }
            ?: rows.firstOrNull { r -> norm(r.name).let { it.isNotEmpty() && (it == norm(t.name) || it == norm(t.fullName)) } || norm(r.shortName) == norm(t.name) }
        val group = table.groups.firstOrNull { g -> sides.all { rowFor(g.rows, it.team) != null } }
            ?: table.groups.firstOrNull { g -> sides.any { rowFor(g.rows, it.team) != null } } ?: return null
        val mine = sides.mapNotNull { rowFor(group.rows, it.team)?.id }.toSet()

        class Line(val row: StandingsRow, var p: Int, var w: Int, var gd: Int, var gf: Int, var pts: Int, var score: String? = null)
        val lines = group.rows.map { r ->
            fun v(vararg k: String): Int = k.firstNotNullOfOrNull { r.values[it]?.trim()?.removePrefix("+")?.toDoubleOrNull()?.toInt() } ?: 0
            Line(r, v("gamesPlayed"), v("wins"), v("pointDifferential", "differential"), v("pointsFor", "goalsFor"), v("points"))
        }
        val byId = lines.associateBy { it.row.id }
        // The game you're on first: it can be fresher than the league's list. Finished games are the table's own business.
        val live = (listOf(watching) + events.filter { it.leagueId == watching.leagueId && it.id != watching.id })
            .filter { it.state == GameState.LIVE && it.hasScore && it.home != null && it.away != null }
        var counted = false
        for (ev in live) {
            val hs = ev.home?.score?.toDoubleOrNull()?.toInt() ?: continue
            val aws = ev.away?.score?.toDoubleOrNull()?.toInt() ?: continue
            fun add(t: TeamInfo, us: Int, them: Int) {
                val l = rowFor(group.rows, t)?.let { byId[it.id] } ?: return
                counted = true
                l.p += 1; l.gd += us - them; l.gf += us
                if (us > them) { l.w += 1; l.pts += 3 } else if (us == them) l.pts += 1
                l.score = "$us-$them"
            }
            add(ev.home.team, hs, aws)
            add(ev.away.team, aws, hs)
        }
        return lines.sortedWith(compareByDescending<Line> { it.pts }.thenByDescending { it.gd }.thenByDescending { it.gf }.thenByDescending { it.w }.thenBy { it.row.pos })
            .mapIndexed { i, l ->
                LiveTableRow(l.row, i + 1, if (counted) l.row.pos - (i + 1) else 0, l.p, l.gd, l.pts, l.score, l.row.id in mine, group.rows.firstOrNull { it.pos == i + 1 }?.zone)
            }
    }
}

// ------------------------------------------------------------------ held-back scores

/**
 * Streams run behind the live scores, so a goal could show before it happened on screen. Each change
 * to a game is kept with the time it came in, and the app shows the version from a while ago.
 */
internal class SportsScoreDelay {
    private class Snap(val at: Long, val ev: SportsEvent)
    private data class Live(
        val state: GameState, val status: String?, val away: Side?, val home: Side?, val situation: String?, val progress: Float?, val standings: List<Standing>
    )

    private fun live(ev: SportsEvent) = Live(ev.state, ev.status, ev.away, ev.home, ev.situation, ev.progress, ev.standings)
    private val history = HashMap<String, ArrayDeque<Snap>>()

    /** When the next held-back change is due, if one is waiting. */
    val nextAt = MutableStateFlow<Long?>(null)

    /** Called from one place at a time. A game seen for the first time shows as it is. */
    fun apply(raw: List<SportsEvent>, delayMs: Long, now: Long): List<SportsEvent> {
        if (delayMs <= 0) { history.clear(); nextAt.value = null; return raw }
        val seen = HashSet<String>()
        var next: Long? = null
        val out = raw.map { ev ->
            if (!tracked(ev, now)) return@map ev
            seen += ev.id
            val list = history.getOrPut(ev.id) { ArrayDeque() }
            if (list.isEmpty() || live(list.last().ev) != live(ev)) list.addLast(Snap(now, ev))
            while (list.size > 1 && list[1].at <= now - delayMs) list.removeFirst()
            list.getOrNull(1)?.let { next = minOf(next ?: Long.MAX_VALUE, it.at + delayMs) }
            val s = list.first().ev
            if (live(s) == live(ev)) ev
            else ev.copy(state = s.state, status = s.status, away = s.away, home = s.home, situation = s.situation, progress = s.progress, standings = s.standings)
        }
        history.keys.retainAll(seen)
        nextAt.value = next
        return out
    }

    private fun tracked(ev: SportsEvent, now: Long): Boolean = when (ev.state) {
        GameState.LIVE -> true
        GameState.PRE -> ev.startMs <= now + 30 * 60_000L
        GameState.POST -> ev.startMs >= now - 12 * 3_600_000L
        GameState.OFF -> false
    }

    companion object {
        /** The choices, in seconds. */
        val CHOICES = listOf(0, 15, 30, 60, 120, 180, 300)
    }
}

/** Scoring plays the score on screen has reached: a play past it waits. */
fun playsUpTo(plays: List<ScoringPlay>, ev: SportsEvent): List<ScoringPlay> {
    if (ev.state == GameState.PRE) return emptyList()
    val away = ev.away?.score?.toDoubleOrNull() ?: return plays
    val home = ev.home?.score?.toDoubleOrNull() ?: return plays
    return plays.filter { p -> (p.awayScore?.toDoubleOrNull() ?: 0.0) <= away && (p.homeScore?.toDoubleOrNull() ?: 0.0) <= home }
}

/** Games pinned to the corner while you watch, oldest first. A new start of the app clears them. */
object SportsPins {
    const val MAX = 3
    val ids = MutableStateFlow<List<String>>(emptyList())

    /** True when it's pinned now. A fourth pin takes the oldest one's place. */
    fun toggle(id: String): Boolean {
        val on = id !in ids.value
        ids.value = if (on) (ids.value + id).takeLast(MAX) else ids.value - id
        return on
    }
}
