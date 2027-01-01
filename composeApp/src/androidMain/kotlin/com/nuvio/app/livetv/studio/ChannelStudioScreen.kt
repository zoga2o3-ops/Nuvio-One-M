package com.nuvio.app.livetv.studio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.hub.HubHost
import com.nuvio.app.features.hub.HubPages
import com.nuvio.app.hub.*
import com.nuvio.app.livetv.LiveTv
import com.nuvio.app.livetv.community.CommunityModel
import com.nuvio.app.livetv.community.ShareChannelSheet
import com.nuvio.app.livetv.data.ChannelSlot
import com.nuvio.app.livetv.data.CustomChannelDef
import com.nuvio.app.livetv.data.CustomChannels
import com.nuvio.app.livetv.model.LiveTvSettings
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.sqrt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

// ------------------------------------------------------------------ words

internal fun dayName(day: Int, long: Boolean = false): String =
    java.time.DayOfWeek.of(day + 1).getDisplayName(if (long) TextStyle.FULL else TextStyle.SHORT, Locale.getDefault())

@Composable
internal fun dayWords(days: Set<Int>): String = when (days) {
    emptySet<Int>() -> stringResource(Res.string.hub_no_days)
    (0..6).toSet() -> stringResource(Res.string.hub_every_day)
    (0..4).toSet() -> stringResource(Res.string.hub_weekdays)
    setOf(5, 6) -> stringResource(Res.string.hub_weekends)
    else -> days.sorted().joinToString(", ") { dayName(it) }
}

/** A time of day written the way the guide's clock setting asks. */
internal fun minuteText(minute: Int, use24h: Boolean): String {
    val h = minute / 60 % 24
    val m = minute % 60
    return if (use24h) "%02d:%02d".format(h, m) else java.time.LocalTime.of(h, m).format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()))
}

internal fun clockText(ms: Long, use24h: Boolean): String =
    java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).let { minuteText(it.hour * 60 + it.minute, use24h) }

@Composable
internal fun rememberLiveSettings(): LiveTvSettings {
    val context = LocalContext.current.applicationContext
    return remember { LiveTv.get(context).prefs.settings }.collectAsState(LiveTvSettings()).value
}

@Composable
private fun ChannelStudioState.titleName(what: String): String = nameOf(what) ?: stringResource(Res.string.hub_movie_night)

internal fun posterOfKey(key: String): String? = key.substringAfter(':').takeIf { it.startsWith("tt") }?.let { artOf(it) }

/** A channel's first titles, for the strip of pictures on its card. */
internal fun CustomChannelDef.pictures(): List<Pair<String?, String>> {
    val keys = titleKeys.take(4)
    return keys.mapIndexed { i, key -> (posterOfKey(key) ?: poster.takeIf { i == 0 && it.isNotBlank() }) to (entries.firstOrNull { it.titleKey == key }?.parentTitle?.ifBlank { null } ?: name) }
}

@Composable
internal fun DayChips(picked: (Int) -> Boolean, modifier: Modifier = Modifier, onPick: (Int) -> Unit) =
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(7) { d -> HubChip(dayName(d), picked(d), Modifier.weight(1f), wide = false) { onPick(d) } }
    }

// ------------------------------------------------------------------ your channels

/** Opens Channel Builder on [def], or on a new channel. */
/** [saved] is the channel as it is stored; null when [def] is a new one. */
internal fun openStudio(def: CustomChannelDef?, saved: CustomChannelDef? = def) {
    val state = ChannelStudioState(def ?: newChannel(), saved)
    HubHost.open?.invoke(HubPages.STUDIO, HubDrafts.put(state))
}

internal fun newChannel(name: String = "", shuffle: Boolean = true, poster: String = "") =
    CustomChannelDef(id = CustomChannels.newId(), name = name, poster = poster, anchorMs = System.currentTimeMillis(), shuffle = shuffle, entries = emptyList())

@Composable
internal fun YourChannelsPage(onBack: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val live = remember { LiveTv.get(context) }
    val playlists by remember { live.prefs.playlists }.collectAsState(emptyList())
    val channels by produceState<List<CustomChannelDef>?>(null, playlists) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { live.repository.customChannels() } }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); tick++ } }
    HubPage(stringResource(Res.string.hub_your_24_7_channels), onBack, footer = { HubButton(stringResource(Res.string.hub_new_channel), Modifier.weight(1f), Icons.Rounded.Add, primary = true) { openStudio(null) } }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { HubPromo(stringResource(Res.string.hub_browse_community), stringResource(Res.string.hub_channels_other_people_made), Icons.Rounded.Groups) { HubHost.open?.invoke(HubPages.COMMUNITY, "") } }
            val all = channels
            if (all != null && all.isEmpty()) item { HubEmpty(stringResource(Res.string.hub_no_channels_yet), stringResource(Res.string.hub_pick_shows_and_movies_and_they_play_around_the_c)) }
            itemsIndexed(all.orEmpty(), key = { _, c -> c.id }) { _, c ->
                val now by produceState("", c, tick) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { nowOn(c) } }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Hub.raised).clickable(role = Role.Button) { openStudio(c) }.padding(bottom = 14.dp)) {
                    HubFour(c.pictures())
                    HubText(c.name, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), 18, FontWeight.SemiBold, lineHeight = 1.25f)
                    HubText(if (now.isEmpty()) pluralStringResource(Res.plurals.hub_videos, c.entries.size, c.entries.size) else stringResource(Res.string.hub_now, now), Modifier.padding(horizontal = 16.dp), 13, color = Hub.muted)
                }
            }
        }
    }
}

/** What a channel plays right now, like "Frasier, S2 E5". */
internal fun nowOn(def: CustomChannelDef): String {
    val e = CustomChannels.scheduleFor(def).at(System.currentTimeMillis())?.episode ?: return ""
    val name = e.parentTitle.ifBlank { e.title }
    return if (e.parentType == "movie" || e.season == null) name else "$name, S${e.season} E${e.episode}"
}

// ------------------------------------------------------------------ the builder

@Composable
internal fun ChannelStudioPage(draft: String, onBack: () -> Unit) {
    val s = remember(draft) { HubDrafts.get<ChannelStudioState>(draft) }
    if (s == null) {
        // The system closed the app meanwhile, and the unsaved channel with it.
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val context = LocalContext.current.applicationContext
    val settings = rememberLiveSettings()
    val scope = rememberCoroutineScope()
    var leaving by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var share by remember { mutableStateOf<CustomChannelDef?>(null) }
    var needsName by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf<CustomChannelDef?>(null) }
    fun leave() { HubDrafts.remove(draft); onBack() }
    fun back() { if (!s.back()) { if (s.changed && sharing == null) leaving = true else leave() } }
    fun save() {
        if (saving) return
        if (s.def.name.isBlank()) { needsName = true; naming = true; return }
        saving = true
        scope.launch {
            val saved = ChannelStudioData.save(context, s.def.copy(name = s.def.name.trim(), poster = s.def.poster.ifBlank { s.def.titleKeys.firstOrNull()?.let { s.posterOf(it) ?: posterOfKey(it) }.orEmpty() }), s.isNew)
            saving = false
            if (saved == null) { Hub.say(getString(Res.string.hub_the_channel_couldnt_be_saved_try_again)); return@launch }
            Hub.say(getString(Res.string.hub_is_saved, saved.name))
            if (CommunityModel.get(context).asksAfterSave(saved, s.isNew)) sharing = saved else leave()
        }
    }
    BackHandler(onBack = ::back)
    when (s.screen) {
        StudioScreen.SEARCH -> StudioSearchPage(s, ::back)
        StudioScreen.EPISODES -> StudioEpisodesPage(s, ::back)
        StudioScreen.MAIN -> HubPage(
            "", ::back, sub = if (s.def.entries.isEmpty()) stringResource(Res.string.hub_nothing_on_it_yet) else pluralStringResource(Res.plurals.hub_titles, s.def.titleKeys.size, s.def.titleKeys.size) + ", " + pluralStringResource(Res.plurals.hub_videos, s.def.entries.size, s.def.entries.size),
            head = {
                Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { needsName = false; naming = true }.heightIn(min = 30.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    HubText(s.def.name.ifBlank { stringResource(Res.string.hub_new_channel) }, Modifier.weight(1f, fill = false), 18, FontWeight.Bold, maxLines = 1)
                    HubIcon(Icons.Rounded.Edit, Hub.muted, 16.dp, stringResource(Res.string.hub_change_the_name))
                }
            },
            actions = {
                if (!s.isNew) HubIconButton(Icons.Rounded.MoreVert, stringResource(Res.string.hub_more_options)) { more = true }
                HubButton(if (saving) stringResource(Res.string.hub_saving) else stringResource(Res.string.hub_save), primary = true, small = true, enabled = s.def.entries.isNotEmpty() && !saving, onClick = ::save)
            }
        ) {
            HubTabs(listOf(stringResource(Res.string.hub_time_slots), stringResource(Res.string.hub_shows_movies), stringResource(Res.string.hub_sources), stringResource(Res.string.hub_preview)), s.tab.ordinal) { s.tab = StudioTab.entries[it] }
            when (s.tab) {
                StudioTab.SLOTS -> SlotsTab(s, settings.use24HourClock)
                StudioTab.TITLES -> TitlesTab(s, settings.use24HourClock)
                StudioTab.SOURCES -> SourcesTab(s)
                StudioTab.PREVIEW -> PreviewTab(s, settings.use24HourClock)
            }
        }
    }
    if (s.screen == StudioScreen.MAIN) {
        if (s.slot != null) SlotSheet(s, settings.use24HourClock)
        s.menu?.let { TitleSheet(s, it, settings.use24HourClock) }
    }
    s.pick?.let { ReleaseSheet(s, it) }
    if (naming) HubSheet(stringResource(Res.string.hub_channel_name), { naming = false }, footer = {
        HubButton(if (needsName) stringResource(Res.string.hub_save) else stringResource(Res.string.hub_done), Modifier.weight(1f), primary = true, enabled = !needsName || s.def.name.isNotBlank()) { close { naming = false; if (needsName) save() } }
    }) {
        HubField(stringResource(Res.string.hub_name), s.def.name, ChannelStudioState.MAX_NAME, hint = stringResource(Res.string.hub_name_your_channel), wrong = needsName && s.def.name.isBlank()) { s.rename(it) }
        if (needsName && s.def.name.isBlank()) HubText(stringResource(Res.string.hub_give_it_a_name_before_you_save), size = 14, color = Hub.bad)
    }
    if (leaving) HubAsk(stringResource(Res.string.hub_leave_without_saving), stringResource(Res.string.hub_your_changes_to_this_channel_will_be_lost), stringResource(Res.string.hub_keep_editing), stringResource(Res.string.hub_leave), { leaving = false }) { leaving = false; leave() }
    val model = CommunityModel.get(context)
    if (more) HubSheet(s.def.name.ifBlank { stringResource(Res.string.hub_new_channel) }, { more = false }) {
        HubGroup(inSheet = true) {
            HubItem(stringResource(Res.string.hub_watch), icon = Icons.Rounded.PlayArrow) { close { more = false; model.watch(s.def.id) } }
            HubLine()
            if (model.canShare) {
                HubItem(if (model.isShared(s.def)) stringResource(Res.string.hub_update_the_shared_version) else stringResource(Res.string.hub_share_with_others), sub = if (s.changed) stringResource(Res.string.hub_save_your_changes_first) else null, icon = Icons.Rounded.Groups, enabled = !s.changed) { close { more = false; share = s.def } }
                HubLine()
            }
            HubItem(stringResource(Res.string.hub_delete_channel), icon = Icons.Rounded.DeleteOutline, bad = true) { close { more = false; deleting = true } }
        }
    }
    if (deleting) HubAsk(
        stringResource(Res.string.hub_delete, s.def.name), if (model.isShared(s.def)) stringResource(Res.string.hub_it_is_taken_out_of_your_guide_it_stays_in_the_co) else stringResource(Res.string.hub_it_is_taken_out_of_your_guide_this_cant_be_undon),
        stringResource(Res.string.hub_keep_it), stringResource(Res.string.hub_delete_3618), { deleting = false }
    ) {
        deleting = false
        scope.launch { LiveTv.get(context).repository.removeCustomChannel(s.def.id); model.loadMine(); Hub.say(getString(Res.string.hub_channel_deleted)); leave() }
    }
    share?.let { def -> ShareChannelSheet(def) { share = null } }
    sharing?.let { def -> ShareChannelSheet(def, saved = true) { sharing = null; leave() } }
}

/** What is on during the day that is showing, worked out again after every change. */
@Composable
private fun rememberDay(s: ChannelStudioState): StudioDay? {
    val context = LocalContext.current.applicationContext
    return produceState<StudioDay?>(null, s.def.entries, s.def.plan, s.def.shuffle, s.day) { value = ChannelStudioData.day(context, s.def, s.day) }.value
}

/** One stretch of the day on the timeline. */
private data class Stretch(val slot: ChannelSlot?, val startMs: Long, val endMs: Long) {
    val minutes: Long get() = (endMs - startMs) / 60_000L
}

private fun stretches(day: StudioDay, def: CustomChannelDef): List<Stretch> {
    val out = ArrayList<Stretch>()
    for (b in day.blocks) {
        val slot = b.slotId?.let { id -> def.plan.slots.firstOrNull { it.id == id } }
        val last = out.lastOrNull()
        if (slot == null && last != null && last.slot == null) out[out.lastIndex] = last.copy(endMs = b.endMs)
        else out += Stretch(slot, b.startMs, b.endMs)
    }
    return out.filter { it.slot != null || it.minutes >= SHORT_GAP }
}

private const val SHORT_GAP = 16

@Composable
private fun ColumnScope.SlotsTab(s: ChannelStudioState, use24h: Boolean) {
    if (s.def.entries.isEmpty()) {
        HubEmpty(stringResource(Res.string.hub_add_something_to_play_first), stringResource(Res.string.hub_then_you_can_put_it_on_at_a_set_time), stringResource(Res.string.hub_add_shows_and_movies)) { s.tab = StudioTab.TITLES }
        return
    }
    DayChips({ it == s.day }, Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) { s.day = it }
    val day = rememberDay(s)
    Box(Modifier.weight(1f).fillMaxWidth()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(hubEnd(110.dp))) {
            val parts = remember(day, s.def.plan) { day?.let { stretches(it, s.def) }.orEmpty() }
            parts.forEach { part ->
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HubText(clockText(part.startMs, use24h), Modifier.width(62.dp).padding(top = 9.dp), 13, color = Hub.muted)
                    val height = (38 + sqrt(part.minutes.coerceAtLeast(1).toDouble()) * 3.6).dp
                    val slot = part.slot
                    if (slot == null) GapBlock(s.def.shuffle, Modifier.weight(1f).heightIn(min = height)) {
                        val from = ((part.startMs - day!!.startMs) / 60_000L).toInt()
                        val until = ((part.endMs - day.startMs) / 60_000L).toInt()
                        // A quarter hour near the start of the gap, or 8 in the morning when it starts at midnight.
                        val at = minOf(if (from == 0) 8 * 60 else from, until - 60).coerceAtLeast(from)
                        s.newSlot(atMinute = ((at + 14) / 15 * 15) % DAY_MINUTES)
                    } else SlotBlock(s, part, slot, day!!, use24h, Modifier.weight(1f).heightIn(min = height))
                }
            }
            val showing = parts.mapNotNullTo(HashSet()) { it.slot?.id }
            val others = s.def.plan.slots.filter { it.id !in showing }
            if (day != null && others.isNotEmpty()) {
                HubHeading(if (others.all { s.day !in it.days }) stringResource(Res.string.hub_on_other_days) else stringResource(Res.string.hub_other_time_slots))
                HubGroup {
                    others.forEachIndexed { i, slot ->
                        if (i > 0) HubLine()
                        HubItem(s.titleName(slot.what), sub = stringResource(Res.string.hub_at, dayWords(slot.days), minuteText(slot.atMinute, use24h)), lead = { SmallPoster(s, slot.what) }, opens = true) { s.editSlot(slot) }
                    }
                }
            }
        }
        HubFloating(stringResource(Res.string.hub_time_slot), Icons.Rounded.Add, Modifier.align(Alignment.BottomEnd)) { s.newSlot() }
    }
}

@Composable
internal fun SmallPoster(s: ChannelStudioState, key: String, width: Int = 40) {
    val url = if (key == ChannelSlot.MOVIES) s.def.titleKeys.firstOrNull { it.startsWith("movie:") }?.let { s.posterOf(it) ?: posterOfKey(it) } else s.posterOf(key) ?: posterOfKey(key)
    HubPoster(url, "", Modifier.width(width.dp), 6.dp, named = false)
}

@Composable
private fun SlotBlock(s: ChannelStudioState, part: Stretch, slot: ChannelSlot, day: StudioDay, use24h: Boolean, modifier: Modifier) {
    val late = if (part.startMs == day.startMs && slot.atMinute != 0) 0L else (part.startMs - day.startMs) / 60_000L - slot.atMinute
    val soft = Hub.accent.copy(alpha = .16f).compositeOver(Color(0xFFDFE4E2))
    Row(
        modifier.clip(RoundedCornerShape(14.dp)).background(Hub.accent.copy(alpha = .24f)).clickable(role = Role.Button) { s.editSlot(slot) }.padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SmallPoster(s, slot.what, 44)
        Column(Modifier.weight(1f)) {
            HubText(s.titleName(slot.what), weight = FontWeight.SemiBold)
            val what = if (slot.what.startsWith("series:")) pluralStringResource(Res.plurals.hub_episodes_0d3a, slot.episodes, slot.episodes) else stringResource(Res.string.hub_movie)
            HubText(stringResource(Res.string.hub_until, what, clockText(part.endMs, use24h)), size = 13, color = soft)
            HubText(dayWords(slot.days), size = 13, color = soft)
            if (late in 2..600) HubText(stringResource(Res.string.hub_starts_min_late, late.toInt()), size = 13, color = Color(0xFFF6D699))
        }
    }
}

@Composable
private fun GapBlock(shuffled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val line = Hub.text.copy(alpha = .24f)
    Row(
        modifier.clip(RoundedCornerShape(14.dp)).drawBehind {
            drawRoundRect(line, cornerRadius = CornerRadius(14.dp.toPx()), style = Stroke(1.5.dp.toPx() * 2, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))))
        }.clickable(onClickLabel = stringResource(Res.string.hub_add_a_time_slot_here), role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HubText(if (shuffled) stringResource(Res.string.hub_any_time_titles_shuffled) else stringResource(Res.string.hub_any_time_titles_in_order), Modifier.weight(1f), 14, color = Hub.muted)
        HubIcon(Icons.Rounded.Add, Hub.muted)
    }
}

// ------------------------------------------------------------------ one time slot

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SlotSheet(s: ChannelStudioState, use24h: Boolean) {
    val slot = s.slot ?: return
    if (s.choosingTitle) {
        HubSheet(stringResource(Res.string.hub_what_plays), { s.choosingTitle = false }, onBack = { s.choosingTitle = false }) {
            HubGroup(inSheet = true) {
                HubItem(stringResource(Res.string.hub_search_for_a_show_or_movie), icon = Icons.Rounded.Search, opens = true) { s.openSearch(forSlot = true) }
                if (s.def.titleKeys.count { it.startsWith("movie:") } > 1) {
                    HubLine()
                    HubChoice(stringResource(Res.string.hub_movie_night), slot.what == ChannelSlot.MOVIES, stringResource(Res.string.hub_any_of_this_channels_movies), lead = { SmallPoster(s, ChannelSlot.MOVIES) }) { s.slotPlays(ChannelSlot.MOVIES) }
                }
                s.def.titleKeys.forEach { key ->
                    HubLine()
                    HubChoice(s.titleName(key), slot.what == key, entriesWords(s.def, key), lead = { SmallPoster(s, key) }) { s.slotPlays(key) }
                }
            }
        }
        return
    }
    val working = s.working()
    val show = slot.what.startsWith("series:")
    val clash = working.clashOf(slot)
    var clock by remember { mutableStateOf(false) }
    HubSheet(if (s.slotIsNew) stringResource(Res.string.hub_new_time_slot) else stringResource(Res.string.hub_change_time_slot), { s.closeSlot() }, footer = {
        HubButton(if (s.slotIsNew) stringResource(Res.string.hub_add) else stringResource(Res.string.hub_done), Modifier.weight(1f), primary = true, enabled = slot.days.isNotEmpty()) { close { s.keepSlot() } }
        if (!s.slotIsNew) {
            val gone = stringResource(Res.string.hub_time_slot_removed)
            HubButton(stringResource(Res.string.hub_remove), Modifier.weight(1f), bad = true) { close { s.removeSlot(); Hub.say(gone) } }
        }
    }) {
        HubPromo(s.titleName(slot.what), if (slot.what == ChannelSlot.MOVIES) stringResource(Res.string.hub_any_of_this_channels_movies) else entriesWords(working, slot.what), lead = { SmallPoster(s, slot.what) }, value = stringResource(Res.string.hub_change)) { s.choosingTitle = true }
        SheetLine(stringResource(Res.string.hub_starts)) {
            Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Hub.card).clickable(role = Role.Button) { clock = true }.heightIn(min = 46.dp).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                HubText(minuteText(slot.atMinute, use24h), size = 17, weight = FontWeight.SemiBold)
            }
        }
        if (show || slot.what == ChannelSlot.MOVIES) SheetLine(if (show) stringResource(Res.string.hub_episodes) else stringResource(Res.string.hub_movies)) {
            HubStepper(slot.episodes, 1..ChannelSlot.MAX_EPISODES, stringResource(Res.string.hub_one_less), stringResource(Res.string.hub_one_more)) { n -> s.changeSlot { it.copy(episodes = n) } }
        }
        HubText(stringResource(Res.string.hub_days), weight = FontWeight.SemiBold)
        DayChips({ it in slot.days }) { s.toggleSlotDay(it) }
        when {
            slot.days.isEmpty() -> HubText(stringResource(Res.string.hub_pick_at_least_one_day), size = 14, color = Hub.muted)
            clash != null -> HubInfo(stringResource(Res.string.hub_runs_past_so_will_start_late, s.titleName(clash.first.what), minuteText(clash.second.atMinute, use24h), s.titleName(clash.second.what)))
            else -> HubText(stringResource(Res.string.hub_ends_about_your_any_time_titles_carry_on_after_t, minuteText(slot.atMinute + (working.slotLengthMs(slot) / 60_000L).toInt(), use24h)), size = 14, color = Hub.muted)
        }
        SheetLine(stringResource(Res.string.hub_if_a_show_is_on)) {
            HubSegments(listOf(stringResource(Res.string.hub_start_on_time), stringResource(Res.string.hub_let_it_finish)), if (slot.letFinish) 1 else 0) { i -> s.changeSlot { it.copy(letFinish = i == 1) } }
        }
        if (show || slot.what == ChannelSlot.MOVIES) SheetLine(stringResource(Res.string.hub_order)) {
            HubSegments(listOf(stringResource(Res.string.hub_next_in_line), stringResource(Res.string.hub_shuffled)), if (slot.shuffled) 1 else 0) { i -> s.changeSlot { it.copy(shuffled = i == 1) } }
        }
    }
    if (clock) {
        val time = rememberTimePickerState(slot.atMinute / 60, slot.atMinute % 60, use24h)
        AlertDialog(
            onDismissRequest = { clock = false }, title = { HubText(stringResource(Res.string.hub_starts), size = 18, weight = FontWeight.Bold) }, text = { TimePicker(time) },
            confirmButton = { TextButton({ s.changeSlot { it.copy(atMinute = time.hour * 60 + time.minute) }; clock = false }) { HubText(stringResource(Res.string.hub_done), color = Hub.accent, weight = FontWeight.SemiBold) } },
            dismissButton = { TextButton({ clock = false }) { HubText(stringResource(Res.string.action_cancel), color = Hub.muted) } }
        )
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun SheetLine(label: String, end: @Composable () -> Unit) = androidx.compose.foundation.layout.FlowRow(
    Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically
) {
    HubText(label, Modifier.padding(end = 10.dp), weight = FontWeight.SemiBold)
    end()
}

@Composable
internal fun entriesWords(def: CustomChannelDef, key: String): String {
    val l = def.entriesOf(key)
    return if (key.startsWith("series:")) pluralStringResource(Res.plurals.hub_episodes_0d3a, l.size, l.size) else stringResource(Res.string.hub_movie_dd07, lengthWords(l.sumOf { it.durationMs }))
}

@Composable
internal fun lengthWords(ms: Long): String {
    val minutes = (ms / 60_000L).toInt()
    val hours = minutes / 60
    return when {
        hours == 0 -> stringResource(Res.string.hub_m, minutes)
        minutes % 60 == 0 -> stringResource(Res.string.hub_h, hours)
        else -> stringResource(Res.string.hub_h_m, hours, minutes % 60)
    }
}

// ------------------------------------------------------------------ preview

@Composable
private fun ColumnScope.PreviewTab(s: ChannelStudioState, use24h: Boolean) {
    DayChips({ it == s.day }, Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) { s.day = it }
    if (s.def.entries.isEmpty()) { HubEmpty(stringResource(Res.string.hub_nothing_to_preview_yet), stringResource(Res.string.hub_add_shows_and_movies_first)); return }
    val day = rememberDay(s) ?: return
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = hubEnd()) {
        itemsIndexed(day.shows) { i, show ->
            val e = s.def.entries.getOrNull(show.index) ?: return@itemsIndexed
            val hour = clockHour(show.startMs)
            if (i > 0 && clockHour(day.shows[i - 1].startMs) != hour) Box(Modifier.padding(horizontal = 16.dp)) { HubLine() }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                HubText(clockText(show.startMs, use24h), Modifier.width(74.dp), 14, color = Hub.muted)
                Column(Modifier.weight(1f)) {
                    val set = show.slotId != null
                    HubText(e.parentTitle.ifBlank { e.title }, weight = if (set) FontWeight.Bold else FontWeight.Normal, color = if (set) Hub.accent else Hub.text)
                    val what = if (e.parentType == "movie") stringResource(Res.string.hub_movie) else listOfNotNull(e.season?.let { "S$it E${e.episode ?: "?"}" }, e.title.ifBlank { null }).joinToString(", ")
                    HubText(if (show.cut) stringResource(Res.string.hub_cut_short_for_the_next_time_slot, what) else what, size = 13, color = Hub.muted)
                }
            }
        }
    }
}

private fun clockHour(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).hour
