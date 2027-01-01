package com.nuvio.app.remote

import android.graphics.Bitmap
import com.nuvio.one.link.Fact
import com.nuvio.one.link.Game
import com.nuvio.one.link.GameInfo
import com.nuvio.one.link.Moment
import com.nuvio.one.link.Rank
import com.nuvio.one.link.Stat
import com.nuvio.app.livetv.sports.GameState
import com.nuvio.app.livetv.sports.Sport
import com.nuvio.app.livetv.sports.SportsCatalog
import com.nuvio.app.livetv.sports.SportsEvent
import com.nuvio.app.livetv.sports.SportsFollows
import com.nuvio.app.livetv.sports.SportsLiveTable
import com.nuvio.app.livetv.sports.SportsRepository
import com.nuvio.app.livetv.sports.StandingsKind
import com.nuvio.app.livetv.sports.StandingsRow
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.withTimeoutOrNull

/** Games as a watch gets them. No address is in it: a crest is asked for by its team, and [crest] finds the picture here. */
internal class GamesForWatch(private val repo: SportsRepository) {
    private fun sport(ev: SportsEvent) = SportsCatalog.league(ev.leagueId)?.sport ?: Sport.OTHER
    /** The two sides in the order people say them. */
    private fun sides(ev: SportsEvent) = ev.ordered(sport(ev))
    fun mine(ev: SportsEvent, f: SportsFollows = repo.follows.value) = ev.leagueId in f.leagues || ev.word != null || ev.sides.any { f.followsTeam(ev.leagueId, it.team.id) }
    fun tracked(ev: SportsEvent, f: SportsFollows = repo.follows.value) = mine(ev, f) || f.alertGames.any { it.eventId == ev.id } || f.reminders.any { it.eventId == ev.id }

    fun game(ev: SportsEvent, channel: String): Game {
        val f = repo.follows.value; val shows = ev.state != GameState.PRE
        return Game(
            ev.id, SportsCatalog.league(ev.leagueId)?.name ?: ev.subtitle.orEmpty(), sport(ev).name.lowercase(),
            when (ev.state) { GameState.LIVE -> "live"; GameState.PRE -> "pre"; else -> "post" },
            sides(ev).map { s ->
                com.nuvio.one.link.Side(
                    s.team.name, if (shows) s.score.orEmpty() else "", "crest:${s.team.key}", s.team.color?.let { "#" + (it and 0xffffff).toString(16).padStart(6, '0') }.orEmpty(),
                    s.team.abbr.ifBlank { s.team.name.take(3).uppercase() }
                )
            },
            ev.title, if (ev.hasTime) ev.startMs else 0, if (shows) ev.status.orEmpty() else "", ev.progress ?: 0f, mine(ev, f), channel,
            f.reminders.any { it.eventId == ev.id }, repo.isReminded(ev) && repo.switchesFor(ev), f.alertGames.any { it.eventId == ev.id }
        )
    }

    /** What is worth a place on a watch: everything that is on, the rest of today, and what ended since yesterday. */
    fun list(channel: (SportsEvent) -> String, now: Long = System.currentTimeMillis()): List<Game> {
        val f = repo.follows.value; val all = repo.events.value.filter { it.state != GameState.OFF }
        val own = all.filter { tracked(it, f) }
        val soon = own.filter { it.state == GameState.PRE && it.startMs > now - 3 * HOUR && it.startMs < now + 7 * 24 * HOUR }.sortedBy { it.startMs }.take(20)
        val live = all.filter { it.state == GameState.LIVE }.sortedBy { !tracked(it, f) }.take(45)
        val later = all.filter { it.state == GameState.PRE && it.hasTime && it.startMs > now - HOUR && it.startMs < now + 24 * HOUR }.sortedBy { it.startMs }.take(25)
        val done = all.filter { it.state == GameState.POST && it.startMs > now - 30 * HOUR }.sortedWith(compareBy({ !tracked(it, f) }, { -it.startMs })).take(20)
        return (live + soon + later + done).distinctBy { it.id }.map { game(it, channel(it)) }
    }

    suspend fun info(ev: SportsEvent): GameInfo {
        val two = sides(ev); val homeFirst = two.firstOrNull() == ev.home
        fun side(home: Boolean?) = if (home == null) -1 else if (home == homeFirst) 0 else 1
        val extras = withTimeoutOrNull(9_000) { runCatching { repo.gameExtras(ev) }.getOrNull() }
        var events = extras?.moments.orEmpty().asReversed().map { m -> Moment(m.kind.name.lowercase().let { if (it in KINDS) it else "other" }, m.clock, m.title, listOfNotNull(m.how, m.other).filter { it.isNotBlank() }.joinToString(", "), side(m.home)) }
        if (events.isEmpty() && ev.state != GameState.PRE) events = withTimeoutOrNull(6_000) { runCatching { repo.scoringPlays(ev) }.getOrNull() }.orEmpty().takeLast(12).asReversed()
            .map { p -> Moment("play", p.clock, p.text, "", two.indexOfFirst { it.team.abbr == p.teamAbbr }) }
        val stats = extras?.stats.orEmpty().take(6).map { s ->
            val a = if (homeFirst) s.home else s.away; val b = if (homeFirst) s.away else s.home; val x = if (homeFirst) s.homeValue else s.awayValue; val y = if (homeFirst) s.awayValue else s.homeValue
            Stat(s.label, a, b, if (x == null || y == null || x < 0 || y < 0 || x + y <= 0) -1f else (x / (x + y)).toFloat())
        }
        val league = SportsCatalog.league(ev.leagueId); val teams = two.map { it.team.id }.toSet()
        val table = if (league == null || !repo.mayHaveTable(league)) null else withTimeoutOrNull(9_000) { runCatching { repo.standings(ev.leagueId) }.getOrNull() }
        val groups = table?.groups.orEmpty().filter { g -> g.rows.any { it.id in teams } }
        fun column(vararg names: String) = table?.columns?.firstOrNull { it.label.uppercase() in names }
        val points = column("PTS") ?: column("W"); val played = column("P", "GP", "PL", "MP", "GD")?.takeIf { it.label.uppercase() != "GD" }
        fun StandingsRow.rank(pos: Int, played: String, points: String) = Rank("$pos", shortName.ifBlank { name }, "crest:${ev.leagueId}:$id", color?.let { "#" + (it and 0xffffff).toString(16).padStart(6, '0') }.orEmpty(), played, points, id in teams)
        val all = groups.flatMap { it.rows }
        val now = if (table == null || groups.isEmpty() || ev.state != GameState.LIVE || league?.sport != Sport.FOOTBALL || table.kind != StandingsKind.TABLE) null else runCatching { SportsLiveTable.build(table, repo.events.value, ev)?.map { r -> r.row.rank(r.pos, "${r.played}", "${r.points}") } }.getOrNull()
        return GameInfo(
            ev.id, events.take(40), stats, extras?.form.orEmpty().take(2).map { Fact(it.team, it.results.takeLast(5).joinToString(" ")) },
            if (groups.isEmpty()) "" else if (table?.groups?.size == 1) league?.name.orEmpty() else groups.first().name,
            (now ?: all.map { r -> r.rank(r.pos, played?.let { r.values[it.key] }.orEmpty(), points?.let { r.values[it.key] }.orEmpty()) }).take(48),
            points?.label.orEmpty(), now != null
        )
    }

    /** The address of a crest that was asked for as "crest:league:team". */
    fun crest(id: String): String? {
        val key = id.removePrefix("crest:"); val team = key.substringAfterLast(':'); val league = key.substringBeforeLast(':')
        return (repo.events.value.asSequence() + repo.known.value.asSequence()).flatMap { it.sides }.firstOrNull { it.team.key == key && !it.team.logo.isNullOrBlank() }?.team?.logo
            ?: repo.follows.value.teams.firstOrNull { it.key == key }?.logo?.takeIf { it.isNotBlank() }
            ?: repo.standings.value[league]?.groups?.asSequence()?.flatMap { it.rows }?.firstOrNull { it.id == team }?.logo?.takeIf { it.isNotBlank() }
    }

    /** Saying the same thing twice changes nothing: the watch tells the phone and the TV both. */
    fun change(ev: SportsEvent, act: String) {
        when (act) {
            "remind", "unremind" -> if (repo.isReminded(ev) == (act == "unremind")) repo.toggleReminder(ev)
            "switch", "unswitch" -> if (act == "switch" || repo.isReminded(ev)) repo.setAutoSwitch(ev, act == "switch")
            "alert", "unalert" -> if (repo.follows.value.alertGames.any { it.eventId == ev.id } == (act == "unalert")) repo.toggleGameAlerts(ev)
        }
    }

    companion object {
        private const val HOUR = 3_600_000L
        private val KINDS = setOf("goal", "yellow", "red", "sub", "break")
    }
}

/** A crest small enough to send, see-through where it is. */
internal fun crestPng(full: Bitmap, px: Int): ByteArray {
    val k = minOf(1f, px.toFloat() / maxOf(full.width, full.height))
    val small = if (k >= 1f) full else Bitmap.createScaledBitmap(full, (full.width * k).toInt().coerceAtLeast(1), (full.height * k).toInt().coerceAtLeast(1), true)
    return ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}
