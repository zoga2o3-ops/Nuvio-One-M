package com.nuvio.app.livetv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import com.nuvio.app.features.livetv.LiveTvHost
import com.nuvio.app.hub.*
import com.nuvio.app.livetv.LiveTv
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.sports.EventSource
import com.nuvio.app.livetv.sports.GameState
import com.nuvio.app.livetv.sports.SportsAuto
import com.nuvio.app.livetv.sports.SportsEvent
import com.nuvio.app.livetv.sports.SportsFollows
import com.nuvio.app.livetv.sports.SportsSettings
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * Wherever you are in the app: a message when a game you asked about (or a team you follow) is about
 * to start, and, when stringResource(Res.string.live_tv_ui_switch_to_the_game) is on, the channel comes up by itself a minute before it
 * starts, with ten seconds' warning to cancel.
 */
@Composable
fun LiveTvSportsHost() {
    val context = LocalContext.current.applicationContext
    val live = remember { LiveTv.get(context) }
    val followsJson by live.prefs.sportsMineJson.collectAsStateWithLifecycle(null)
    val settingsJson by live.prefs.sportsSettingsJson.collectAsStateWithLifecycle(null)
    val follows = remember(followsJson) { SportsFollows.fromJson(followsJson) }
    val settings = remember(settingsJson) { SportsSettings.fromJson(settingsJson) }
    val watching = follows.reminders.isNotEmpty() ||
        (settings.remindMyTeams && (follows.teams.isNotEmpty() || follows.leagues.isNotEmpty() || follows.pins.isNotEmpty()))
    if (!watching) return

    val repo = live.sports
    var due by remember { mutableStateOf<Pair<SportsEvent, String>?>(null) }
    var armed by remember { mutableStateOf<Pair<SportsEvent, LiveChannel>?>(null) }
    var countdown by remember { mutableStateOf<Pair<SportsEvent, LiveChannel>?>(null) }
    val shown = remember { HashSet<String>() }

    fun switchNow(ev: SportsEvent, ch: LiveChannel) {
        armed = null; countdown = null; due = null
        repo.dropReminder(ev.id)
        com.nuvio.app.livetv.player.LiveTvReconnect.arm(ch.url, ch.key)
        LiveTvHost.playFromBrowse?.invoke(liveTvRequest(ch, live.repository.programs.value[ch.key], System.currentTimeMillis()))
    }

    // A minute before the start: ten seconds' warning, then the switch.
    LaunchedEffect(armed) {
        val (ev, ch) = armed ?: return@LaunchedEffect
        val at = maxOf(ev.startMs - 60_000L, System.currentTimeMillis() + 10_000L)
        delay((at - 10_000L - System.currentTimeMillis()).coerceAtLeast(0L))
        if (armed?.first?.id != ev.id) return@LaunchedEffect
        due = null
        countdown = ev to ch
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(15_000)
            if (due != null || countdown != null) continue
            val s = repo.settings.value
            val f = repo.follows.value
            val now = System.currentTimeMillis()
            val lead = s.remindMinutes.coerceAtLeast(0) * 60_000L
            val events = repo.known.value
            val manual = f.reminders.mapNotNull { r -> events.firstOrNull { it.id == r.eventId } }
            val auto = if (s.remindMyTeams) events.filter { ev ->
                ev.state == GameState.PRE && ev.hasTime && ev.source != EventSource.GUIDE && SportsAuto.isFollowedGame(ev, f)
            } else emptyList()
            val next = (manual + auto).distinctBy { it.id }.firstOrNull { ev ->
                ev.id !in shown && ev.hasTime && now >= ev.startMs - lead - 30_000 && now < ev.startMs + 10 * 60_000L
            }
            if (next != null) {
                shown += next.id
                val best = repo.bestChannel(next.id)?.takeIf { it.sure }?.channel
                if (best != null && repo.switchesFor(next)) armed = next to best
                val mins = ((next.startMs - now) / 60_000L).toInt()
                due = next to when {
                    mins <= 0 -> "Starting now"
                    mins == 1 -> "Starting in a minute"
                    else -> "Starting in $mins minutes"
                }
            }
            // Reminders for games long over are cleared away.
            runCatching {
                if (f.reminders.any { it.startMs < now - 3 * 60 * 60_000L }) {
                    repo.updateFollows { it.copy(reminders = it.reminders.filter { r -> r.startMs >= now - 3 * 60 * 60_000L }) }
                }
            }
        }
    }

    countdown?.let { (ev, ch) ->
        val stay = { armed = null; countdown = null; repo.dropReminder(ev.id) }
        HubSheet(stringResource(Res.string.live_tv_ui_switching_to_the_game), stay, stringResource(Res.string.live_tv_ui_game_switch, ev.title, ch.name), canClose = false, footer = {
            HubButton(stringResource(Res.string.action_cancel), Modifier.weight(1f)) { close(stay) }
            HubButton(stringResource(Res.string.live_tv_ui_switch_now), Modifier.weight(1f), primary = true) { close { switchNow(ev, ch) } }
        }) {}
        LaunchedEffect(ev.id) {
            delay(10_000)
            if (countdown?.first?.id == ev.id) switchNow(ev, ch)
        }
    }
    due?.let { (ev, heading) ->
        val best = repo.bestChannel(ev.id)?.channel
        val switching = armed?.takeIf { it.first.id == ev.id }?.second
        val skip = { due = null; armed = null; repo.dropReminder(ev.id) }
        HubSheet(
            heading, { due = null; if (armed?.first?.id != ev.id) repo.dropReminder(ev.id) },
            ev.title + "\n" + (best?.let { stringResource(Res.string.ltv_game_on, it.name) } ?: stringResource(Res.string.live_tv_ui_no_channel_found_for_this_game_yet)) +
                (switching?.let { "\n" + stringResource(Res.string.ltv_game_switching, it.name) } ?: ""),
            footer = {
                HubButton(stringResource(if (switching != null) Res.string.live_tv_ui_don_t_switch else Res.string.live_tv_ui_dismiss), Modifier.weight(1f)) { close(skip) }
                if (best != null) HubButton(stringResource(Res.string.live_tv_ui_watch), Modifier.weight(1f), primary = true) { close { switchNow(ev, best) } }
            }
        ) {}
    }
}
