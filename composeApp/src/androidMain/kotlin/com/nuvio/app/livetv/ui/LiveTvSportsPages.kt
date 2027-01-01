package com.nuvio.app.livetv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.app.hub.*
import com.nuvio.app.livetv.model.EpgProgram
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.sports.*
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The pages of Sports, which stack on Live TV's own (see [LivePage]). */
internal object SportsPageName {
    const val GAME = "sports:game:"
    const val FOLLOW = "sports:follow"
    const val LEAGUES = "sports:leagues"
    const val SETTINGS = "sports:settings"
}

/** What Sports asks of Live TV: the video in the page, the full screen player, recording. */
internal class SportsHost(
    val repo: SportsRepository,
    val use24Hour: Boolean,
    val hasChannels: Boolean,
    /** The channel in the page's video, and the one still being opened. */
    val playing: String?,
    val connecting: String?,
    val video: @Composable (Modifier) -> Unit,
    val watch: (LiveChannel) -> Unit,
    val fullScreen: (LiveChannel) -> Unit,
    val closeVideo: () -> Unit,
    val multiview: (LiveChannel) -> Unit,
    val replay: (LiveChannel, EpgProgram) -> Unit,
    /** Records the game for this many minutes from its start. */
    val record: (SportsEvent, LiveChannel, Int) -> Unit,
    /** A highlight: its address and name. */
    val playVideo: (String, String) -> Unit,
    val askNotifications: () -> Unit,
    /** Opens the playlists, to add the first one. */
    val addPlaylist: () -> Unit = {},
)

@Composable internal fun say(id: StringResource): String = stringResource(id)
@Composable internal fun say(id: StringResource, vararg with: Any): String = stringResource(id, *with)

/** Everything on a Sports page, worked out once. */
internal class SportsView(
    val host: SportsHost, val wide: Boolean, val settings: SportsSettings, val follows: SportsFollows, val matches: Map<String, List<ChannelMatch>>,
    val known: List<SportsEvent>, val clock: SimpleDateFormat, val open: (String) -> Unit, val sheet: (SportsSheet) -> Unit
) {
    val repo get() = host.repo
    val hide get() = settings.hideScores
    fun channel(ev: SportsEvent): LiveChannel? = matches[ev.id]?.firstOrNull { it.sure || it.score >= 150 }?.channel
    fun openGame(ev: SportsEvent) = open(SportsPageName.GAME + ev.id)

    fun tap(ev: SportsEvent) {
        val c = if (ev.state == GameState.LIVE && !settings.tapOpensGameInfo) channel(ev) else null
        if (c != null) host.fullScreen(c) else openGame(ev)
    }

    fun toggleReminder(ev: SportsEvent, sports: String) {
        val was = repo.isReminded(ev)
        repo.toggleReminder(ev)
        val lead = settings.remindMinutes * 60_000L
        val r = com.nuvio.app.livetv.model.Reminder("sport:" + ev.id, SportsCatalog.league(ev.leagueId)?.name ?: sports, ev.title, ev.startMs + 2 * 60_000L - lead)
        if (was) com.nuvio.app.livetv.reminders.LiveTvReminders.cancel(r)
        else { host.askNotifications(); com.nuvio.app.livetv.reminders.LiveTvReminders.schedule(r) }
    }
}

/** What slides up from the bottom of a Sports page. */
internal sealed interface SportsSheet {
    data object More : SportsSheet
    data object Arrange : SportsSheet
    data object Region : SportsSheet
    data class Game(val ev: SportsEvent) : SportsSheet
    data class Team(val team: TeamInfo) : SportsSheet
    data class Players(val team: TeamInfo) : SportsSheet
    data class One(val team: TeamInfo, val player: Player) : SportsSheet
    data class LeagueTeams(val league: League) : SportsSheet
    data class Pick(val title: String, val done: (LiveChannel) -> Unit) : SportsSheet
    data class Channel(val ev: SportsEvent, val match: ChannelMatch, val copies: List<ChannelMatch>) : SportsSheet
    data class UseFor(val ev: SportsEvent, val channel: LiveChannel) : SportsSheet
    data class Fix(val ev: SportsEvent) : SportsSheet
    data class Record(val ev: SportsEvent) : SportsSheet
    data class FollowFrom(val ev: SportsEvent) : SportsSheet
}

internal val SportsEnd = 104.dp

@Composable
internal fun LiveSportsPage(host: SportsHost, page: String, wide: Boolean, open: (String) -> Unit, onBack: () -> Unit) {
    val repo = host.repo
    SportsOnScreen(repo)
    val settings by repo.settings.collectAsStateWithLifecycle()
    val follows by repo.follows.collectAsStateWithLifecycle()
    val matches by repo.matches.collectAsStateWithLifecycle()
    val known by repo.known.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf<SportsSheet?>(null) }
    val v = SportsView(host, wide, settings, follows, matches, known, rememberClock(host.use24Hour), open) { sheet = it }
    // Kept here, above the pages, so they are as you left them when you come back.
    val front = rememberFrontState(follows.isEmpty)
    when {
        page.startsWith(SportsPageName.GAME) -> {
            val id = page.removePrefix(SportsPageName.GAME)
            var at by rememberSaveable(id) { mutableStateOf(id) }
            // A game can leave the feeds while its page is open.
            val held = remember(at) { mutableStateOf<SportsEvent?>(null) }
            val ev = known.firstOrNull { it.id == at } ?: held.value
            SideEffect { if (ev != null) held.value = ev }
            if (ev == null) HubScreen(say(Res.string.live_tv_ui_game), onBack) { HubEmpty(say(Res.string.spt_game_gone), say(Res.string.spt_game_gone_line)) }
            else GamePage(v, ev, onBack) { at = it.id }
        }
        page == SportsPageName.FOLLOW -> FollowPage(v, onBack)
        page == SportsPageName.LEAGUES -> LeaguesPage(v, onBack)
        page == SportsPageName.SETTINGS -> SportsSettingsPage(v, onBack)
        else -> SportsFront(v, front, onBack)
    }
    sheet?.let { SportsSheets(v, it, front) { sheet = null } }
}

// ------------------------------------------------------------------ the front page

internal class FrontState(tab: Int) {
    var tab by mutableIntStateOf(tab)
    var day by mutableIntStateOf(0)
    var league by mutableStateOf<String?>(null)
    var table by mutableStateOf<String?>(null)
}

@Composable
private fun rememberFrontState(new: Boolean): FrontState = rememberSaveable(
    saver = androidx.compose.runtime.saveable.listSaver(
        save = { listOf(it.tab.toString(), it.day.toString(), it.league.orEmpty(), it.table.orEmpty()) },
        restore = { FrontState(it[0].toInt()).apply { day = it[1].toInt(); league = it[2].ifEmpty { null }; table = it[3].ifEmpty { null } } }
    )
) { FrontState(if (new) 1 else 0) }

@Composable
private fun SportsFront(v: SportsView, f: FrontState, onBack: () -> Unit) {
    val names = listOf(say(Res.string.spt_my_sports), say(Res.string.spt_all_events), say(Res.string.live_tv_ui_tables), say(Res.string.spt_networks))
    HubScreen(say(Res.string.yt_tab_sports), onBack, actions = {
        HideScores(v)
        HubIconButton(Icons.Rounded.Search, say(Res.string.spt_follow)) { v.open(SportsPageName.FOLLOW) }
        HubIconButton(Icons.Rounded.MoreVert, say(Res.string.ltv_more)) { v.sheet(SportsSheet.More) }
    }) {
        HubTabs(names, f.tab) { f.tab = it }
        Box(Modifier.weight(1f)) {
            when (f.tab) {
                0 -> MySports(v)
                1 -> AllEvents(v, f)
                2 -> Tables(v, f)
                else -> Networks(v)
            }
        }
    }
}

@Composable
internal fun HideScores(v: SportsView) = HubIconButton(
    if (v.hide) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, say(if (v.hide) Res.string.spt_show_scores else Res.string.live_tv_ui_hide_scores)
) { v.repo.updateSettings { it.copy(hideScores = !it.hideScores) } }

@Composable
private fun Chips(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content
)

/** A line with a small link at its end. */
@Composable
private fun LinkLine(text: String, link: String, icon: ImageVector, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    HubText(text, Modifier.weight(1f), 13, color = Hub.muted, maxLines = 2)
    TextLink(link, icon, onClick)
}

@Composable
internal fun TextLink(text: String, icon: ImageVector? = null, onClick: () -> Unit) = Row(
    Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onClick).heightIn(min = 44.dp).padding(horizontal = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically
) {
    if (icon != null) HubIcon(icon, size = 18.dp)
    HubText(text, size = 14, weight = FontWeight.SemiBold, maxLines = 1)
}

@Composable
private fun AllEvents(v: SportsView, f: FrontState) {
    val repo = v.repo
    val events by repo.events.collectAsStateWithLifecycle()
    val loading by repo.loading.collectAsStateWithLifecycle()
    val problem by repo.problem.collectAsStateWithLifecycle()
    LaunchedEffect(f.day) { if (f.day < 0) repo.wantPast() }
    val from = remember(f.day) { repo.dayStart(f.day) }
    val to = remember(f.day) { repo.dayStart(f.day + 1) }
    val active = remember(v.settings, v.follows) { repo.activeLeagues(v.settings, v.follows).mapTo(HashSet()) { it.id } }
    val ofDay = remember(events, from, to, active, v.settings.onlyOnMyChannels, v.matches) {
        events.filter { ev ->
            // An event over several days is on every one of them.
            (ev.startMs in from until to || (!ev.hasTime && (ev.endMs ?: 0L) > from && ev.startMs < to)) &&
                (ev.leagueId in active || ev.word != null) && v.settings.allowsOnMyChannels(ev, v.follows, v.matches[ev.id])
        }
    }
    val leagues = remember(ofDay) { ofDay.map { it.leagueId }.distinct().mapNotNull { SportsCatalog.league(it) }.let { list -> val order = SportsCatalog.ordered(v.settings).withIndex().associate { (i, l) -> l.id to i }; list.sortedBy { order[it.id] ?: 999 } } }
    val picked = f.league?.takeIf { id -> leagues.any { it.id == id } }
    val shown = if (picked == null) ofDay else ofDay.filter { it.leagueId == picked }
    val mine: (SportsEvent) -> Int = { if (isMineEvent(it, v.follows)) 0 else 1 }
    val live = shown.filter { it.state == GameState.LIVE && it.hasTime }.sortedWith(compareBy(mine, { it.startMs }))
    val long = shown.filter { !it.hasTime && it.state != GameState.POST }
    val soon = shown.filter { it.hasTime && it.state != GameState.LIVE && it.state != GameState.POST }.sortedBy { it.startMs }
    val done = shown.filter { it.state == GameState.POST }.sortedByDescending { it.startMs }
    val big = live.firstOrNull() ?: soon.firstOrNull()?.takeIf { f.day == 0 }

    Column {
        val days = remember { SimpleDateFormat("EEE d", Locale.getDefault()) }
        val strip = rememberLazyListState(initialFirstVisibleItemIndex = (f.day + 6).coerceAtLeast(0))
        LazyRow(state = strip, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items((-SportsRepository.DAYS_BACK..SportsRepository.DAYS_AHEAD).toList(), key = { it }) { d ->
                val name = when (d) {
                    -1 -> say(Res.string.spt_yesterday); 0 -> say(Res.string.library_calendar_today); 1 -> say(Res.string.spt_tomorrow)
                    else -> days.format(Date(repo.dayStart(d)))
                }
                HubChip(name, f.day == d) { f.day = d }
            }
        }
        if (leagues.size > 1) Chips {
            HubChip(say(Res.string.collections_tab_all), picked == null) { f.league = null }
            leagues.forEach { l -> HubChip(l.short.ifBlank { l.name }, picked == l.id) { f.league = l.id } }
        }
        val list: @Composable (Modifier, Boolean) -> Unit = { m, withBig ->
            LazyColumn(m, contentPadding = PaddingValues(bottom = SportsEnd)) {
                if (withBig && big != null) item(key = "big") { BigCard(v, big) }
                item(key = "edit") {
                    val off = v.settings.hiddenLeagues.count { !it.startsWith("+") }
                    LinkLine(if (off == 0) say(Res.string.spt_all_leagues_on) else say(Res.string.spt_leagues_off, off), say(Res.string.spt_edit_leagues), Icons.Rounded.Edit) { v.open(SportsPageName.LEAGUES) }
                }
                if (!v.host.hasChannels) item(key = "no-channels") { HubNote(say(Res.string.live_tv_ui_add_a_playlist_to_watch_games_you_can_still_see_scores_and_t)) }
                problem?.let { item(key = "problem") { HubNote(it) } }
                cards(v, "live", Res.string.spt_live_now, live)
                cards(v, "soon", Res.string.spt_coming_up, soon)
                cards(v, "long", Res.string.spt_going_on, long)
                cards(v, "done", Res.string.spt_finished, done)
                if (shown.isEmpty()) item(key = "none") {
                    if (loading) Box(Modifier.fillMaxWidth().padding(48.dp), Alignment.Center) { Spinner() }
                    else HubNote(say(Res.string.live_tv_ui_no_games_found_for_this_day), Modifier.padding(top = 24.dp))
                }
            }
        }
        Split(v, big?.let { b -> { BigCard(v, b) } }) { m, beside -> list(m, !beside) }
    }
}

/** The big card beside the list when there's room for both. */
@Composable
private fun Split(v: SportsView, big: (@Composable () -> Unit)?, list: @Composable (Modifier, Boolean) -> Unit) {
    if (v.wide && big != null) Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(.4f).verticalScroll(rememberScrollState()).padding(bottom = SportsEnd)) { big() }
        list(Modifier.weight(.6f).fillMaxHeight(), true)
    } else list(Modifier.fillMaxSize(), false)
}

private fun LazyListScope.cards(v: SportsView, key: String, title: StringResource, games: List<SportsEvent>) {
    if (games.isEmpty()) return
    item(key = "$key-h") { HubHeading("${say(title)}  ${games.size}", Modifier.padding(bottom = 0.dp)) }
    items(games.chunked(2), key = { row -> key + row.first().id }) { row ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            row.forEach { GameCard(v, it, Modifier.weight(1f)) }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GameCard(v: SportsView, ev: SportsEvent, modifier: Modifier) = Column(
    modifier.clip(RoundedCornerShape(14.dp)).combinedClickable(role = Role.Button, onLongClick = { v.sheet(SportsSheet.Game(ev)) }) { v.tap(ev) },
    verticalArrangement = Arrangement.spacedBy(5.dp)
) {
    GameArt(v, ev, Modifier.fillMaxWidth())
    HubText(listOfNotNull(SportsCatalog.league(ev.leagueId)?.name, ev.note).joinToString(", "), Modifier.padding(start = 2.dp, bottom = 4.dp), 12, color = Hub.muted, maxLines = 1)
}

@Composable
private fun BigCard(v: SportsView, ev: SportsEvent) = Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(RoundedCornerShape(18.dp)).background(Hub.raised)) {
    GameArt(v, ev, Modifier.fillMaxWidth().clickable(role = Role.Button) { v.openGame(ev) }, big = true, corner = 0.dp)
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HubText(listOfNotNull(SportsCatalog.league(ev.leagueId)?.name, ev.note).joinToString(", "), size = 13, color = Hub.muted, maxLines = 1)
        HubText(ev.title, size = 19, weight = FontWeight.Bold, maxLines = 2, lineHeight = 1.2f)
        ev.situation?.takeIf { !v.hide }?.let { HubText(it, size = 13, color = Hub.muted) }
        val c = v.channel(ev)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (ev.state == GameState.LIVE && c != null) HubButton(say(Res.string.live_tv_ui_watch), Modifier.weight(1f), Icons.Rounded.PlayArrow, primary = true) { v.openGame(ev); v.host.watch(c) }
            else if (ev.state == GameState.PRE) {
                val sports = say(Res.string.yt_tab_sports)
                HubButton(say(if (v.repo.isReminded(ev)) Res.string.live_tv_ui_reminded else Res.string.live_tv_ui_remind_me), Modifier.weight(1f), Icons.Rounded.Notifications, primary = true) { v.toggleReminder(ev, sports) }
            }
            HubButton(say(Res.string.spt_game_page), Modifier.weight(1f)) { v.openGame(ev) }
        }
    }
}

// ------------------------------------------------------------------ a game's picture

/** A team's color, dark enough for white writing. */
internal fun teamShade(t: TeamInfo?): Color {
    fun of(c: Long?) = c?.let { Color(it or 0xFF000000) }
    val base = of(t?.color)?.takeIf { it.luminance() < .72f } ?: of(t?.altColor)?.takeIf { it.luminance() < .72f } ?: Color(0xFF3A4148)
    val dark = if (base.luminance() > .3f) .5f else if (base.luminance() > .14f) .3f else .08f
    // Black and near-black teams still have to stand out from the page.
    return if (base.luminance() < .012f) Color(0xFF2B3036) else Color.Black.copy(alpha = dark).compositeOver(base)
}

/** The two teams' colors with a slanted line between them. */
internal fun Modifier.teamHalves(a: Color, b: Color): Modifier = drawBehind {
    drawRect(b)
    val lean = size.height * .16f
    drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(0f, 0f); lineTo(size.width / 2 + lean, 0f); lineTo(size.width / 2 - lean, size.height); lineTo(0f, size.height); close() }, a)
    drawRect(Brush.verticalGradient(listOf(Color(0x59000000), Color.Transparent, Color(0x47000000))))
}

@Composable
internal fun GameArt(v: SportsView, ev: SportsEvent, modifier: Modifier, big: Boolean = false, corner: Dp = 14.dp) {
    val league = SportsCatalog.league(ev.leagueId)
    val sides = ev.ordered(league?.sport ?: Sport.OTHER)
    val channel = if (ev.state == GameState.POST) null else v.channel(ev)
    Box(
        modifier.aspectRatio(16f / 9f).clip(RoundedCornerShape(corner)).then(
            if (sides.size == 2) Modifier.teamHalves(teamShade(sides[0].team), teamShade(sides[1].team))
            else Modifier.background(Brush.linearGradient(listOf(Color(0x33000000).compositeOver(Color((league?.color ?: 0xFF2A2F3A) or 0xFF000000)), Color(0xFF101417))))
        )
    ) {
        if (sides.size == 2) Row(Modifier.fillMaxSize().padding(horizontal = if (big) 18.dp else 8.dp, vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            ArtSide(sides[0], big, Modifier.weight(1f))
            HubText(if (ev.hasScore && !v.hide) "${sides[0].score} - ${sides[1].score}" else "v", size = if (big) 30 else 17, weight = FontWeight.Black, color = Color.White, maxLines = 1)
            ArtSide(sides[1], big, Modifier.weight(1f))
        } else Column(Modifier.fillMaxWidth().align(Alignment.CenterStart).padding(horizontal = if (big) 20.dp else 11.dp)) {
            HubText(ev.title, size = if (big) 25 else 15, weight = FontWeight.Bold, color = Color.White, maxLines = 2, lineHeight = 1.15f)
            HubText(league?.name.orEmpty(), size = if (big) 14 else 11, color = Color(0xD9FFFFFF), maxLines = 1)
        }
        val live = ev.state == GameState.LIVE
        ArtTag(gameTime(v, ev), Modifier.align(Alignment.TopStart), if (live) LiveRed.copy(alpha = .95f) else Color(0xA6000000), if (live) Color(0xFF1A0302) else Color.White)
        if (channel != null) ArtTag(channel.name, Modifier.align(Alignment.BottomEnd).widthIn(max = if (big) 220.dp else 120.dp), Color(0xA6000000))
    }
}

@Composable
private fun ArtTag(text: String, modifier: Modifier, behind: Color, color: Color = Color.White) = HubText(
    text, modifier.padding(6.dp).clip(RoundedCornerShape(6.dp)).background(behind).padding(horizontal = 6.dp, vertical = 2.dp), 11, FontWeight.Bold, color, maxLines = 1, lineHeight = 1.25f
)

@Composable
private fun ArtSide(s: Side, big: Boolean, modifier: Modifier) = Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
    TeamLogo(s.team.logo, s.team.abbr.ifBlank { s.team.name }, if (big) 62.dp else 34.dp)
    HubText(if (big) s.team.name else s.team.abbr.ifBlank { s.team.name }, size = if (big) 14 else 12, weight = FontWeight.Bold, color = Color.White, maxLines = 1, align = TextAlign.Center)
}

/** A team's badge, or its letters where there's none. */
@Composable
internal fun TeamLogo(url: String?, name: String, size: Dp) = Box(Modifier.size(size), contentAlignment = Alignment.Center) {
    var loaded by remember(url) { mutableStateOf(false) }
    if (!loaded) Box(Modifier.fillMaxSize().clip(CircleShape).background(Color(0x40FFFFFF)), contentAlignment = Alignment.Center) {
        HubText(name.take(if (size > 26.dp) 3 else 1).uppercase(), size = (size.value * .3f).toInt().coerceAtLeast(9), weight = FontWeight.Black, color = Color.White, maxLines = 1)
    }
    if (!url.isNullOrBlank()) AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, onSuccess = { loaded = true })
}

/** "LIVE 64'", "20:45", "Sun 3 20:45" or "Final". */
@Composable
internal fun gameTime(v: SportsView, ev: SportsEvent): String {
    val live = say(Res.string.live_tv_ui_live)
    return when (ev.state) {
        GameState.LIVE -> if (v.hide || ev.status.isNullOrBlank()) live else "$live  ${ev.status}"
        GameState.POST -> ev.status?.takeIf { it.isNotBlank() && !v.hide } ?: say(Res.string.live_tv_ui_final)
        else -> {
            val day = v.repo.dayStart(0)
            val away = ev.startMs < day || ev.startMs >= v.repo.dayStart(1)
            val date = remember { SimpleDateFormat("EEE d MMM", Locale.getDefault()) }.format(Date(ev.startMs))
            when {
                ev.state == GameState.OFF && !ev.status.isNullOrBlank() -> ev.status
                !ev.hasTime -> date
                away -> date + " " + v.clock.format(Date(ev.startMs))
                else -> v.clock.format(Date(ev.startMs))
            }
        }
    }
}

// ------------------------------------------------------------------ My Sports

@Composable
private fun MySports(v: SportsView) {
    val ranks by v.repo.rankings.collectAsStateWithLifecycle()
    val tables by v.repo.standings.collectAsStateWithLifecycle()
    LaunchedEffect(v.follows.teams) { runCatching { v.repo.loadTeamTables() } }
    val now = System.currentTimeMillis()
    val page = remember(v.known, v.follows, ranks, now / 60_000L) {
        val f = v.follows
        val keep = v.known.filter { !f.isTop25Only(it.leagueId) || SportsRankings.followedLeagueGame(it, f, ranks) || it.sides.any { s -> f.followsTeam(it.leagueId, s.team.id) } }
        SportsRows.build(keep, f, now, null) { isMineEvent(it, f) }
    }
    if (v.follows.isEmpty) {
        Box(Modifier.verticalScroll(rememberScrollState())) { HubEmpty(say(Res.string.live_tv_ui_nothing_followed_yet), say(Res.string.live_tv_ui_follow_teams_and_leagues_to_see_them_here), say(Res.string.spt_follow), Icons.Rounded.Star) { v.open(SportsPageName.FOLLOW) } }
        return
    }
    val big = page.heroes.firstOrNull()
    Split(v, big?.let { b -> { BigCard(v, b) } }) { m, beside ->
        LazyColumn(m, contentPadding = PaddingValues(bottom = SportsEnd)) {
            if (!beside && big != null) item(key = "big") { BigCard(v, big) }
            item(key = "edit") {
                LinkLine(say(Res.string.spt_followed_count, v.follows.teams.size + (v.follows.pins + v.follows.leagues).distinct().size + v.follows.words.size), say(Res.string.spt_follow), Icons.Rounded.Edit) { v.open(SportsPageName.FOLLOW) }
            }
            if (page.rows.isEmpty()) item(key = "none") { HubNote(say(Res.string.live_tv_ui_no_games_found_for_what_you_follow_right_now)) }
            items(page.rows, key = { it.key }) { row -> SportsRail(v, row, tables) }
        }
    }
}

@Composable
private fun SportsRail(v: SportsView, row: SportsRow, tables: Map<String, Standings>) = Column {
    val t = row.team
    val team = t?.let { TeamInfo(it.leagueId, it.teamId, it.name, it.name, it.abbr, null, it.color, null, it.logo) }
    Row(
        Modifier.fillMaxWidth().then(if (team != null) Modifier.clickable(role = Role.Button) { v.sheet(SportsSheet.Team(team)) } else Modifier).heightIn(min = 52.dp).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        if (t != null) TeamLogo(t.logo, t.abbr, 28.dp)
        HubText(if (row.kind == SportsRow.Kind.UPCOMING) say(Res.string.spt_live_and_upcoming) else row.title, Modifier.weight(1f, fill = false), 17, FontWeight.Bold, maxLines = 1)
        val place = if (t == null || v.hide) null else tables[t.leagueId]?.find(t.teamId)?.second?.pos
        val sub = if (t == null) null else listOfNotNull(place?.let { "$it." }, SportsCatalog.league(t.leagueId)?.name).joinToString(" ")
        if (sub != null) HubText(sub, size = 13, color = Hub.muted, maxLines = 1)
    }
    if (row.events.isEmpty()) HubNote(say(Res.string.spt_no_games_found)) else {
        val state = rememberLazyListState(row.startIndex)
        LazyRow(state = state, contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(row.events, key = { it.id }) { GameCard(v, it, Modifier.width(188.dp)) }
        }
    }
}

// ------------------------------------------------------------------ tables

@Composable
private fun Tables(v: SportsView, f: FrontState) {
    if (v.hide) { HubEmpty(say(Res.string.spt_tables_hidden), say(Res.string.spt_tables_hidden_line), say(Res.string.spt_show_scores)) { v.repo.updateSettings { it.copy(hideScores = false) } }; return }
    val leagues = remember(v.follows, v.settings) { (v.repo.tableLeagues(v.follows) + v.repo.activeLeagues().filter { v.repo.mayHaveTable(it) }).distinctBy { it.id }.take(40) }
    val at = leagues.firstOrNull { it.id == f.table } ?: f.table?.let { SportsCatalog.league(it) } ?: leagues.firstOrNull()
    if (at == null) { HubNote(say(Res.string.live_tv_ui_no_tables_for_your_leagues_yet)); return }
    val all by v.repo.standings.collectAsStateWithLifecycle()
    var asked by remember(at.id) { mutableStateOf(false) }
    LaunchedEffect(at.id) { runCatching { v.repo.standings(at.id) }; asked = true }
    val t = all[at.id]
    var view by rememberSaveable(at.id) { mutableStateOf(StandingsView.CONFERENCE) }
    var conference by rememberSaveable(at.id) { mutableStateOf<String?>(null) }
    Column {
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(leagues, key = { it.id }) { l -> HubChip(l.short.ifBlank { l.name }, at.id == l.id) { f.table = l.id } }
        }
        if (t == null) { if (asked) HubNote(say(Res.string.live_tv_ui_no_table_for_this_competition)) else Box(Modifier.fillMaxWidth().padding(48.dp), Alignment.Center) { Spinner() }; return@Column }
        if (t.hasDivisions) Chips {
            HubChip(say(Res.string.spt_view_league), view == StandingsView.LEAGUE) { view = StandingsView.LEAGUE }
            listOf(StandingsView.CONFERENCE to null, StandingsView.DIVISION to say(Res.string.spt_view_divisions)).forEach { (kind, more) ->
                t.conferences.forEach { c ->
                    HubChip(listOfNotNull(Standings.shortGroupName(c), more).joinToString(" "), view == kind && (conference ?: t.conferences.first()) == c) { view = kind; conference = c }
                }
            }
        }
        val groups = remember(t, view, conference) { t.view(view, conference) }
        LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = SportsEnd)) {
            groups.forEachIndexed { i, g ->
                item(key = "h$i") { TableHead(t, if (groups.size > 1 || t.hasDivisions) g.name else null, v.wide) }
                val lines = t.playoffLines(view).associate { it }
                items(g.rows, key = { "$i|" + it.id }) { r ->
                    TableLine(v, t, r, v.wide)
                    lines[r.pos]?.let { HubText(it, Modifier.padding(vertical = 3.dp), 11, FontWeight.SemiBold, Hub.muted) }
                }
            }
            item(key = "zones") { TableZones(groups.flatMap { it.rows }.mapNotNull { it.zone }.distinct()) }
            t.season?.let { item(key = "season") { HubText(it, Modifier.padding(top = 8.dp), 12, color = Hub.muted) } }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TableZones(zones: List<StandingsZone>) = FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    zones.forEach { z ->
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(RoundedCornerShape(3.dp)).background(Color(z.color or 0xFF000000)))
            HubText(z.label, size = 12, color = Hub.muted)
        }
    }
}

/** As many columns as fit: the last ones say the most. */
private fun columnsOf(t: Standings, wide: Boolean) = if (wide || t.columns.size <= 5) t.columns else t.columns.take(4) + t.columns.last()

@Composable
private fun TableHead(t: Standings, name: String?, wide: Boolean) = Column {
    if (name != null) HubText(name, Modifier.padding(top = 16.dp, bottom = 2.dp), 15, FontWeight.Bold)
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        HubText("#", Modifier.width(24.dp), 12, color = Hub.muted)
        HubText(say(if (t.kind == StandingsKind.RACING) Res.string.spt_driver else Res.string.live_tv_ui_team), Modifier.weight(1f), 12, color = Hub.muted)
        columnsOf(t, wide).forEach { HubText(it.label, Modifier.width(if (wide) 46.dp else 36.dp), 12, color = Hub.muted, align = TextAlign.End, maxLines = 1) }
        if (wide) HubText(say(Res.string.spt_form), Modifier.width(118.dp), 12, color = Hub.muted, align = TextAlign.End)
    }
}

@Composable
private fun TableLine(v: SportsView, t: Standings, r: StandingsRow, wide: Boolean) {
    val zone = r.zone?.let { Color(it.color or 0xFF000000) }
    val team = if (r.athlete) null else remember(t.leagueId, r.id) { v.repo.teamFor(t.leagueId, r) }
    Row(
        Modifier.fillMaxWidth().then(if (team != null) Modifier.clickable(role = Role.Button) { v.sheet(SportsSheet.Team(team)) } else Modifier)
            .drawBehind { if (zone != null) drawRect(zone, Offset.Zero, Size(3.dp.toPx(), size.height)) }.heightIn(min = 44.dp).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HubText("${r.pos}", Modifier.width(24.dp), 13, maxLines = 1)
        Row(Modifier.weight(1f).padding(end = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!r.athlete) TeamLogo(r.logo, r.abbr.ifBlank { r.name }, 22.dp)
            HubText(if (wide) r.name else r.shortName.ifBlank { r.name }, Modifier.weight(1f, fill = false), 14, FontWeight.SemiBold, maxLines = 1)
            if (v.follows.followsTeam(t.leagueId, r.id)) HubIcon(Icons.Rounded.Star, Color(0xFFF4BD4A), 14.dp)
        }
        val columns = columnsOf(t, wide)
        columns.forEachIndexed { i, c ->
            HubText(r.values[c.key].orEmpty(), Modifier.width(if (wide) 46.dp else 36.dp), 13, if (i == columns.lastIndex) FontWeight.Bold else FontWeight.Normal, align = TextAlign.End, maxLines = 1)
        }
        if (wide) Box(Modifier.width(118.dp), contentAlignment = Alignment.CenterEnd) { FormMarks(r.form.orEmpty().takeLast(5)) }
    }
}

/** The last results as small lettered squares, oldest first. */
@Composable
internal fun FormMarks(form: String) = Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
    form.uppercase().forEach { r ->
        Box(
            Modifier.size(19.dp).clip(RoundedCornerShape(5.dp)).background(when (r) { 'W' -> Color(0xFF1F7A45); 'L' -> Color(0xFF9C332B); else -> Color(0xFF545B62) }), contentAlignment = Alignment.Center
        ) { HubText("$r", size = 11, weight = FontWeight.Bold, color = Color.White, lineHeight = 1f) }
    }
}

// ------------------------------------------------------------------ networks

@Composable
private fun Networks(v: SportsView) {
    val found by v.repo.leagueNetworks.collectAsStateWithLifecycle()
    val tiles = remember(found, v.settings) {
        val picked = v.settings.leagueNetworkChannels.values.toSet()
        val byKey = if (picked.isEmpty()) emptyMap() else v.repo.channelsForPicker().filter { it.key in picked }.associateBy { it.key }
        LeagueNetworks.tiles(found, v.settings, byKey::get)
    }
    var sport by rememberSaveable { mutableStateOf<Sport?>(null) }
    val now by produceState(emptyMap<String, EpgProgram>(), tiles) {
        while (true) { value = v.repo.nowOn(tiles.mapNotNull { it.lead?.key }); delay(120_000) }
    }
    Column {
        Chips {
            HubChip(say(Res.string.collections_tab_all), sport == null) { sport = null }
            tiles.map { it.network.sport }.distinct().forEach { s -> HubChip(s.label, sport == s) { sport = s } }
        }
        val across = if (v.wide) 2 else 1
        val shown = tiles.filter { sport == null || it.network.sport == sport }.sortedBy { it.lead == null }
        LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = SportsEnd), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(shown.chunked(across), key = { it.first().network.id }) { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { t -> NetworkLine(v, t, t.lead?.let { now[it.key] }, Modifier.weight(1f)) }
                    if (row.size < across) Spacer(Modifier.weight(1f))
                }
            }
            item(key = "note") { HubText(say(Res.string.spt_networks_note), Modifier.padding(vertical = 8.dp), 13, color = Hub.muted) }
        }
    }
}

@Composable
private fun NetworkLine(v: SportsView, t: NetworkTile, on: EpgProgram?, modifier: Modifier) {
    val title = say(Res.string.spt_pick_for, t.network.name)
    val used = say(Res.string.spt_used_from_now)
    val pick = { v.sheet(SportsSheet.Pick(title) { c -> v.repo.pickNetwork(t.network.id, c.key); Hub.say(used) }) }
    Row(
        modifier.clip(RoundedCornerShape(14.dp)).background(Hub.raised).clickable(role = Role.Button) { val c = t.lead; if (c == null) pick() else v.host.fullScreen(c) }.heightIn(min = 66.dp).padding(start = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        val lead = t.lead
        if (lead != null) ChannelMark(lead, 42.dp) else Box(Modifier.size(42.dp).clip(RoundedCornerShape(9.dp)).background(Color(t.network.color)), contentAlignment = Alignment.Center) {
            HubText(t.network.name.split(' ').joinToString("") { it.take(1) }.take(3), size = 13, weight = FontWeight.Black, color = Color.White, maxLines = 1)
        }
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            HubText(t.network.name, weight = FontWeight.SemiBold, maxLines = 1)
            HubText(if (lead == null) say(Res.string.spt_not_found_pick) else on?.displayTitle() ?: lead.name, size = 13, color = Hub.muted, maxLines = 1)
        }
        HubIconButton(Icons.Rounded.Build, say(Res.string.spt_pick_channel), onClick = pick)
    }
}

// ------------------------------------------------------------------ following

@Composable
private fun FollowPage(v: SportsView, onBack: () -> Unit) = HubScreen(say(Res.string.spt_follow), onBack) {
    var find by rememberSaveable { mutableStateOf("") }
    val q = find.trim()
    val f = v.follows
    val leagues = remember(v.settings) { SportsCatalog.ordered(v.settings) }
    val sports = remember(leagues) { leagues.map { it.sport }.distinct() }
    var sport by rememberSaveable { mutableStateOf<Sport?>(null) }
    val at = sport ?: sports.firstOrNull()
    HubSearch(find, say(Res.string.live_tv_ui_search_teams_or_leagues), Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) { find = it }
    if (q.isEmpty()) LazyRow(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(sports, key = { it.name }) { s -> HubChip(s.label, at == s) { sport = s } }
    }
    val shown = if (q.length > 1) leagues.filter { it.name.contains(q, true) || it.short.equals(q, true) } else if (q.isEmpty()) leagues.filter { it.sport == at } else emptyList()
    val teams = remember(q, v.known) {
        if (q.length < 2) emptyList() else v.known.asSequence().flatMap { it.sides }.map { it.team }
            .filter { it.fullName.contains(q, true) || it.name.contains(q, true) || it.abbr.equals(q, true) }.distinctBy { SportsCatalog.teamFamily(it.leagueId) + it.id }.take(40).toList()
    }
    val across = if (v.wide) 2 else 1
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = SportsEnd)) {
        if (q.isEmpty() && !f.isEmpty) item(key = "mine") {
            HubHeading(say(Res.string.live_tv_ui_tab_following), first = true) { TextLink(say(Res.string.spt_arrange), Icons.Rounded.SwapVert) { v.sheet(SportsSheet.Arrange) } }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SportsRows.rowKeys(f).forEach { key -> FollowedChip(v, key) }
            }
        }
        if (teams.isNotEmpty()) {
            item(key = "teams") { HubHeading(say(Res.string.live_tv_ui_teams)) }
            items(teams.chunked(across), key = { "t" + it.first().key }) { row -> Lines(row, across) { TeamLine(v, it, SportsCatalog.league(it.leagueId)?.name) } }
        }
        if (shown.isNotEmpty()) {
            item(key = "leagues") { HubHeading(say(Res.string.live_tv_ui_leagues_2)) }
            items(shown.chunked(across), key = { "l" + it.first().id }) { row ->
                Lines(row, across) { l ->
                    val on = l.id in f.pins || l.id in f.leagues
                    HubItem(l.name, sub = say(if (l.guideOnly) Res.string.spt_from_your_guide else if (l.kind == LeagueKind.EVENT) Res.string.spt_every_event else Res.string.spt_teams_and_games), end = { FollowStar(on) { followLeague(v, l) } }) {
                        if (l.kind == LeagueKind.TEAMS && !l.guideOnly) v.sheet(SportsSheet.LeagueTeams(l)) else followLeague(v, l)
                    }
                }
            }
        }
        if (q.length > 1) item(key = "word") {
            HubHeading(say(Res.string.spt_follow_name))
            HubGroup {
                HubItem(say(Res.string.spt_follow_word, q), sub = say(Res.string.spt_follow_name_line), icon = Icons.Rounded.Add) { v.host.askNotifications(); v.repo.addWord(q); find = "" }
            }
        } else if (q.isEmpty()) item(key = "word-note") { HubNote(say(Res.string.spt_follow_name_note)) }
    }
}

@Composable
private fun <T> Lines(row: List<T>, across: Int, line: @Composable (T) -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    row.forEach { Box(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(Hub.raised)) { line(it) } }
    repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
}

private fun followLeague(v: SportsView, l: League) {
    if (l.id !in v.follows.pins && l.id !in v.follows.leagues) v.host.askNotifications()
    v.repo.toggleLeague(l.id)
}

private fun followTeam(v: SportsView, t: TeamInfo) {
    if (v.follows.followedTeam(t) == null) v.host.askNotifications()
    v.repo.toggleTeam(t)
}

@Composable
private fun FollowedChip(v: SportsView, key: String) {
    val team = v.follows.teams.firstOrNull { "t:${it.key}" == key }
    val name = team?.name ?: if (key.startsWith("l:")) SportsCatalog.league(key.drop(2))?.name ?: return else key.drop(2)
    Row(
        Modifier.clip(CircleShape).background(Hub.card).clickable(onClickLabel = say(Res.string.live_tv_ui_unfollow), role = Role.Button) {
            when {
                team != null -> v.repo.toggleTeam(TeamInfo(team.leagueId, team.teamId, team.name, team.name, team.abbr, null, team.color, null, team.logo))
                key.startsWith("l:") -> v.repo.toggleLeague(key.drop(2))
                else -> v.repo.removeWord(name)
            }
        }.heightIn(min = 44.dp).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        if (team != null) TeamLogo(team.logo, team.abbr, 22.dp)
        HubText(name, size = 14, weight = FontWeight.SemiBold, maxLines = 1)
        HubIcon(Icons.Rounded.Close, Hub.muted, 17.dp)
    }
}

@Composable
private fun FollowStar(on: Boolean, onClick: () -> Unit) = HubIconButton(
    if (on) Icons.Rounded.Star else Icons.Rounded.StarBorder, say(if (on) Res.string.live_tv_ui_unfollow else Res.string.spt_follow_one), tint = if (on) Color(0xFFF4BD4A) else Hub.muted, onClick = onClick
)

@Composable
private fun TeamLine(v: SportsView, t: TeamInfo, sub: String? = null) {
    val on = v.follows.followedTeam(t) != null
    HubItem(t.fullName.ifBlank { t.name }, sub = sub, lead = { TeamLogo(t.logo, t.abbr.ifBlank { t.name }, 32.dp) }, end = { HubIcon(if (on) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (on) Color(0xFFF4BD4A) else Hub.muted) }, on = on, role = Role.Checkbox) { followTeam(v, t) }
}

@Composable
private fun LeaguesPage(v: SportsView, onBack: () -> Unit) = HubScreen(say(Res.string.spt_edit_leagues), onBack) {
    val s = v.settings
    val leagues = remember(s.region) { SportsCatalog.ordered(s) }
    val home = SportsCatalog.regionOf(s)
    // A league of your region is stored when it's off, any other one (with a +) when it's on.
    fun with(set: Set<String>, l: League, on: Boolean): Set<String> = if (home in l.regions) (if (on) set - l.id else set + l.id) else (if (on) set + "+${l.id}" else set - "+${l.id}")
    val across = if (v.wide) 2 else 1
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = SportsEnd)) {
        item(key = "top") {
            HubNote(say(Res.string.spt_leagues_note))
            Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HubButton(say(Res.string.spt_all_on), small = true) { v.repo.updateSettings { o -> o.copy(hiddenLeagues = leagues.fold(o.hiddenLeagues) { set, l -> with(set, l, true) }) } }
                HubButton(say(Res.string.spt_all_off), small = true) { v.repo.updateSettings { o -> o.copy(hiddenLeagues = leagues.fold(o.hiddenLeagues) { set, l -> with(set, l, false) }) } }
            }
        }
        leagues.groupBy { it.sport }.forEach { (sport, list) ->
            item(key = sport.name) { HubHeading(sport.label) }
            items(list.chunked(across), key = { it.first().id }) { row ->
                Lines(row, across) { l ->
                    val on = SportsCatalog.shown(l, s)
                    val followed = l.id in v.follows.pins || l.id in v.follows.leagues || v.follows.teams.any { it.leagueId == l.id }
                    HubSwitchItem(l.name, on, if (followed) say(Res.string.live_tv_ui_tab_following) else null) { v.repo.updateSettings { it.copy(hiddenLeagues = with(it.hiddenLeagues, l, !on)) } }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ settings

@Composable
private fun SportsSettingsPage(v: SportsView, onBack: () -> Unit) = HubScreen(say(Res.string.spt_settings), onBack) {
    val s = v.settings
    fun set(change: (SportsSettings) -> SportsSettings) = v.repo.updateSettings(change)
    var picking by remember { mutableStateOf<String?>(null) }
    @Composable fun delayName(sec: Int) = if (sec == 0) say(Res.string.spt_off) else if (sec < 60) say(Res.string.spt_seconds, sec) else say(Res.string.spt_minutes, sec / 60)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).widthIn(max = 760.dp).padding(bottom = SportsEnd)) {
        HubHeading(say(Res.string.spt_set_page), first = true)
        HubGroup {
            HubItem(say(Res.string.spt_follow), opens = true) { v.open(SportsPageName.FOLLOW) }
            HubItem(say(Res.string.spt_edit_leagues), opens = true) { v.open(SportsPageName.LEAGUES) }
            HubItem(say(Res.string.live_tv_ui_your_region), sub = say(Res.string.spt_region_line), value = SportsCatalog.regionName(SportsCatalog.regionOf(s))) { picking = "home" }
            HubSwitchItem(say(Res.string.live_tv_ui_hide_scores), s.hideScores, say(Res.string.spt_hide_line)) { set { it.copy(hideScores = !it.hideScores) } }
            HubItem(say(Res.string.spt_score_delay), sub = say(Res.string.spt_score_delay_line), value = delayName(s.scoreDelaySeconds)) { picking = "delay" }
            HubSwitchItem(say(Res.string.live_tv_ui_only_games_on_my_channels), s.onlyOnMyChannels, say(Res.string.spt_only_line)) { set { it.copy(onlyOnMyChannels = !it.onlyOnMyChannels) } }
            HubSwitchItem(say(Res.string.spt_tap_opens), s.tapOpensGameInfo, say(Res.string.spt_tap_opens_line)) { set { it.copy(tapOpensGameInfo = !it.tapOpensGameInfo) } }
        }
        HubHeading(say(Res.string.spt_set_watching))
        HubGroup {
            HubSwitchItem(say(Res.string.spt_corner_card), s.cornerCard, say(Res.string.spt_corner_card_line)) { set { it.copy(cornerCard = !it.cornerCard) } }
            HubSwitchItem(say(Res.string.spt_pinned_scores), s.pinnedScores, say(Res.string.spt_pinned_scores_line)) { set { it.copy(pinnedScores = !it.pinnedScores) } }
            HubSwitchItem(say(Res.string.spt_goal_card), s.goalPopups, say(Res.string.spt_goal_card_line)) { set { it.copy(goalPopups = !it.goalPopups) } }
        }
        HubHeading(say(Res.string.spt_set_alerts))
        HubGroup {
            HubSwitchItem(say(Res.string.live_tv_ui_remind_me_about_my_teams), s.remindMyTeams) { if (!s.remindMyTeams) v.host.askNotifications(); set { it.copy(remindMyTeams = !it.remindMyTeams) } }
            HubItem(say(Res.string.live_tv_ui_remind_me_before_a_game), value = if (s.remindMinutes == 0) say(Res.string.spt_at_start) else say(Res.string.spt_minutes, s.remindMinutes)) { picking = "remind" }
            HubSwitchItem(say(Res.string.live_tv_ui_switch_to_the_game), s.autoSwitch, say(Res.string.spt_switch_line)) { set { it.copy(autoSwitch = !it.autoSwitch) } }
            HubSwitchItem(say(Res.string.live_tv_ui_score_alerts), s.scoringAlerts, say(Res.string.spt_alerts_line)) { if (!s.scoringAlerts) v.host.askNotifications(); set { it.copy(scoringAlerts = !it.scoringAlerts) } }
        }
        HubHeading(say(Res.string.live_tv_section_channels))
        HubGroup {
            HubSwitchItem(say(Res.string.live_tv_ui_best_channel_first), s.bestChannelFirst, say(Res.string.spt_best_line)) { set { it.copy(bestChannelFirst = !it.bestChannelFirst) } }
            HubItem(say(Res.string.live_tv_ui_channels_from), sub = say(Res.string.spt_from_line), value = ChannelRegions.shortName(s.channelRegion)) { v.sheet(SportsSheet.Region) }
            HubItem(say(Res.string.spt_preferred_groups), sub = say(Res.string.spt_preferred_groups_line), value = if (s.preferredGroups.isEmpty()) say(Res.string.spt_none) else "${s.preferredGroups.size}") { picking = "groups" }
            HubItem(say(Res.string.spt_links), sub = say(Res.string.spt_links_line), value = "${linksOf(s).size}") { picking = "links" }
            val looking = say(Res.string.spt_looking)
            HubItem(say(Res.string.spt_find_again), sub = say(Res.string.spt_find_again_line)) { v.repo.refreshNow(); Hub.say(looking) }
            HubItem(say(Res.string.live_tv_ui_forget_the_channels_i_picked), bad = true) { picking = "forget" }
        }
        HubHeading(say(Res.string.spt_set_finished))
        HubGroup {
            HubSwitchItem(say(Res.string.live_tv_ui_highlights), s.showHighlights) { set { it.copy(showHighlights = !it.showHighlights) } }
            HubSwitchItem(say(Res.string.live_tv_ui_condensed_game), s.showCondensed) { set { it.copy(showCondensed = !it.showCondensed) } }
        }
    }
    val done = { picking = null }
    when (picking) {
        "home" -> HubSheet(say(Res.string.live_tv_ui_your_region), done) {
            HubGroup(inSheet = true) { SportsCatalog.regions.forEach { (code, name) -> HubChoice(name, SportsCatalog.regionOf(s) == code) { set { it.copy(region = code) }; close(done) } } }
        }
        "delay" -> HubSheet(say(Res.string.spt_score_delay), done, say(Res.string.spt_score_delay_line)) {
            HubGroup(inSheet = true) { listOf(0, 15, 30, 60, 120, 180, 300).forEach { n -> HubChoice(delayName(n), s.scoreDelaySeconds == n) { set { it.copy(scoreDelaySeconds = n) }; close(done) } } }
        }
        "remind" -> HubSheet(say(Res.string.live_tv_ui_remind_me_before_a_game), done) {
            HubGroup(inSheet = true) { listOf(0, 5, 10, 15, 30, 60).forEach { n -> HubChoice(if (n == 0) say(Res.string.spt_at_start) else say(Res.string.spt_minutes, n), s.remindMinutes == n) { set { it.copy(remindMinutes = n) }; close(done) } } }
        }
        "groups" -> GroupsSheet(v, done)
        "links" -> LinksSheet(v, done)
        "forget" -> HubAsk(say(Res.string.live_tv_ui_forget_the_channels_i_picked), say(Res.string.spt_forget_line), say(Res.string.action_cancel), say(Res.string.spt_forget), done) { v.repo.clearFixes(); done() }
    }
}

@Composable
private fun GroupsSheet(v: SportsView, done: () -> Unit) {
    val groups = remember { v.repo.channelsForPicker().map { it.group.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() } }
    var find by remember { mutableStateOf("") }
    HubSheet(say(Res.string.spt_preferred_groups), done, say(Res.string.spt_preferred_groups_line)) {
        HubSearch(find, say(Res.string.live_tv_ui_groups)) { find = it }
        HubGroup(inSheet = true) {
            groups.filter { find.isBlank() || it.contains(find.trim(), true) }.sortedBy { it.lowercase() !in v.settings.preferredGroups }.take(80).forEach { g ->
                val key = g.lowercase()
                val on = key in v.settings.preferredGroups
                HubItem(g, on = on, role = Role.Checkbox, end = { HubTick(on) }) { v.repo.updateSettings { it.copy(preferredGroups = if (on) it.preferredGroups - key else it.preferredGroups + key) } }
            }
        }
    }
}

/** A channel you picked by hand: what for, which one, and how to undo it. */
private class ChannelLink(val what: String, val channel: String, val remove: (SportsSettings) -> SportsSettings)

private fun linksOf(s: SportsSettings): List<ChannelLink> =
    s.networkChannels.map { (k, c) -> ChannelLink(k.uppercase(), c) { it.copy(networkChannels = it.networkChannels - k) } } +
        s.teamChannels.map { (k, c) -> ChannelLink(k, c) { it.copy(teamChannels = it.teamChannels - k) } } +
        s.leagueChannels.map { (k, c) -> ChannelLink(SportsCatalog.league(k)?.name ?: k, c) { it.copy(leagueChannels = it.leagueChannels - k) } } +
        s.leagueNetworkChannels.map { (k, c) -> ChannelLink(LeagueNetworks.all.firstOrNull { it.id == k }?.name ?: k, c) { it.copy(leagueNetworkChannels = it.leagueNetworkChannels - k) } } +
        s.eventChannels.map { (k, c) -> ChannelLink(k, c.substringBeforeLast('|')) { it.copy(eventChannels = it.eventChannels - k) } }

@Composable
private fun LinksSheet(v: SportsView, done: () -> Unit) {
    val channels = remember { v.repo.channelsForPicker().associate { it.key to it.name } }
    val links = linksOf(v.settings)
    // A team or a game is stored by its number.
    val names = remember(v.known) {
        val out = HashMap<String, String>()
        v.known.forEach { ev -> out[ev.id] = ev.title; ev.sides.forEach { out[teamChannelKey(ev.leagueId, it.team.id)] = it.team.name } }
        v.follows.teams.forEach { out[teamChannelKey(it.leagueId, it.teamId)] = it.name }
        out
    }
    HubSheet(say(Res.string.spt_links), done, say(Res.string.spt_links_line)) {
        if (links.isEmpty()) HubText(say(Res.string.spt_links_none), color = Hub.muted)
        else HubGroup(inSheet = true) {
            links.forEach { l ->
                HubItem(names[l.what] ?: l.what, sub = channels[l.channel] ?: say(Res.string.spt_channel_gone), end = {
                    HubIconButton(Icons.Rounded.Close, say(Res.string.action_remove), tint = Hub.muted) { v.repo.updateSettings(l.remove) }
                }, onClick = null)
            }
        }
    }
}

// ------------------------------------------------------------------ sheets

@Composable
internal fun SportsSheets(v: SportsView, sheet: SportsSheet, front: FrontState, done: () -> Unit) {
    val sports = say(Res.string.yt_tab_sports)
    when (sheet) {
        SportsSheet.More -> HubSheet(sports, done) {
            HubGroup(inSheet = true) {
                HubItem(say(Res.string.spt_follow), icon = Icons.Rounded.StarBorder) { close { done(); v.open(SportsPageName.FOLLOW) } }
                HubItem(say(Res.string.spt_arrange_mine), icon = Icons.Rounded.SwapVert, enabled = !v.follows.isEmpty) { v.sheet(SportsSheet.Arrange) }
                HubItem(say(Res.string.spt_edit_leagues), icon = Icons.Rounded.Checklist) { close { done(); v.open(SportsPageName.LEAGUES) } }
                HubItem(say(Res.string.spt_refresh), icon = Icons.Rounded.Refresh) { close { done(); v.repo.refreshNow() } }
                HubItem(say(Res.string.spt_settings), icon = Icons.Rounded.Settings) { close { done(); v.open(SportsPageName.SETTINGS) } }
            }
        }
        SportsSheet.Arrange -> HubSheet(say(Res.string.spt_arrange_mine), done) {
            val keys = SportsRows.rowKeys(v.follows)
            HubGroup(inSheet = true) {
                keys.forEachIndexed { i, key ->
                    val team = v.follows.teams.firstOrNull { "t:${it.key}" == key }
                    HubItem(team?.name ?: SportsCatalog.league(key.drop(2))?.name ?: key.drop(2), lead = team?.let { t -> { TeamLogo(t.logo, t.abbr, 28.dp) } }, end = {
                        Row {
                            if (i > 0) HubIconButton(Icons.Rounded.KeyboardArrowUp, say(Res.string.spt_move_up)) { v.repo.moveRow(key, -1) }
                            if (i < keys.lastIndex) HubIconButton(Icons.Rounded.KeyboardArrowDown, say(Res.string.spt_move_down)) { v.repo.moveRow(key, 1) }
                        }
                    }, onClick = null)
                }
            }
        }
        SportsSheet.Region -> HubSheet(say(Res.string.live_tv_ui_channels_from), done, say(Res.string.spt_from_line)) {
            HubGroup(inSheet = true) {
                ChannelRegions.all.forEach { (code, name) -> HubChoice(name, v.settings.channelRegion == code) { v.repo.updateSettings { it.copy(channelRegion = code) }; close(done) } }
            }
        }
        is SportsSheet.Game -> GameSheet(v, sheet.ev, done)
        is SportsSheet.Team -> TeamSheet(v, sheet.team, { front.tab = 2; front.table = sheet.team.leagueId; done(); v.open(LivePage.SPORTS) }, done)
        is SportsSheet.Players -> PlayersSheet(v, sheet.team, done)
        is SportsSheet.One -> PlayerSheet(sheet.team, sheet.player, { v.sheet(SportsSheet.Players(sheet.team)) }, done)
        is SportsSheet.LeagueTeams -> LeagueSheet(v, sheet.league, done)
        is SportsSheet.Pick -> PickSheet(v, sheet, done)
        is SportsSheet.Channel -> ChannelMatchSheet(v, sheet, done)
        is SportsSheet.UseFor -> UseForSheet(v, sheet.ev, sheet.channel, done)
        is SportsSheet.Fix -> FixSheet(v, sheet.ev, done)
        is SportsSheet.Record -> RecordSheet(v, sheet.ev, done)
        is SportsSheet.FollowFrom -> HubSheet(say(Res.string.spt_follow_one), done, say(Res.string.spt_follow_one_line)) {
            HubGroup(inSheet = true) {
                sheet.ev.sides.forEach { TeamLine(v, it.team) }
                SportsCatalog.league(sheet.ev.leagueId)?.let { l -> HubItem(l.name, sub = say(Res.string.spt_every_event), end = { FollowStar(l.id in v.follows.pins || l.id in v.follows.leagues) { followLeague(v, l) } }) { followLeague(v, l) } }
            }
        }
    }
}

@Composable
private fun GameSheet(v: SportsView, ev: SportsEvent, done: () -> Unit) = HubSheet(ev.title, done, SportsCatalog.league(ev.leagueId)?.name) {
    val sports = say(Res.string.yt_tab_sports)
    val c = v.channel(ev)
    HubGroup(inSheet = true) {
        if (ev.state == GameState.LIVE && c != null) HubItem(say(Res.string.live_tv_ui_watch), sub = c.name, icon = Icons.Rounded.PlayArrow) { close { done(); v.host.fullScreen(c) } }
        HubItem(say(Res.string.spt_game_page), icon = Icons.Rounded.Scoreboard) { close { done(); v.openGame(ev) } }
        if (ev.state == GameState.PRE) HubItem(say(if (v.repo.isReminded(ev)) Res.string.live_tv_ui_remove_reminder else Res.string.live_tv_ui_remind_me), icon = Icons.Rounded.Notifications) { v.toggleReminder(ev, sports); close(done) }
        if (ev.state != GameState.POST && c != null) HubItem(say(Res.string.live_tv_ui_record), icon = Icons.Rounded.FiberManualRecord) { v.sheet(SportsSheet.Record(ev)) }
        if (ev.state != GameState.POST && c != null) HubItem(say(Res.string.ltv_add_to_multiview), icon = Icons.Rounded.GridView) { v.host.multiview(c); close(done) }
    }
}

@Composable
private fun TeamSheet(v: SportsView, team: TeamInfo, onTable: () -> Unit, done: () -> Unit) {
    val games by produceState<List<SportsEvent>?>(null, team.key) { value = runCatching { v.repo.teamGames(team) }.getOrDefault(emptyList()) }
    val players by produceState<List<Player>>(emptyList(), team.key) { value = v.repo.teamPlayers(team) }
    val tables by v.repo.standings.collectAsStateWithLifecycle()
    LaunchedEffect(team.leagueId) { runCatching { v.repo.standings(team.leagueId) } }
    val row = tables[team.leagueId]?.find(team.id)?.second
    val family = SportsCatalog.teamFamily(team.leagueId)
    val all = (v.known.filter { ev -> SportsCatalog.teamFamily(ev.leagueId) == family && ev.sides.any { it.team.id == team.id } } + games.orEmpty()).distinctBy { it.espnId ?: it.id }.sortedBy { it.startMs }
    val live = all.firstOrNull { it.state == GameState.LIVE }
    val next = all.firstOrNull { it.state == GameState.PRE }
    val last = all.lastOrNull { it.state == GameState.POST }
    var everything by remember { mutableStateOf(false) }
    val channel = live?.let { v.channel(it) }
    val watching = channel != null && v.host.playing == channel.key
    HubSheet(team.fullName.ifBlank { team.name }, done, SportsCatalog.league(team.leagueId)?.name, top = {
        if (watching && live != null) Box(Modifier.padding(horizontal = 14.dp).padding(bottom = 12.dp)) { GameVideo(v, live) }
    }) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(teamShade(team)), contentAlignment = Alignment.Center) { TeamLogo(team.logo, team.abbr.ifBlank { team.name }, 46.dp) }
            if (!v.hide && row != null) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HubText(listOfNotNull("${row.pos}.", SportsCatalog.league(team.leagueId)?.name, row.record).joinToString(" "), weight = FontWeight.SemiBold, maxLines = 1)
                if (!row.form.isNullOrEmpty()) FormMarks(row.form.orEmpty().takeLast(5))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (channel != null) HubButton(say(if (watching) Res.string.live_tv_ui_full_screen else Res.string.live_tv_ui_watch), Modifier.weight(1f), if (watching) Icons.Rounded.Fullscreen else Icons.Rounded.PlayArrow, primary = true) {
                if (watching) v.host.fullScreen(channel) else v.host.watch(channel)
            }
            val on = v.follows.followedTeam(team) != null
            HubButton(say(if (on) Res.string.live_tv_ui_tab_following else Res.string.spt_follow_one), Modifier.weight(1f), if (on) Icons.Rounded.Star else Icons.Rounded.StarBorder, primary = channel == null && !on) { followTeam(v, team) }
        }
        HubGroup(inSheet = true) {
            live?.let { TeamGame(v, it, say(Res.string.live_tv_epg_on_now)) { close { done(); v.openGame(it) } } }
            next?.let { TeamGame(v, it, say(Res.string.spt_next)) { close { done(); v.openGame(it) } } }
            if (live == null) last?.let { TeamGame(v, it, say(Res.string.spt_last)) { close { done(); v.openGame(it) } } }
            if (games == null) Box(Modifier.fillMaxWidth().padding(14.dp), Alignment.Center) { Spinner() }
            if (all.size > 2) HubItem(say(Res.string.spt_all_games), value = "${all.size}", icon = Icons.Rounded.CalendarMonth) { everything = !everything }
            if (everything) all.forEach { ev -> TeamGame(v, ev, null) { close { done(); v.openGame(ev) } } }
            if (players.isNotEmpty()) HubItem(say(Res.string.spt_players), value = "${players.size}", icon = Icons.Rounded.Groups, opens = true) { v.sheet(SportsSheet.Players(team)) }
            if (row != null && !v.hide) HubItem(say(Res.string.live_tv_ui_table), icon = Icons.Rounded.Leaderboard, opens = true) { close(onTable) }
        }
    }
}

@Composable
private fun TeamGame(v: SportsView, ev: SportsEvent, word: String?, onClick: () -> Unit) {
    val sides = ev.ordered(SportsCatalog.league(ev.leagueId)?.sport ?: Sport.OTHER)
    val title = if (ev.hasScore && !v.hide && sides.size == 2) "${sides[0].team.name} ${sides[0].score} - ${sides[1].score} ${sides[1].team.name}" else ev.title
    HubItem(if (word == null) title else "$word: $title", sub = listOfNotNull(gameTime(v, ev), SportsCatalog.league(ev.leagueId)?.name).joinToString(", "), subColor = if (ev.state == GameState.LIVE) LiveRed else Hub.muted, onClick = onClick)
}

/** A photo, or the player's first letters on the team's color. */
@Composable
internal fun PlayerPhoto(url: String?, name: String, color: Color, size: Dp) = Box(Modifier.size(size).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
    var loaded by remember(url) { mutableStateOf(false) }
    if (!loaded) HubText(name.split(' ').filter { it.isNotBlank() }.let { w -> (w.firstOrNull()?.take(1).orEmpty() + if (w.size > 1) w.last().take(1) else "").uppercase() }, size = (size.value * .34f).toInt(), weight = FontWeight.Bold, color = Color.White, maxLines = 1)
    if (!url.isNullOrBlank()) AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter, onSuccess = { loaded = true })
}

@Composable
private fun PlayersSheet(v: SportsView, team: TeamInfo, done: () -> Unit) {
    val players by produceState<List<Player>?>(null, team.key) { value = v.repo.teamPlayers(team) }
    HubSheet(say(Res.string.spt_players), done, team.fullName.ifBlank { team.name }, onBack = { v.sheet(SportsSheet.Team(team)) }) {
        val list = players
        if (list == null) Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { Spinner() }
        else SportsPlayers.grouped(list).forEach { (position, group) ->
            if (position != null) HubText(position, Modifier.padding(top = 4.dp), 14, FontWeight.Bold, Hub.muted)
            HubGroup(inSheet = true) {
                group.forEach { p -> HubItem(p.name, sub = p.country, lead = { PlayerPhoto(p.smallPhoto(), p.name, teamShade(team), 40.dp) }, value = p.number) { v.sheet(SportsSheet.One(team, p)) } }
            }
        }
    }
}

@Composable
private fun PlayerSheet(team: TeamInfo, p: Player, back: () -> Unit, done: () -> Unit) = HubSheet(p.name, done, listOfNotNull(team.name, p.position, p.number?.let { "#$it" }).joinToString(", "), onBack = back) {
    Box(Modifier.fillMaxWidth(), Alignment.Center) { PlayerPhoto(p.photo, p.name, teamShade(team), 124.dp) }
    HubGroup(inSheet = true) {
        listOf(Res.string.spt_age to p.age()?.toString(), Res.string.spt_country to p.country, Res.string.spt_height to p.height, Res.string.spt_weight to p.weight).forEach { (name, value) ->
            if (!value.isNullOrBlank()) HubItem(say(name), value = value, onClick = null)
        }
    }
    if (!p.bio.isNullOrBlank()) HubText(p.bio.orEmpty(), size = 14, color = Hub.muted)
}

@Composable
private fun LeagueSheet(v: SportsView, l: League, done: () -> Unit) {
    val teams by produceState<List<TeamInfo>?>(null, l.id) { value = runCatching { v.repo.teams(l) }.getOrDefault(emptyList()) }
    var find by remember { mutableStateOf("") }
    val on = l.id in v.follows.pins || l.id in v.follows.leagues
    HubSheet(l.name, done) {
        HubGroup(inSheet = true) {
            HubSwitchItem(say(Res.string.live_tv_ui_follow_the_whole_league), on, say(Res.string.spt_every_event)) { followLeague(v, l) }
            if (on && SportsRankings.isRankedLeague(l.id)) {
                val top = v.follows.isTop25Only(l.id)
                HubSwitchItem(say(Res.string.spt_top25), top, say(Res.string.spt_top25_line)) { v.repo.setTop25Only(l.id, !top) }
            }
        }
        val list = teams
        if (list == null) Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { Spinner() }
        else if (list.isNotEmpty()) {
            if (list.size > 12) HubSearch(find, say(Res.string.live_tv_ui_search_teams)) { find = it }
            HubGroup(inSheet = true) { list.filter { find.isBlank() || it.fullName.contains(find.trim(), true) || it.name.contains(find.trim(), true) }.take(150).forEach { TeamLine(v, it) } }
        }
    }
}

@Composable
private fun PickSheet(v: SportsView, pick: SportsSheet.Pick, done: () -> Unit) {
    val all = remember { v.repo.channelsForPicker() }
    var find by remember { mutableStateOf("") }
    val q = find.trim()
    val shown = remember(q) { if (q.length < 2) emptyList() else all.asSequence().filter { it.name.contains(q, true) }.take(50).toList() }
    HubSheet(pick.title, done) {
        HubSearch(find, say(Res.string.live_tv_ui_search_your_channels)) { find = it }
        if (shown.isNotEmpty()) HubGroup(inSheet = true) {
            shown.forEach { c -> HubItem(c.name, sub = c.group, lead = { ChannelMark(c) }) { close { done(); pick.done(c) } } }
        } else if (q.length > 1) HubText(say(Res.string.live_tv_ui_no_channels_match), color = Hub.muted)
    }
}

@Composable
private fun ChannelMatchSheet(v: SportsView, s: SportsSheet.Channel, done: () -> Unit) {
    val c = s.match.channel
    val gone = say(Res.string.spt_not_this_done, c.name)
    HubSheet(c.name, done, s.ev.title) {
        HubGroup(inSheet = true) {
            HubItem(say(Res.string.live_tv_ui_watch), icon = Icons.Rounded.PlayArrow) { close { done(); v.host.watch(c) } }
            HubItem(say(Res.string.ltv_watch_full_screen), icon = Icons.Rounded.Fullscreen) { close { done(); v.host.fullScreen(c) } }
            s.match.program?.takeIf { s.match.catchup }?.let { p -> HubItem(say(Res.string.ltv_from_the_start), icon = Icons.Rounded.Replay) { close { done(); v.host.replay(c, p) } } }
            HubItem(say(Res.string.ltv_add_to_multiview), icon = Icons.Rounded.GridView) { v.host.multiview(c); close(done) }
            HubItem(say(Res.string.spt_use_more), sub = say(Res.string.spt_use_more_line), icon = Icons.Rounded.StarBorder) { v.sheet(SportsSheet.UseFor(s.ev, c)) }
            HubItem(say(Res.string.spt_not_this), icon = Icons.Rounded.Close, bad = true) { v.repo.blockChannel(s.ev, c.key); Hub.say(gone); close(done) }
        }
        if (s.copies.size > 1) {
            HubText(say(Res.string.spt_copies), Modifier.padding(top = 4.dp), 15, FontWeight.Bold)
            HubGroup(inSheet = true) { s.copies.filter { it !== s.match }.forEach { m -> HubItem(m.channel.name, sub = listOfNotNull(m.quality, m.channel.group).joinToString(", "), lead = { ChannelMark(m.channel) }) { close { done(); v.host.watch(m.channel) } } } }
        }
    }
}

@Composable
private fun UseForSheet(v: SportsView, ev: SportsEvent, c: LiveChannel, done: () -> Unit) = HubSheet(say(Res.string.spt_use_title, c.name), done) {
    val saved = say(Res.string.spt_used_from_now)
    fun after() { Hub.say(saved) }
    HubGroup(inSheet = true) {
        HubItem(say(Res.string.live_tv_ui_just_this_game)) { v.repo.pickChannel(ev, c.key, false); after(); close(done) }
        ev.sides.forEach { s -> HubItem(say(Res.string.spt_every_game_of, s.team.name), lead = { TeamLogo(s.team.logo, s.team.abbr, 30.dp) }) { v.repo.pickChannel(ev, c.key, false, forTeam = s.team); after(); close(done) } }
        ev.broadcasts.firstOrNull()?.let { b -> HubItem(say(Res.string.live_tv_ui_every_game_on, b)) { v.repo.pickChannel(ev, c.key, true); after(); close(done) } }
        SportsCatalog.league(ev.leagueId)?.let { l -> HubItem(say(Res.string.spt_every_game_of, l.name)) { v.repo.pickChannel(ev, c.key, false, forLeague = true); after(); close(done) } }
    }
}

@Composable
private fun FixSheet(v: SportsView, ev: SportsEvent, done: () -> Unit) {
    val pick = say(Res.string.spt_pick_channel)
    val looking = say(Res.string.spt_looking)
    HubSheet(say(Res.string.live_tv_ui_fix_channel), done, ev.title) {
        HubGroup(inSheet = true) {
            HubItem(pick, sub = say(Res.string.spt_pick_line), icon = Icons.Rounded.Search) { v.sheet(SportsSheet.Pick(pick) { c -> v.sheet(SportsSheet.UseFor(ev, c)) }) }
            HubItem(say(Res.string.spt_find_again), icon = Icons.Rounded.Refresh) { v.repo.refreshNow(); Hub.say(looking); close(done) }
        }
        val list = v.matches[ev.id].orEmpty()
        if (list.isNotEmpty()) {
            HubText(say(Res.string.spt_take_off), Modifier.padding(top = 4.dp), 15, FontWeight.Bold)
            HubGroup(inSheet = true) {
                list.take(40).forEach { m -> HubItem(m.channel.name, sub = m.channel.group, lead = { ChannelMark(m.channel) }, end = { HubIconButton(Icons.Rounded.Close, say(Res.string.spt_not_this), tint = Hub.muted) { v.repo.blockChannel(ev, m.channel.key) } }, onClick = null) }
            }
        }
    }
}

@Composable
private fun RecordSheet(v: SportsView, ev: SportsEvent, done: () -> Unit) {
    val list = v.matches[ev.id].orEmpty()
    var at by remember { mutableStateOf(list.firstOrNull()?.channel) }
    val usual = SportsCatalog.league(ev.leagueId)?.minutes ?: 180
    val choices = remember { listOf(usual, 120, 150, 180, 240, 300).distinct().sorted() }
    // Half an hour over the usual length, so extra time fits.
    var minutes by remember { mutableIntStateOf(choices.firstOrNull { it >= usual + 30 } ?: choices.last()) }
    HubSheet(say(Res.string.live_tv_ui_record), done, ev.title, footer = {
        HubButton(say(Res.string.live_tv_ui_record), Modifier.weight(1f), Icons.Rounded.FiberManualRecord, primary = true, enabled = at != null) { at?.let { v.host.record(ev, it, minutes) }; close(done) }
    }) {
        HubText(say(Res.string.spt_record_for), size = 14, weight = FontWeight.Bold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.forEach { m -> HubChip(if (m % 60 == 0) say(Res.string.spt_hours, m / 60) else say(Res.string.spt_minutes, m), minutes == m) { minutes = m } }
        }
        HubText(say(Res.string.live_tv_section_channels), size = 14, weight = FontWeight.Bold)
        if (list.isEmpty()) HubText(say(Res.string.live_tv_ui_none_of_your_channels_are_showing_this_one), color = Hub.muted)
        else HubGroup(inSheet = true) { list.take(12).forEach { m -> HubChoice(m.channel.name, at?.key == m.channel.key, m.channel.group, lead = { ChannelMark(m.channel) }) { at = m.channel } } }
    }
}
