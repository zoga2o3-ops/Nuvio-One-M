package com.nuvio.app.features.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.discord.DiscordChoices
import com.nuvio.app.features.discord.DiscordDoor
import com.nuvio.app.features.discord.DiscordHost
import com.nuvio.app.features.discord.DiscordState
import com.nuvio.app.features.player.PlayerSettingsRepository
import kotlin.time.Clock
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** One of several answers: what is kept, what it is called, and a line of help. */
private class DiscordOption(val value: String, val title: StringResource, val help: StringResource? = null)

/** A setting with a list of answers. */
private enum class DiscordList(val title: StringResource, val options: List<DiscordOption>, val get: (DiscordChoices) -> String, val set: (DiscordChoices, String) -> DiscordChoices) {
    Line(Res.string.discord_line, listOf(DiscordOption(DiscordChoices.TITLE, Res.string.discord_line_title), DiscordOption(DiscordChoices.APP, Res.string.discord_line_app, Res.string.discord_line_app_help)), { it.line }, { c, v -> c.copy(line = v) }),
    Episode(
        Res.string.discord_episode,
        listOf(DiscordOption(DiscordChoices.FULL, Res.string.discord_episode_full), DiscordOption(DiscordChoices.NUMBER, Res.string.discord_episode_number, Res.string.discord_episode_number_help), DiscordOption(DiscordChoices.NONE, Res.string.discord_episode_none)),
        { it.episode }, { c, v -> c.copy(episode = v) },
    ),
    Logo(
        Res.string.discord_logo, listOf(DiscordOption("", Res.string.discord_logo_match)) + AppIconOption.entries.map { DiscordOption(it.name, it.labelResource) },
        { it.logo }, { c, v -> c.copy(logo = v) },
    ),
    First(Res.string.discord_button1, BUTTONS, { it.button1 }, { c, v -> c.copy(button1 = v) }),
    Second(Res.string.discord_button2, BUTTONS, { it.button2 }, { c, v -> c.copy(button2 = v) }),
    Type(
        Res.string.discord_type,
        listOf(DiscordOption(DiscordChoices.AUTO, Res.string.discord_type_auto, Res.string.discord_type_auto_help), DiscordOption(DiscordChoices.PLAY, Res.string.discord_type_play, Res.string.discord_type_play_help)),
        { it.type }, { c, v -> c.copy(type = v) },
    ),
    Status(
        Res.string.discord_status,
        listOf(DiscordOption("online", Res.string.discord_status_online), DiscordOption("idle", Res.string.discord_status_idle), DiscordOption("dnd", Res.string.discord_status_dnd)),
        { it.status }, { c, v -> c.copy(status = v) },
    ),
}

private val BUTTONS: List<DiscordOption>
    get() = listOf(
        DiscordOption(DiscordChoices.GET, Res.string.discord_button_get), DiscordOption(DiscordChoices.ABOUT, Res.string.discord_button_about, Res.string.discord_button_about_help),
        DiscordOption(DiscordChoices.PARTY, Res.string.discord_button_party, Res.string.discord_button_party_help), DiscordOption(DiscordChoices.NONE, Res.string.discord_button_none),
    )

internal fun LazyListScope.discordSettingsContent(isTablet: Boolean) {
    item { DiscordHost.door?.let { DiscordSettings(it, isTablet) } }
}

@Composable
private fun DiscordSettings(door: DiscordDoor, tablet: Boolean) {
    val state by door.state.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (state.connected) DiscordConnected(door, state, tablet) else DiscordConnect(door, state)
    }
}

@Composable
private fun DiscordConnect(door: DiscordDoor, state: DiscordState) {
    val tokens = MaterialTheme.nuvio
    val open = LocalUriHandler.current
    DisposableEffect(door) { onDispose { if (!door.state.value.connected) door.stopConnecting() } }
    var opened by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(state.code) {
        val code = state.code ?: return@LaunchedEffect
        if (opened != code.code) { opened = code.code; runCatching { open.openUri(code.link) } }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(stringResource(Res.string.discord_intro), style = MaterialTheme.typography.bodyLarge, color = tokens.colors.textSecondary)
        val code = state.code
        when {
            !state.asking || state.failed -> {
                if (state.failed) Text(stringResource(Res.string.discord_failed), style = MaterialTheme.typography.bodyMedium, color = tokens.colors.danger)
                Button(onClick = door::connect, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text(stringResource(if (state.failed) Res.string.action_retry else Res.string.discord_connect), fontWeight = FontWeight.SemiBold)
                }
            }
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(
                        stringResource(if (code == null) Res.string.discord_getting_code else Res.string.discord_approve),
                        style = MaterialTheme.typography.bodyLarge, color = tokens.colors.textPrimary,
                    )
                }
                if (code != null) {
                    Text(code.code, Modifier.fillMaxWidth(), style = MaterialTheme.typography.headlineSmall, color = tokens.colors.textPrimary, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    Button(onClick = { runCatching { open.openUri(code.link) } }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(Res.string.discord_open_page)) }
                }
                OutlinedButton(onClick = door::stopConnecting, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(Res.string.action_cancel)) }
            }
        }
        Text(stringResource(Res.string.discord_page), style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textMuted)
    }
}

@Composable
private fun DiscordConnected(door: DiscordDoor, state: DiscordState, tablet: Boolean) {
    val c = state.choices
    val private = PlayerSettingsRepository.uiState.collectAsStateWithLifecycle().value.privateViewingEnabled
    var sheet by rememberSaveable { mutableStateOf<String?>(null) }

    @Composable
    fun switch(title: StringResource, on: Boolean, help: String? = null, enabled: Boolean = c.all, change: (DiscordChoices) -> DiscordChoices) =
        SettingsSwitchRow(title = stringResource(title), description = help, checked = on, enabled = enabled, isTablet = tablet, onCheckedChange = { door.choose(change) })

    @Composable
    fun list(l: DiscordList) = SettingsNavigationRow(
        title = stringResource(l.title), description = null, enabled = c.all, isTablet = tablet,
        trailingContent = { DiscordValue(stringResource((l.options.firstOrNull { it.value == l.get(c) } ?: l.options.first()).title)) },
        onClick = { sheet = l.name },
    )

    @Composable
    fun section(title: StringResource?, vararg rows: @Composable () -> Unit) {
        val group = @Composable {
            SettingsGroup(isTablet = tablet) {
                rows.forEachIndexed { i, row -> if (i > 0) SettingsGroupDivider(isTablet = tablet); row() }
            }
        }
        if (title == null) group() else SettingsSection(title = stringResource(title), isTablet = tablet) { group() }
    }

    val now = remember(c.until) { mutableStateOf(Clock.System.now().toEpochMilliseconds()) }
    LaunchedEffect(c.until) { val left = c.until - now.value; if (left > 0) { delay(left + 200); now.value = c.until + 1 } }
    val resting = c.until > now.value

    section(
        null,
        {
            SettingsNavigationRow(
                title = if (state.name.isEmpty()) stringResource(Res.string.discord_connected) else stringResource(Res.string.discord_connected_as, state.name),
                description = stringResource(Res.string.discord_tap_leave), isTablet = tablet, onClick = { sheet = LEAVE },
            )
        },
        { switch(Res.string.discord_show, c.all, stringResource(if (private) Res.string.discord_rpc_private_viewing_notice else Res.string.discord_show_help), enabled = true) { it.copy(all = !it.all) } },
        {
            switch(Res.string.discord_break, resting, if (resting) stringResource(Res.string.discord_break_until, door.clock(c.until)) else stringResource(Res.string.discord_break_help)) {
                it.copy(until = if (resting) 0L else Clock.System.now().toEpochMilliseconds() + 3_600_000L)
            }
        },
    )
    section(
        Res.string.discord_what,
        { switch(Res.string.discord_movies, c.movies) { it.copy(movies = !it.movies) } },
        { switch(Res.string.discord_live_tv, c.live) { it.copy(live = !it.live) } },
        { SettingsSwitchRow(title = "OneTube", checked = c.tube, enabled = c.all, isTablet = tablet, onCheckedChange = { door.choose { it.copy(tube = !it.tube) } }) },
        { switch(Res.string.discord_music, c.music) { it.copy(music = !it.music) } },
        { switch(Res.string.discord_idle_title, c.browsing, stringResource(Res.string.discord_browsing)) { it.copy(browsing = !it.browsing) } },
        {
            SettingsNavigationRow(
                title = stringResource(Res.string.discord_hidden), description = null, isTablet = tablet,
                trailingContent = { DiscordValue(if (c.hidden.isEmpty()) stringResource(Res.string.discord_hidden_none) else c.hidden.size.toString()) }, onClick = { sheet = HIDDEN },
            )
        },
    )
    section(
        Res.string.discord_looks,
        { list(DiscordList.Line) },
        { list(DiscordList.Episode) },
        { switch(Res.string.discord_picture, c.picture, stringResource(Res.string.discord_picture_help)) { it.copy(picture = !it.picture) } },
        { list(DiscordList.Logo) },
        { switch(Res.string.discord_time, c.time) { it.copy(time = !it.time) } },
        { switch(Res.string.discord_road_title, c.road, stringResource(Res.string.discord_road_help)) { it.copy(road = !it.road) } },
        { switch(Res.string.discord_hide_paused, c.hidePaused) { it.copy(hidePaused = !it.hidePaused) } },
    )
    section(Res.string.discord_buttons, { list(DiscordList.First) }, { list(DiscordList.Second) })
    Text(stringResource(Res.string.discord_buttons_help), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.nuvio.colors.textMuted)
    section(
        Res.string.discord_more,
        { list(DiscordList.Type) },
        { list(DiscordList.Status) },
        { switch(Res.string.discord_same, c.same, stringResource(Res.string.discord_same_help), enabled = true) { it.copy(same = !it.same) } },
        {
            SettingsNavigationRow(
                title = stringResource(Res.string.discord_test), description = stringResource(if (state.testing) Res.string.discord_test_on else Res.string.discord_test_help),
                enabled = !state.testing, isTablet = tablet, onClick = door::test,
            )
        },
    )

    when (val s = sheet) {
        null -> Unit
        LEAVE -> DiscordSheet(stringResource(Res.string.discord_leave_title), stringResource(Res.string.discord_leave_text), { sheet = null }) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { sheet = null }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(Res.string.action_cancel)) }
                Button(onClick = { sheet = null; door.disconnect() }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(Res.string.discord_leave)) }
            }
        }
        HIDDEN -> DiscordSheet(stringResource(Res.string.discord_hidden), stringResource(Res.string.discord_hidden_help) + " " + stringResource(Res.string.discord_hidden_add), { sheet = null }) {
            c.hidden.forEach { (id, name) -> DiscordRow(name, stringResource(Res.string.discord_hidden_remove), null) { door.choose { it.copy(hidden = it.hidden - id) } } }
        }
        else -> DiscordList.entries.firstOrNull { it.name == s }?.let { l ->
            DiscordSheet(stringResource(l.title), null, { sheet = null }) {
                l.options.forEach { o -> DiscordRow(stringResource(o.title), o.help?.let { stringResource(it) }, o.value == l.get(c)) { door.choose { l.set(it, o.value) }; sheet = null } }
            }
        }
    }
}

private const val LEAVE = "leave"
private const val HIDDEN = "hidden"

@Composable
private fun DiscordValue(text: String) =
    Text(text, Modifier.widthIn(max = 180.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.nuvio.colors.textMuted, textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis)

/** A sheet closes with a tap outside, a swipe down or the system's back. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiscordSheet(title: String, text: String?, onClose: () -> Unit, content: @Composable () -> Unit) {
    val tokens = MaterialTheme.nuvio
    NuvioModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().heightIn(max = 640.dp).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(title, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge, color = tokens.colors.textPrimary, fontWeight = FontWeight.SemiBold)
            if (text != null) Text(text, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textMuted)
            content()
        }
    }
}

/** [chosen] null: not one of several answers, only something to tap. */
@Composable
private fun DiscordRow(title: String, help: String?, chosen: Boolean?, onClick: () -> Unit) {
    val tokens = MaterialTheme.nuvio
    Row(
        Modifier.fillMaxWidth().clickable(role = if (chosen == null) Role.Button else Role.RadioButton, onClick = onClick)
            .then(if (chosen == null) Modifier else Modifier.semantics { selected = chosen })
            .heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = tokens.colors.textPrimary)
            if (help != null) Text(help, style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textMuted)
        }
        if (chosen == true) Icon(Icons.Rounded.Check, contentDescription = null, tint = tokens.colors.accent)
    }
}
