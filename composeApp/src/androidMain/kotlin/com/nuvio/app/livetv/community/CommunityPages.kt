package com.nuvio.app.livetv.community

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.features.hub.HubHost
import com.nuvio.app.features.hub.HubPages
import com.nuvio.app.hub.*
import com.nuvio.app.livetv.studio.DAY_MINUTES
import com.nuvio.app.livetv.studio.DayChips
import com.nuvio.app.livetv.studio.dayWords
import com.nuvio.app.livetv.studio.lengthWords
import com.nuvio.app.livetv.studio.minuteText
import com.nuvio.app.livetv.studio.openStudio
import com.nuvio.app.livetv.studio.pictures
import com.nuvio.app.livetv.studio.rememberLiveSettings
import com.nuvio.app.roads.RoadPoster
import com.nuvio.app.roads.RoadName
import com.nuvio.app.roads.ShareStatus
import com.nuvio.app.roads.SharedCard
import java.text.NumberFormat
import java.time.LocalDate
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

internal fun numberText(n: Int): String = NumberFormat.getIntegerInstance().format(n)

/** "5 shows, 2 movies" */
@Composable
internal fun makeupWords(shows: Int, movies: Int): String = listOfNotNull(
    if (shows > 0) pluralStringResource(Res.plurals.hub_shows_140b, shows, shows) else null, if (movies > 0) pluralStringResource(Res.plurals.hub_movies_2856, movies, movies) else null
).joinToString(", ")

@Composable
private fun mainWords(c: ChannelCard, use24h: Boolean): String {
    val m = c.main ?: return if (c.shuffle) stringResource(Res.string.hub_shuffled_all_day) else stringResource(Res.string.hub_in_order_all_day)
    return stringResource(Res.string.hub_at_d95c, dayWords(m.days), minuteText(m.atMinute, use24h), m.title.ifBlank { stringResource(Res.string.hub_a_movie) })
}

@Composable
internal fun byWords(by: String): String = stringResource(Res.string.hub_by_89c2, if (by.isBlank() || by == CommunityModel.ANONYMOUS) stringResource(Res.string.hub_anonymous) else by)

@Composable
internal fun countWords(likes: Int, adds: Int): String = pluralStringResource(Res.plurals.hub_likes, likes, likes, numberText(likes)) + ", " + pluralStringResource(Res.plurals.hub_downloads, adds, adds, numberText(adds))

// ------------------------------------------------------------------ likes and downloads

@Composable
internal fun LikeButton(id: String, map: Boolean, likes: Int, askSignIn: () -> Unit) {
    val model = CommunityModel.get(LocalContext.current)
    if (!model.canShare) return
    val on = model.isLiked(id)
    val grow = remember { Animatable(1f) }
    var beat by remember { mutableStateOf(0) }
    val still = rememberStill()
    LaunchedEffect(beat) { if (beat > 0 && !still) { grow.animateTo(1.35f, tween(120)); grow.animateTo(1f, tween(220)) } }
    val label = if (on) stringResource(Res.string.hub_unlike) else stringResource(Res.string.hub_like)
    Row(
        Modifier.clip(CircleShape).toggleable(on, role = Role.Checkbox) { if (model.like(id, map, askSignIn)) beat++ }.heightIn(min = 44.dp).padding(horizontal = 12.dp)
            .semantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        HubIcon(if (on) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (on) Hub.heart else Hub.muted, 21.dp, modifier = Modifier.graphicsLayer { scaleX = grow.value; scaleY = grow.value })
        HubText(numberText(likes), size = 14, weight = FontWeight.SemiBold, color = if (on) Hub.text else Hub.muted)
    }
}

@Composable
internal fun Downloads(adds: Int) {
    val label = pluralStringResource(Res.plurals.hub_downloads, adds, adds, numberText(adds))
    Row(Modifier.heightIn(min = 44.dp).padding(horizontal = 8.dp).clearAndSetSemantics { contentDescription = label }, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        HubIcon(Icons.Rounded.FileDownload, Hub.muted, 20.dp)
        HubText(numberText(adds), size = 14, weight = FontWeight.SemiBold, color = Hub.muted)
    }
}

// ------------------------------------------------------------------ the community page

private enum class CommunityTab { CHANNELS, MAPS, MINE }

/** [arg]: blank, "maps", "mine", or "with:tt1234567:The show's name" for the channels that have a title. */
@Composable
internal fun CommunityPage(arg: String, onBack: () -> Unit) {
    val model = CommunityModel.get(LocalContext.current)
    val with = arg.takeIf { it.startsWith("with:") }?.removePrefix("with:")
    var tab by rememberSaveable { mutableStateOf(when (arg) { HubArgs.MAPS -> CommunityTab.MAPS; HubArgs.MINE -> CommunityTab.MINE; else -> CommunityTab.CHANNELS }) }
    var top by rememberSaveable { mutableStateOf(true) }
    var signIn by remember { mutableStateOf(false) }
    var own by remember { mutableStateOf<OwnChannel?>(null) }
    var picked by remember { mutableStateOf<ChannelCard?>(null) }
    LaunchedEffect(Unit) {
        model.loadMine()
        model.loadMe()
        // The page was opened anew, not come back to: what was loaded earlier may be old.
        if (tab == CommunityTab.CHANNELS) model.loadChannels(top, with?.substringBefore(':'), again = true)
        if (tab == CommunityTab.MAPS) { model.loadMaps(top, again = true); model.loadFinder(again = true) }
    }
    LaunchedEffect(tab, top) {
        if (tab == CommunityTab.CHANNELS) model.loadChannels(top, with?.substringBefore(':'))
        if (tab == CommunityTab.MAPS) { model.loadMaps(top); model.loadFinder() }
    }
    if (with == null) {
        val spot = model.channels(top, null).spot
        LaunchedEffect(model.me, spot, tab) { if (tab == CommunityTab.CHANNELS && picked == null) picked = model.newPick() }
    }
    fun open(c: ChannelCard) {
        // Your own is looked after in its own sheet.
        if (model.isMine(c.id)) own = model.yours.firstOrNull { it.own?.id == c.id } ?: return else HubHost.open?.invoke(HubPages.SHARED_CHANNEL, c.id)
    }
    HubPage(if (with == null) stringResource(Res.string.hub_community) else stringResource(Res.string.hub_channels_with, with.substringAfter(':')), onBack) {
        if (with == null) HubTabs(listOf(stringResource(Res.string.hub_channels), stringResource(Res.string.hub_road_maps), stringResource(Res.string.hub_your_channels)), tab.ordinal) { tab = CommunityTab.entries[it] }
        when (tab) {
            CommunityTab.CHANNELS -> {
                val w = with?.substringBefore(':')
                val use24h = rememberLiveSettings().use24HourClock
                val names by model.roads.names.collectAsState()
                Listed(
                    model.channels(top, w), "c$top", { model.loadChannels(top, w, again = true) }, { model.moreChannels(top, w) }, top, { top = it }, stringResource(Res.string.hub_all_channels),
                    stringResource(Res.string.hub_be_the_first_to_share_a_channel), { it.id }, onMine = { tab = CommunityTab.MINE }, columns = hubAcross(400, 1), showSpot = w == null,
                    spot = { x -> val c = names.of(x); SpotCard(c.pics.firstOrNull()?.first, c.why, { HubText(c.name, size = 24, weight = FontWeight.Bold, color = Color.White, maxLines = 2, lineHeight = 1.15f) }, byWords(c.by) + ". " + makeupWords(c.shows, c.movies) + ".") { open(c) } }
                ) { modifier, c -> ChannelRow(names.of(c), use24h, { signIn = true }, modifier) { open(c) } }
            }
            CommunityTab.MAPS -> {
                val names by model.roads.names.collectAsState()
                val spot: @Composable (SharedCard) -> Unit = { m -> SpotCard(m.logo?.takeIf { it.startsWith("tt") }, m.why, { RoadName(names.of(m), 28, Color.White) }, byWords(m.by) + ". " + pluralStringResource(Res.plurals.hub_titles, m.count, m.count) + ".", Color(m.accent)) { openShared(m) } }
                val card: @Composable (Modifier, SharedCard, RoadHit?) -> Unit = { modifier, m, hit ->
                    Column(modifier) {
                        RoadPoster(names.of(m), m.accent, m.emblem, m.logo, pluralStringResource(Res.plurals.hub_titles, m.count, m.count), Modifier.fillMaxWidth()) { openShared(m) }
                        WhyFound(hit)
                        HubText(byWords(m.by), Modifier.padding(top = 8.dp, start = 2.dp), 13, color = Hub.muted, maxLines = 1)
                        Row(Modifier.offset(x = (-10).dp)) { LikeButton(m.id, true, m.likes) { signIn = true }; Downloads(m.adds) }
                    }
                }
                val list = model.maps(top)
                val finder = model.finder?.takeIf { it.all.isNotEmpty() }
                // The spotlight comes with the first page, so everything shows up together.
                if (finder != null && !(list.loading && list.spot.isEmpty() && list.items.isEmpty())) FindRoads(finder, model.added, names, list.loading, { model.loadMaps(top, again = true); model.loadFinder(again = true) }, list.spot, { Spotlight(list.spot, spot) }, card)
                else Listed(
                    list, "m$top", { model.loadMaps(top, again = true) }, { model.moreMaps(top) }, top, { top = it }, stringResource(Res.string.hub_all_road_maps),
                    stringResource(Res.string.hub_be_the_first_to_share_a_road_map), { it.id }, onMine = null, columns = hubAcross(180, 2), spot = spot
                ) { modifier, m -> card(modifier, m, null) }
            }
            CommunityTab.MINE -> MineTab(model) { own = it }
        }
    }
    if (signIn) SignInSheet { signIn = false }
    own?.let { OwnSheet(it) { own = null } }
    picked?.let { c ->
        HubSheet(stringResource(Res.string.hub_your_channel_is_in_the_spotlight), { picked = null }, stringResource(Res.string.hub_was_picked_for_the_top_of_the_community_this_wee, c.name), footer = { HubButton(stringResource(Res.string.hub_nice), Modifier.weight(1f), primary = true) { close { picked = null } } }) {
            HubFour(c.pics.map { artOf(it.first) to it.second }, Modifier.clip(RoundedCornerShape(16.dp)))
        }
    }
}

internal object HubArgs { const val MAPS = "maps"; const val MINE = "mine" }

private fun openShared(m: SharedCard) { HubHost.open?.invoke(HubPages.ROAD, com.nuvio.app.roads.AddedRoad.packId(m.id)) }

/** One list of the community, with this week's spotlight on top. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T : Any> Listed(
    list: Listing<T>, key: String, reload: () -> Unit, more: () -> Unit, top: Boolean, onSort: (Boolean) -> Unit, heading: String, emptyLine: String, id: (T) -> String,
    onMine: (() -> Unit)?, columns: Int = 1, showSpot: Boolean = true, spot: @Composable (T) -> Unit, card: @Composable (Modifier, T) -> Unit
) {
    if (list.items.isEmpty() && list.spot.isEmpty()) {
        when {
            list.loading -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) { HubBone(Modifier.fillMaxWidth().height(210.dp)); repeat(2) { HubBone(Modifier.fillMaxWidth().height(190.dp)) } }
            list.failed -> HubEmpty(stringResource(Res.string.hub_couldnt_load_the_community), stringResource(Res.string.hub_check_your_internet_connection_and_try_again), stringResource(Res.string.hub_try_again), onClick = reload)
            else -> HubEmpty(stringResource(Res.string.hub_nothing_here_yet), emptyLine, if (onMine != null) stringResource(Res.string.hub_go_to_your_channels) else null, onClick = { onMine?.invoke() })
        }
        return
    }
    val state = rememberLazyListState()
    val nearEnd by remember(key) { derivedStateOf { state.layoutInfo.let { i -> (i.visibleItemsInfo.lastOrNull()?.index ?: 0) >= i.totalItemsCount - 4 } } }
    LaunchedEffect(nearEnd, list.items.size, key) { if (nearEnd) more() }
    var pulled by remember { mutableStateOf(false) }
    LaunchedEffect(list.loading) { if (!list.loading) pulled = false }
    PullToRefreshBox(pulled && list.loading, { pulled = true; reload() }, Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(bottom = hubEnd().calculateBottomPadding()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (showSpot && list.spot.isNotEmpty()) item("spot") { Spotlight(list.spot, spot) }
            item("sort") {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    HubText(heading, Modifier.weight(1f), 17, FontWeight.Bold)
                    HubSegments(listOf(stringResource(Res.string.hub_popular), stringResource(Res.string.hub_newest)), if (top) 0 else 1) { onSort(it == 0) }
                }
            }
            items(list.items.chunked(columns), key = { id(it.first()) }) { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { card(Modifier.weight(1f), it) }
                    repeat(columns - row.size) { Box(Modifier.weight(1f)) }
                }
            }
            if (list.loading) item("more") { Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp), color = Hub.accent) } }
        }
    }
}

/** Moves on by itself every six seconds, and stands still while it is touched. */
@Composable
private fun <T> Spotlight(items: List<T>, card: @Composable (T) -> Unit) {
    val state = rememberPagerState { items.size }
    val held by state.interactionSource.collectIsDraggedAsState()
    val still = rememberStill()
    LaunchedEffect(state.settledPage, held, items.size) {
        if (still || held || items.size < 2) return@LaunchedEffect
        delay(6_000)
        state.animateScrollToPage((state.settledPage + 1) % items.size, animationSpec = tween(500))
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        // One at a time, and never taller than half of a phone held sideways.
        val c = androidx.compose.ui.platform.LocalConfiguration.current
        val width = minOf(c.screenWidthDp - 32, 460, maxOf(290, c.screenHeightDp * 55 / 100 * 162 / 100))
        HorizontalPager(state, contentPadding = PaddingValues(horizontal = maxOf(16f, (c.screenWidthDp - width) / 2f).dp), pageSpacing = 12.dp, modifier = Modifier.padding(top = 14.dp)) { items.getOrNull(it)?.let { x -> card(x) } }
        if (items.size > 1) Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(items.size) { i -> Box(Modifier.size(if (i == state.currentPage) 18.dp else 6.dp, 6.dp).clip(CircleShape).background(if (i == state.currentPage) Hub.accent else Hub.text.copy(alpha = .28f))) }
        }
    }
}

@Composable
private fun SpotCard(imdb: String?, why: Int?, name: @Composable () -> Unit, line: String, color: Color? = null, onClick: () -> Unit) =
    Box(Modifier.fillMaxWidth().aspectRatio(1.62f).clip(RoundedCornerShape(24.dp)).background(color?.copy(alpha = .5f) ?: Hub.raised).clickable(role = Role.Button, onClick = onClick)) {
        if (imdb != null) AsyncImage(artOf(imdb, "background"), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xF2060808)))).padding(start = 18.dp, end = 18.dp, top = 56.dp, bottom = 18.dp)) {
            HubText(when (why) { 0 -> stringResource(Res.string.hub_new_this_week); 1 -> stringResource(Res.string.hub_worth_finding); else -> stringResource(Res.string.hub_popular_right_now) }, size = 13, weight = FontWeight.SemiBold, color = Color(0xFFDDE3E1))
            name()
            HubText(line, size = 13, color = Color(0xFFC9CFCD), maxLines = 2)
        }
    }

@Composable
private fun ChannelRow(c: ChannelCard, use24h: Boolean, askSignIn: () -> Unit, modifier: Modifier, onClick: () -> Unit) {
    val model = CommunityModel.get(LocalContext.current)
    val has = model.copyOf(c.id) != null
    Column(modifier.clip(RoundedCornerShape(20.dp)).background(Hub.raised)) {
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)) {
            HubFour(c.pics.map { artOf(it.first) to it.second })
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                HubText(c.name, size = 18, weight = FontWeight.SemiBold, lineHeight = 1.25f)
                HubText(if (has) stringResource(Res.string.hub_on_your_channels, byWords(c.by)) else byWords(c.by), size = 13, color = Hub.muted)
                HubText(mainWords(c, use24h), Modifier.padding(top = 4.dp), 14)
            }
        }
        Row(Modifier.padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 6.dp)) { LikeButton(c.id, false, c.likes, askSignIn); Downloads(c.adds) }
    }
}

// ------------------------------------------------------------------ your channels

@Composable
private fun MineTab(model: CommunityModel, onOpen: (OwnChannel) -> Unit) {
    val yours = model.yours
    if (model.defs != null && yours.isEmpty()) { HubEmpty(stringResource(Res.string.hub_no_channels_yet), stringResource(Res.string.hub_make_one_in_channel_builder_then_share_it), stringResource(Res.string.hub_new_channel), Icons.Rounded.Add) { openStudio(null) }; return }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 16.dp, bottom = hubEnd().calculateBottomPadding())) {
        item {
            HubGroup {
                yours.forEachIndexed { i, o ->
                    if (i > 0) HubLine()
                    val (words, color) = stateWords(o.own?.status, o.own?.live == true, o.unknown)
                    HubItem(
                        o.name, sub = when {
                            o.own?.live == true -> countWords(o.own.likes, o.own.adds)
                            o.own?.status == ShareStatus.DENIED -> o.own.reason
                            else -> o.def?.let { d -> makeupWords(d.titleKeys.count { it.startsWith("series:") }, d.titleKeys.count { it.startsWith("movie:") }) }
                        },
                        lead = { o.def?.pictures()?.firstOrNull().let { HubPoster(it?.first, "", Modifier.width(40.dp), 6.dp, named = false) } },
                        end = { HubText(words, size = 13, weight = FontWeight.SemiBold, color = color) }
                    ) { onOpen(o) }
                }
            }
        }
        item { HubNote(stringResource(Res.string.hub_to_share_a_channel_save_it_in_channel_builder_or)) }
    }
}

/** How something shared is doing, in a word or two. */
@Composable
internal fun stateWords(status: ShareStatus?, live: Boolean, unknown: Boolean): Pair<String, Color> = when {
    unknown -> stringResource(Res.string.hub_shared) to Hub.muted
    status == null -> stringResource(Res.string.hub_only_yours) to Hub.muted
    status == ShareStatus.LIVE -> stringResource(Res.string.hub_shared) to Hub.good
    status == ShareStatus.DENIED -> stringResource(Res.string.hub_not_approved) to Hub.bad
    else -> (if (live) stringResource(Res.string.hub_changes_waiting) else stringResource(Res.string.hub_waiting)) to Hub.warning
}

@Composable
private fun OwnSheet(o: OwnChannel, onClose: () -> Unit) {
    val model = CommunityModel.get(LocalContext.current)
    var step by remember { mutableStateOf(0) }
    val own = o.own
    if (step == 1) { HubAsk(stringResource(Res.string.hub_stop_sharing_it), stringResource(Res.string.hub_it_disappears_from_the_community_people_who_down), stringResource(Res.string.hub_keep_sharing), stringResource(Res.string.hub_stop_sharing), onClose) { model.stopSharing(o); onClose() }; return }
    if (step == 2 && o.def != null) { ShareChannelSheet(o.def, onClose = onClose); return }
    HubSheet(
        o.name, onClose, when {
            own?.status == ShareStatus.WAITING -> stringResource(Res.string.hub_people_will_see_it_once_its_approved)
            own?.status == ShareStatus.DENIED -> stringResource(Res.string.hub_change_it_and_share_it_again, own.reason.orEmpty()).trim()
            own?.live == true -> countWords(own.likes, own.adds)
            o.unknown -> stringResource(Res.string.hub_its_shared_how_its_doing_cant_be_checked_right_n)
            else -> null
        }
    ) {
        HubGroup(inSheet = true) {
            if (o.def != null) {
                HubItem(stringResource(Res.string.hub_watch), icon = Icons.Rounded.PlayArrow) { close { onClose(); model.watch(o.def.id) } }
                if (model.canShare && !o.unknown && (own == null || own.status == ShareStatus.DENIED)) {
                    HubLine()
                    HubItem(if (own == null) stringResource(Res.string.hub_share_with_others) else stringResource(Res.string.hub_share_again), icon = Icons.Rounded.Groups) { close { step = 2 } }
                }
                HubLine()
                HubItem(stringResource(Res.string.hub_change_channel), sub = if (own?.live == true) stringResource(Res.string.hub_you_can_update_the_shared_one_when_you_save) else null, icon = Icons.Rounded.Edit) { close { onClose(); openStudio(o.def) } }
            }
            if (own != null) {
                if (o.def != null) HubLine()
                HubItem(stringResource(Res.string.hub_stop_sharing), icon = Icons.Rounded.Close) { close { step = 1 } }
            }
        }
    }
}

// ------------------------------------------------------------------ one shared channel

/** A stretch of a day: a set time playing title [title], or what plays in between (null). */
internal data class DayPart(val from: Int, val until: Int, val title: Int?, val episodes: Int = 1)

/** One day from start to finish, about: set times run for their videos' usual length. */
internal fun dayParts(pack: ChannelPack, day: Int): List<DayPart> {
    val movies = pack.titles.filter { !it.show }
    fun minutes(s: PackSlot) = s.episodes * (pack.titles.getOrNull(s.title)?.minutes ?: if (movies.isEmpty()) 110 else movies.sumOf { it.minutes } / movies.size)
    val out = ArrayList<DayPart>()
    var t = 0
    for (s in pack.slots.filter { day in it.days }.sortedBy { it.atMinute }) {
        val from = maxOf(s.atMinute, t)
        if (from >= DAY_MINUTES) break
        if (from - t > 15) out += DayPart(t, from, null)
        t = minOf(DAY_MINUTES, from + minutes(s))
        out += DayPart(from, t, s.title, s.episodes)
    }
    if (DAY_MINUTES - t > 15) out += DayPart(t, DAY_MINUTES, null)
    return out
}

@Composable
private fun titleWords(t: PackTitle): String {
    if (!t.show) return stringResource(Res.string.hub_movie_dd07, lengthWords(t.minutes * 60_000L))
    val s = t.seasons.keys.sorted()
    val seasons = when {
        s.size == 1 -> if (s[0] == 0) stringResource(Res.string.hub_specials) else stringResource(Res.string.hub_season, s[0])
        s.last() - s.first() == s.size - 1 -> stringResource(Res.string.hub_seasons_to, s.first(), s.last())
        else -> stringResource(Res.string.hub_seasons_178b, s.joinToString(", "))
    }
    return seasons + ", " + pluralStringResource(Res.plurals.hub_episodes_0d3a, t.videos, t.videos)
}

@Composable
internal fun SharedChannelPage(id: String, onBack: () -> Unit) {
    val model = CommunityModel.get(LocalContext.current)
    val use24h = rememberLiveSettings().use24HourClock
    LaunchedEffect(id) { model.loadPack(id); model.loadMine() }
    val names by model.roads.names.collectAsState()
    val card = model.card(id)?.let { remember(it, names) { names.of(it) } }
    val pack = model.packs[id]?.let { remember(it, names) { names.of(it) } }
    val copy = model.copyOf(id)
    var day by rememberSaveable { mutableStateOf(LocalDate.now().dayOfWeek.value - 1) }
    var sheet by remember { mutableStateOf("") }
    HubPicturePage(
        onBack, actions = { if (card != null) HubIconButton(Icons.Rounded.MoreVert, stringResource(Res.string.hub_more_options), Color(0xB80A0C0C), Color.White) { sheet = "more" } },
        footer = if (card == null) null else ({
            if (copy != null) {
                HubButton(stringResource(Res.string.hub_watch), Modifier.weight(1f), Icons.Rounded.PlayArrow, primary = true) { model.watch(copy.id) }
                HubButton(stringResource(Res.string.hub_change_your_copy), Modifier.weight(1f)) { openStudio(copy) }
            } else HubButton(stringResource(Res.string.hub_add_to_my_channels), Modifier.weight(1f), Icons.Rounded.Add, primary = true, enabled = pack != null) { sheet = "add" }
        })
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Box(Modifier.fillMaxWidth().height(hubPictureHeight())) {
                card?.pics?.firstOrNull()?.let { AsyncImage(artOf(it.first, "background"), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Hub.page)))
                Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                    HubText(card?.name.orEmpty(), size = 30, weight = FontWeight.Bold, lineHeight = 1.12f)
                    if (card != null) HubText(byWords(card.by), Modifier.padding(top = 4.dp), color = Hub.muted)
                }
            }
            if (card != null) {
                Row(Modifier.padding(horizontal = 4.dp)) { LikeButton(id, false, card.likes) { sheet = "signin" }; Downloads(card.adds) }
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    HubText(makeupWords(card.shows, card.movies) + ", " + pluralStringResource(Res.plurals.hub_videos_a211, card.videos, card.videos, numberText(card.videos)) + ". " + when {
                        card.main != null -> if (card.shuffle) stringResource(Res.string.hub_shuffled_with_set_times) else stringResource(Res.string.hub_plays_in_order_with_set_times)
                        else -> if (card.shuffle) stringResource(Res.string.hub_shuffled_5954) else stringResource(Res.string.hub_plays_in_order)
                    })
                    HubText(stringResource(Res.string.hub_plays_through_your_own_add_ons_set_times_follow), size = 14, color = Hub.muted)
                }
            }
            when {
                pack != null -> {
                    if (pack.slots.isNotEmpty()) {
                        HubHeading(stringResource(Res.string.hub_whats_on))
                        DayChips({ it == day }, Modifier.padding(horizontal = 12.dp)) { day = it }
                        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            dayParts(pack, day).forEach { part ->
                                val on = part.title != null
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (on) Hub.accent.copy(alpha = .24f) else Hub.raised).padding(horizontal = 14.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    HubText(minuteText(part.from, use24h), Modifier.width(72.dp), 14, color = Hub.muted)
                                    Column {
                                        val t = part.title?.let { pack.titles.getOrNull(it) }
                                        HubText(if (!on) { if (pack.shuffle) stringResource(Res.string.hub_shuffled_mix) else stringResource(Res.string.hub_everything_in_order) } else t?.title ?: stringResource(Res.string.hub_movie_night), weight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                                        if (on) HubText(if (t?.show == true) pluralStringResource(Res.plurals.hub_episodes_0d3a, part.episodes, part.episodes) else stringResource(Res.string.hub_movie), size = 13, color = Hub.muted)
                                    }
                                }
                            }
                        }
                    }
                    HubHeading(stringResource(Res.string.hub_shows_and_movies))
                    HubGroup {
                        pack.titles.forEachIndexed { i, t ->
                            if (i > 0) HubLine()
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                HubPoster(artOf(t.imdb), "", Modifier.width(44.dp), 6.dp, named = false)
                                Column(Modifier.weight(1f)) {
                                    HubText(t.title, weight = FontWeight.SemiBold)
                                    HubText(titleWords(t), size = 13, color = Hub.muted)
                                    pack.slots.filter { it.title == i }.forEach { s -> HubText(stringResource(Res.string.hub_at, dayWords(s.days), minuteText(s.atMinute, use24h)), size = 13, color = Hub.accent) }
                                }
                            }
                        }
                    }
                }
                id in model.packFailed -> HubEmpty(stringResource(Res.string.hub_couldnt_load_this_channel), stringResource(Res.string.hub_check_your_internet_connection_and_try_again), stringResource(Res.string.hub_try_again)) { model.loadPack(id) }
                else -> Box(Modifier.fillMaxWidth().padding(60.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Hub.accent) }
            }
        }
    }
    when (sheet) {
        "signin" -> SignInSheet { sheet = "" }
        "report" -> ReportSheet(id, false) { sheet = "" }
        "add" -> {
            var name by remember { mutableStateOf(card?.name.orEmpty()) }
            val adding = model.adding
            HubSheet(stringResource(Res.string.hub_add_to_your_channels), { model.stopAdding(); sheet = "" }, stringResource(Res.string.hub_it_becomes_your_own_copy_changing_it_wont_affect), footer = {
                HubButton(if (adding != null) stringResource(Res.string.hub_looking_up_of, adding.first, adding.second) else stringResource(Res.string.hub_add), Modifier.weight(1f), primary = true, enabled = adding == null) { model.add(id, name) { close { sheet = "" } } }
            }) { HubField(stringResource(Res.string.hub_name), name, ChannelPack.MAX_NAME, enabled = adding == null) { name = it } }
        }
        "more" -> HubSheet(card?.name.orEmpty(), { sheet = "" }) {
            HubGroup(inSheet = true) {
                if (copy != null) { HubItem(stringResource(Res.string.hub_change_your_copy), icon = Icons.Rounded.Edit) { close { sheet = ""; openStudio(copy) } }; HubLine() }
                HubItem(stringResource(Res.string.hub_report), sub = stringResource(Res.string.hub_something_wrong_with_it), icon = Icons.Rounded.Flag) { close { sheet = "report" } }
            }
        }
    }
}
