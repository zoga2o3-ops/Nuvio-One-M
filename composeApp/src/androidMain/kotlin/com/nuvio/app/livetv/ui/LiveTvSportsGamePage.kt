package com.nuvio.app.livetv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.hub.*
import com.nuvio.app.livetv.model.EpgProgram
import com.nuvio.app.livetv.sports.*
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A game's plays, numbers, table and videos, asked again while it's on. */
@Stable
internal class GameDetails {
    var ready by mutableStateOf(false)
    var plays by mutableStateOf<List<ScoringPlay>>(emptyList())
    var extras by mutableStateOf(GameExtras())
    var videos by mutableStateOf<List<SportsVideo>?>(null)
}

@Composable
internal fun rememberGameDetails(repo: SportsRepository, ev: SportsEvent): GameDetails {
    val d = remember(ev.id) { GameDetails() }
    val now by rememberUpdatedState(ev)
    LaunchedEffect(ev.id, ev.state, ev.away?.score, ev.home?.score) {
        while (true) {
            runCatching { repo.scoringPlays(now) }.onSuccess { d.plays = it }
            runCatching { repo.gameExtras(now) }.getOrNull()?.let { d.extras = it }
            d.ready = true
            if (now.state != GameState.LIVE) break
            delay(30_000)
        }
    }
    LaunchedEffect(ev.id, ev.state) { if (ev.state == GameState.POST) d.videos = runCatching { repo.highlights(now) }.getOrDefault(emptyList()) }
    LaunchedEffect(ev.leagueId) { if (ev.home != null) runCatching { repo.standings(ev.leagueId) } }
    return d
}

@Composable
internal fun GamePage(v: SportsView, ev: SportsEvent, onBack: () -> Unit, onOther: (SportsEvent) -> Unit) {
    val league = SportsCatalog.league(ev.leagueId)
    val d = rememberGameDetails(v.repo, ev)
    val matches = v.matches[ev.id].orEmpty()
    val watching = v.host.playing != null && matches.any { it.channel.key == v.host.playing }
    HubScreen(league?.name ?: say(Res.string.live_tv_ui_game), onBack, actions = { HideScores(v) }) {
        val strip: @Composable () -> Unit = { OtherGames(v, ev, onOther) }
        val top: @Composable () -> Unit = { Scoreboard(v, ev, d.extras); GameButtons(v, ev, matches, watching); YourChannels(v, ev, matches) }
        val details: @Composable () -> Unit = {
            if (ev.state == GameState.POST) Videos(v, ev, d.videos)
            GameTabs(v, ev, d)
        }
        if (v.wide) Row(Modifier.weight(1f).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(.46f)) {
                if (watching) GameVideo(v, ev, Modifier.padding(bottom = 10.dp))
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = SportsEnd)) { if (!watching) strip(); top() }
            }
            Column(Modifier.weight(.54f).verticalScroll(rememberScrollState()).padding(bottom = SportsEnd)) { details() }
        } else {
            // The video stays put and the page scrolls under it.
            if (watching) GameVideo(v, ev, Modifier.padding(horizontal = 12.dp).padding(bottom = 8.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = SportsEnd)) { if (!watching) strip(); top(); details() }
        }
    }
}

/** The page's video with the score over it. */
@Composable
internal fun GameVideo(v: SportsView, ev: SportsEvent, modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth()) {
    v.host.video(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)))
    val sides = ev.ordered(SportsCatalog.league(ev.leagueId)?.sport ?: Sport.OTHER)
    if (sides.size == 2 && ev.hasScore && !v.hide) Row(
        Modifier.padding(8.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xB3000000)).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        TeamLogo(sides[0].team.logo, sides[0].team.abbr, 18.dp)
        HubText("${sides[0].score} - ${sides[1].score}", size = 13, weight = FontWeight.Bold, color = Color.White)
        TeamLogo(sides[1].team.logo, sides[1].team.abbr, 18.dp)
        ev.status?.let { HubText(it, size = 12, color = Color(0xCCFFFFFF), maxLines = 1) }
    }
}

@Composable
private fun OtherGames(v: SportsView, ev: SportsEvent, onOther: (SportsEvent) -> Unit) {
    val events by v.repo.events.collectAsStateWithLifecycle()
    val near = remember(events, ev.id) {
        val day = 14 * 3_600_000L
        (listOf(ev) + events.filter { it.id != ev.id && (it.state == GameState.LIVE || it.leagueId == ev.leagueId && kotlin.math.abs(it.startMs - ev.startMs) < day) }
            .sortedWith(compareBy({ it.leagueId != ev.leagueId }, { it.state != GameState.LIVE }, { it.startMs }))).take(14)
    }
    if (near.size > 1) LazyRow(Modifier.padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(near, key = { it.id }) { g ->
            val s = g.ordered(SportsCatalog.league(g.leagueId)?.sport ?: Sport.OTHER)
            val on = g.id == ev.id
            Column(
                Modifier.widthIn(max = 168.dp).clip(RoundedCornerShape(12.dp)).background(if (on) Hub.text else Hub.raised).clickable(role = Role.Tab) { onOther(g) }.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                val name = if (s.size != 2) g.title else "${s[0].team.abbr} ${if (g.hasScore && !v.hide) "${s[0].score}-${s[1].score}" else "v"} ${s[1].team.abbr}"
                HubText(name, size = 13, weight = FontWeight.Bold, color = if (on) Hub.page else Hub.text, maxLines = 1)
                HubText(gameTime(v, g), size = 11, color = if (on) Hub.page.copy(alpha = .7f) else Hub.muted, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Scoreboard(v: SportsView, ev: SportsEvent, x: GameExtras) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    val league = SportsCatalog.league(ev.leagueId)
    val sides = ev.ordered(league?.sport ?: Sport.OTHER)
    if (sides.size != 2) GameArt(v, ev, Modifier.fillMaxWidth(), big = true, corner = 18.dp)
    else Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).teamHalves(teamShade(sides[0].team), teamShade(sides[1].team)).padding(horizontal = 6.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BoardSide(v, sides[0], Modifier.weight(1f))
        Column(Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0x8C000000)).padding(horizontal = 12.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val now = System.currentTimeMillis()
            val today = ev.startMs in v.repo.dayStart(0) until v.repo.dayStart(1)
            val big = when {
                ev.hasScore && !v.hide -> "${sides[0].score} - ${sides[1].score}"
                ev.state == GameState.PRE && ev.hasTime -> v.clock.format(Date(ev.startMs))
                else -> "v"
            }
            HubText(big, size = 30, weight = FontWeight.Black, color = Color.White, maxLines = 1, lineHeight = 1.1f)
            val small = when {
                ev.state != GameState.PRE -> gameTime(v, ev)
                today && ev.hasTime && ev.startMs > now -> until(ev.startMs - now)
                else -> remember { SimpleDateFormat("EEE d MMM", Locale.getDefault()) }.format(Date(ev.startMs))
            }
            HubText(small, size = 12, weight = FontWeight.SemiBold, color = if (ev.state == GameState.LIVE) Color(0xFFFF8A82) else Color(0xD9FFFFFF), maxLines = 1)
        }
        BoardSide(v, sides[1], Modifier.weight(1f))
    }
    val about = listOfNotNull(ev.note, ev.subtitle, x.venue).filter { it.isNotBlank() }.distinct().joinToString(", ")
    if (about.isNotEmpty()) HubText(about, Modifier.padding(top = 8.dp), 13, color = Hub.muted, align = TextAlign.Center, maxLines = 2)
    ev.situation?.takeIf { !v.hide && ev.state == GameState.LIVE }?.let { HubText(it, size = 13, weight = FontWeight.SemiBold, align = TextAlign.Center) }
}

@Composable
private fun until(ms: Long): String {
    val m = ((ms + 59_999) / 60_000).toInt()
    return if (m < 60) say(Res.string.spt_in_minutes, m) else say(Res.string.spt_in_hours, m / 60, m % 60)
}

@Composable
private fun BoardSide(v: SportsView, s: Side, modifier: Modifier) = Column(
    modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { v.sheet(SportsSheet.Team(s.team)) }.padding(4.dp),
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)
) {
    TeamLogo(s.team.logo, s.team.abbr.ifBlank { s.team.name }, 56.dp)
    HubText(s.team.name, size = 14, weight = FontWeight.Bold, color = Color.White, align = TextAlign.Center, maxLines = 2, lineHeight = 1.15f)
    s.record?.takeIf { !v.hide }?.let { HubText(it, size = 11, color = Color(0xCCFFFFFF), maxLines = 1) }
}

@Composable
private fun GameButtons(v: SportsView, ev: SportsEvent, matches: List<ChannelMatch>, watching: Boolean) {
    val best = matches.firstOrNull()?.channel
    val sports = say(Res.string.yt_tab_sports)
    val reminded = v.repo.isReminded(ev)
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when {
            watching -> HubButton(say(Res.string.live_tv_ui_full_screen), Modifier.fillMaxWidth(), Icons.Rounded.Fullscreen, primary = true) { matches.firstOrNull { it.channel.key == v.host.playing }?.let { v.host.fullScreen(it.channel) } }
            ev.state == GameState.LIVE && best != null -> HubButton(say(Res.string.live_tv_ui_watch), Modifier.fillMaxWidth(), Icons.Rounded.PlayArrow, primary = true) { v.host.watch(best) }
            ev.state == GameState.PRE -> HubButton(say(if (reminded) Res.string.live_tv_ui_reminded else Res.string.live_tv_ui_remind_me), Modifier.fillMaxWidth(), Icons.Rounded.Notifications, primary = !reminded) { v.toggleReminder(ev, sports) }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val ahead = ev.state != GameState.POST && ev.state != GameState.OFF
            if (ev.state == GameState.PRE) {
                val on = v.repo.switchesFor(ev)
                RoundAction(Icons.Rounded.SwapHoriz, Res.string.spt_auto_switch, on) { if (!reminded) v.toggleReminder(ev, sports); v.repo.setAutoSwitch(ev, !on) }
            }
            if (ahead && ev.sides.size == 2) {
                val followed = v.repo.alertsFromFollows(ev, v.follows)
                val on = followed || v.follows.alertGames.any { it.eventId == ev.id }
                val why = say(Res.string.spt_alerts_followed)
                RoundAction(Icons.Rounded.NotificationsActive, Res.string.live_tv_ui_score_alerts, on) {
                    if (followed) Hub.say(why) else { if (!on) v.host.askNotifications(); v.repo.toggleGameAlerts(ev) }
                }
            }
            if (ahead && best != null) RoundAction(Icons.Rounded.FiberManualRecord, Res.string.live_tv_ui_record, false) { v.sheet(SportsSheet.Record(ev)) }
            if (ev.state == GameState.LIVE && ev.sides.size == 2) {
                val pins by SportsPins.ids.collectAsStateWithLifecycle()
                val pinned = say(Res.string.spt_pinned)
                RoundAction(Icons.Rounded.PushPin, Res.string.spt_pin_score, ev.id in pins) { if (SportsPins.toggle(ev.id)) Hub.say(pinned) }
            }
            if (ahead && best != null) RoundAction(Icons.Rounded.GridView, Res.string.live_tv_ui_multiview, false) { v.host.multiview(best) }
            RoundAction(Icons.Rounded.StarBorder, Res.string.spt_follow_one, isMineEvent(ev, v.follows)) { v.sheet(SportsSheet.FollowFrom(ev)) }
        }
    }
}

@Composable
private fun RoundAction(icon: ImageVector, name: StringResource, on: Boolean, onClick: () -> Unit) = Column(
    Modifier.width(82.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick).padding(vertical = 4.dp),
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)
) {
    Box(Modifier.size(46.dp).clip(CircleShape).background(if (on) Hub.text else Hub.card), contentAlignment = Alignment.Center) { HubIcon(icon, if (on) Hub.page else Hub.text) }
    HubText(say(name), size = 11, color = if (on) Hub.text else Hub.muted, align = TextAlign.Center, maxLines = 2, lineHeight = 1.15f)
}

// ------------------------------------------------------------------ where to watch

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun YourChannels(v: SportsView, ev: SportsEvent, all: List<ChannelMatch>) {
    val over = ev.state == GameState.POST
    val region = v.settings.channelRegion
    var others by remember(ev.id) { mutableStateOf(false) }
    val near = remember(all, region) { if (region.isBlank()) all else all.filter { it.score >= 150 || ChannelRegions.includes(it.channel, region) } }
    val far = all.size - near.size
    // When a finished game can still be started over, those come first.
    val shown = (if (others || near.isEmpty()) all else near).let { l -> if (over) l.sortedByDescending { it.catchup } else l }
    val groups = remember(shown, v.host.playing) { SportsMatcher.groupCopies(shown, v.host.playing) }
    var more by remember(ev.id) { mutableStateOf(false) }
    val now by produceState(emptyMap<String, EpgProgram>(), groups) { value = v.repo.nowOn(groups.take(12).map { it.first().channel.key }) }

    Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        HubText(say(if (over) Res.string.live_tv_ui_your_channels else Res.string.live_tv_ui_watch_on_your_channels), Modifier.weight(1f), 17, FontWeight.Bold)
        TextLink(ChannelRegions.shortName(region), Icons.Rounded.Public) { v.sheet(SportsSheet.Region) }
    }
    if (!v.host.hasChannels) {
        HubText(say(Res.string.live_tv_ui_add_a_playlist_to_watch_games_you_can_still_see_scores_and_t), Modifier.padding(vertical = 6.dp), 14, color = Hub.muted)
        HubButton(say(Res.string.live_tv_ui_add_a_playlist), icon = Icons.Rounded.Add) { v.host.addPlaylist() }
        return
    }
    if (groups.isEmpty()) {
        val looking by v.repo.matching.collectAsStateWithLifecycle()
        HubText(say(if (looking) Res.string.spt_looking else Res.string.spt_no_channel), Modifier.padding(vertical = 6.dp), 14, color = Hub.muted)
    } else Column(Modifier.clip(RoundedCornerShape(16.dp)).background(Hub.raised)) {
        (if (more) groups else groups.take(if (over) 2 else 4)).forEach { copies ->
            val m = copies.first()
            val c = m.channel
            val on = v.host.playing == c.key
            val sheet = { v.sheet(SportsSheet.Channel(ev, m, copies)) }
            Row(
                Modifier.fillMaxWidth().background(if (on) Hub.text.copy(alpha = .12f) else Color.Transparent)
                    .combinedClickable(role = Role.Button, onLongClick = sheet) { val p = m.program; if (over && m.catchup && p != null) v.host.replay(c, p) else v.host.watch(c) }
                    .heightIn(min = 62.dp).padding(start = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                ChannelMark(c, 42.dp)
                Column(Modifier.weight(1f).padding(vertical = 7.dp)) {
                    HubText(c.name, weight = FontWeight.SemiBold, maxLines = 1)
                    val how = when {
                        over && m.catchup -> say(Res.string.ltv_from_the_start)
                        !over && m.sure && ev.state == GameState.LIVE -> say(Res.string.spt_showing_now)
                        else -> now[c.key]?.displayTitle() ?: say(if (m.sure) Res.string.spt_will_show else Res.string.spt_may_show)
                    }
                    HubText(listOfNotNull(how, if (copies.size > 1) say(Res.string.spt_copies_count, copies.size) else null).joinToString(", "), size = 13, color = if (m.sure && ev.state == GameState.LIVE) Hub.good else Hub.muted, maxLines = 1)
                }
                m.quality?.let { HubText(it, size = 12, weight = FontWeight.Bold, color = Hub.muted) }
                if (v.host.connecting == c.key) Box(Modifier.size(48.dp), Alignment.Center) { Spinner() } else HubIconButton(Icons.Rounded.MoreVert, say(Res.string.ltv_more), onClick = sheet)
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextLink(say(Res.string.live_tv_ui_fix_channel), Icons.Rounded.Build) { v.sheet(SportsSheet.Fix(ev)) }
        if (!more && groups.size > (if (over) 2 else 4)) TextLink(say(Res.string.spt_show_all, groups.size)) { more = true }
        else if (!others && far > 0 && near.isNotEmpty()) TextLink(say(Res.string.spt_other_regions, far)) { others = true }
    }
}

@Composable
private fun Videos(v: SportsView, ev: SportsEvent, all: List<SportsVideo>?) {
    val clips = rememberClipPlayer(v.repo, v.host.playVideo)
    val s = v.settings
    if (!s.showHighlights && !s.showCondensed) return
    val list = all?.filter { if (it.kind == SportsVideo.Kind.CONDENSED) s.showCondensed else s.showHighlights }
    HubText(say(Res.string.live_tv_ui_highlights), Modifier.padding(top = 10.dp, bottom = 8.dp), 17, FontWeight.Bold)
    if (list == null) { Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { Spinner() }; return }
    if (list.isEmpty()) { HubText(say(Res.string.live_tv_ui_no_highlights_yet), size = 14, color = Hub.muted); return }
    var more by remember(ev.id) { mutableStateOf(false) }
    HubGroup(inSheet = true) {
        (if (more) list else list.take(4)).forEach { video ->
            val kind = say(when (video.kind) {
                SportsVideo.Kind.CONDENSED -> Res.string.live_tv_ui_condensed_game; SportsVideo.Kind.RECAP -> Res.string.live_tv_ui_recap; else -> Res.string.live_tv_ui_highlights
            })
            // A video's name often gives the result away.
            HubItem(if (v.hide) kind else video.title, sub = listOfNotNull(kind.takeIf { !v.hide }, video.shownSource.takeIf { it.isNotBlank() }, video.seconds?.let { "%d:%02d".format(it / 60, it % 60) }).joinToString(", "), icon = Icons.Rounded.PlayCircle, end = if (clips.opening == video.id) ({ Spinner() }) else null) {
                clips.play(video)
            }
        }
        if (!more && list.size > 4) HubItem(say(Res.string.spt_show_all, list.size)) { more = true }
    }
}

// ------------------------------------------------------------------ the tabs under a game

internal enum class GameTab(val title: StringResource) {
    OVERVIEW(Res.string.spt_overview), EVENTS(Res.string.spt_events), STATS(Res.string.live_tv_ui_stats), TABLE(Res.string.live_tv_ui_table), MEETINGS(Res.string.spt_head_to_head),
    PLAYERS(Res.string.spt_top_players), LINEUPS(Res.string.spt_lineups), CHANCE(Res.string.spt_win_chance), INFO(Res.string.spt_match_info)
}

/** Only the tabs there is something for. */
internal fun tabsOf(v: SportsView, ev: SportsEvent, d: GameDetails, table: Boolean): List<GameTab> {
    val x = d.extras
    if (ev.sides.size != 2) return listOf(GameTab.OVERVIEW)
    val open = !v.hide
    return GameTab.entries.filter {
        when (it) {
            GameTab.OVERVIEW -> true
            GameTab.EVENTS -> open && (x.moments.isNotEmpty() || d.plays.isNotEmpty())
            GameTab.STATS -> open && x.stats.isNotEmpty()
            GameTab.TABLE -> open && (table || x.table.isNotEmpty())
            GameTab.MEETINGS -> x.meetings.isNotEmpty() || x.form.isNotEmpty()
            GameTab.PLAYERS -> open && x.performers.isNotEmpty()
            GameTab.LINEUPS -> x.lineups.isNotEmpty()
            GameTab.CHANCE -> x.hasOdds && (open || ev.state == GameState.PRE)
            GameTab.INFO -> x.hasMatchInfo || ev.broadcasts.isNotEmpty()
        }
    }
}

@Composable
private fun GameTabs(v: SportsView, ev: SportsEvent, d: GameDetails) {
    val tables by v.repo.standings.collectAsStateWithLifecycle()
    val table = tables[ev.leagueId]
    val tabs = tabsOf(v, ev, d, table != null && ev.sides.any { table.find(it.team.id) != null })
    var picked by rememberSaveable(ev.id) { mutableStateOf(GameTab.OVERVIEW) }
    val at = if (picked in tabs) picked else GameTab.OVERVIEW
    if (tabs.size > 1) Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        tabs.forEach { t -> HubChip(say(t.title), t == at) { picked = t } }
    } else Spacer(Modifier.height(12.dp))
    if (!d.ready && ev.sides.size == 2) Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { Spinner() }
    else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { GameTabBody(v, ev, d, at, table) }
}

@Composable
internal fun GameTabBody(v: SportsView, ev: SportsEvent, d: GameDetails, tab: GameTab, table: Standings?) {
    val x = d.extras
    val plays = playsUpTo(d.plays, ev)
    when (tab) {
        GameTab.OVERVIEW -> Overview(v, ev, d, plays)
        GameTab.EVENTS -> if (x.moments.isNotEmpty()) Moments(ev, x.moments) else Plays(ev, plays.asReversed())
        GameTab.STATS -> Stats(ev, x.stats)
        GameTab.TABLE -> GameTable(v, ev, x, table)
        GameTab.MEETINGS -> Meetings(v, ev, x)
        GameTab.PLAYERS -> TopPlayers(v, ev, x)
        GameTab.LINEUPS -> Lineups(ev, x.lineups)
        GameTab.CHANCE -> WinChance(ev, x)
        GameTab.INFO -> HubGroup(inSheet = true) {
            listOf(
                Res.string.spt_venue to listOfNotNull(x.venue, x.city).joinToString(", "), Res.string.spt_weather to listOfNotNull(x.tempF?.let { temperature(it) }, x.conditions).joinToString(", "),
                Res.string.spt_referee to x.referee, Res.string.spt_attendance to x.attendance?.let { "%,d".format(it) }, Res.string.spt_shown_on to ev.broadcasts.joinToString(", ")
            ).forEach { (name, value) -> if (!value.isNullOrBlank()) HubItem(say(name), sub = value, onClick = null) }
        }
    }
}

private fun temperature(f: Int): String = if (Locale.getDefault().country in setOf("US", "PR", "BS", "BZ", "KY", "LR", "PW")) "$f°F" else "${Math.round((f - 32) / 1.8f)}°C"

@Composable
private fun Overview(v: SportsView, ev: SportsEvent, d: GameDetails, plays: List<ScoringPlay>) {
    val x = d.extras
    val open = !v.hide
    if (ev.sides.size != 2) {
        if (ev.standings.isNotEmpty() && open) HubGroup(inSheet = true) {
            ev.standings.forEach { s ->
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    HubText(s.pos, Modifier.widthIn(min = 28.dp), 14, FontWeight.Bold, Hub.muted, maxLines = 1)
                    HubText(s.name, Modifier.weight(1f), 15, FontWeight.SemiBold, maxLines = 2)
                    s.detail?.let { HubText(it, size = 14, color = Hub.muted, maxLines = 1) }
                }
            }
        }
        ev.about?.let { HubText(it, color = Hub.muted) }
        if (ev.about == null && (ev.standings.isEmpty() || !open)) HubText(listOfNotNull(ev.note, ev.subtitle).joinToString(", ").ifBlank { say(Res.string.spt_nothing_more) }, color = Hub.muted)
        return
    }
    val sides = ev.ordered(SportsCatalog.league(ev.leagueId)?.sport ?: Sport.OTHER)
    val periods = sides.maxOf { it.periods.size }
    if (open && periods > 1) Column(Modifier.clip(RoundedCornerShape(16.dp)).background(Hub.raised).padding(horizontal = 14.dp, vertical = 8.dp)) {
        sides.forEach { s ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                TeamLogo(s.team.logo, s.team.abbr, 22.dp)
                HubText(s.team.abbr.ifBlank { s.team.name }, Modifier.weight(1f).padding(start = 8.dp), 14, FontWeight.SemiBold, maxLines = 1)
                // Extra innings: the last nine that fit.
                (0 until periods).toList().takeLast(9).forEach { i -> HubText(s.periods.getOrNull(i).orEmpty(), Modifier.width(24.dp), 13, color = Hub.muted, align = TextAlign.End, maxLines = 1) }
                HubText(s.score.orEmpty(), Modifier.width(38.dp), 15, FontWeight.Bold, align = TextAlign.End, maxLines = 1)
            }
        }
    }
    if (open && x.moments.isNotEmpty()) Moments(ev, x.moments.filter { it.kind != MomentKind.SUB }.takeLast(4)) else if (open && plays.isNotEmpty()) Plays(ev, plays.asReversed().take(4))
    if (open && ev.state != GameState.PRE && x.performers.isNotEmpty()) TopPlayers(v, ev, x, few = true)
    if (ev.state == GameState.PRE) {
        if (x.form.isNotEmpty()) Meetings(v, ev, x)
        if (x.hasOdds) WinChance(ev, x)
        if (open && x.performers.isNotEmpty()) TopPlayers(v, ev, x, few = true)
    }
    val empty = periods < 2 && x.moments.isEmpty() && plays.isEmpty() && x.performers.isEmpty() && x.form.isEmpty() && !x.hasOdds
    if (empty || !open && ev.state != GameState.PRE) HubText(say(if (!open) Res.string.spt_scores_hidden else if (ev.state == GameState.PRE) Res.string.spt_details_later else Res.string.spt_nothing_more), color = Hub.muted)
}

/** What happened, each side's on its own half and the breaks across the middle; newest first. */
@Composable
private fun Moments(ev: SportsEvent, list: List<GameMoment>) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Hub.raised).padding(vertical = 6.dp)) {
    val homeFirst = SportsCatalog.league(ev.leagueId)?.sport?.homeFirst != false
    list.asReversed().forEach { m ->
        if (m.kind == MomentKind.BREAK) Box(Modifier.fillMaxWidth().padding(vertical = 7.dp), Alignment.Center) { HubText(breakWord(m.title), size = 12, weight = FontWeight.SemiBold, color = Hub.muted) }
        else {
            val left = (m.home != false) == homeFirst
            Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(horizontal = 12.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), horizontalAlignment = if (left) Alignment.Start else Alignment.End) {
                    HubText(m.title, size = 14, weight = FontWeight.SemiBold, align = if (left) TextAlign.Start else TextAlign.End)
                    val more = when (m.kind) {
                        MomentKind.SUB -> m.other?.let { say(Res.string.spt_off_for, it) }
                        else -> listOfNotNull(m.how, m.other?.let { say(Res.string.spt_assist, it) }).joinToString(", ")
                    }
                    if (!more.isNullOrBlank()) HubText(more, size = 12, color = Hub.muted, align = if (left) TextAlign.Start else TextAlign.End)
                }
                Row(Modifier.padding(start = 10.dp), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) { MomentMark(m.kind); HubText(m.clock, size = 13, weight = FontWeight.Bold, color = Hub.muted, maxLines = 1) }
            }
        }
    }
}

@Composable
private fun breakWord(name: String): String = when (name) {
    "Half time" -> say(Res.string.spt_half_time); "Second half" -> say(Res.string.spt_second_half); "Extra time" -> say(Res.string.spt_extra_time)
    "Penalties" -> say(Res.string.spt_penalties); "Full time" -> say(Res.string.spt_full_time); else -> name
}

@Composable
private fun MomentMark(kind: MomentKind) = when (kind) {
    MomentKind.YELLOW, MomentKind.RED -> Box(Modifier.size(11.dp, 15.dp).clip(RoundedCornerShape(2.dp)).background(if (kind == MomentKind.RED) Color(0xFFE0382C) else Color(0xFFF2C53D)))
    MomentKind.SUB -> HubIcon(Icons.Rounded.SwapVert, Hub.good, 18.dp)
    else -> HubIcon(Icons.Rounded.SportsSoccer, Hub.text, 18.dp)
}

@Composable
private fun Plays(ev: SportsEvent, list: List<ScoringPlay>) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Hub.raised).padding(vertical = 4.dp)) {
    list.forEach { p ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HubText(p.clock, Modifier.width(58.dp), 13, FontWeight.Bold, Hub.muted)
            Column(Modifier.weight(1f)) {
                HubText(p.text, size = 14)
                val first = SportsCatalog.league(ev.leagueId)?.sport?.homeFirst == true
                val score = if (p.awayScore == null || p.homeScore == null) null else if (first) "${p.homeScore} - ${p.awayScore}" else "${p.awayScore} - ${p.homeScore}"
                HubText(listOfNotNull(p.teamAbbr, score).joinToString("  "), size = 12, weight = FontWeight.SemiBold, color = Hub.muted)
            }
        }
    }
}

@Composable
private fun Stats(ev: SportsEvent, list: List<StatLine>) = Column(verticalArrangement = Arrangement.spacedBy(13.dp)) {
    val homeFirst = SportsCatalog.league(ev.leagueId)?.sport?.homeFirst == true
    val left = teamShade((if (homeFirst) ev.home else ev.away)?.team)
    val right = teamShade((if (homeFirst) ev.away else ev.home)?.team)
    list.forEach { s ->
        val a = if (homeFirst) s.home else s.away
        val b = if (homeFirst) s.away else s.home
        val av = (if (homeFirst) s.homeValue else s.awayValue) ?: 0.0
        val bv = (if (homeFirst) s.awayValue else s.homeValue) ?: 0.0
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HubText(a, Modifier.width(64.dp), 15, FontWeight.Bold, maxLines = 1)
                HubText(s.label.lowercase().replaceFirstChar { it.uppercase() }, Modifier.weight(1f), 13, color = Hub.muted, align = TextAlign.Center, maxLines = 1)
                HubText(b, Modifier.width(64.dp), 15, FontWeight.Bold, align = TextAlign.End, maxLines = 1)
            }
            Halves(if (av + bv > 0) (av / (av + bv)).toFloat() else .5f, left, right)
        }
    }
}

/** A bar shared between two teams, with a light edge so dark colors show. */
@Composable
private fun Halves(share: Float, left: Color, right: Color) = Row(Modifier.fillMaxWidth().height(8.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
    val at = share.coerceIn(.03f, .97f)
    listOf(at to left, 1f - at to right).forEach { (w, c) -> Box(Modifier.weight(w).fillMaxHeight().clip(CircleShape).background(Color.White.copy(alpha = .3f)).padding(1.dp).clip(CircleShape).background(c)) }
}

@Composable
internal fun GameTable(v: SportsView, ev: SportsEvent, x: GameExtras, table: Standings?) {
    val events by v.repo.events.collectAsStateWithLifecycle()
    val sport = SportsCatalog.league(ev.leagueId)?.sport
    val live = remember(table, events, ev) { if (table != null && SportsLiveTable.supports(sport, table)) SportsLiveTable.build(table, events, ev) else null }
    if (live != null && live.any { it.score != null }) HubText(say(Res.string.spt_live_table_note), size = 13, color = Hub.muted)
    Column(Modifier.clip(RoundedCornerShape(16.dp)).background(Hub.raised).padding(vertical = 6.dp)) {
        if (live != null) {
            TableRowLine("#", null, null, say(Res.string.live_tv_ui_team), listOf("P", "GD", "Pts"), head = true)
            live.forEach { r ->
                val zone = r.zone?.let { Color(it.color or 0xFF000000) }
                TableRowLine("${r.pos}", r.row.logo, r.move, r.row.shortName.ifBlank { r.row.name }, listOf("${r.played}", if (r.goalDiff > 0) "+${r.goalDiff}" else "${r.goalDiff}", "${r.points}"), r.mine, false, r.score, zone) {
                    v.sheet(SportsSheet.Team(v.repo.teamFor(ev.leagueId, r.row)))
                }
            }
        } else if (table != null) {
            // Each team's own group: two of them when the teams are in different ones.
            val columns = table.columns.take(3) + table.columns.drop(3).takeLast(1)
            table.groups.filter { g -> ev.sides.any { s -> g.rows.any { it.id == s.team.id } } }.forEach { g ->
                TableRowLine("#", null, null, if (table.groups.size > 1) g.name else say(Res.string.live_tv_ui_team), columns.map { it.label }, head = true)
                g.rows.forEach { r -> TableRowLine("${r.pos}", r.logo, null, r.shortName.ifBlank { r.name }, columns.map { r.values[it.key].orEmpty() }, ev.sides.any { it.team.id == r.id }) { v.sheet(SportsSheet.Team(v.repo.teamFor(ev.leagueId, r))) } }
            }
        } else {
            TableRowLine("#", null, null, x.tableTitle ?: say(Res.string.live_tv_ui_team), x.tableHead, head = true)
            x.table.forEach { r -> TableRowLine(r.pos, null, null, r.team, listOf(r.a, r.b, r.c), r.mine) }
        }
    }
    val zones = live?.mapNotNull { it.zone }?.distinct().orEmpty()
    if (zones.isNotEmpty()) TableZones(zones)
}

@Composable
private fun TableRowLine(
    pos: String, logo: String?, move: Int?, name: String, cells: List<String>, mine: Boolean = false, head: Boolean = false, score: String? = null, zone: Color? = null, onClick: (() -> Unit)? = null
) = Row(
    Modifier.fillMaxWidth().background(if (mine) Hub.text.copy(alpha = .1f) else Color.Transparent).then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
        .drawBehind { if (zone != null) drawRect(zone, Offset.Zero, Size(3.dp.toPx(), size.height)) }.heightIn(min = if (head) 32.dp else 42.dp).padding(horizontal = 12.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    val color = if (head) Hub.muted else Hub.text
    HubText(pos, Modifier.width(24.dp), 13, color = color, maxLines = 1)
    if (move != null) Box(Modifier.width(18.dp)) { if (move != 0) HubIcon(if (move > 0) Icons.Rounded.ArrowDropUp else Icons.Rounded.ArrowDropDown, if (move > 0) Hub.good else Hub.bad, 18.dp) }
    Row(Modifier.weight(1f).padding(end = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!logo.isNullOrBlank()) TeamLogo(logo, name, 20.dp)
        HubText(name, Modifier.weight(1f, fill = false), if (head) 12 else 14, if (mine) FontWeight.Bold else FontWeight.SemiBold, color, maxLines = 1)
        if (score != null) HubText(score, Modifier.clip(RoundedCornerShape(5.dp)).background(LiveRed.copy(alpha = .9f)).padding(horizontal = 5.dp), 11, FontWeight.Bold, Color(0xFF1A0302), maxLines = 1)
    }
    cells.forEachIndexed { i, t -> HubText(t, Modifier.width(42.dp), if (head) 12 else 13, if (i == cells.lastIndex && !head) FontWeight.Bold else FontWeight.Normal, color, maxLines = 1, align = TextAlign.End) }
}

@Composable
private fun Meetings(v: SportsView, ev: SportsEvent, x: GameExtras) {
    val date = remember { SimpleDateFormat("d MMM yyyy", Locale.getDefault()) }
    if (x.form.isNotEmpty() && !v.hide) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Hub.raised).padding(horizontal = 14.dp, vertical = 8.dp)) {
        HubText(say(Res.string.spt_last_five), size = 13, color = Hub.muted)
        x.form.forEach { f ->
            val side = ev.sides.firstOrNull { it.team.id == f.teamId }
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                TeamLogo(side?.team?.logo, side?.team?.abbr ?: f.team, 24.dp)
                HubText(f.team, Modifier.weight(1f), 14, FontWeight.SemiBold, maxLines = 1)
                FormMarks(f.results.joinToString(""))
            }
        }
    }
    if (x.meetings.isNotEmpty()) HubGroup(inSheet = true) { x.meetings.forEach { m -> HubItem(m.text, sub = m.dateMs?.let { date.format(Date(it)) }, onClick = null) } }
}

@Composable
private fun TopPlayers(v: SportsView, ev: SportsEvent, x: GameExtras, few: Boolean = false) {
    val sport = SportsCatalog.league(ev.leagueId)?.sport ?: Sport.OTHER
    val (l, r) = ev.ordered(sport).let { it.getOrNull(0) to it.getOrNull(1) }
    // The feeds rarely have photos for football; the teams' own lists do.
    val rosters by produceState(emptyMap<String, List<Player>>(), ev.id) { value = ev.sides.associate { it.team.id to v.repo.teamPlayers(it.team) } }
    fun player(teamId: String?, name: String) = rosters[teamId]?.firstOrNull { SportsCatalog.norm(it.name) == SportsCatalog.norm(name) }
    fun open(teamId: String?, name: String, photo: String?, jersey: String?, position: String?) {
        val team = ev.sides.firstOrNull { it.team.id == teamId }?.team ?: return
        v.sheet(SportsSheet.One(team, player(teamId, name) ?: Player("", name, jersey, position, null, null, null, null, photo, null)))
    }
    @Composable fun Face(p: Performer?, s: Side?, end: Boolean, bright: Boolean, modifier: Modifier) = Row(
        modifier.then(if (p != null) Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { open(p.teamId, p.name, p.photo, p.jersey, p.position) } else Modifier).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, if (end) Alignment.End else Alignment.Start), verticalAlignment = Alignment.CenterVertically
    ) {
        if (p == null) return@Row
        val photo: @Composable () -> Unit = { PlayerPhoto(p.photo ?: player(p.teamId, p.name)?.smallPhoto(), p.name, teamShade(s?.team), 40.dp) }
        if (!end) photo()
        Column(Modifier.weight(1f, fill = false), horizontalAlignment = if (end) Alignment.End else Alignment.Start) {
            HubText(p.line, size = if (p.line.length > 8) 13 else 17, weight = FontWeight.Black, color = if (bright) Hub.text else Hub.muted, maxLines = 2, align = if (end) TextAlign.End else TextAlign.Start, lineHeight = 1.15f)
            HubText(p.name, size = 12, color = Hub.muted, maxLines = 2, align = if (end) TextAlign.End else TextAlign.Start, lineHeight = 1.2f)
        }
        if (end) photo()
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Hub.raised).padding(vertical = 8.dp)) {
        x.performers.map { it.category }.distinct().take(if (few) 2 else 5).forEach { kind ->
            val a = x.performers.firstOrNull { it.category == kind && it.teamId == l?.team?.id }
            val b = x.performers.firstOrNull { it.category == kind && it.teamId == r?.team?.id }
            HubText(kind.lowercase().replaceFirstChar { it.uppercase() }, Modifier.fillMaxWidth(), 12, FontWeight.SemiBold, Hub.muted, align = TextAlign.Center)
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                val av = a?.value; val bv = b?.value
                Face(a, l, false, av == null || bv == null || av >= bv, Modifier.weight(1f))
                Face(b, r, true, av == null || bv == null || bv >= av, Modifier.weight(1f))
            }
        }
    }
    val rest = x.standouts.filter { s -> x.performers.none { it.name == s.name } }.take(4)
    if (!few && rest.isNotEmpty()) {
        HubText(say(Res.string.spt_also_stood_out), size = 14, weight = FontWeight.Bold)
        HubGroup(inSheet = true) {
            rest.forEach { s ->
                val team = ev.sides.firstOrNull { it.team.id == s.teamId }?.team
                HubItem(s.name, sub = s.line, lead = { PlayerPhoto(s.photo ?: player(s.teamId, s.name)?.smallPhoto(), s.name, teamShade(team), 38.dp) }) { open(s.teamId, s.name, s.photo, s.jersey, s.position) }
            }
        }
    }
}

@Composable
private fun Lineups(ev: SportsEvent, list: List<Lineup>) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    val first = ev.ordered(SportsCatalog.league(ev.leagueId)?.sport ?: Sport.OTHER).firstOrNull()?.team?.id
    list.sortedBy { it.teamId != first }.forEach { l ->
        Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Hub.raised).padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            HubText(l.team, size = 14, weight = FontWeight.Bold, maxLines = 1)
            l.formation?.let { HubText(it, size = 13, color = Hub.muted) }
            l.players.forEach { HubText(it, size = 13, maxLines = 1) }
        }
    }
}

@Composable
private fun WinChance(ev: SportsEvent, x: GameExtras) {
    val sides = ev.ordered(SportsCatalog.league(ev.leagueId)?.sport ?: Sport.OTHER)
    if (sides.size != 2) return
    fun chance(s: Side) = (if (s.home) x.homeWin else x.awayWin) ?: 0.0
    val a = chance(sides[0]); val b = chance(sides[1])
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Hub.raised).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HubText(say(Res.string.spt_win_chance), size = 13, color = Hub.muted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            HubText("${sides[0].team.abbr.ifBlank { sides[0].team.name }} ${Math.round(a)}%", Modifier.weight(1f), 15, FontWeight.Bold, maxLines = 1)
            x.draw?.takeIf { it > 0 }?.let { HubText(say(Res.string.spt_draw, Math.round(it).toInt()), size = 13, color = Hub.muted) }
            HubText("${Math.round(b)}% ${sides[1].team.abbr.ifBlank { sides[1].team.name }}", Modifier.weight(1f), 15, FontWeight.Bold, align = TextAlign.End, maxLines = 1)
        }
        Halves(if (a + b > 0) (a / (a + b)).toFloat() else .5f, teamShade(sides[0].team), teamShade(sides[1].team))
        if (x.winHistory.size > 4) {
            val line = Hub.accent; val middle = Hub.line
            val home = ev.home?.team?.name.orEmpty()
            HubText(say(Res.string.spt_chance_through, home), Modifier.padding(top = 6.dp), 12, color = Hub.muted)
            Box(Modifier.fillMaxWidth().height(90.dp).drawBehind {
                drawRect(middle, Offset(0f, size.height / 2), Size(size.width, 1.dp.toPx()))
                val path = Path()
                x.winHistory.forEachIndexed { i, p ->
                    val px = size.width * i / x.winHistory.lastIndex
                    val py = size.height * (1f - p.coerceIn(0f, 1f))
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                drawPath(path, line, style = Stroke(2.5.dp.toPx()))
            })
        }
    }
}
