package com.nuvio.app.livetv.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.hub.*
import com.nuvio.app.livetv.data.ChannelSources
import com.nuvio.app.livetv.data.CustomChannelEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import sh.calvin.reorderable.ReorderableColumn

private val threeWide = GridCells.Adaptive(100.dp)

/** When a title plays: its set times, any time, or not yet. */
@Composable
private fun whenWords(s: ChannelStudioState, key: String, use24h: Boolean): String {
    val slots = s.def.plan.slots.filter { it.what == key }
    val first = slots.firstOrNull() ?: return if (s.def.playsAnyTime(key)) stringResource(Res.string.hub_any_time) else stringResource(Res.string.hub_not_scheduled_yet)
    val at = "${dayWords(first.days)}, ${minuteText(first.atMinute, use24h)}"
    return if (slots.size == 1) at else pluralStringResource(Res.plurals.hub_and_more, slots.size - 1, slots.size - 1, at)
}

@Composable
internal fun ColumnScope.TitlesTab(s: ChannelStudioState, use24h: Boolean) {
    HubSearchButton(stringResource(Res.string.hub_search_for_a_show_or_movie_to_add), Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) { s.openSearch(forSlot = false) }
    if (s.def.entries.isEmpty()) {
        HubEmpty(stringResource(Res.string.hub_nothing_on_this_channel_yet), stringResource(Res.string.hub_search_for_shows_and_movies_then_choose_when_the), stringResource(Res.string.hub_search)) { s.openSearch(forSlot = false) }
        return
    }
    HubHeading(stringResource(Res.string.hub_any_time_order), end = {
        HubSegments(listOf(stringResource(Res.string.hub_shuffle), stringResource(Res.string.hub_in_order)), if (s.def.shuffle) 0 else 1) { s.def = s.def.copy(shuffle = it == 0) }
    })
    LazyVerticalGrid(threeWide, Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = hubEnd().calculateBottomPadding()), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        items(s.def.titleKeys, key = { it }) { key ->
            PosterButton(s.posterOf(key) ?: posterOfKey(key), s.nameOf(key).orEmpty(), whenWords(s, key, use24h)) { s.menu = s.titleOf(key) }
        }
    }
}

@Composable
internal fun PosterButton(poster: String?, name: String, sub: String, on: Boolean? = null, busy: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        // Square at the bottom, where the words are.
        Modifier.clip(RoundedCornerShape(12.dp, 12.dp, 4.dp, 4.dp)).then(if (on == null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.toggleable(on, role = Role.Checkbox) { onClick() })
    ) {
        Box(Modifier.then(if (on == true) Modifier.border(3.dp, Hub.accent, shape) else Modifier)) {
            HubPoster(poster, name, Modifier.fillMaxWidth(), 12.dp)
            if (on == true) HubTick(true, round = true, modifier = Modifier.align(Alignment.TopEnd).padding(7.dp))
            if (busy) CircularProgressIndicator(Modifier.align(Alignment.Center).size(32.dp), color = Hub.accent, strokeWidth = 3.dp)
        }
        HubText(name, Modifier.padding(start = 2.dp, end = 2.dp, top = 7.dp), 13, FontWeight.SemiBold, maxLines = 2, lineHeight = 1.25f)
        HubText(sub, Modifier.padding(start = 2.dp, end = 2.dp, bottom = 4.dp), size = 12, color = Hub.muted, maxLines = 2)
    }
}

// ------------------------------------------------------------------ one title

@Composable
internal fun TitleSheet(s: ChannelStudioState, title: StudioTitle, use24h: Boolean) {
    val key = title.key
    val scope = rememberCoroutineScope()
    val slots = s.def.plan.slots.filter { it.what == key }
    // Every episode it has is needed for Choose episodes, and isn't kept with the channel.
    LaunchedEffect(key) { if (s.titles[key] == null) ChannelStudioData.title(key)?.let { s.titles[key] = it } }
    HubSheet(
        s.nameOf(key).orEmpty(), { s.menu = null },
        sub = if (title.isMovie) entriesWords(s.def, key) else pluralStringResource(Res.plurals.hub_seasons, s.def.entriesOf(key).map { it.season }.distinct().size, s.def.entriesOf(key).map { it.season }.distinct().size) + ", " + entriesWords(s.def, key),
    ) {
        HubGroup(inSheet = true) {
            HubItem(
                if (slots.isEmpty()) stringResource(Res.string.hub_put_in_a_time_slot) else stringResource(Res.string.hub_add_another_time_slot), icon = Icons.Rounded.Schedule,
                sub = if (slots.isEmpty()) stringResource(Res.string.hub_pick_the_time_and_days_it_plays) else stringResource(Res.string.hub_on_now, slots.map { "${dayWords(it.days)}, ${minuteText(it.atMinute, use24h)}" }.joinToString("; ")), opens = true
            ) { close { s.newSlot(s.titleOf(key)) } }
            HubLine()
            HubSwitchItem(stringResource(Res.string.hub_play_any_time), s.def.playsAnyTime(key), stringResource(Res.string.hub_mixed_in_whenever_no_time_slot_is_on), Icons.Rounded.PlayArrow) { s.def = s.def.withAnyTime(key, !s.def.playsAnyTime(key)) }
            if (!title.isMovie) {
                HubLine()
                HubItem(stringResource(Res.string.hub_choose_episodes), icon = Icons.Rounded.Checklist, opens = true) { close { s.openEpisodes(s.titleOf(key)) } }
            }
            HubLine()
            HubItem(stringResource(Res.string.hub_source), sub = s.def.sources.pins[key]?.label ?: stringResource(Res.string.hub_follows_the_channel), icon = Icons.Rounded.Tune, opens = true) {
                val sample = s.def.entries.first { it.titleKey == key }
                close { s.menu = null; s.pick = StudioPick(key, s.nameOf(key).orEmpty(), sample) }
            }
            HubLine()
            HubItem(stringResource(Res.string.hub_remove_from_this_channel), icon = Icons.Rounded.DeleteOutline, bad = true) {
                val name = s.nameOf(key).orEmpty()
                close { s.removeTitle(key); scope.launch { Hub.say(getString(Res.string.hub_removed, name)) } }
            }
        }
    }
}

// ------------------------------------------------------------------ search

@Composable
internal fun StudioSearchPage(s: ChannelStudioState, onBack: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(0) }
    val loaded = remember { ChannelStudioData.catalogTitles() }
    var found by remember { mutableStateOf<List<MetaPreview>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    val busy = remember { mutableStateListOf<String>() }
    /** An add-on's own id for a title can lead to details that go by another one. */
    val keys = remember { mutableStateMapOf<String, String>() }
    val scope = rememberCoroutineScope()
    val forSlot = s.searchingForSlot
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) { found = emptyList(); searching = false; return@LaunchedEffect }
        searching = true
        delay(400)
        try {
            var first = true
            ChannelStudioData.search(q).collect { found = it; first = false }
            if (first) found = emptyList()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            found = emptyList()
        }
        searching = false
    }
    val asked = query.trim().length >= 2
    val shown = (if (asked) found else loaded).filter { kind == 0 || (kind == 1) == it.isShow }
    fun pick(item: MetaPreview) {
        val at = item.studioKey()
        val key = keys[at] ?: at
        if (!forSlot && key in s.def.titleKeys) { s.toggleTitle(s.titleOf(key)); return }
        if (at in busy) return
        busy += at
        scope.launch {
            val title = ChannelStudioData.title(item.studioType, item.id)
            busy -= at
            if (title == null) { Hub.say(getString(Res.string.hub_your_add_ons_have_no_videos_listed_for, item.name)); return@launch }
            keys[at] = title.key
            val known = title.copy(poster = item.poster ?: title.poster)
            if (forSlot) s.slotPlays(title.key, known) else if (title.key !in s.def.titleKeys) s.toggleTitle(known)
        }
    }
    val n = s.def.titleKeys.size
    HubPage(if (forSlot) stringResource(Res.string.hub_what_plays) else stringResource(Res.string.hub_add_shows_and_movies), onBack, actions = {
        if (!forSlot) HubButton(if (n == 0) stringResource(Res.string.hub_done) else stringResource(Res.string.hub_done_2091, n), primary = true, small = true, onClick = onBack)
    }) {
        HubSearch(query, stringResource(Res.string.hub_search_shows_and_movies), Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { query = it }
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(stringResource(Res.string.hub_all), stringResource(Res.string.hub_shows), stringResource(Res.string.hub_movies)).forEachIndexed { i, name -> HubChip(name, kind == i) { kind = i } }
        }
        when {
            shown.isNotEmpty() -> LazyVerticalGrid(threeWide, Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = hubEnd().calculateBottomPadding()), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                items(shown, key = { it.studioKey() }) { item ->
                    val at = item.studioKey()
                    PosterButton(item.poster, item.name, listOfNotNull(if (item.isShow) stringResource(Res.string.hub_show) else stringResource(Res.string.hub_movie), item.releaseInfo?.take(4)).joinToString(", "), if (forSlot) null else (keys[at] ?: at) in s.def.titleKeys, at in busy) { pick(item) }
                }
            }
            searching -> Box(Modifier.fillMaxWidth().padding(top = 80.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Hub.accent) }
            asked -> HubEmpty(stringResource(Res.string.hub_nothing_found_for, query.trim()), stringResource(Res.string.hub_check_the_spelling_or_try_fewer_words))
            else -> HubEmpty(stringResource(Res.string.hub_search_for_something), stringResource(Res.string.hub_type_the_name_of_a_show_or_movie))
        }
    }
}

// ------------------------------------------------------------------ episodes

@Composable
internal fun StudioEpisodesPage(s: ChannelStudioState, onBack: () -> Unit) {
    val opened = s.episodesOf ?: return
    val title = s.titles[opened.key] ?: opened
    LaunchedEffect(opened.key) { ChannelStudioData.title(opened.key)?.let { s.titles[opened.key] = it.copy(poster = s.titles[opened.key]?.poster ?: it.poster) } }
    val seasons = title.entries.groupBy { it.season ?: 1 }.toSortedMap()
    val season = s.season.takeIf { it in seasons } ?: seasons.keys.firstOrNull() ?: 1
    val videos = seasons[season].orEmpty()
    fun has(e: CustomChannelEntry) = s.def.entries.any { sameVideo(it, e) }
    HubPage(title.name, onBack, actions = { HubButton(stringResource(Res.string.hub_done), primary = true, small = true, onClick = onBack) }) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            seasons.keys.forEach { n -> HubChip(if (n == 0) stringResource(Res.string.hub_specials) else stringResource(Res.string.hub_season, n), n == season) { s.season = n } }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = hubEnd()) {
            item {
                val on = videos.count(::has)
                HubGroup(Modifier.padding(bottom = 12.dp)) {
                    HubItem(
                        if (season == 0) stringResource(Res.string.hub_all_specials) else stringResource(Res.string.hub_all_of_season, season), sub = stringResource(Res.string.hub_of_episodes, on, videos.size),
                        on = on == videos.size, role = Role.Checkbox, end = { HubTick(on == videos.size) }
                    ) { s.def = s.def.withVideos(title, videos, on = on != videos.size) }
                }
            }
            itemsIndexed(videos, key = { _, e -> e.videoId }) { i, e ->
                val on = has(e)
                val top = if (i == 0) 16.dp else 0.dp
                val bottom = if (i == videos.lastIndex) 16.dp else 0.dp
                Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(top, top, bottom, bottom)).background(Hub.raised)) {
                    if (i > 0) HubLine()
                    HubItem(
                        "${e.episode ?: (i + 1)}. ${e.title.ifBlank { stringResource(Res.string.hub_episode, e.episode ?: (i + 1)) }}", sub = s.def.sources.pins[ChannelSources.episodeKey(e.titleKey, e.season, e.episode)]?.label,
                        on = on, role = Role.Checkbox, end = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (on) HubIconButton(Icons.Rounded.Tune, stringResource(Res.string.hub_choose_a_source), tint = Hub.muted) {
                                    s.pick = StudioPick(ChannelSources.episodeKey(e.titleKey, e.season, e.episode), "${title.name}, S${e.season} E${e.episode}", e)
                                }
                                HubTick(on)
                            }
                        }
                    ) { s.def = s.def.withVideos(title, listOf(e), on = !on) }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ sources

@Composable
internal fun ColumnScope.SourcesTab(s: ChannelStudioState) {
    val context = LocalContext.current.applicationContext
    val installed = remember { ChannelStudioData.sourceAddons() }
    val rules = s.def.sources
    val other = ChannelSources.EVERYTHING_ELSE
    // Add-ons installed since the order was made come in before "everything else".
    val order = remember(rules.order, installed) {
        val saved = rules.order.filter { it == other || it in installed }
        val added = installed.filter { it !in saved }
        if (other in saved) saved.flatMap { if (it == other) added + it else listOf(it) } else saved + added + other
    }
    var skips by remember { mutableStateOf(ChannelCredits.skips(context)) }
    var asking by remember { mutableStateOf(0) }
    fun set(change: ChannelSources.() -> ChannelSources) { s.def = s.def.copy(sources = s.def.sources.change()) }
    fun move(from: Int, to: Int) { if (from != to && to in order.indices) set { copy(order = order.toMutableList().apply { add(to, removeAt(from)) }) } }
    val any = stringResource(Res.string.hub_no_limit)
    val sizes = listOf(0, 2, 5, 10)
    val heights = listOf(720, 1080, 0)
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(hubEnd())) {
        HubHeading(stringResource(Res.string.hub_where_videos_come_from), first = true)
        HubGroup {
            HubChoice(stringResource(Res.string.hub_automatic), !rules.own, stringResource(Res.string.hub_finds_the_best_working_source)) { set { copy(own = false) } }
            HubLine()
            HubChoice(stringResource(Res.string.hub_my_rules), rules.own, stringResource(Res.string.hub_only_sources_you_allow)) { set { copy(own = true, order = order) } }
        }
        if (rules.own) {
            HubHeading(stringResource(Res.string.hub_add_ons_first_to_last))
            HubGroup {
                val up = stringResource(Res.string.hub_move_up)
                val down = stringResource(Res.string.hub_move_down)
                ReorderableColumn(order, onSettle = ::move) { i, name, _ ->
                    key(name) {
                        ReorderableItem {
                            Row(Modifier.background(Hub.raised).semantics { customActions = listOf(CustomAccessibilityAction(up) { move(i, i - 1); true }, CustomAccessibilityAction(down) { move(i, i + 1); true }) }, verticalAlignment = Alignment.CenterVertically) {
                                val on = name !in rules.off
                                HubSwitchItem(
                                    if (name == other) stringResource(Res.string.hub_everything_else) else name, on, if (name == other) stringResource(Res.string.hub_plugins_and_add_ons_you_install_later) else null, modifier = Modifier.weight(1f)
                                ) { set { copy(order = order, off = if (on) off + name else off - name) } }
                                Box(Modifier.draggableHandle().size(52.dp), contentAlignment = Alignment.Center) { HubIcon(Icons.Rounded.DragHandle, Hub.muted, label = stringResource(Res.string.hub_drag_to_move)) }
                            }
                        }
                    }
                }
            }
            HubHeading(stringResource(Res.string.hub_limits))
            HubGroup {
                HubItem(stringResource(Res.string.hub_best_quality), value = if (rules.maxHeight == 0) "4K" else "${rules.maxHeight}p", opens = true) { asking = 1 }
                HubLine()
                HubItem(stringResource(Res.string.hub_largest_file), value = if (rules.maxGb == 0) any else "${rules.maxGb} GB", opens = true) { asking = 2 }
                HubLine()
                HubItem(stringResource(Res.string.hub_if_nothing_fits), value = if (rules.skipWhenNone) stringResource(Res.string.hub_skip_to_the_next_show) else stringResource(Res.string.hub_pick_automatically), opens = true) { asking = 3 }
            }
        }
        HubHeading(stringResource(Res.string.hub_movies))
        HubGroup {
            HubSwitchItem(stringResource(Res.string.hub_skip_the_credits), skips, stringResource(Res.string.hub_goes_to_the_next_video_when_a_movies_credits_sta)) { skips = !skips; ChannelCredits.set(context, skips) }
        }
        if (s.def.entries.isNotEmpty()) {
            HubHeading(stringResource(Res.string.hub_for_one_show_or_movie))
            HubGroup {
                s.def.titleKeys.forEachIndexed { i, key ->
                    if (i > 0) HubLine()
                    HubItem(s.nameOf(key).orEmpty(), sub = rules.pins[key]?.label ?: stringResource(Res.string.hub_follows_the_channel), lead = { SmallPoster(s, key) }, opens = true) {
                        s.pick = StudioPick(key, s.nameOf(key).orEmpty(), s.def.entries.first { it.titleKey == key })
                    }
                }
            }
        }
    }
    @Composable fun Options(title: String, names: List<String>, picked: Int, onPick: (Int) -> Unit) = HubSheet(title, { asking = 0 }) {
        HubGroup(inSheet = true) { names.forEachIndexed { i, name -> if (i > 0) HubLine(); HubChoice(name, i == picked) { close { onPick(i); asking = 0 } } } }
    }
    when (asking) {
        1 -> Options(stringResource(Res.string.hub_best_quality), listOf("720p", "1080p", "4K"), heights.indexOf(rules.maxHeight)) { i -> set { copy(maxHeight = heights[i]) } }
        2 -> Options(stringResource(Res.string.hub_largest_file), sizes.map { if (it == 0) any else "$it GB" }, sizes.indexOf(rules.maxGb)) { i -> set { copy(maxGb = sizes[i]) } }
        3 -> Options(stringResource(Res.string.hub_if_nothing_fits), listOf(stringResource(Res.string.hub_pick_automatically), stringResource(Res.string.hub_skip_to_the_next_show)), if (rules.skipWhenNone) 1 else 0) { i -> set { copy(skipWhenNone = i == 1) } }
    }
}

/** Every kind of release the add-ons have for one title or episode. */
@Composable
internal fun ReleaseSheet(s: ChannelStudioState, pick: StudioPick) {
    var found by remember(pick) { mutableStateOf<List<StudioRelease>>(emptyList()) }
    var searching by remember(pick) { mutableStateOf(true) }
    LaunchedEffect(pick) {
        try {
            ChannelStudioData.releases(pick.sample).collect { found = it }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        }
        searching = false
    }
    val current = s.def.sources.pins[pick.pinKey]
    val shown = if (current == null || found.any { it.pin.label == current.label }) found else listOf(StudioRelease(current, 0L)) + found
    fun keep(pins: (Map<String, com.nuvio.app.livetv.data.ChannelPin>) -> Map<String, com.nuvio.app.livetv.data.ChannelPin>) { s.def = s.def.copy(sources = s.def.sources.copy(pins = pins(s.def.sources.pins))) }
    val whole = '|' !in pick.pinKey
    HubSheet(
        pick.heading, { s.pick = null },
        if (whole && pick.pinKey.startsWith("series:")) stringResource(Res.string.hub_every_episode_looks_for_this_kind_of_release_fir) else stringResource(Res.string.hub_if_this_stops_working_the_channels_rules_decide)
    ) {
        HubGroup(inSheet = true) {
            HubChoice(stringResource(Res.string.hub_follow_the_channel), current == null) { close { keep { it - pick.pinKey }; s.pick = null } }
            shown.forEach { r ->
                HubLine()
                HubChoice(r.pin.label, r.pin.label == current?.label, if (r.bytes > 0) sizeText(r.bytes) else null) { close { keep { it + (pick.pinKey to r.pin) }; s.pick = null } }
            }
        }
        if (searching || shown.isEmpty()) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (searching) CircularProgressIndicator(Modifier.size(20.dp), color = Hub.accent, strokeWidth = 2.dp)
            HubText(if (searching) stringResource(Res.string.hub_looking_for_sources) else stringResource(Res.string.hub_no_sources_found_for_this_right_now), size = 14, color = Hub.muted)
        }
    }
}

private fun sizeText(bytes: Long): String =
    if (bytes >= 1_000_000_000L) String.format(java.util.Locale.getDefault(), "%.1f GB", bytes / 1e9) else "${bytes / 1_000_000L} MB"
