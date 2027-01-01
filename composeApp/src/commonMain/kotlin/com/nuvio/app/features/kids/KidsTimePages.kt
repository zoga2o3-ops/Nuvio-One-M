package com.nuvio.app.features.kids

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.player.MiniPlayerController
import com.nuvio.app.features.player.PlayerSettingsRepository
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/** "2 h 15 min" */
@Composable
internal fun kidsLength(minutes: Int): String = when {
    minutes < 60 -> stringResource(Res.string.kids_time_min, minutes)
    minutes % 60 == 0 -> stringResource(Res.string.kids_time_h, minutes / 60)
    else -> stringResource(Res.string.kids_time_h_min, minutes / 60, minutes % 60)
}

internal fun kidsClockTime(minute: Int, use24Hour: Boolean): String {
    val h = minute / 60 % 24
    val m = (minute % 60).toString().padStart(2, '0')
    return if (use24Hour) "${h.toString().padStart(2, '0')}:$m" else "${if (h % 12 == 0) 12 else h % 12}:$m ${if (h < 12) "AM" else "PM"}"
}

@Composable
private fun kidsClockTime(minute: Int): String = kidsClockTime(minute, PlayerSettingsRepository.uiState.collectAsStateWithLifecycle().value.playerClock24Hour)

@Composable
private fun kidsLimit(minutes: Int): String = if (minutes == 0) stringResource(Res.string.kids_time_none) else kidsLength(minutes)

@Composable
private fun kidsMore(minutes: Int): String = if (minutes == KidsTime.REST) stringResource(Res.string.kids_add_rest) else kidsLength(minutes)

@Composable
internal fun kidsLimitLine(t: KidsTime): String =
    if (!t.limit) stringResource(Res.string.kids_time_off) else stringResource(Res.string.kids_time_line, kidsLimit(t.week), kidsLimit(t.weekend))

@Composable
internal fun kidsHoursLine(t: KidsTime): String = if (!t.hours) stringResource(Res.string.kids_time_off) else stringResource(
    Res.string.kids_time_line, stringResource(Res.string.kids_hours_range, kidsClockTime(t.weekFrom), kidsClockTime(t.weekUntil)),
    stringResource(Res.string.kids_hours_range, kidsClockTime(t.weekendFrom), kidsClockTime(t.weekendUntil)),
)

/** What is left today, in a few words. */
@Composable
internal fun kidsToday(time: KidsTime, day: KidsDay, now: KidsMoment): String {
    val left = KidsClock.left(time, day, now)
    return when {
        day.free -> stringResource(Res.string.kids_free_today)
        left == KidsClock.NO_LIMIT -> stringResource(Res.string.kids_none_today)
        KidsClock.closed(time, day, now) -> stringResource(Res.string.kids_closed_until, kidsClockTime(KidsClock.opens(time, now).first))
        left == 0 -> stringResource(Res.string.kids_up)
        KidsClock.ofHours(time, day, now) < KidsClock.ofLimit(time, day, now) -> stringResource(Res.string.kids_can_until, kidsClockTime((now.second + left) / 60))
        else -> stringResource(Res.string.kids_left_today, kidsLength(KidsClock.shown(left)))
    }
}

/** The day of kids profile [profile] on the parent's page. */
@Composable
internal fun KidsTodayCard(profile: Int, time: KidsTime) {
    val colors = MaterialTheme.nuvio.colors
    val days by KidsWatch.days.collectAsStateWithLifecycle()
    val moment by KidsWatch.moment.collectAsStateWithLifecycle()
    val elsewhere by KidsWatch.elsewhere.collectAsStateWithLifecycle()
    val shared by KidsWatch.shared.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(profile, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                KidsWatch.look()
                KidsWatch.exchange(profile)
                delay(20_000)
            }
        }
    }
    val day = (days[profile] ?: KidsWatch.day(profile)).at(moment)
    val limit = time.minutes(moment.weekend).takeIf { it > 0 && !day.free }
    val used = kidsLength(day.seconds / 60)
    KidsGroup {
        Column(Modifier.padding(16.dp)) {
            Text(kidsToday(time, day, moment), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
            Text(
                when {
                    limit == null -> stringResource(Res.string.kids_used, used)
                    day.extra > 0 -> stringResource(Res.string.kids_used_extra, used, kidsLength(limit + day.extra), kidsLength(day.extra))
                    else -> stringResource(Res.string.kids_used_of, used, kidsLength(limit))
                },
                style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary,
            )
            elsewhere[profile]?.let { Text(stringResource(Res.string.kids_watching, it.title, it.where), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary) }
            if (limit != null) Box(Modifier.padding(top = 14.dp).fillMaxWidth().height(8.dp).clip(CircleShape).background(colors.surfaceElevated)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth((day.seconds / 60f / (limit + day.extra)).coerceIn(0f, 1f)).background(colors.accent))
            }
            if (KidsClock.left(time, day, moment) != KidsClock.NO_LIMIT) KidsTime.MORE.chunked(2).forEach { pair ->
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { m ->
                        val text = if (m == KidsTime.REST) kidsMore(m) else stringResource(Res.string.kids_add_some, kidsMore(m))
                        Box(
                            Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(colors.surfaceElevated).clickable(role = Role.Button) {
                                KidsGate.pin(Res.string.kids_add, profile) { KidsWatch.add(profile, m) }
                            }.padding(horizontal = 10.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = colors.textPrimary, textAlign = TextAlign.Center) }
                    }
                }
            }
            if (!shared) Text(stringResource(Res.string.kids_time_here), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KidsLimitPage(open: KidsSetup.Open, rules: KidsRules, onBack: () -> Unit) = KidsList(stringResource(Res.string.kids_time), onBack) {
    fun set(how: (KidsTime) -> KidsTime) = KidsSetup.change(open.profile) { it.copy(time = how(it.time)) }
    item { KidsGroup { KidsRow(stringResource(Res.string.kids_time), stringResource(Res.string.kids_time_note), onClick = { set { it.copy(limit = !it.limit) } }) { KidsSwitch(rules.time.limit) } } }
    if (rules.time.limit) {
        listOf(false, true).forEach { weekend ->
            item { KidsHeading(stringResource(if (weekend) Res.string.kids_weekend else Res.string.kids_week)) }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    KidsTime.CHOICES.forEach { m -> KidsChip(kidsLimit(m), rules.time.minutes(weekend) == m) { set { if (weekend) it.copy(weekend = m) else it.copy(week = m) } } }
                }
            }
        }
        item { KidsNote(stringResource(Res.string.kids_time_midnight)) }
    }
}

@Composable
internal fun KidsHoursPage(open: KidsSetup.Open, rules: KidsRules, onBack: () -> Unit) = KidsList(stringResource(Res.string.kids_hours), onBack) {
    fun set(how: (KidsTime) -> KidsTime) = KidsSetup.change(open.profile) { it.copy(time = how(it.time)) }
    item { KidsGroup { KidsRow(stringResource(Res.string.kids_hours), stringResource(Res.string.kids_hours_note), onClick = { set { it.copy(hours = !it.hours) } }) { KidsSwitch(rules.time.hours) } } }
    if (rules.time.hours) {
        listOf(false, true).forEach { weekend ->
            item { KidsHeading(stringResource(if (weekend) Res.string.kids_weekend else Res.string.kids_week)) }
            item {
                KidsGroup {
                    KidsHour(stringResource(Res.string.kids_from), kidsClockTime(rules.time.from(weekend))) { by -> set { it.moved(weekend, true, by) } }
                    HorizontalDivider(color = MaterialTheme.nuvio.colors.borderSubtle)
                    KidsHour(stringResource(Res.string.kids_until), kidsClockTime(rules.time.until(weekend))) { by -> set { it.moved(weekend, false, by) } }
                }
            }
        }
        item { KidsNote(stringResource(Res.string.kids_hours_about)) }
    }
}

@Composable
private fun KidsHour(name: String, value: String, onMove: (Int) -> Unit) = Row(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    val colors = MaterialTheme.nuvio.colors
    @Composable
    fun Step(icon: ImageVector, label: String, by: Int) = Box(
        Modifier.size(48.dp).clip(CircleShape).background(colors.surfaceElevated).clickable(role = Role.Button) { onMove(by) }, contentAlignment = Alignment.Center,
    ) { Icon(icon, "$name: $label", Modifier.size(22.dp), tint = colors.textPrimary) }
    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
    Step(Icons.Rounded.Remove, stringResource(Res.string.kids_earlier), -KidsTime.STEP)
    Text(value, Modifier.widthIn(min = 92.dp), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary, textAlign = TextAlign.Center)
    Step(Icons.Rounded.Add, stringResource(Res.string.kids_later), KidsTime.STEP)
}

/** How long a parent adds, after the PIN. */
@Composable
internal fun KidsAddSheet(profile: Int) = DialogSurface(onDismissRequest = KidsGate::close) {
    val moment by KidsWatch.moment.collectAsStateWithLifecycle()
    KidsSheetText(stringResource(Res.string.kids_add_title), kidsToday(KidsProfiles.rules(profile).time, KidsWatch.day(profile), moment))
    KidsTime.MORE.forEach { m -> KidsButton(kidsMore(m)) { KidsGate.close(); KidsWatch.add(profile, m) } }
    KidsButton(stringResource(Res.string.kids_cancel), quiet = true, onClick = KidsGate::close)
}

/** Whether the kids profile in use has to stop now. */
@Composable
fun kidsOver(): Boolean {
    val over by KidsWatch.over.collectAsStateWithLifecycle()
    val parent by KidsProfiles.parentHere.collectAsStateWithLifecycle()
    return over && !parent
}

/** Over every page of a kids profile: the end of its time, and the word that it is near. */
@Composable
fun KidsTimeHost(modifier: Modifier, onSwitch: () -> Unit) {
    val note by KidsWatch.note.collectAsStateWithLifecycle()
    LaunchedEffect(note) {
        val m = note ?: return@LaunchedEffect
        KidsWatch.noted()
        NuvioToastController.show(getString(Res.string.kids_left, getString(Res.string.kids_time_min, m)), 5_000)
    }
    if (!kidsOver()) return
    LaunchedEffect(Unit) { MiniPlayerController.close() }
    PlatformBackHandler(enabled = true) {}
    KidsTimeUp(modifier, onSwitch)
}

@Composable
internal fun KidsTimeUp(modifier: Modifier, onSwitch: () -> Unit) {
    val colors = MaterialTheme.nuvio.colors
    val rules by KidsProfiles.active.collectAsStateWithLifecycle()
    val days by KidsWatch.days.collectAsStateWithLifecycle()
    val moment by KidsWatch.moment.collectAsStateWithLifecycle()
    val profile = KidsProfiles.id
    val day = (days[profile] ?: KidsDay()).at(moment)
    val closed = KidsClock.closed(rules.time, day, moment)
    Box(modifier.fillMaxSize().background(colors.background).clickable(enabled = false) {}, contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 460.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val about = if (closed) {
                val (at, tomorrow) = KidsClock.opens(rules.time, moment)
                stringResource(if (tomorrow) Res.string.kids_opens_tomorrow else Res.string.kids_opens_today, kidsClockTime(at))
            } else stringResource(Res.string.kids_up_text, kidsLength(day.seconds / 60))
            KidsSheetText(
                stringResource(if (closed) Res.string.kids_closed_title else Res.string.kids_up_title),
                if (KidsWatch.stopped) about + " " + stringResource(Res.string.kids_up_saved) else about,
            )
            KidsButton(stringResource(Res.string.kids_add), main = true) { KidsGate.addTime(profile) }
            KidsButton(stringResource(Res.string.kids_me_switch)) { KidsGate.leave(null, onSwitch) }
            Text(stringResource(Res.string.kids_up_pin), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, textAlign = TextAlign.Center)
        }
    }
}

/** What is left today, on Home. Nothing when there is no limit. */
@Composable
fun KidsTimeLeft(modifier: Modifier = Modifier) {
    val rules by KidsProfiles.active.collectAsStateWithLifecycle()
    if (!rules.on || !rules.time.any) return
    val days by KidsWatch.days.collectAsStateWithLifecycle()
    val moment by KidsWatch.moment.collectAsStateWithLifecycle()
    val day = (days[KidsProfiles.id] ?: KidsDay()).at(moment)
    if (KidsClock.left(rules.time, day, moment) == KidsClock.NO_LIMIT) return
    val colors = MaterialTheme.nuvio.colors
    Text(
        kidsToday(rules.time, day, moment), modifier.clip(CircleShape).background(colors.surfaceCard).padding(horizontal = 14.dp, vertical = 7.dp),
        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = colors.textPrimary,
    )
}
