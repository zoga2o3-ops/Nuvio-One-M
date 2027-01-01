package com.nuvio.app.roads

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.hub.HubHost
import com.nuvio.app.features.hub.HubPages
import com.nuvio.app.hub.*
import com.nuvio.app.livetv.community.CommunityModel
import com.nuvio.app.livetv.community.Downloads
import com.nuvio.app.livetv.community.HubArgs
import com.nuvio.app.livetv.community.LikeButton
import com.nuvio.app.livetv.community.ReportSheet
import com.nuvio.app.livetv.community.ShareRoadSheet
import com.nuvio.app.livetv.community.SignInSheet
import com.nuvio.app.livetv.community.byWords
import com.nuvio.app.livetv.community.stateWords
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private fun openRoad(id: String) { HubHost.open?.invoke(HubPages.ROAD, id) }

// ------------------------------------------------------------------ Home

/** The Franchise Road Maps row on Home. */
@Composable
internal fun RoadsHomeRow() {
    val context = LocalContext.current
    val roads = remember { FranchiseRepository.get(context) }
    val on by roads.onHome.collectAsState(false)
    if (!on) return
    val covers by roads.covers.collectAsState()
    val list = covers ?: return
    if (list.isEmpty()) return
    Column(Modifier.padding(bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { HubHost.open?.invoke(HubPages.ROADS, "") }.heightIn(min = 48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            HubText(stringResource(Res.string.hub_franchise_road_maps), Modifier.weight(1f), 17, FontWeight.Bold)
            HubText(stringResource(Res.string.hub_see_all), size = 14, color = Hub.muted)
            HubIcon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, Hub.muted, 20.dp)
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(list, key = { it.pack.id }) { c -> RoadCover(c, Modifier.width(124.dp)) { openRoad(c.pack.id) } }
        }
    }
}

// ------------------------------------------------------------------ the road maps page

@Composable
internal fun RoadsPage(onBack: () -> Unit) {
    val model = CommunityModel.get(LocalContext.current)
    val state by model.roads.state.collectAsState()
    val mine by model.roads.mine.collectAsState(emptyList())
    val synced by model.roads.synced.collectAsState()
    val names by model.roads.names.collectAsState()
    val signedIn by model.signedIn.collectAsState()
    var cat by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) { if (!com.nuvio.app.features.kids.KidsProfiles.on) { model.loadMaps(top = true); model.refreshRoadShares(); model.roads.syncSoon() } }
    HubPage(stringResource(Res.string.hub_road_maps), onBack, actions = { if (!com.nuvio.app.features.kids.KidsProfiles.on) HubIconButton(Icons.Rounded.Add, stringResource(Res.string.hub_make_a_road_map)) { HubHost.open?.invoke(HubPages.ROAD_BUILDER, "") } }) {
        val s = state
        if (s == null) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Hub.accent) }; return@HubPage }
        val covers = remember(s) { s.packs.map(s::cover) }
        if (com.nuvio.app.features.kids.KidsProfiles.on) {
            // Only the ones a parent approved: nothing to make, share or look for.
            val each = hubAcross(130, 3)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = hubEnd()) { posters(covers, each) { modifier, c -> RoadCover(c, modifier) { openRoad(c.pack.id) } } }
            return@HubPage
        }
        val going = covers.filter { it.underWay }
        val yours = covers.filter { it.pack.origin != RoadOrigin.APP }
        val community = model.maps(true).let { l -> (l.items.ifEmpty { l.spot }) }.take(12)
        val all = covers.filter { it.pack.origin == RoadOrigin.APP && (cat.isEmpty() || it.pack.category == cat) }
        val across = hubAcross(130, 3)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = hubEnd()) {
            if (going.isNotEmpty()) item("going") {
                HubHeading(stringResource(Res.string.hub_pick_up_where_you_left_off), first = true)
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(going, key = { it.pack.id }) { c -> GoingCard(c, Modifier.widthIn(max = 340.dp).fillParentMaxWidth(.8f)) }
                }
            }
            item("yours") {
                HubHeading(stringResource(Res.string.hub_yours), first = going.isEmpty(), end = { HubButton(stringResource(Res.string.hub_new), icon = Icons.Rounded.Add, small = true) { HubHost.open?.invoke(HubPages.ROAD_BUILDER, "") } })
                val where = if (synced) Res.string.hub_sync_on else if (model.canShare && !signedIn) Res.string.hub_sync_off else null
                if (yours.isNotEmpty() && where != null) HubText(stringResource(where), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp), 13, color = Hub.muted)
                if (yours.isEmpty()) HubText(stringResource(Res.string.hub_make_your_own_road_map_or_add_one_somebody_share), Modifier.padding(horizontal = 16.dp), 14, color = Hub.muted)
                else LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(yours, key = { it.pack.id }) { c ->
                        Column(Modifier.width(132.dp)) {
                            RoadCover(c, Modifier.fillMaxWidth()) { openRoad(c.pack.id) }
                            val share = mine.firstOrNull { it.id == c.pack.id }?.share
                            HubText(c.pack.by?.let { byWords(it) } ?: stateWords(share?.status, share?.live == true, false).first, Modifier.padding(top = 7.dp), 13, color = Hub.muted, maxLines = 1)
                        }
                    }
                }
            }
            if (community.isNotEmpty()) item("community") {
                HubHeading(stringResource(Res.string.hub_from_the_community), end = { HubButton(stringResource(Res.string.hub_browse_all), small = true) { HubHost.open?.invoke(HubPages.COMMUNITY, HubArgs.MAPS) } })
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(community, key = { it.id }) { m ->
                        Column(Modifier.width(132.dp)) {
                            RoadPoster(names.of(m), m.accent, m.emblem, m.logo, pluralStringResource(Res.plurals.hub_titles, m.count, m.count), Modifier.fillMaxWidth()) { openRoad(AddedRoad.packId(m.id)) }
                            HubText(byWords(m.by), Modifier.padding(top = 7.dp), 13, color = Hub.muted, maxLines = 1)
                        }
                    }
                }
            }
            item("all") {
                HubHeading(stringResource(Res.string.hub_all_franchises))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("" to stringResource(Res.string.hub_all), "superheroes" to stringResource(Res.string.hub_superheroes), "sci-fi" to stringResource(Res.string.hub_sci_fi_and_space), "fantasy" to stringResource(Res.string.hub_fantasy), "horror" to stringResource(Res.string.hub_horror), "other" to stringResource(Res.string.hub_more)).forEach { (key, name) -> HubChip(name, cat == key) { cat = key } }
                }
            }
            posters(all, across) { modifier, c -> RoadCover(c, modifier) { openRoad(c.pack.id) } }
        }
    }
}

/** [across] posters a line. */
internal fun <T> LazyListScope.posters(list: List<T>, across: Int, poster: @Composable (Modifier, T) -> Unit) = items(list.chunked(across)) { row ->
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        row.forEach { poster(Modifier.weight(1f), it) }
        repeat(across - row.size) { Box(Modifier.weight(1f)) }
    }
}

@Composable
private fun GoingCard(c: FranchiseCover, modifier: Modifier) = Box(modifier.aspectRatio(1.6f).clip(RoundedCornerShape(18.dp)).background(Hub.card).clickable(role = Role.Button) { openRoad(c.pack.id) }) {
    val up = c.nextUp ?: c.stops.last()
    StopPicture(up.node, "background", Modifier.fillMaxSize())
    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xEB060808)))).padding(start = 16.dp, end = 16.dp, top = 48.dp, bottom = 16.dp)) {
        HubText(c.pack.name, size = 13, color = Color.White, maxLines = 1)
        HubText(listOfNotNull(up.node.title, up.episodeLabel).joinToString(", "), size = 18, weight = FontWeight.Bold, color = Color.White, maxLines = 2, lineHeight = 1.2f)
        Meter(c.share, Color(c.pack.accent), Modifier.padding(top = 7.dp, bottom = 5.dp))
        HubText(stringResource(Res.string.hub_of_watched, c.watched, c.stops.size), size = 13, color = Color(0xFFDFE4E2))
    }
}

// ------------------------------------------------------------------ one road map

private const val STEP = 178f
private const val MID = 100f
private const val SIDE = 76f

/** A line of the road page. */
private sealed interface Bit {
    data class Head(val c: RoadChapter) : Bit
    data class Intro(val c: RoadChapter) : Bit
    /** Stop [at] of the whole road, number [inChapter] of its chapter. */
    data class Stop(val c: RoadChapter, val inChapter: Int, val more: Boolean) : Bit { val at get() = c.offset + inChapter }
}

/** [draft]: a road map still being built, only to look at. */
@Composable
internal fun RoadPage(id: String, draft: FranchisePack? = null, draftRoute: String? = null, onBack: () -> Unit) {
    val context = LocalContext.current
    val model = CommunityModel.get(context)
    val roads = model.roads
    val scope = rememberCoroutineScope()
    val state by roads.state.collectAsState()
    val mine by roads.mine.collectAsState(null)
    val faces by roads.faces.collectAsState()
    val shareId = id.takeIf { it.startsWith("by-") }?.removePrefix("by-")
    LaunchedEffect(id) { if (draft == null) { roads.markOpened(id); shareId?.let(model::loadRoad) } }
    val s = state
    val kept = s?.pack(id)
    val shared = shareId?.let { model.roadPacks[it] }
    val original = shareId in model.roadOriginals
    val names by roads.names.collectAsState()
    val sharedPack = remember(shared, original, names) { if (original) shared?.pack else shared?.translated(names)?.pack?.let(names::of) }
    val found = draft ?: kept ?: sharedPack
    // Who it introduces is worked out from its titles' casts, which come a little later.
    var pack by remember(id) { mutableStateOf(found) }
    LaunchedEffect(found) { pack = found; if (found != null) pack = roads.withCast(found) }
    LaunchedEffect(id, found == null) { if (draft == null) kept?.let(roads::wantNames) }
    val own = mine?.firstOrNull { it.id == id }
    val p = pack ?: found
    if (s == null || p == null) {
        // One of yours that is gone: deleted a moment ago, or on another profile.
        if (s != null && shareId == null && mine != null && draft == null) { LaunchedEffect(Unit) { onBack() } }
        HubPage("", onBack) {
            if (shareId != null && shareId in model.roadFailed) HubEmpty(stringResource(Res.string.hub_couldnt_load_this_road_map), stringResource(Res.string.hub_check_your_internet_connection_and_try_again), stringResource(Res.string.hub_try_again)) { model.loadRoad(shareId) }
            else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Hub.accent) }
        }
        return
    }
    var shownRoute by remember { mutableStateOf(draftRoute) }
    val c = remember(s, p, shownRoute) { if (draft != null) s.copy(watched = WatchedSnapshot(), choices = s.choices.copy(routes = shownRoute?.let { mapOf(p.id to it) }.orEmpty())).cover(p) else s.cover(p) }
    val up = c.nextUp
    val upAt = c.stops.indexOf(up)
    val lastSeen = c.stops.indexOfLast { it.isWatched }
    val chapters = remember(c) { Road.chapters(c.stops, "", p.finale) }
    val bits = remember(chapters) {
        chapters.flatMapIndexed { i, ch ->
            buildList {
                if (ch.title.isNotEmpty()) add(Bit.Head(ch))
                if (ch.cast.isNotEmpty()) add(Bit.Intro(ch))
                ch.stops.indices.forEach { add(Bit.Stop(ch, it, i < chapters.lastIndex)) }
            }
        }
    }
    LaunchedEffect(chapters) { roads.wantFaces(c.stops.map { it.node }.filter { it.introduces.isNotEmpty() }) }
    val list = rememberLazyListState()
    var sheet by remember { mutableStateOf("") }
    var stop by remember { mutableStateOf<FranchiseStop?>(null) }
    val color = Color(p.accent)
    val multi = p.routes.size > 1
    val before = 1 + (if (multi) 1 else 0)
    val target = before + bits.indexOfFirst { it is Bit.Stop && it.at == upAt.coerceAtLeast(0) }
    HubPicturePage(
        onBack, actions = { if (draft == null && !com.nuvio.app.features.kids.KidsProfiles.on) HubIconButton(Icons.Rounded.MoreVert, stringResource(Res.string.hub_more_options), Color(0xB80A0C0C), Color.White) { sheet = "more" } },
        footer = {
            when {
                draft != null -> HubButton(stringResource(Res.string.hub_back_to_the_builder), Modifier.weight(1f), primary = true, onClick = onBack)
                shareId != null && kept == null -> HubButton(stringResource(Res.string.hub_add_to_my_road_maps), Modifier.weight(1f), Icons.Rounded.Add, primary = true, enabled = shareId in model.roadPacks) { model.addRoad(shareId) }
                up != null -> HubButton((if (c.watched > 0 || up.status == StopStatus.IN_PROGRESS) stringResource(Res.string.hub_continue, stopWords(up)) else stringResource(Res.string.hub_start, stopWords(up))), Modifier.weight(1f), Icons.Rounded.PlayArrow, primary = true) { scope.launch { RoadActions.play(roads, up) } }
                else -> HubButton(stringResource(Res.string.hub_youre_caught_up), Modifier.weight(1f), Icons.Rounded.Check, enabled = false) {}
            }
        }
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val width = maxWidth.value
            LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = 30.dp)) {
                item("hero") {
                    Box(Modifier.fillMaxWidth().height(hubPictureHeight())) {
                        StopPicture((up ?: c.stops.last()).node, "background", Modifier.fillMaxSize())
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.3f to Color.Transparent, .98f to Hub.page)))
                        Column(Modifier.align(Alignment.BottomStart).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Emblem(p.emblem, soft(p.accent), Modifier.size(44.dp))
                            RoadName(p.name, 42)
                            HubText(listOfNotNull(p.by?.let { byWords(it) }, progressLine(c)).joinToString(". "), color = Color(0xFFDBE1DE))
                        }
                    }
                    if (shareId != null && !com.nuvio.app.features.kids.KidsProfiles.on) model.roadCards[shareId]?.let { card -> Row(Modifier.padding(horizontal = 4.dp)) { LikeButton(shareId, true, card.likes) { sheet = "signin" }; Downloads(card.adds) } }
                    if (shared != null && kept == null) shared.card.lang?.takeIf { it != RoadLanguage.current }?.let { lang ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            HubText(
                                stringResource(if (shared.noWords) Res.string.hub_no_translation else if (shared.words.isEmpty() || original) Res.string.hub_written_in else Res.string.hub_translated_from, RoadLanguage.name(lang)),
                                Modifier.weight(1f), color = Hub.muted
                            )
                            if (shared.words.isNotEmpty()) Box(
                                Modifier.clip(CircleShape).clickable(role = Role.Button) { if (original) model.roadOriginals -= shared.card.id else model.roadOriginals += shared.card.id }.heightIn(min = 48.dp).padding(horizontal = 8.dp),
                                contentAlignment = Alignment.Center
                            ) { HubText(stringResource(if (original) Res.string.hub_translate else Res.string.hub_show_original), color = Hub.accent, weight = FontWeight.SemiBold) }
                        }
                    }
                    if (shareId == null && c.watched > 0) Meter(c.share, color, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
                if (multi) item("route") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).clip(RoundedCornerShape(16.dp)).background(Hub.raised).clickable(role = Role.Button) { sheet = "routes" }.heightIn(min = 54.dp).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        HubText(stringResource(Res.string.hub_watch_order), color = Hub.muted)
                        HubText(routeName(p, c.route), Modifier.weight(1f), weight = FontWeight.SemiBold, align = TextAlign.End, maxLines = 1)
                        HubIcon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, Hub.muted, 20.dp)
                    }
                }
                itemsIndexed(bits) { _, b ->
                    when (b) {
                        is Bit.Head -> ChapterHead(b.c)
                        is Bit.Intro -> Introducing(b.c, faces, color)
                        is Bit.Stop -> StopRow(b, width, color, lastSeen, c.stops.size, b.at == upAt, c.watched > 0) { if (draft == null) stop = b.c.stops[b.inChapter] }
                    }
                }
            }
            val away by remember(target) { derivedStateOf { list.layoutInfo.visibleItemsInfo.let { v -> if (v.isEmpty() || v.any { it.index == target }) 0 else if (v.first().index > target) -1 else if (list.firstVisibleItemIndex > 0) 1 else 0 } } }
            if (away != 0 && draft == null && up != null) Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp).clip(CircleShape).background(Hub.text).clickable(role = Role.Button) { scope.launch { list.animateScrollToItem(target, -400) } }.heightIn(min = 46.dp).padding(start = 13.dp, end = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                HubIcon(if (away < 0) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward, Hub.page, 18.dp)
                HubText(if (c.watched > 0) stringResource(Res.string.hub_up_next) else stringResource(Res.string.hub_back_to_start), weight = FontWeight.SemiBold, color = Hub.page)
            }
        }
    }
    stop?.let { StopSheet(roads, it) { stop = null } }
    when (sheet) {
        "signin" -> SignInSheet { sheet = "" }
        "report" -> ReportSheet(shareId.orEmpty(), true) { sheet = "" }
        "share" -> if (own != null) ShareRoadSheet(own) { sheet = "" }
        "routes" -> HubSheet(stringResource(Res.string.hub_watch_order), { sheet = "" }) {
            HubGroup(inSheet = true) { p.routes.forEachIndexed { i, r -> if (i > 0) HubLine(); HubChoice(routeName(p, r), r.id == c.route.id) { close { if (draft != null) shownRoute = r.id else roads.chooseRoute(p.id, r.id); sheet = "" } } } }
        }
        "stop" -> if (own != null) HubAsk(stringResource(Res.string.hub_stop_sharing_it), stringResource(Res.string.hub_it_disappears_from_the_community_people_who_adde), stringResource(Res.string.hub_keep_sharing), stringResource(Res.string.hub_stop_sharing), { sheet = "" }) { sheet = ""; model.stopSharingRoad(own) }
        "delete" -> if (own != null) HubAsk(stringResource(Res.string.hub_delete, own.name), listOfNotNull(if (own.keptBy != null && own.keptBy == model.account) stringResource(Res.string.hub_sync_delete) else null, if (own.share != null) stringResource(Res.string.hub_it_also_stops_being_shared_people_who_added_it_k) else null).ifEmpty { listOf(stringResource(Res.string.hub_this_cant_be_undone)) }.joinToString(" "), stringResource(Res.string.hub_keep_it), stringResource(Res.string.hub_delete_3618), { sheet = "" }) { sheet = ""; model.deleteRoad(own) }
        "more" -> MoreSheet(p, own, kept != null, s, { sheet = it }, model) { sheet = "" }
    }
}

@Composable
private fun stopWords(s: FranchiseStop): String = listOfNotNull(s.node.title, s.episodeLabel).joinToString(", ")

@Composable
private fun MoreSheet(p: FranchisePack, own: RoadMap?, kept: Boolean, s: FranchiseState, go: (String) -> Unit, model: CommunityModel, onClose: () -> Unit) = HubSheet(p.name, onClose, own?.share?.takeIf { it.status == ShareStatus.DENIED }?.let { stringResource(Res.string.hub_not_approved_you_can_change_it_and_send_it_again, it.reason.orEmpty().trimEnd('.')) }) {
    HubGroup(inSheet = true) {
        if (own != null) {
            HubItem(stringResource(Res.string.hub_edit), icon = Icons.Rounded.Edit) { close { onClose(); HubHost.open?.invoke(HubPages.ROAD_BUILDER, HubDrafts.put(RoadDraft(model, own, true))) } }
            HubLine()
            val share = own.share?.takeIf { it.account == model.account }
            if (share != null && (share.status != ShareStatus.DENIED || share.live)) HubItem(stringResource(Res.string.hub_stop_sharing), sub = stateWords(share.status, share.live, false).first, icon = Icons.Rounded.Close) { close { go("stop") } }
            else if (model.canShare) HubItem(if (share != null) stringResource(Res.string.hub_share_again) else stringResource(Res.string.hub_share_with_others), icon = Icons.Rounded.Groups) { close { go("share") } }
            if (model.canShare || share != null) HubLine()
        } else {
            val name = stringResource(Res.string.hub_my, p.name)
            HubItem(stringResource(Res.string.hub_make_my_own_version), icon = Icons.Rounded.Edit) { close { onClose(); HubHost.open?.invoke(HubPages.ROAD_BUILDER, HubDrafts.put(RoadDraft(model, if (p.origin == RoadOrigin.APP) RoadMap.of(p, RoadMap.newId(), name, s.route(p)) else RoadMap.every(p, RoadMap.newId(), name), false))) } }
            HubLine()
        }
        if (kept) HubSwitchItem(stringResource(Res.string.hub_show_on_home), p.id !in s.choices.hidden, icon = Icons.Rounded.Home) { model.roads.setHidden(if (p.id in s.choices.hidden) s.choices.hidden - p.id else s.choices.hidden + p.id) }
        if (p.origin == RoadOrigin.COMMUNITY) {
            val id = p.id.removePrefix("by-")
            if (kept) { HubLine(); HubItem(stringResource(Res.string.hub_remove_from_mine), icon = Icons.Rounded.Close) { close { onClose(); model.removeRoad(id) } }; HubLine() }
            HubItem(stringResource(Res.string.hub_report), icon = Icons.Rounded.Flag) { close { go("report") } }
        }
        if (own != null) { HubLine(); HubItem(stringResource(Res.string.hub_delete_3618), icon = Icons.Rounded.DeleteOutline, bad = true) { close { go("delete") } } }
    }
}

@Composable
private fun ChapterHead(c: RoadChapter) = Box(Modifier.fillMaxWidth().padding(top = 18.dp).heightIn(min = 170.dp)) {
    StopPicture(c.stops.last().node, "background", Modifier.matchParentSize())
    Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Hub.page, .4f to Color(0x40060808), 1f to Hub.page)))
    Column(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 16.dp, top = 60.dp, bottom = 14.dp)) {
        RoadName(c.title, 34)
        val years = c.stops.map { it.node.year }
        val from = years.min()
        val to = years.max()
        HubText((if (from == to) "$from" else stringResource(Res.string.hub_to, from, to)) + ", " + pluralStringResource(Res.plurals.hub_titles, c.stops.size, c.stops.size), size = 14, color = Color(0xFFDBE1DE))
    }
}

@Composable
private fun Introducing(c: RoadChapter, faces: Map<String, String>, color: Color) = Column(Modifier.padding(bottom = 8.dp)) {
    HubText(stringResource(Res.string.hub_introducing), Modifier.padding(start = 16.dp, top = 6.dp, bottom = 10.dp), weight = FontWeight.Bold)
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(c.cast) { (who, _) ->
            Column(Modifier.width(78.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Face(who, faces, color)
                HubText(who.name, size = 12, align = TextAlign.Center, maxLines = 3, lineHeight = 1.2f)
            }
        }
    }
}

/** One stop with its stretch of road. The stops take turns left and right, and the name uses the free side. */
@Composable
private fun StopRow(b: Bit.Stop, width: Float, color: Color, lastSeen: Int, total: Int, next: Boolean, begun: Boolean, onClick: () -> Unit) {
    val s = b.c.stops[b.inChapter]
    val right = b.at % 2 == 1
    val last = b.inChapter == b.c.stops.lastIndex
    val height = if (last) MID + 106f else STEP
    val part = partWords(s.node)
    val mark = when { next -> if (begun || s.status == StopStatus.IN_PROGRESS) stringResource(Res.string.hub_up_next) else stringResource(Res.string.hub_start_here); else -> null }
    val seen = stringResource(Res.string.hub_watched)
    Box(Modifier.fillMaxWidth().height(height.dp).clipToBounds()) {
        val page = Hub.page
        Canvas(Modifier.fillMaxSize()) {
            val k = density
            fun x(i: Int) = if (i % 2 == 1) width - SIDE else SIDE
            // The chapter's own points, from the card above to the next one.
            val n = b.c.stops.size
            val points = buildList {
                add(RoadPoint(if (b.c.offset > 0) x(b.c.offset) else width / 2, 0f))
                repeat(n) { add(RoadPoint(x(b.c.offset + it), MID + it * STEP)) }
                if (b.more) add(RoadPoint(x(b.c.offset + n), MID + (n - 1) * STEP + 106f))
            }
            val pieces = Road.segments(points)
            val top = b.inChapter * STEP
            // Pieces 0..j lead to stop j; the ones up to the last watched stop are lit.
            val near = (b.inChapter - 1..b.inChapter + 1).mapNotNull { i -> pieces.getOrNull(i)?.let { i to it } }
            fun path(list: List<RoadSegment>) = Path().apply {
                list.firstOrNull()?.let { moveTo(it.from.x * k, (it.from.y - top) * k) }
                list.forEach { cubicTo(it.c1.x * k, (it.c1.y - top) * k, it.c2.x * k, (it.c2.y - top) * k, it.to.x * k, (it.to.y - top) * k) }
            }
            val whole = path(near.map { it.second })
            val tar = Color(0xFF26282B)
            drawPath(whole, lerp(page, color, .45f), style = Stroke(42f * k))
            drawPath(whole, tar, style = Stroke(36f * k))
            val lit = near.filter { (i, _) -> b.c.offset + i <= lastSeen || i == n && (lastSeen >= b.c.offset + n - 1) }.map { it.second }
            if (lit.isNotEmpty()) drawPath(path(lit), lerp(tar, color, .55f), style = Stroke(36f * k))
            drawPath(whole, Color(0xFFE2E5E3), style = Stroke(2.4f * k, pathEffect = PathEffect.dashPathEffect(floatArrayOf(13f * k, 13f * k))))
        }
        val label = listOfNotNull(s.node.title, "${s.node.year}", part.ifEmpty { null }, mark, seen.takeIf { _ -> s.isWatched }).joinToString(", ")
        Row(
            Modifier.fillMaxWidth().padding(start = if (right) 14.dp else 28.dp, end = if (right) 28.dp else 14.dp).offset(y = (MID - 74f).dp).height(148.dp)
                .clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = label },
            horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            val card = @Composable {
                Box(Modifier.width(96.dp).rotate(if (right) 2f else -2f).shadow(8.dp, RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
                    StopPoster(s.node, Modifier.fillMaxWidth().alpha(if (s.isWatched) .55f else 1f), named = true)
                    if (s.isWatched) Box(Modifier.size(38.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) { HubIcon(Icons.Rounded.Check, Color.White) }
                    else if (s.status == StopStatus.IN_PROGRESS) Meter(s.fraction, color, Modifier.align(Alignment.BottomCenter).padding(7.dp))
                }
            }
            val words = @Composable { modifier: Modifier ->
                Column(modifier, horizontalAlignment = if (right) Alignment.End else Alignment.Start, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (mark != null) HubText(mark, Modifier.padding(bottom = 3.dp).clip(CircleShape).background(Hub.text).padding(horizontal = 9.dp, vertical = 3.dp), 12, FontWeight.Bold, Hub.page)
                    val behind = Modifier.clip(RoundedCornerShape(5.dp)).background(Hub.page.copy(alpha = .78f)).padding(horizontal = 5.dp)
                    HubText(s.node.title, behind, 15, FontWeight.Bold, align = if (right) TextAlign.End else null, maxLines = 3, lineHeight = 1.25f)
                    HubText("${s.node.year}" + if (part.isEmpty()) "" else ", $part", behind, 13, color = Color(0xFFC9CFCD), align = if (right) TextAlign.End else null, maxLines = 2)
                }
            }
            if (right) { words(Modifier.weight(1f)); card() } else { card(); words(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun StopSheet(roads: FranchiseRepository, s: FranchiseStop, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val part = partWords(s.node)
    HubSheet(s.node.title, onClose, listOfNotNull("${s.node.year}", part.ifEmpty { null }, s.totalEpisodes?.takeIf { s.status == StopStatus.IN_PROGRESS }?.let { stringResource(Res.string.hub_of_episodes_watched, s.watchedEpisodes, it) }).joinToString(". "),
        top = { StopPoster(s.node, Modifier.padding(start = 20.dp, bottom = 12.dp).width(84.dp)) }) {
        HubGroup(inSheet = true) {
            HubItem(if (s.isWatched) stringResource(Res.string.hub_watch_again) else s.episodeLabel?.let { stringResource(Res.string.hub_play, it) } ?: stringResource(Res.string.hub_play_8e37), icon = Icons.Rounded.PlayArrow) { close { onClose(); RoadActions.playLater(roads, s) } }
            HubLine()
            HubItem(stringResource(Res.string.hub_details), icon = Icons.Rounded.Info) { close { onClose(); HubHost.openTitle?.invoke(s.node.contentType, s.node.contentId, s.node.title, s.season, null) } }
            HubLine()
            HubItem(if (s.isWatched) stringResource(Res.string.hub_mark_as_not_watched) else stringResource(Res.string.hub_mark_as_watched), icon = Icons.Rounded.Check, enabled = !busy) {
                busy = true
                scope.launch {
                    val done = RoadActions.setWatched(s, !s.isWatched)
                    busy = false
                    if (done) close(onClose) else Hub.say(getString(Res.string.hub_the_episodes_couldnt_be_looked_up_try_again))
                }
            }
        }
    }
}
