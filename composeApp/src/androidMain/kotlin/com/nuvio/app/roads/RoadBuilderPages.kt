package com.nuvio.app.roads

import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Autorenew
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.FormatListNumbered
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.features.hub.HubHost
import com.nuvio.app.features.hub.HubPages
import com.nuvio.app.hub.*
import com.nuvio.app.livetv.community.CommunityModel
import com.nuvio.app.livetv.community.ShareRoadSheet
import com.nuvio.app.livetv.studio.PosterButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** [arg]: a draft, or blank to choose what to start from. */
@Composable
internal fun RoadBuilderPage(arg: String, onBack: () -> Unit) {
    val model = CommunityModel.get(LocalContext.current)
    var started by rememberSaveable(arg) { mutableStateOf(arg) }
    if (started.isEmpty()) { StartPage(model, onBack) { started = HubDrafts.put(RoadDraft(model, it, false)) }; return }
    val d = remember(started) { HubDrafts.get<RoadDraft>(started) }
    if (d == null) {
        // The system closed the app meanwhile, and the unsaved road map with it.
        LaunchedEffect(Unit) { onBack() }
        return
    }
    var leaving by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<RoadMap?>(null) }
    val unnamed = stringResource(Res.string.hub_chapter)
    val unnamedOrder = stringResource(Res.string.hub_order_mine)
    SideEffect { d.unnamed = unnamed; d.unnamedOrder = unnamedOrder }
    fun leave() { HubDrafts.remove(started); d.close(); onBack() }
    fun back() {
        if (d.saving || saved != null || d.back()) return
        when { d.changed -> leaving = true; arg.isEmpty() -> { HubDrafts.remove(started); d.close(); started = "" }; else -> leave() }
    }
    fun done(m: RoadMap) { leave(); if (!d.known) HubHost.open?.invoke(HubPages.ROAD, m.id) }
    val savedWords = stringResource(Res.string.hub_road_map_saved)
    fun save() = d.save { m, asks -> Hub.say(savedWords); if (asks) saved = m else done(m) }
    BackHandler(onBack = ::back)
    when (d.page) {
        DraftPage.BUILDER -> BuilderPage(d, ::back, ::save)
        DraftPage.TITLES -> TitlesPage(d, ::back)
        DraftPage.LOOK -> LookPage(d, ::back) { if (d.needName) Unit else d.back() }
        DraftPage.ICONS -> IconsPage(d, ::back)
        DraftPage.CAST -> CastPage(d, ::back, ::save)
        DraftPage.PICKS -> PicksPage(d, ::back)
        DraftPage.PREVIEW -> remember(d.map) { d.tidied().let { if (it.name.isBlank()) it.copy(name = "?") else it }.pack() }?.let { RoadPage("preview", it, d.order.kind.id, ::back) }
    }
    if (leaving) HubAsk(stringResource(Res.string.hub_leave_without_saving), stringResource(Res.string.hub_what_you_changed_on_this_road_map_will_be_lost), stringResource(Res.string.hub_keep_editing), stringResource(Res.string.hub_leave), { leaving = false }) { leaving = false; leave() }
    saved?.let { m -> ShareRoadSheet(m) { saved = null; done(m) } }
}

@Composable
private fun StartPage(model: CommunityModel, onBack: () -> Unit, onPick: (RoadMap) -> Unit) {
    val state by model.roads.state.collectAsState()
    var setup by remember { mutableStateOf(false) }
    if (setup) HubSheet(stringResource(Res.string.hub_order_pick), { setup = false }, stringResource(Res.string.hub_order_pick_line)) {
        OrderChoices(listOf(OrderKind.RELEASE, OrderKind.STORY, OrderKind.OWN)) { k -> close { setup = false; onPick(RoadDraft.empty().copy(orders = listOf(RoadOrder(k)))) } }
    }
    HubPage(stringResource(Res.string.hub_new_road_map), onBack) {
        val across = hubAcross(130, 3)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = hubEnd()) {
            item {
                HubButton(stringResource(Res.string.hub_start_with_an_empty_road), Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Icons.Rounded.Add, primary = true) { setup = true }
                HubHeading(stringResource(Res.string.hub_or_copy_one_and_change_it))
            }
            posters(state?.packs.orEmpty(), across) { modifier, p ->
                val name = stringResource(Res.string.hub_my, p.name)
                RoadCover(p, modifier) { onPick(RoadMap.of(p, RoadMap.newId(), name, state?.route(p) ?: p.routes.first())) }
            }
        }
    }
}

@Composable
private fun OrderChoices(kinds: List<OrderKind>, onPick: (OrderKind) -> Unit) = HubGroup(inSheet = true) {
    kinds.forEachIndexed { i, k ->
        if (i > 0) HubLine()
        val about = when (k) {
            OrderKind.RELEASE -> Res.string.hub_order_about_release
            OrderKind.STORY -> Res.string.hub_order_about_story
            OrderKind.SHORT -> Res.string.hub_order_about_short
            OrderKind.OWN -> Res.string.hub_order_about_own
        }
        HubItem(orderName(k), sub = stringResource(about), opens = true) { onPick(k) }
    }
}

/** The road map's orders. The open one opens its own choices. */
@Composable
private fun OrderRow(d: RoadDraft, onMore: () -> Unit, onAdd: () -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
) {
    d.map.orders.forEachIndexed { i, o ->
        val on = i == d.map.open
        val ink = if (on) Hub.page else Hub.text
        val spot = remember { BringIntoViewRequester() }
        LaunchedEffect(on, d.map.orders.size) { if (on) spot.bringIntoView() }
        Row(
            Modifier.bringIntoViewRequester(spot).clip(CircleShape).background(if (on) Hub.text else Hub.card).selectable(on, role = Role.Tab) { if (on) onMore() else d.openOrder(i) }.heightIn(min = 44.dp).padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            if (o.auto) HubIcon(Icons.Rounded.Autorenew, ink, 16.dp)
            HubText(orderName(o.kind, o.name), size = 14, weight = FontWeight.SemiBold, color = ink, maxLines = 1)
            if (on) HubIcon(Icons.Rounded.MoreVert, ink, 18.dp, label = stringResource(Res.string.hub_more_options))
        }
    }
    if (d.ordersLeft.isNotEmpty()) HubButton(stringResource(Res.string.hub_order_add), icon = Icons.Rounded.Add, small = true, enabled = d.map.size > 0, onClick = onAdd)
}

/** What the open order is, and what can be done with it. */
@Composable
private fun OrderSheet(d: RoadDraft, onClose: () -> Unit) {
    val o = d.order
    val many = d.map.orders.size > 1
    HubSheet(
        if (o.kind == OrderKind.OWN) stringResource(Res.string.hub_order_own_title) else orderName(o.kind), onClose, when (o.kind) {
            OrderKind.RELEASE -> stringResource(Res.string.hub_order_help_release)
            OrderKind.STORY -> stringResource(if (o.auto) Res.string.hub_order_help_story else Res.string.hub_order_help_story_hand)
            OrderKind.SHORT -> stringResource(Res.string.hub_order_help_short)
            OrderKind.OWN -> null
        }
    ) {
        if (o.kind == OrderKind.OWN) HubField(stringResource(Res.string.hub_name), o.name, RoadOrder.MAX_NAME, hint = stringResource(Res.string.hub_order_name)) { d.renameOrder(it) }
        if (o.kind == OrderKind.SHORT || many) HubGroup(inSheet = true) {
            if (o.kind == OrderKind.SHORT) HubItem(stringResource(Res.string.hub_order_change), icon = Icons.Rounded.Edit) { close { onClose(); d.openPicks() } }
            if (d.map.open > 0) { if (o.kind == OrderKind.SHORT) HubLine(); HubItem(stringResource(Res.string.hub_order_open_first), icon = Icons.Rounded.Flag) { close { onClose(); d.openFirst() } } }
            if (many) { if (d.map.open > 0 || o.kind == OrderKind.SHORT) HubLine(); HubItem(stringResource(Res.string.hub_order_remove), sub = stringResource(Res.string.hub_order_remove_line), icon = Icons.Rounded.DeleteOutline, bad = true) { close { onClose(); d.removeOrder() } } }
        }
        HubButton(stringResource(Res.string.hub_done), Modifier.fillMaxWidth(), primary = true) { close(onClose) }
    }
}

@Composable
private fun PicksPage(d: RoadDraft, onBack: () -> Unit) = HubPage(stringResource(Res.string.hub_order_ticks), onBack, actions = {
    HubButton(if (d.picked.isNotEmpty()) stringResource(Res.string.hub_done_2091, d.picked.size) else stringResource(Res.string.hub_done), primary = true, small = true, enabled = d.picked.isNotEmpty()) { d.picksDone() }
}) {
    LazyVerticalGrid(GridCells.Adaptive(100.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = hubEnd().calculateBottomPadding()), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        wide("note") { HubText(stringResource(Res.string.hub_order_ticks_line), Modifier.padding(vertical = 8.dp), 14, color = Hub.muted) }
        items(d.pool, key = { it.uid }) { x ->
            val on = x.uid in d.picked
            Column(Modifier.toggleable(on, role = Role.Checkbox) { d.pick(x) }, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Box {
                    StopPoster(x.node(), Modifier.fillMaxWidth())
                    if (on) HubTick(true, round = true, modifier = Modifier.align(Alignment.TopEnd).padding(7.dp))
                }
                HubText(x.title, Modifier.padding(top = 4.dp), 13, FontWeight.SemiBold, maxLines = 2, lineHeight = 1.25f)
                HubText(itemWords(x), size = 12, color = Hub.muted, maxLines = 2)
            }
        }
    }
}

@Composable
private fun itemWords(x: RoadItem.Stop) = listOfNotNull("${x.year}", partWords(x.node()).ifEmpty { null }).joinToString(", ")

@Composable
private fun BuilderPage(d: RoadDraft, onBack: () -> Unit, onSave: () -> Unit) {
    val map = d.map
    val n = map.stops.size
    var open by remember { mutableStateOf<Int?>(null) }
    var sorting by remember { mutableStateOf(false) }
    // A new road with an order of its own starts with its name.
    var more by remember { mutableStateOf(!d.known && map.size == 0 && map.orders.size == 1 && d.order.kind == OrderKind.OWN && d.order.name.isEmpty()) }
    var adding by remember { mutableStateOf(false) }
    val story = d.order.kind == OrderKind.STORY
    val hands = d.order.kind != OrderKind.RELEASE
    val list = rememberLazyListState()
    val drag = rememberReorderableLazyListState(list) { from, to ->
        val l = d.map.items
        val a = l.indexOfFirst { it.uid == from.key }
        val b = l.indexOfFirst { it.uid == to.key }
        if (a >= 0 && b >= 0) d.move(a, b)
    }
    val numbers = remember(map.items) { var k = 0; map.items.associate { it.uid to if (it is RoadItem.Stop) ++k else 0 } }
    HubPage(if (n > 0) pluralStringResource(Res.plurals.hub_titles, n, n) else stringResource(Res.string.hub_new_road_map), onBack, actions = {
        if (map.size > 0) HubIconButton(Icons.Rounded.Visibility, stringResource(Res.string.hub_preview)) { d.page = DraftPage.PREVIEW }
        HubButton(if (d.saving) stringResource(Res.string.hub_saving) else stringResource(Res.string.hub_save), primary = true, small = true, enabled = map.size > 0 && !d.saving, onClick = onSave)
    }) {
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = hubEnd()) {
            item("head") {
                val color = Color(map.accent)
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp).clip(RoundedCornerShape(20.dp)).background(lerp(Hub.raised, color, .24f))
                        .clickable(role = Role.Button) { d.page = DraftPage.LOOK }.padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    Emblem(map.emblem, soft(map.accent), Modifier.size(52.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        RoadName(map.name.ifBlank { stringResource(Res.string.hub_no_name_yet) }, 25)
                        HubText(stringResource(Res.string.hub_name_color_logo_and_icon), size = 13, color = Hub.muted)
                    }
                    HubIcon(Icons.Rounded.Edit)
                }
            }
            item("orders") { OrderRow(d, { more = true }) { adding = true } }
            if (map.items.isEmpty()) item("none") { HubEmpty(stringResource(Res.string.hub_nothing_on_the_road_yet), stringResource(Res.string.hub_add_your_first_movie_or_show), stringResource(Res.string.hub_add_titles), Icons.Rounded.Add) { d.page = DraftPage.TITLES } }
            else item("tools") {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HubButton(stringResource(Res.string.hub_add_titles), icon = Icons.Rounded.Add, primary = true, small = true) { d.page = DraftPage.TITLES }
                    HubButton(stringResource(Res.string.hub_cast), small = true, enabled = d.hasCast) { d.page = DraftPage.CAST }
                    HubButton(stringResource(if (story) Res.string.hub_order_sort_story else Res.string.hub_sort_by_year), small = true, enabled = n > 1 && !d.order.auto) { if (map.chapters > 0) sorting = true else d.sort() }
                }
            }
            itemsIndexed(map.items, key = { _, x -> x.uid }) { i, x ->
                val up = stringResource(Res.string.hub_move_up)
                val down = stringResource(Res.string.hub_move_down)
                ReorderableItem(drag, key = x.uid) { held ->
                    Row(
                        Modifier.fillMaxWidth().background(if (held) Hub.card else Hub.page).semantics { if (hands) customActions = listOf(CustomAccessibilityAction(up) { d.move(i, i - 1); true }, CustomAccessibilityAction(down) { d.move(i, i + 1); true }) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        when (x) {
                            is RoadItem.Chapter -> RoadChapterLine(x, Modifier.weight(1f)) { open = x.uid }
                            is RoadItem.Stop -> HubItem(x.title, Modifier.weight(1f), itemWords(x), lead = {
                                HubText("${numbers[x.uid]}", Modifier.width(26.dp), 14, color = Hub.muted, align = TextAlign.Center, maxLines = 1)
                                StopPoster(x.node(), Modifier.width(44.dp), 6)
                            }) { open = x.uid }
                        }
                        if (hands) Box(Modifier.draggableHandle().size(52.dp), contentAlignment = Alignment.Center) { HubIcon(Icons.Rounded.DragHandle, Hub.muted, label = stringResource(Res.string.hub_drag_to_move)) }
                    }
                }
            }
            if (map.items.isNotEmpty()) item("note") {
                val lost = d.lost
                HubNote(
                    if (!hands) stringResource(Res.string.hub_order_note_release)
                    else listOfNotNull(if (lost > 0) pluralStringResource(Res.plurals.hub_order_lost, lost, lost) else if (d.order.auto) stringResource(Res.string.hub_order_sorted_story) else null, stringResource(Res.string.hub_drag_to_move_something_tap_it_for_more)).joinToString(" ")
                )
            }
        }
    }
    open?.let { uid -> d.item(uid)?.let { x -> if (x is RoadItem.Chapter) ChapterSheet(d, x) { open = null } else StopEditSheet(d, x as RoadItem.Stop, { open = it }) { open = null } } }
    if (more) OrderSheet(d) { more = false }
    if (adding) HubSheet(stringResource(Res.string.hub_order_add), { adding = false }, stringResource(Res.string.hub_order_add_line)) {
        OrderChoices(d.ordersLeft) { k -> close { adding = false; if (k == OrderKind.SHORT) d.openPicks() else { d.addOrder(k); more = k == OrderKind.OWN } } }
    }
    if (sorting) HubSheet(stringResource(if (story) Res.string.hub_order_sort_story_ask else Res.string.hub_sort_by_year_9888), { sorting = false }, stringResource(if (story) Res.string.hub_order_sort_story_line else Res.string.hub_this_puts_everything_in_release_order_chapters_a), footer = {
        HubButton(stringResource(Res.string.hub_sort), Modifier.weight(1f), primary = true) { close { sorting = false; d.sort() } }
        HubButton(stringResource(Res.string.hub_cancel), Modifier.weight(1f)) { close { sorting = false } }
    }) {}
}

@Composable
private fun RoadChapterLine(x: RoadItem.Chapter, modifier: Modifier, onClick: () -> Unit) =
    Box(modifier.clickable(role = Role.Button, onClick = onClick).heightIn(min = 58.dp).padding(start = 16.dp, top = 14.dp, bottom = 8.dp), contentAlignment = Alignment.CenterStart) { HubText(x.title.ifBlank { stringResource(Res.string.hub_chapter) }, size = 17, weight = FontWeight.Bold) }

@Composable
private fun MoveButtons(d: RoadDraft, uid: Int) {
    val i = d.map.items.indexOfFirst { it.uid == uid }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        HubButton(stringResource(Res.string.hub_move_up), Modifier.weight(1f), Icons.Rounded.ArrowUpward, enabled = i > 0) { d.move(i, i - 1) }
        HubButton(stringResource(Res.string.hub_move_down), Modifier.weight(1f), Icons.Rounded.ArrowDownward, enabled = i < d.map.items.lastIndex) { d.move(i, i + 1) }
    }
}

@Composable
private fun ChapterSheet(d: RoadDraft, x: RoadItem.Chapter, onClose: () -> Unit) = HubSheet(stringResource(Res.string.hub_chapter), onClose, stringResource(Res.string.hub_everything_below_belongs_to_it_until_the_next_on)) {
    HubField(stringResource(Res.string.hub_name), x.title, RoadMap.MAX_CHAPTER) { d.put(x.copy(title = it)) }
    MoveButtons(d, x.uid)
    HubGroup(inSheet = true) { HubItem(stringResource(Res.string.hub_remove_chapter), sub = stringResource(Res.string.hub_its_titles_stay), icon = Icons.Rounded.DeleteOutline, bad = true) { close { onClose(); d.remove(x.uid) } } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StopEditSheet(d: RoadDraft, x: RoadItem.Stop, onOpen: (Int) -> Unit, onClose: () -> Unit) {
    var failed by remember { mutableStateOf(false) }
    if (x.tv) LaunchedEffect(x.uid) { failed = !d.loadSeasons(x) }
    val all = d.seasonsOf(x)
    HubSheet(x.title, onClose, itemWords(x), top = { StopPoster(x.node(), Modifier.padding(start = 20.dp, bottom = 12.dp).width(84.dp)) }) {
        if (x.tv && (all == null || all.size > 1)) {
            HubText(stringResource(Res.string.hub_seasons_at_this_stop), size = 14, weight = FontWeight.SemiBold)
            if (all == null) HubText(if (failed) stringResource(Res.string.hub_the_seasons_couldnt_be_looked_up_check_your_inte) else stringResource(Res.string.hub_looking_up_its_seasons), size = 14, color = Hub.muted)
            else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val on = RoadEdit.chosen(x, all)
                all.forEach { s -> HubChip(if (s.number == 0) stringResource(Res.string.hub_specials) else "${s.number}", s.number in on, if (s.number == 0) Modifier else Modifier.width(48.dp), wide = s.number == 0) { d.toggleSeason(x, s.number) } }
            }
        }
        if (d.order.kind != OrderKind.RELEASE) MoveButtons(d, x.uid)
        HubGroup(inSheet = true) {
            if (x.tv && x.episodeFrom == null && (all?.size ?: 0) > 1 && x.seasons.size != 1) { HubItem(stringResource(Res.string.hub_one_stop_per_season), icon = Icons.Rounded.FormatListNumbered) { close { onClose(); d.perSeason(x) } }; HubLine() }
            HubItem(stringResource(Res.string.hub_start_a_chapter_here), icon = Icons.Rounded.Flag) { close { onOpen(d.startChapter(x.uid)) } }
            HubLine()
            val many = d.map.orders.size > 1
            HubItem(stringResource(if (many) Res.string.hub_order_remove_here else Res.string.hub_remove), icon = Icons.Rounded.DeleteOutline, bad = !many) { close { onClose(); d.remove(x.uid) } }
            if (many) { HubLine(); HubItem(stringResource(Res.string.hub_order_remove_all), icon = Icons.Rounded.DeleteOutline, bad = true) { close { onClose(); d.removeEverywhere(x) } } }
        }
    }
}

// ------------------------------------------------------------------ add titles

@Composable
private fun TitlesPage(d: RoadDraft, onBack: () -> Unit) {
    val roads = d.model.roads
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<FranchiseRepository.Results?>(null) }
    var searching by remember { mutableStateOf(true) }
    var again by remember { mutableStateOf(0) }
    LaunchedEffect(query.trim(), again) {
        searching = true
        if (query.isNotBlank()) delay(400)
        results = roads.search(query)
        searching = false
    }
    val n = d.map.size
    HubPage(stringResource(Res.string.hub_add_titles), onBack, actions = { HubButton(if (n > 0) stringResource(Res.string.hub_done_2091, n) else stringResource(Res.string.hub_done), primary = true, small = true, onClick = onBack) }) {
        HubSearch(query, stringResource(Res.string.hub_search_movies_and_shows), Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { query = it }
        val r = results
        when {
            r == null && searching -> Box(Modifier.fillMaxWidth().padding(top = 80.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Hub.accent) }
            r == null -> HubEmpty(stringResource(Res.string.hub_the_search_didnt_work), stringResource(Res.string.hub_check_your_internet_connection_and_try_again), stringResource(Res.string.hub_try_again)) { again++ }
            r.titles.isEmpty() && r.collections.isEmpty() -> if (!searching) HubEmpty(stringResource(Res.string.hub_nothing_found_for, query.trim()), stringResource(Res.string.hub_check_the_spelling_or_try_fewer_words))
            else -> LazyVerticalGrid(GridCells.Adaptive(100.dp), Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = hubEnd().calculateBottomPadding()), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (r.collections.isNotEmpty()) wide("sets") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        HubText(stringResource(Res.string.hub_whole_collections), Modifier.padding(top = 8.dp), 17, FontWeight.Bold)
                        HubGroup(inSheet = true) {
                            r.collections.forEachIndexed { i, c ->
                                if (i > 0) HubLine()
                                val on = c.movies.all(d::has)
                                HubItem(c.name, sub = pluralStringResource(Res.plurals.hub_movies_2856, c.movies.size, c.movies.size), on = on, role = Role.Checkbox, end = { if (on) HubTick(true, round = true) else HubIcon(Icons.Rounded.Add) }) { d.toggleAll(c) }
                            }
                        }
                    }
                }
                if (d.map.orders.size > 1) wide("where") { HubText(stringResource(Res.string.hub_order_add_where), Modifier.padding(top = 4.dp), 14, color = Hub.muted) }
                wide("head") { HubText(if (query.isBlank()) stringResource(Res.string.hub_popular) else stringResource(Res.string.hub_movies_and_shows), Modifier.padding(top = 8.dp), 17, FontWeight.Bold) }
                items(r.titles, key = { "${it.stop.tv}:${it.stop.tmdb}" }) { f ->
                    PosterButton(f.poster, f.stop.title, listOf(if (f.stop.tv) stringResource(Res.string.hub_show) else stringResource(Res.string.hub_movie), "${f.stop.year}").joinToString(", "), d.has(f.stop)) { d.toggle(f.stop) }
                }
            }
        }
    }
}

private fun LazyGridScope.wide(key: String, content: @Composable () -> Unit) = item(key, span = { GridItemSpan(maxLineSpan) }) { content() }

// ------------------------------------------------------------------ name and look

@Composable
private fun LookPage(d: RoadDraft, onBack: () -> Unit, onDone: () -> Unit) {
    val map = d.map
    HubPage(stringResource(Res.string.hub_name_and_look), onBack, actions = { HubButton(stringResource(Res.string.hub_done), primary = true, small = true, onClick = onDone) }) {
        LazyVerticalGrid(GridCells.Adaptive(50.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = hubEnd().calculateBottomPadding()), horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            wide("top") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    RoadPoster(map.name.ifBlank { stringResource(Res.string.hub_no_name_yet) }, map.accent, map.emblem, null, pluralStringResource(Res.plurals.hub_titles, map.stops.size, map.stops.size), Modifier.padding(top = 6.dp).width(132.dp).align(Alignment.CenterHorizontally), logoUrl = RoadLogo.url(RoadLogo.ofRoad(map)))
                    HubField(stringResource(Res.string.hub_name), map.name, RoadMap.MAX_NAME, hint = stringResource(Res.string.hub_name_your_road_map), wrong = d.needName) { d.rename(it) }
                    if (d.needName) HubText(stringResource(Res.string.hub_give_it_a_name_before_you_save), size = 14, color = Hub.bad)
                    HubText(stringResource(Res.string.hub_color), Modifier.padding(top = 14.dp), 17, FontWeight.Bold)
                    val names = listOf(stringResource(Res.string.hub_red), stringResource(Res.string.hub_orange), stringResource(Res.string.hub_gold), stringResource(Res.string.hub_green), stringResource(Res.string.hub_teal), stringResource(Res.string.hub_blue), stringResource(Res.string.hub_purple), stringResource(Res.string.hub_pink))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        RoadDraft.COLORS.forEachIndexed { i, c ->
                            val on = c == map.accent
                            Box(Modifier.weight(1f).heightIn(min = 48.dp).selectable(on, role = Role.RadioButton) { d.color(c) }.semantics { contentDescription = names[i] }, contentAlignment = Alignment.Center) {
                                Box(Modifier.widthIn(max = 48.dp).fillMaxWidth().aspectRatio(1f).then(if (on) Modifier.border(3.dp, Hub.text, CircleShape).padding(5.dp) else Modifier.padding(2.dp)).clip(CircleShape).background(Color(c)))
                            }
                        }
                    }
                    HubText(stringResource(Res.string.hub_logo), Modifier.padding(top = 14.dp), 17, FontWeight.Bold)
                    Logos(d)
                    HubText(stringResource(Res.string.hub_icon), Modifier.padding(top = 14.dp), 17, FontWeight.Bold)
                }
            }
            val chosen = map.emblem
            items(if (chosen in RoadDraft.ICONS) RoadDraft.ICONS else listOf(chosen) + RoadDraft.ICONS, key = { it }) { e -> IconButton(e, e.replace('-', ' ').trimEnd { it.isDigit() || it == ' ' }, map.accent, e == chosen) { d.icon(e) } }
            wide("more") { HubButton(stringResource(Res.string.hub_search_all_icons), Modifier.fillMaxWidth().padding(top = 8.dp)) { d.page = DraftPage.ICONS } }
        }
    }
}

@Composable
private fun IconButton(id: String, name: String, accent: Int, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier.aspectRatio(1f).clip(shape).background(Hub.raised).then(if (on) Modifier.border(3.dp, Hub.text, shape) else Modifier).selectable(on, role = Role.RadioButton, onClick = onClick).semantics { contentDescription = name },
        contentAlignment = Alignment.Center
    ) { Emblem(id, soft(accent), Modifier.size(32.dp)) }
}

@Composable
private fun Logos(d: RoadDraft) {
    val map = d.map
    if (map.stops.isEmpty()) { HubText(stringResource(Res.string.hub_add_a_title_first_then_pick_its_official_logo), size = 14, color = Hub.muted); return }
    val gone = remember { mutableStateOf(emptySet<String>()) }
    val titles = map.stops.filter { it.imdb != null }.distinctBy { it.imdb }.take(24)
    // What is chosen; null follows the first title.
    val auto = RoadLogo.automatic(titles.mapNotNull { it.imdb })
    val choices = buildList {
        d.ownLogo?.let { add(Triple<String?, String, String>(it, it, stringResource(Res.string.hub_its_own))) }
        if (auto != RoadLogo.NAME) add(Triple(null, auto, stringResource(Res.string.hub_first_title)))
        add(Triple(RoadLogo.NAME, RoadLogo.NAME, stringResource(Res.string.hub_name)))
        titles.forEach { add(Triple(it.imdb, it.imdb!!, it.title)) }
    }.filter { it.second !in gone.value }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
        items(choices, key = { it.first ?: "auto" }) { (choice, logo, name) ->
            val on = map.logo == choice || choice == RoadLogo.NAME && map.logo == null && auto == RoadLogo.NAME
            val shape = RoundedCornerShape(14.dp)
            Column(Modifier.width(126.dp).selectable(on, role = Role.RadioButton) { d.logo(choice) }.semantics(mergeDescendants = true) { contentDescription = name }) {
                Box(Modifier.fillMaxWidth().height(76.dp).clip(shape).background(Hub.card).then(if (on) Modifier.border(3.dp, Hub.text, shape) else Modifier).padding(10.dp), contentAlignment = Alignment.Center) {
                    if (logo == RoadLogo.NAME) RoadName(map.name.ifBlank { stringResource(Res.string.hub_no_name_yet) }, 17)
                    else AsyncImage(RoadLogo.url(logo), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, onError = { gone.value += logo })
                }
                HubText(name, Modifier.padding(top = 7.dp), 13, color = Hub.muted, maxLines = 1)
            }
        }
    }
}

@Composable
private fun IconsPage(d: RoadDraft, onBack: () -> Unit) {
    val icons = d.model.roads.icons
    var query by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableStateOf(RoadIconGroup.MIXED) }
    var library by remember { mutableStateOf<RoadIconLibrary?>(null) }
    var failed by remember { mutableStateOf(false) }
    var again by remember { mutableStateOf(0) }
    LaunchedEffect(again) { failed = false; library = icons.library(); failed = library == null }
    val list by produceState<List<RoadIcon>?>(null, library, query, group) {
        val l = library ?: return@produceState
        if (query.isNotBlank()) delay(250)
        value = withContext(Dispatchers.Default) { if (query.isBlank()) l.of(group) else l.search(query) }
    }
    HubPage(stringResource(Res.string.hub_icons), onBack, actions = { HubButton(stringResource(Res.string.hub_done), primary = true, small = true, onClick = onBack) }) {
        HubSearch(query, stringResource(Res.string.hub_search_icons), Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { query = it }
        val names = listOf(stringResource(Res.string.hub_mixed), stringResource(Res.string.hub_space), stringResource(Res.string.hub_weapons), stringResource(Res.string.hub_monsters), stringResource(Res.string.hub_animals), stringResource(Res.string.hub_spooky), stringResource(Res.string.hub_magic), stringResource(Res.string.hub_faces_and_masks), stringResource(Res.string.hub_crime_and_pirates), stringResource(Res.string.hub_vehicles), stringResource(Res.string.hub_nature), stringResource(Res.string.hub_music_and_film))
        if (query.isBlank()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RoadIconGroup.entries.forEach { g -> HubChip(names[g.ordinal], g == group) { group = g } }
        }
        val shown = list
        when {
            failed -> HubEmpty(stringResource(Res.string.hub_cant_reach_the_icons), stringResource(Res.string.hub_check_your_internet_connection_the_icons_that_co), stringResource(Res.string.hub_try_again)) { again++ }
            shown == null -> Box(Modifier.fillMaxWidth().padding(top = 80.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Hub.accent) }
            shown.isEmpty() -> HubEmpty(stringResource(Res.string.hub_no_icon_for, query.trim()), stringResource(Res.string.hub_try_a_simpler_word_like_sword_robot_or_cat))
            else -> LazyVerticalGrid(GridCells.Adaptive(50.dp), Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                items(shown, key = { it.id }) { x -> IconButton(x.id, x.name, d.map.accent, x.id == d.map.emblem) { d.icon(x.id) } }
            }
        }
        // The artists are named where their icon is chosen.
        library?.get(d.map.emblem)?.let { x ->
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Emblem(x.id, soft(d.map.accent), Modifier.size(36.dp))
                HubText(stringResource(Res.string.hub_by, x.name.replaceFirstChar { it.uppercase() }, x.by), size = 14)
            }
        }
    }
}

// ------------------------------------------------------------------ who it introduces

@Composable
private fun CastPage(d: RoadDraft, onBack: () -> Unit, onSave: () -> Unit) {
    val intros = d.intros
    val faces by d.model.roads.faces.collectAsState()
    LaunchedEffect(intros) { d.wantFaces() }
    val off = d.map.cast.off
    val color = Color(d.map.accent)
    HubPage(stringResource(Res.string.hub_introducing), onBack, actions = {
        HubButton(when { d.saving -> stringResource(Res.string.hub_saving); d.castSaving -> stringResource(Res.string.hub_save); else -> stringResource(Res.string.hub_done) }, primary = true, small = true, enabled = !d.saving) { if (d.castSaving) onSave() else d.castOk() }
    }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = hubEnd()) {
            item {
                HubText(stringResource(Res.string.hub_who_each_chapter_brings_in_up_to_tap_someone_to, RoadCasting.MAX), Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 14.dp), 14, color = Hub.muted)
                HubGroup { HubSwitchItem(stringResource(Res.string.hub_show_this_on_the_road), !off) { d.toggleCast() } }
            }
            intros.filter { it.faces.isNotEmpty() }.forEach { c ->
                item { HubHeading(c.title.ifBlank { stringResource(Res.string.hub_the_road) }, end = { HubText(stringResource(Res.string.hub_of, c.chosen, RoadCasting.MAX), size = 13, color = Hub.muted) }) }
                items(c.faces.chunked(3)) { row ->
                    Row(Modifier.fillMaxWidth().alpha(if (off) .4f else 1f).padding(horizontal = 16.dp, vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { f ->
                            Column(
                                Modifier.weight(1f).alpha(if (f.on) 1f else .62f).clip(RoundedCornerShape(12.dp)).toggleable(f.on, enabled = !off, role = Role.Checkbox) { d.toggleFace(c, f) }.padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Box {
                                    Face(f.who, faces, color, 60)
                                    if (f.on) HubTick(true, round = true, modifier = Modifier.align(Alignment.BottomEnd))
                                }
                                HubText(f.who.name, size = 13, weight = FontWeight.SemiBold, align = TextAlign.Center, maxLines = 2, lineHeight = 1.25f)
                                HubText(f.node.title, size = 12, color = Hub.muted, align = TextAlign.Center, maxLines = 2, lineHeight = 1.25f)
                            }
                        }
                        repeat(3 - row.size) { Box(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}
