package com.nuvio.app.livetv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.livetv.LiveTvHost
import com.nuvio.app.hub.*
import com.nuvio.app.livetv.LiveTv
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.sports.*
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.*

/** A game's page asked for from the player, which closes to show it. */
internal object LiveTvGameLink {
    /** Whether the Live TV pages are what the player goes back to. */
    @Volatile var ready = false
    @Volatile var newLook = false
    private var id: String? = null
    private var at = 0L

    fun open(eventId: String) { id = eventId; at = System.currentTimeMillis(); LiveTvHost.closePlayer?.invoke() }
    fun take(): String? = id.takeIf { System.currentTimeMillis() - at < 10_000 }.also { id = null }
}

/** Over the full-screen picture: the game on this channel, the scores you pinned, a goal, and the game's panel. */
@Composable
internal fun LiveTvSportsOver(live: LiveTv, channelKey: String, use24Hour: Boolean, controls: Boolean) {
    val repo = live.sports
    val settings by repo.settings.collectAsStateWithLifecycle()
    val follows by repo.follows.collectAsStateWithLifecycle()
    val matches by repo.matches.collectAsStateWithLifecycle()
    val known by repo.known.collectAsStateWithLifecycle()
    val cards by SportsLive.cardByChannel.collectAsStateWithLifecycle()
    val pinned by SportsPins.ids.collectAsStateWithLifecycle()
    val ev = cards[channelKey]
    var panel by rememberSaveable(channelKey) { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<SportsSheet?>(null) }

    fun switchTo(c: LiveChannel) {
        if (c.key == channelKey) return
        com.nuvio.app.livetv.player.LiveTvPauseBuffer.dropIfOtherChannel(c.key)
        com.nuvio.app.livetv.player.LiveTvReconnect.arm(c.url, c.key)
        LiveTvHost.openChannel?.invoke(liveTvRequest(c, live.repository.programs.value[c.key], System.currentTimeMillis()))
    }
    val host = SportsHost(
        repo = repo, use24Hour = use24Hour, hasChannels = true, playing = null, connecting = null, video = {}, watch = ::switchTo, fullScreen = ::switchTo, closeVideo = {},
        multiview = {}, replay = { _, _ -> }, record = { _, _, _ -> }, playVideo = { _, _ -> }, askNotifications = {}
    )
    val v = SportsView(host, false, settings, follows, matches, known, rememberClock(use24Hour), open = { page ->
        if (LiveTvGameLink.ready && page.startsWith(SportsPageName.GAME)) LiveTvGameLink.open(page.removePrefix(SportsPageName.GAME))
    }) { s ->
        // A team's page leads on to its games, so it needs somewhere to go back to.
        if (s is SportsSheet.One || LiveTvGameLink.ready && (s is SportsSheet.Team || s is SportsSheet.Players)) sheet = s
    }

    val pins = if (settings.pinnedScores) known.filter { it.id in pinned && it.state == GameState.LIVE && it.id != ev?.id } else emptyList()
    // Someone is looking at these scores, so they are kept as fresh as on the Sports page.
    if (panel || pins.isNotEmpty()) SportsOnScreen(repo)

    var goal by remember { mutableStateOf<SportsAlert?>(null) }
    DisposableEffect(settings.goalPopups, settings.hideScores) {
        SportsLive.watcher.value = if (settings.goalPopups && !settings.hideScores) ({ goal = it }) else null
        onDispose { SportsLive.watcher.value = null }
    }
    LaunchedEffect(goal) { if (goal != null) { delay(9_000); goal = null } }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        val high = maxHeight
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 16.dp)) {
            if (pins.isNotEmpty() && (wide || !panel && goal == null)) Row(Modifier.padding(top = if (controls) 72.dp else 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                pins.take(if (wide) 3 else 2).forEach { p -> ScoreChip(v, p, 16) { v.channel(p)?.let(::switchTo) } }
            }
            androidx.compose.animation.AnimatedVisibility(controls && !panel && goal == null && ev != null && ev.sides.size == 2 && settings.cornerCard, Modifier.align(Alignment.TopEnd).padding(top = if (wide) 72.dp else 116.dp), fadeIn(), fadeOut()) {
                if (ev != null) ScoreChip(v, ev, 22) { panel = true }
            }
            goal?.let { a -> GoalCard(v, a, Modifier.align(Alignment.TopEnd).padding(top = if (controls) 72.dp else 12.dp), here = a.event.id == ev?.id, close = { goal = null }) {
                goal = null
                if (a.event.id == ev?.id) panel = true else v.channel(a.event)?.let(::switchTo)
            } }
        }
        if (panel && ev != null) {
            BackHandler { panel = false }
            val shape = if (wide) RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp) else RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
            Column(
                Modifier.align(if (wide) Alignment.CenterEnd else Alignment.BottomCenter)
                    .then(if (wide) Modifier.fillMaxHeight().width(minOf(400.dp, maxWidth * .5f)) else Modifier.fillMaxWidth().height(high * .6f))
                    .clip(shape).background(Hub.page)
                    // Touches here are not for the player underneath.
                    .pointerInput(Unit) { detectTapGestures { } }
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(if (wide) WindowInsetsSides.Vertical + WindowInsetsSides.End else WindowInsetsSides.Bottom))
                    .padding(start = 14.dp)
            ) { GamePanel(v, ev) { panel = false } }
        }
    }
    sheet?.let { SportsSheets(v, it, remember { FrontState(0) }) { sheet = null } }
}

@Composable
private fun ScoreChip(v: SportsView, ev: SportsEvent, logo: Int, onClick: () -> Unit) {
    val s = ev.ordered(SportsCatalog.league(ev.leagueId)?.sport ?: Sport.OTHER)
    if (s.size != 2) return
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xB8000000)).clickable(role = Role.Button, onClick = onClick).heightIn(min = (logo + 18).dp).padding(horizontal = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        TeamLogo(s[0].team.logo, s[0].team.abbr, logo.dp)
        HubText(if (v.hide || !ev.hasScore) "v" else "${s[0].score} - ${s[1].score}", size = if (logo > 20) 16 else 13, weight = FontWeight.Bold, color = Color.White, maxLines = 1)
        TeamLogo(s[1].team.logo, s[1].team.abbr, logo.dp)
        if (!v.hide) ev.status?.let { HubText(it, size = 12, color = Color(0xCCFFFFFF), maxLines = 1) }
    }
}

@Composable
private fun GoalCard(v: SportsView, a: SportsAlert, modifier: Modifier, here: Boolean, close: () -> Unit, go: () -> Unit) {
    val s = a.event.ordered(a.league.sport)
    val channel = v.channel(a.event)
    Row(
        modifier.widthIn(max = 400.dp).clip(RoundedCornerShape(16.dp)).background(teamShade(a.team).copy(alpha = .7f).compositeOver(Color(0xFF0B0C0D)))
            .clickable(enabled = here || channel != null, role = Role.Button, onClick = go).padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        TeamLogo(a.team.logo, a.team.abbr, 40.dp)
        Column(Modifier.weight(1f, fill = false)) {
            HubText(if (a.final) say(Res.string.spt_full_time) else say(Res.string.spt_team_scored, a.team.name), size = 15, weight = FontWeight.Bold, color = Color.White, maxLines = 1)
            if (s.size == 2) HubText("${s[0].team.abbr} ${s[0].score.orEmpty()} - ${s[1].score.orEmpty()} ${s[1].team.abbr}", size = 14, color = Color(0xFFEEEEEE), maxLines = 1)
            if (!here && channel != null) Row(verticalAlignment = Alignment.CenterVertically) {
                HubIcon(Icons.Rounded.PlayArrow, Color.White, 16.dp)
                HubText(say(Res.string.spt_watch_on, channel.name), size = 13, weight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
            }
        }
        HubIconButton(Icons.Rounded.Close, say(Res.string.action_close), tint = Color.White, onClick = close)
    }
}

@Composable
private fun ColumnScope.GamePanel(v: SportsView, ev: SportsEvent, close: () -> Unit) {
    val d = rememberGameDetails(v.repo, ev)
    val s = ev.ordered(SportsCatalog.league(ev.leagueId)?.sport ?: Sport.OTHER)
    val tables by v.repo.standings.collectAsStateWithLifecycle()
    val table = tables[ev.leagueId]
    val tabs = tabsOf(v, ev, d, table != null && ev.sides.any { table.find(it.team.id) != null }).filter { it != GameTab.INFO && it != GameTab.MEETINGS }
    var picked by rememberSaveable(ev.id) { mutableStateOf(GameTab.EVENTS) }
    val at = if (picked in tabs) picked else tabs.first()
    Row(Modifier.fillMaxWidth().heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically) {
        HubText(if (s.size != 2) ev.title else "${s[0].team.abbr} ${if (v.hide || !ev.hasScore) "v" else "${s[0].score} - ${s[1].score}"} ${s[1].team.abbr}", Modifier.weight(1f), 18, FontWeight.Bold, maxLines = 1)
        if (!v.hide) ev.status?.let { HubText(it, size = 13, color = Hub.muted, maxLines = 1) }
        HubIconButton(Icons.Rounded.Close, say(Res.string.action_close), onClick = close)
    }
    if (tabs.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        tabs.forEach { t -> HubChip(say(t.title), t == at) { picked = t } }
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!d.ready) Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { Spinner() } else GameTabBody(v, ev, d, at, table)
        if (LiveTvGameLink.ready) HubButton(say(Res.string.spt_open_full_page), Modifier.fillMaxWidth()) { v.openGame(ev) }
    }
}
