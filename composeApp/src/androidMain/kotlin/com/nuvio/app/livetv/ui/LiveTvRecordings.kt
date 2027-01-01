package com.nuvio.app.livetv.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import com.nuvio.app.hub.*
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.record.LiveTvRecorder
import com.nuvio.app.livetv.record.LiveTvRecording
import com.nuvio.app.livetv.record.RecordingSchedule
import com.nuvio.app.livetv.record.RecordingStatus
import com.nuvio.app.livetv.record.RecordingStorage
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private val CardBg = Color(0xFF1B1B1F)
private val Accent = Color(0xFFE53935)

private fun whenText(ms: Long): String =
    SimpleDateFormat("EEE d MMM, h:mm a", Locale.getDefault()).format(Date(ms))

private fun lengthText(sec: Double): String {
    val total = sec.toInt()
    val h = total / 3600
    val m = (total % 3600) / 60
    return if (h > 0) "${h}h ${m}m" else "${m} min"
}

/** The Recordings tab: what's recording now, what's set to record, and what's saved. */
@Composable
fun RecordingsList(
    recordings: List<LiveTvRecording>,
    schedules: List<RecordingSchedule>,
    freeBytes: Long,
    onPlay: (LiveTvRecording) -> Unit,
    onStop: (LiveTvRecording) -> Unit,
    onDelete: (LiveTvRecording) -> Unit,
    onCancelSchedule: (RecordingSchedule) -> Unit,
    shareReady: Boolean = false,
    combining: LiveTvRecorder.CombineProgress? = null,
    series: List<com.nuvio.app.livetv.record.SeriesRule> = emptyList(),
    onRemoveSeries: (com.nuvio.app.livetv.record.SeriesRule) -> Unit = {},
    onKeepLast: (com.nuvio.app.livetv.record.SeriesRule, Int) -> Unit = { _, _ -> },
    resumeOf: (LiveTvRecording) -> Pair<Long, Long>? = { null },
    watchedOf: (LiveTvRecording) -> Boolean = { false },
    onPlayFromStart: ((LiveTvRecording) -> Unit)? = null,
) {
    var opened by remember { mutableStateOf<LiveTvRecording?>(null) }
    var confirmDelete by remember { mutableStateOf<LiveTvRecording?>(null) }
    var openedSoon by remember { mutableStateOf<RecordingSchedule?>(null) }
    var openedSeries by remember { mutableStateOf<String?>(null) }
    val now = System.currentTimeMillis()
    val active = recordings.filter { it.isRecording }
    val saved = recordings.filter { !it.isRecording }

    LazyColumn(
        contentPadding = PaddingValues(0.dp, 0.dp, 0.dp, 104.dp),
    ) {
        if (combining != null) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(16.dp)).background(Hub.raised).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(stringResource(Res.string.live_tv_ui_combining), style = MaterialTheme.typography.titleSmall)
                    Text(combining.title, style = MaterialTheme.typography.bodySmall, color = LocalContentColor.current.copy(alpha = 0.6f))
                    LinearProgressIndicator(
                        progress = { if (combining.totalBytes > 0) combining.doneBytes.toFloat() / combining.totalBytes else 0f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        stringResource(
                            Res.string.live_tv_ui_combine_working,
                            RecordingStorage.sizeLabel(combining.doneBytes),
                            RecordingStorage.sizeLabel(combining.totalBytes),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalContentColor.current.copy(alpha = 0.6f),
                    )
                }
            }
        }
        if (recordings.isEmpty() && schedules.isEmpty() && series.isEmpty()) item { LiveNothing(stringResource(Res.string.live_tv_ui_nothing_recorded_yet)) }
        if (active.isNotEmpty()) item {
            HubHeading(stringResource(Res.string.live_tv_ui_recording_now), first = true)
            LiveRows {
                active.forEach { r ->
                    HubItem(
                        r.title, sub = r.channelName + ", " + stringResource(Res.string.ltv_until, clockText(r.stopAtMs)), lead = { RecordingMark(r) },
                        end = { Box(Modifier.size(12.dp).clip(CircleShape).background(LiveRed)) }
                    ) { opened = r }
                }
            }
        }
        if (schedules.isNotEmpty()) item {
            HubHeading(stringResource(Res.string.ltv_coming_up), first = active.isEmpty())
            LiveRows {
                schedules.forEach { s ->
                    HubItem(
                        s.title, sub = whenText(s.startMs) + ", " + s.channel.name + if (s.useCatchup) ", " + stringResource(Res.string.live_tv_ui_saved_from_catchup) else "",
                        lead = { LiveMark(Icons.Rounded.Schedule) }, end = { HubIcon(Icons.Rounded.MoreVert, Hub.muted) }
                    ) { openedSoon = s }
                }
            }
        }
        if (series.isNotEmpty()) item {
            HubHeading(stringResource(Res.string.ltv_every_airing), first = active.isEmpty() && schedules.isEmpty())
            LiveRows {
                series.forEach { rule ->
                    HubItem(rule.title, sub = rule.channel.name + ", " + keeping(rule.keepLast), lead = { LiveMark(Icons.Rounded.Repeat) }, end = { HubIcon(Icons.Rounded.MoreVert, Hub.muted) }) { openedSeries = rule.id }
                }
            }
        }
        if (saved.isNotEmpty()) {
            item { HubHeading(stringResource(Res.string.ltv_saved), first = active.isEmpty() && schedules.isEmpty() && series.isEmpty()) }
            items(saved, key = { it.id }) { r ->
                val failed = r.status == RecordingStatus.FAILED
                val line = if (failed) r.problem ?: stringResource(Res.string.live_tv_ui_couldnt_be_recorded)
                else listOfNotNull(lengthText(r.durationSec), whenText(r.startedAtMs), RecordingStorage.sizeLabel(r.sizeBytes), r.problem).joinToString(", ")
                HubItem(
                    r.title, sub = line, subColor = if (failed) Hub.bad else Hub.muted, lead = { RecordingMark(r) },
                    end = { if (watchedOf(r)) HubIcon(Icons.Rounded.Check, Hub.accent, 20.dp, stringResource(Res.string.ltv_watched)) else HubIcon(Icons.Rounded.MoreVert, Hub.muted) }
                ) { opened = r }
                HubLine()
            }
        }
        item { HubNote(stringResource(Res.string.ltv_room_left, RecordingStorage.sizeLabel(freeBytes))) }
    }
    opened?.let { r ->
        val done = { opened = null }
        HubSheet(r.title, done, listOf(r.channelName, if (r.isRecording) stringResource(Res.string.ltv_until, clockText(r.stopAtMs)) else whenText(r.startedAtMs)).joinToString(", "), lead = { RecordingMark(r) }) {
            r.problem?.let { HubInfo(it) }
            if (r.isRecording) {
                HubGroup(inSheet = true) { HubItem(stringResource(Res.string.live_tv_ui_watch), icon = Icons.Rounded.PlayArrow) { close { done(); onPlay(r) } } }
                HubGroup(inSheet = true) { HubItem(stringResource(Res.string.live_tv_ui_stop_recording), sub = stringResource(Res.string.ltv_stop_line), icon = Icons.Rounded.Stop, bad = true) { close { done(); onStop(r) } } }
            } else {
                val at = resumeOf(r)?.first ?: 0L
                if (r.status != RecordingStatus.FAILED) HubGroup(inSheet = true) {
                    HubItem(
                        stringResource(if (at > 5_000L) Res.string.action_resume else Res.string.action_play), icon = Icons.Rounded.PlayArrow,
                        sub = if (at > 5_000L) stringResource(Res.string.live_tv_ui_continue_from, lengthText(at / 1000.0)) else null
                    ) { close { done(); onPlay(r) } }
                    if (at > 5_000L && onPlayFromStart != null) HubItem(stringResource(Res.string.ltv_from_the_start), icon = Icons.Rounded.Replay) { close { done(); onPlayFromStart(r) } }
                }
                HubGroup(inSheet = true) { HubItem(stringResource(Res.string.ltv_delete_recording), icon = Icons.Rounded.Delete, bad = true) { close { done(); confirmDelete = r } } }
            }
        }
    }
    openedSoon?.let { s ->
        HubSheet(s.title, { openedSoon = null }, whenText(s.startMs) + ", " + s.channel.name, lead = { LiveMark(Icons.Rounded.Schedule) }) {
            HubGroup(inSheet = true) { HubItem(stringResource(Res.string.live_tv_ui_cancel_recording), icon = Icons.Rounded.Close, bad = true) { close { openedSoon = null; onCancelSchedule(s) } } }
        }
    }
    series.firstOrNull { it.id == openedSeries }?.let { rule ->
        HubSheet(rule.title, { openedSeries = null }, stringResource(Res.string.ltv_every_airing_on, rule.channel.name), lead = { LiveMark(Icons.Rounded.Repeat) }) {
            HubGroup(inSheet = true) {
                HubItem(stringResource(Res.string.ltv_keep_newest), sub = keeping(rule.keepLast), end = {
                    HubStepper(rule.keepLast, 0..30, stringResource(Res.string.ltv_less), stringResource(Res.string.ltv_more)) { onKeepLast(rule, it) }
                }, onClick = null)
            }
            HubGroup(inSheet = true) { HubItem(stringResource(Res.string.ltv_stop_every_airing), icon = Icons.Rounded.Close, bad = true) { close { openedSeries = null; onRemoveSeries(rule) } } }
        }
    }
    confirmDelete?.let { r ->
        LiveAsk(stringResource(Res.string.live_tv_ui_delete_this_recording), stringResource(Res.string.live_tv_ui_recording_will_be_removed, r.title), stringResource(Res.string.action_delete), { confirmDelete = null }) {
            confirmDelete = null
            onDelete(r)
        }
    }
}

@Composable
private fun keeping(n: Int) = if (n > 0) stringResource(Res.string.ltv_keeping_last, n) else stringResource(Res.string.ltv_keeping_all)

private fun clockText(at: Long): String = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(Date(at))

@Composable
private fun RecordingMark(r: LiveTvRecording) = Box(Modifier.size(38.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2B2F33)), contentAlignment = Alignment.Center) {
    if (r.channelLogo.isNullOrBlank()) HubIcon(Icons.Rounded.FiberManualRecord, Color(0xFFFF7A70), 20.dp)
    else coil3.compose.AsyncImage(r.channelLogo, null, Modifier.fillMaxWidth().padding(4.dp), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
}

/** Starts a recording of [channel] now, or sets one for later. */
@Composable
fun RecordChannelDialog(
    channel: LiveChannel,
    currentShow: String?,
    minutesLeftInShow: Int?,
    onRecordNow: (minutes: Int, title: String) -> Unit,
    onSchedule: (title: String, startMs: Long, stopMs: Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var title by remember { mutableStateOf(currentShow ?: channel.name) }
    var startMs by remember { mutableStateOf(0L) }
    var minutes by remember { mutableStateOf(60) }
    fun pickStart() {
        val cal = Calendar.getInstance().apply { timeInMillis = if (startMs > 0) startMs else System.currentTimeMillis() + 3_600_000L }
        DatePickerDialog(context, { _, y, mo, d ->
            TimePickerDialog(context, { _, h, mi ->
                startMs = Calendar.getInstance().apply { set(y, mo, d, h, mi, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
            }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(context)).show()
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
    }
    HubSheet(stringResource(Res.string.live_tv_ui_record_channel, channel.name), onDismiss, currentShow, lead = { ChannelMark(channel) }, footer = {
        HubButton(stringResource(Res.string.action_cancel), Modifier.weight(1f)) { close(onDismiss) }
        HubButton(stringResource(Res.string.live_tv_ui_record), Modifier.weight(1f), primary = true) {
            close {
                val name = title.trim().ifBlank { channel.name }
                if (startMs == 0L || startMs <= System.currentTimeMillis()) onRecordNow(minutes, name)
                else onSchedule(name, startMs, startMs + minutes * 60_000L)
                onDismiss()
            }
        }
    }) {
        HubText(stringResource(Res.string.live_tv_ui_how_long), size = 14, weight = androidx.compose.ui.text.font.FontWeight.SemiBold)
        LiveChips {
            if (minutesLeftInShow != null && minutesLeftInShow > 0) HubChip(stringResource(Res.string.live_tv_ui_until_show_ends, minutesLeftInShow), minutes == minutesLeftInShow) { minutes = minutesLeftInShow }
            listOf(30, 60, 120, 180).forEach { m ->
                HubChip(if (m < 60) stringResource(Res.string.live_tv_ui_minutes_short, m) else stringResource(Res.string.live_tv_ui_hours_value, m / 60), minutes == m) { minutes = m }
            }
        }
        HubText(stringResource(Res.string.ltv_starts), size = 14, weight = androidx.compose.ui.text.font.FontWeight.SemiBold)
        LiveChips {
            HubChip(stringResource(Res.string.live_tv_epg_now), startMs == 0L) { startMs = 0L }
            HubChip(if (startMs == 0L) stringResource(Res.string.live_tv_ui_pick_a_time) else whenText(startMs), startMs != 0L) { pickStart() }
        }
        HubField(stringResource(Res.string.stream_info_name), title, 200) { title = it }
    }
}
