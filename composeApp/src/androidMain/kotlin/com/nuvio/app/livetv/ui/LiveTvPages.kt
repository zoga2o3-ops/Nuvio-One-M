package com.nuvio.app.livetv.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.KeptPages
import com.nuvio.app.features.hub.HubHost
import com.nuvio.app.features.hub.HubPages
import com.nuvio.app.hub.*
import com.nuvio.app.livetv.data.CatchupUrlBuilder
import com.nuvio.app.livetv.model.ChannelGroup
import com.nuvio.app.livetv.model.EpgProgram
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.model.LiveTvSettings
import com.nuvio.app.livetv.model.LiveUserState
import com.nuvio.app.livetv.model.PlaylistSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Which of the two Live TV interfaces this phone shows. */
internal object LiveTvLook {
    private const val FILE = "phone_live_tv_look"
    private var held: MutableState<Boolean>? = null

    private fun state(context: Context): MutableState<Boolean> = held ?: mutableStateOf(
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean("classic", false)
    ).also { held = it }

    fun classic(context: Context): Boolean = state(context).value

    fun setClassic(context: Context, on: Boolean) {
        state(context).value = on
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean("classic", on).apply()
    }
}

/** The pages of Live TV, by name, so the open ones survive a turn of the phone. */
internal object LivePage {
    const val LIST = "list"
    const val GUIDE = "guide"
    const val SEARCH = "search"
    const val SPORTS = "sports"
    const val ON_DEMAND = "ondemand"
    const val RECORDINGS = "recordings"
    const val CALENDAR = "calendar"
    const val REMINDERS = "reminders"
    const val SETTINGS = "settings"
}

/** What the pages show and what they can ask for. [LiveTvScreen] owns all of it. */
internal class LivePagesState(
    val user: LiveUserState,
    val settings: LiveTvSettings,
    val playlists: List<PlaylistSource>,
    val programs: Map<String, List<EpgProgram>>,
    val now: Long,
    val total: Int,
    val groups: List<LiveGroup>,
    val shown: List<LiveChannel>,
    val everything: List<LiveChannel>,
    val ready: Boolean,
    val loading: Boolean,
    val group: String,
    val favorites: Set<String>,
    val source: String?,
    val last: LiveChannel?,
    val playing: LiveChannel?,
    val connecting: String?,
    val recordings: Int,
    val recordingNow: Boolean,
    val gamesLive: Int,
    val moving: (@Composable () -> Unit)?,
    val video: @Composable (Modifier) -> Unit,
    val locked: (LiveGroup) -> Boolean,
    /** False when the group asks for the PIN first. */
    val openGroup: (String) -> Boolean,
    val tap: (LiveChannel) -> Unit,
    val fullScreen: (LiveChannel) -> Unit,
    val closeVideo: () -> Unit,
    val favorite: (String) -> Unit,
    val hold: (LiveChannel) -> Unit,
    val holdGroup: (LiveGroup) -> Unit,
    val pickSource: (String?) -> Unit,
    /** 0 lists the channels on the front page, 1 shows the guide there. */
    val front: Int,
    val onFront: (Int) -> Unit,
    /** Opens one of [LiveSettingsPage]. */
    val settingsPage: (String) -> Unit,
    val newFolder: () -> Unit,
    val refresh: () -> Unit,
    val multiview: () -> Unit,
    val multiviewReady: Int,
    val loadGuide: (List<String>) -> Unit,
    val loadArchive: (List<LiveChannel>) -> Unit,
    val replay: (LiveChannel, EpgProgram) -> Unit,
    val remind: (LiveChannel, EpgProgram, Boolean) -> Unit,
    val dropReminder: (com.nuvio.app.livetv.model.Reminder) -> Unit,
    val record: (LiveChannel, EpgProgram, Boolean) -> Unit,
    val recordSet: (LiveChannel, EpgProgram) -> Boolean,
    val recordEvery: (LiveChannel, EpgProgram) -> Unit,
)

/** Keeps the room at the bottom clear of the app's own bar. */
private val EndRoom = 104.dp

@Composable
internal fun LivePages(
    s: LivePagesState,
    pages: List<String>,
    onPages: (List<String>) -> Unit,
    /** Sports, On Demand, Recordings and Calendar, which bring their own page. */
    other: @Composable (page: String, wide: Boolean, onBack: () -> Unit) -> Unit,
) = BoxWithConstraints(Modifier.fillMaxSize().background(Hub.page)) {
    // Side by side as soon as there is room for it: a phone on its side, or a tablet.
    val wide = maxWidth >= 600.dp
    var sheet by remember { mutableStateOf<String?>(null) }
    var cell by remember { mutableStateOf<Pair<LiveChannel, EpgProgram>?>(null) }
    var find by rememberSaveable { mutableStateOf("") }
    val back = { onPages(pages.dropLast(1)) }
    fun open(page: String) = onPages(pages + page)
    fun openList(id: String) { if (s.openGroup(id)) open(LivePage.LIST) }
    BackHandler(enabled = pages.isNotEmpty() && s.moving == null, onBack = back)

    val title = when (s.group) {
        ChannelGroup.ALL -> stringResource(Res.string.live_tv_group_all_channels)
        ChannelGroup.FAVORITES -> stringResource(Res.string.live_tv_filter_favorites)
        ChannelGroup.RECENT -> stringResource(Res.string.ltv_recent)
        else -> s.groups.firstOrNull { it.id == s.group }?.title ?: stringResource(Res.string.live_tv_section_channels)
    }
    val search = { find = ""; open(LivePage.SEARCH) }
    KeptPages(pages) {
        when (val page = pages.lastOrNull()) {
            null -> FrontPage(s, wide, maxWidth >= 1000.dp, maxHeight < 500.dp, ::openList, ::open, search, { sheet = it }) { c, p -> cell = c to p }
            LivePage.LIST -> ListPage(s, title, wide, back, { open(LivePage.GUIDE) }, search)
            LivePage.GUIDE -> GuidePage(s, title, wide, maxHeight < 500.dp, back, search) { c, p -> cell = c to p }
            LivePage.SEARCH -> SearchPage(s, find, { find = it }, back)
            LivePage.REMINDERS -> RemindersPage(s, back)
            LivePage.SETTINGS -> HubScreen(stringResource(Res.string.ltv_settings), back) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = EndRoom)) { LiveTvSettingsContent() }
            }
            else -> other(page, wide, back)
        }
    }

    when (sheet) {
        "more" -> MoreSheet(s, { sheet = null }, ::open)
        "source" -> SourceSheet(s) { sheet = null }
    }
    cell?.let { (c, p) ->
        ProgramSheet(s, c, p, { cell = null }) { find = p.title; open(LivePage.SEARCH) }
    }
}

/** A page's top line and what is under it. The status bar's room is already taken by the page around it. */
@Composable
internal fun HubScreen(
    title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit
) = Column(Modifier.fillMaxSize().imePadding()) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(start = if (onBack == null) 16.dp else 4.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) HubBack(onBack)
        HubText(title, Modifier.weight(1f), 22, FontWeight.Bold, maxLines = 1, lineHeight = 1.2f)
        actions()
    }
    content()
}

// ------------------------------------------------------------------ front page

@Composable
private fun FrontPage(
    s: LivePagesState, wide: Boolean, roomy: Boolean, low: Boolean, openList: (String) -> Unit, open: (String) -> Unit, search: () -> Unit, sheet: (String) -> Unit,
    onCell: (LiveChannel, EpgProgram) -> Unit
) = HubScreen(stringResource(Res.string.live_tv_title), null, actions = {
    HubIconButton(Icons.Rounded.Search, stringResource(Res.string.live_tv_search_placeholder), onClick = search)
    HubIconButton(Icons.Rounded.MoreVert, stringResource(Res.string.ltv_more)) { sheet("more") }
}) {
    val switch: @Composable (Modifier) -> Unit = { m ->
        LiveSegments(listOf(stringResource(Res.string.live_tv_section_channels), stringResource(Res.string.live_tv_ui_guide)), s.front, m, listOf(Icons.AutoMirrored.Rounded.FormatListBulleted, Icons.Rounded.CalendarViewWeek), s.onFront)
    }
    if (wide) Row(Modifier.weight(1f).padding(start = 16.dp, end = 12.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        Column(Modifier.weight(.38f).verticalScroll(rememberScrollState()).padding(bottom = EndRoom)) {
            val c = s.playing ?: s.last
            if (s.playing != null) s.video(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))) else if (c != null) Poster(s, c)
            NowLine(s, Modifier.padding(top = 4.dp), star = false)
        }
        Column(Modifier.weight(.62f)) {
            switch(Modifier.padding(bottom = 10.dp))
            if (s.front == 1) FrontGuide(s, roomy, low, onCell)
            else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = EndRoom)) {
                item(key = "tiles") { FrontTiles(s, 3, openList, open) }
                groupRows(s, 2, openList) { sheet("source") }
            }
        }
    } else {
        // The video and what is on stay put; only what is under the switch scrolls.
        if (s.playing != null) s.video(Modifier.fillMaxWidth())
        NowLine(s, Modifier.padding(horizontal = 12.dp), star = true)
        switch(Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
        if (s.front == 1) FrontGuide(s, false, low, onCell)
        else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = EndRoom)) {
            item(key = "tiles") { Box(Modifier.padding(horizontal = 12.dp)) { FrontTiles(s, 2, openList, open) } }
            groupRows(s, 1, openList) { sheet("source") }
        }
    }
}

/** What you are watching, or would be: tap it to start, or for the whole screen when it plays. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NowLine(s: LivePagesState, modifier: Modifier, star: Boolean) {
    val c = s.playing ?: s.last ?: return
    val on = s.playing != null
    val p = s.programs.on(c, s.now)
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).combinedClickable(role = Role.Button, onLongClick = { s.hold(c) }) { if (on) s.fullScreen(c) else s.tap(c) }
                .heightIn(min = 60.dp).padding(start = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ChannelMark(c, 42.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                HubText(p?.displayTitle() ?: c.name, weight = FontWeight.SemiBold, maxLines = 1)
                HubText(if (p == null) c.group else c.name + ", " + minutesLeft(p, s.now), size = 13, color = Hub.muted, maxLines = 1)
            }
            if (star) {
                val fav = c.key in s.favorites
                HubIconButton(if (fav) Icons.Rounded.Star else Icons.Rounded.StarBorder, stringResource(if (fav) Res.string.live_tv_ui_remove_from_favorites else Res.string.live_tv_ui_add_to_favorites)) { s.favorite(c.key) }
            }
            if (s.connecting == c.key) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Spinner() }
            else if (on) HubIconButton(Icons.Rounded.Close, stringResource(Res.string.ltv_stop_video)) { s.closeVideo() }
            else HubIconButton(Icons.Rounded.PlayArrow, stringResource(Res.string.live_tv_ui_watch)) { s.tap(c) }
        }
        if (p != null) Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(Hub.line)) { Box(Modifier.fillMaxWidth(p.progress(s.now)).fillMaxHeight().background(Hub.accent)) }
    }
}

/** The guide on the front page, with the groups in a row above it. */
@Composable
private fun ColumnScope.FrontGuide(s: LivePagesState, wide: Boolean, low: Boolean, onCell: (LiveChannel, EpgProgram) -> Unit) {
    var picked by remember { mutableStateOf<Pair<String, Long>?>(null) }
    var toNow by remember { mutableStateOf(0) }
    val clock = rememberClock(s)
    LaunchedEffect(s.shown) { s.loadGuide(s.shown.map { it.key }) }
    val chips = listOfNotNull(
        ChannelGroup.ALL to stringResource(Res.string.live_tv_group_all_channels),
        if (s.settings.showFavoritesGroup) ChannelGroup.FAVORITES to stringResource(Res.string.live_tv_filter_favorites) else null,
        if (s.settings.showRecentGroup) ChannelGroup.RECENT to stringResource(Res.string.ltv_recent) else null,
    ) + s.groups.map { it.id to it.title }
    val at = rememberLazyListState(chips.indexOfFirst { it.first == s.group }.coerceAtLeast(0))
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.lazy.LazyRow(Modifier.weight(1f), at, contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(chips, key = { it.first }) { (id, name) -> HubChip(name, s.group == id) { s.openGroup(id) } }
        }
        HubIconButton(Icons.Rounded.Schedule, stringResource(Res.string.ltv_go_to_now)) { toNow++ }
    }
    HubLine()
    if (s.shown.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth().padding(32.dp), contentAlignment = Alignment.TopCenter) {
        if (!s.ready || s.loading) Spinner()
        else HubText(stringResource(if (s.group == ChannelGroup.FAVORITES) Res.string.ltv_star_hint else Res.string.live_tv_ui_no_channels_yet_2), color = Hub.muted, align = androidx.compose.ui.text.style.TextAlign.Center)
    } else GuideGrid(s, wide, low, toNow, picked, clock, Modifier.weight(1f)) { ch, p -> picked = ch.key to p.startMs; onCell(ch, p) }
}

/** The video with what is on and what comes next, for the wide pages. */
@Composable
private fun Stage(s: LivePagesState) {
    val c = s.playing ?: s.last ?: return
    if (s.playing != null) s.video(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))) else Poster(s, c)
    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        ChannelMark(c)
        HubText(c.name, weight = FontWeight.SemiBold, maxLines = 1)
    }
    NowNext(s, c, Modifier.padding(top = 10.dp))
}

/** Stands where the video goes until you start it. */
@Composable
private fun Poster(s: LivePagesState, c: LiveChannel) = Box(
    Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Hub.raised).clickable(role = Role.Button) { s.tap(c) },
    contentAlignment = Alignment.Center
) {
    if (!c.logo.isNullOrBlank()) AsyncImage(c.logo, null, Modifier.fillMaxSize(.42f).padding(bottom = 12.dp), contentScale = ContentScale.Fit, alpha = .35f)
    if (s.connecting == c.key) Spinner() else Box(Modifier.size(54.dp).clip(CircleShape).background(Color(0x99000000)), contentAlignment = Alignment.Center) {
        HubIcon(Icons.Rounded.PlayArrow, Color.White, 30.dp, stringResource(Res.string.live_tv_ui_watch))
    }
}

@Composable
private fun NowNext(s: LivePagesState, c: LiveChannel, modifier: Modifier = Modifier) {
    val p = s.programs.on(c, s.now)
    val next = s.programs.after(c, s.now)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (p == null) HubText(stringResource(Res.string.live_tv_ui_no_guide_for_this_channel), size = 13, color = Hub.muted) else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                HubText(p.displayTitle(), Modifier.weight(1f), weight = FontWeight.SemiBold, maxLines = 1)
                HubText(minutesLeft(p, s.now), size = 13, color = Hub.muted, maxLines = 1)
            }
            Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(Hub.line)) { Box(Modifier.fillMaxWidth(p.progress(s.now)).fillMaxHeight().background(Hub.accent)) }
        }
        if (next != null) HubText(stringResource(Res.string.ltv_next_at, rememberClock(s).format(Date(next.startMs)), next.displayTitle()), size = 13, color = Hub.muted, maxLines = 1)
    }
}

private class FrontTile(val icon: ImageVector, val color: Color, val title: String, val sub: String, val onClick: () -> Unit)

@Composable
private fun FrontTiles(s: LivePagesState, across: Int, openList: (String) -> Unit, open: (String) -> Unit) {
    val count: @Composable (Int) -> String = { channelsText( it) }
    val tiles = listOfNotNull(
        FrontTile(Icons.Rounded.Apps, Hub.accent, stringResource(Res.string.live_tv_group_all_channels), count(s.total)) { openList(ChannelGroup.ALL) },
        FrontTile(
            Icons.Rounded.SportsSoccer, Color(0xFF5FD36B), stringResource(Res.string.yt_tab_sports),
            if (s.gamesLive > 0) stringResource(Res.string.ltv_games_live, s.gamesLive) else stringResource(Res.string.ltv_scores_and_channels)
        ) { open(LivePage.SPORTS) },
        if (!s.settings.showFavoritesGroup) null
        else FrontTile(Icons.Rounded.Star, Color(0xFFF4BD4A), stringResource(Res.string.live_tv_filter_favorites), count(s.favorites.size)) { openList(ChannelGroup.FAVORITES) },
        if (!s.settings.showRecentGroup) null
        else FrontTile(Icons.Rounded.Schedule, Color(0xFF63A8F5), stringResource(Res.string.ltv_recent), count(s.user.recent.size)) { openList(ChannelGroup.RECENT) },
        FrontTile(Icons.Rounded.Movie, Color(0xFFD98BF0), stringResource(Res.string.live_tv_ui_on_demand), stringResource(Res.string.ltv_movies_and_series)) { open(LivePage.ON_DEMAND) },
        FrontTile(
            Icons.Rounded.FiberManualRecord, Color(0xFFFF7A70), stringResource(Res.string.live_tv_ui_recordings),
            if (s.recordingNow) stringResource(Res.string.live_tv_ui_recording_now) else stringResource(Res.string.ltv_saved_count, s.recordings)
        ) { open(LivePage.RECORDINGS) },
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(across).forEach { row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { t ->
                    Row(
                        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(Hub.raised).clickable(role = Role.Button, onClick = t.onClick)
                            .heightIn(min = 70.dp).padding(horizontal = if (across > 2) 10.dp else 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(if (across > 2) 9.dp else 12.dp), verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(if (across > 2) 32.dp else 38.dp).clip(CircleShape).background(t.color.copy(alpha = .2f)), contentAlignment = Alignment.Center) { HubIcon(t.icon, t.color, if (across > 2) 18.dp else 21.dp) }
                        Column(Modifier.weight(1f)) {
                            HubText(t.title, size = if (across > 2) 14 else 15, weight = FontWeight.SemiBold, maxLines = 1)
                            HubText(t.sub, size = 13, color = Hub.muted, maxLines = 1)
                        }
                    }
                }
                repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun androidx.compose.foundation.lazy.LazyListScope.groupRows(s: LivePagesState, across: Int, openList: (String) -> Unit, pickSource: () -> Unit) {
    item(key = "groups") {
        Row(Modifier.fillMaxWidth().padding(start = if (across == 1) 16.dp else 2.dp, end = if (across == 1) 12.dp else 0.dp, top = 14.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            HubText(stringResource(Res.string.live_tv_ui_groups), Modifier.weight(1f), 17, FontWeight.Bold)
            Row(
                Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = pickSource).heightIn(min = 44.dp).padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                HubText(s.playlists.firstOrNull { it.id == s.source }?.name ?: stringResource(Res.string.live_tv_ui_all_playlists), size = 13, color = Hub.muted, maxLines = 1)
                HubIcon(Icons.Rounded.KeyboardArrowDown, Hub.muted, 20.dp)
            }
        }
    }
    val rows = s.groups.chunked(across)
    items(rows.size, key = { "g:" + rows[it].first().id }) { i ->
        val shape = RoundedCornerShape(
            topStart = if (i == 0) 14.dp else 0.dp, topEnd = if (i == 0) 14.dp else 0.dp,
            bottomStart = if (i == rows.lastIndex) 14.dp else 0.dp, bottomEnd = if (i == rows.lastIndex) 14.dp else 0.dp
        )
        Column(Modifier.padding(horizontal = if (across == 1) 12.dp else 0.dp).clip(shape).background(Hub.raised)) {
            if (i > 0) HubLine()
            Row {
                rows[i].forEach { g ->
                    Row(
                        Modifier.weight(1f).combinedClickable(role = Role.Button, onLongClick = { s.holdGroup(g) }) { openList(g.id) }.heightIn(min = 58.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically
                    ) {
                        HubIcon(if (g.id.startsWith(ChannelGroup.CUSTOM_PREFIX)) Icons.Rounded.Folder else Icons.Rounded.Tv, Hub.muted)
                        Column(Modifier.weight(1f)) {
                            HubText(g.title, weight = FontWeight.SemiBold, maxLines = 1)
                            if (s.settings.showGroupCounts) HubText(channelsText( g.count), size = 13, color = Hub.muted, maxLines = 1)
                        }
                        if (s.locked(g)) HubIcon(Icons.Rounded.Lock, Hub.muted, 18.dp) else HubIcon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, Hub.muted, 20.dp)
                    }
                }
                repeat(across - rows[i].size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

// ------------------------------------------------------------------ channels

@Composable
private fun ListPage(s: LivePagesState, title: String, wide: Boolean, onBack: () -> Unit, onGuide: () -> Unit, search: () -> Unit) {
    val guide: @Composable () -> Unit = {
        Row(
            Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onGuide).heightIn(min = 44.dp).padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            HubIcon(Icons.Rounded.CalendarViewWeek, size = 20.dp)
            HubText(stringResource(Res.string.ltv_channel_guide), size = 14, weight = FontWeight.SemiBold, maxLines = 1)
        }
    }
    HubScreen(title, onBack, actions = {
        if (wide) guide()
        HubIconButton(Icons.Rounded.Search, stringResource(Res.string.live_tv_search_placeholder), onClick = search)
    }) {
        val moving = s.moving
        if (moving != null) { Box(Modifier.weight(1f)) { moving() }; return@HubScreen }
        val state = rememberLazyListState()
        // Opens at the channel that is playing, when it is in this list. Not again when you come
        // back from the guide or a search: then it stays where it was.
        var placed by rememberSaveable { mutableStateOf<String?>(null) }
        LaunchedEffect(s.group, s.shown.isEmpty()) {
            if (s.shown.isEmpty() || placed == s.group) return@LaunchedEffect
            placed = s.group
            val at = s.shown.indexOfFirst { it.key == s.playing?.key }
            if (at > 4) state.scrollToItem(at - 1)
        }
        if (wide) Row(Modifier.weight(1f).padding(end = 14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Channels(s, s.shown, state, Modifier.weight(.6f), short = true)
            Column(Modifier.weight(.4f).verticalScroll(rememberScrollState()).padding(bottom = EndRoom)) { Stage(s) }
        } else {
            val c = s.playing ?: s.last
            if (s.playing != null) s.video(Modifier.fillMaxWidth()) else if (c != null) Box(Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) { Poster(s, c) }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                HubText(channelsText( s.shown.size), Modifier.weight(1f), 13, color = Hub.muted)
                guide()
            }
            Channels(s, s.shown, state, Modifier.weight(1f), short = false)
        }
    }
}

@Composable
private fun Channels(s: LivePagesState, list: List<LiveChannel>, state: LazyListState, modifier: Modifier, short: Boolean) {
    if (list.isEmpty()) {
        Box(modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.TopCenter) {
            if (!s.ready || s.loading) Spinner()
            else HubText(
                if (s.group == ChannelGroup.FAVORITES) stringResource(Res.string.ltv_star_hint) else stringResource(Res.string.live_tv_ui_no_channels_yet_2),
                color = Hub.muted, align = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
        return
    }
    LazyColumn(modifier.fillMaxWidth(), state, contentPadding = PaddingValues(bottom = EndRoom)) {
        items(list, key = { it.key }) { c -> ChannelLine(s, c, short) { if (s.playing?.key == c.key) s.fullScreen(c) else s.tap(c) } }
    }
}

/** One channel with what is on now and next. The one that plays stands out in white. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChannelLine(s: LivePagesState, c: LiveChannel, short: Boolean, onClick: () -> Unit) {
    val on = s.playing?.key == c.key || s.connecting == c.key
    val text = if (on) Hub.page else Hub.text
    val muted = if (on) Hub.page.copy(alpha = .68f) else Hub.muted
    val p = s.programs.on(c, s.now)
    val next = s.programs.after(c, s.now)
    Column {
        Row(
            Modifier.fillMaxWidth().background(if (on) Hub.text else Color.Transparent).combinedClickable(role = Role.Button, onLongClick = { s.hold(c) }, onClick = onClick)
                .heightIn(min = if (s.settings.compactRows) 54.dp else if (short) 62.dp else 74.dp).padding(start = 16.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            if (s.settings.showChannelLogos) ChannelMark(c, 42.dp)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HubText((if (s.settings.showChannelNumbers && c.number > 0) "${c.number}  " else "") + c.name, Modifier.weight(1f, fill = false), weight = FontWeight.SemiBold, color = text, maxLines = 1)
                    s.user.channelQuality[c.key]?.takeIf { s.settings.showQualityBadges }?.let {
                        HubText(it, Modifier.clip(RoundedCornerShape(4.dp)).background(text.copy(alpha = .14f)).padding(horizontal = 5.dp, vertical = 1.dp), 11, FontWeight.Bold, muted, 1)
                    }
                }
                if (p == null) HubText(c.group, size = 13, color = muted, maxLines = 1) else TimeLine(stringResource(Res.string.live_tv_epg_now), p.displayTitle(), text, muted)
                if (next != null && !short && !s.settings.compactRows) TimeLine(stringResource(Res.string.live_tv_epg_next), next.displayTitle(), muted, muted)
            }
            val fav = c.key in s.favorites
            if (s.connecting == c.key) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Spinner(text) }
            else HubIconButton(
                if (fav) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                stringResource(if (fav) Res.string.live_tv_ui_remove_from_favorites else Res.string.live_tv_ui_add_to_favorites), tint = text
            ) { s.favorite(c.key) }
        }
        HubLine()
    }
}

@Composable
private fun TimeLine(word: String, title: String, color: Color, muted: Color) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    HubText(word, Modifier.widthIn(min = 34.dp), 13, color = muted.copy(alpha = muted.alpha * .8f), maxLines = 1)
    HubText(title, size = 13, color = color, maxLines = 1)
}

// ------------------------------------------------------------------ guide

private const val HOUR = 3_600_000L
private const val HALF_HOUR = 1_800_000L
private const val AHEAD_HOURS = 24

@Composable
private fun GuidePage(s: LivePagesState, title: String, wide: Boolean, low: Boolean, onBack: () -> Unit, search: () -> Unit, onCell: (LiveChannel, EpgProgram) -> Unit) {
    var picked by remember { mutableStateOf<Pair<String, Long>?>(null) }
    var video by rememberSaveable { mutableStateOf(true) }
    var toNow by remember { mutableStateOf(0) }
    val clock = rememberClock(s)
    LaunchedEffect(s.shown) { s.loadGuide(s.shown.map { it.key }) }
    HubScreen(title, onBack, actions = {
        HubIconButton(Icons.Rounded.Schedule, stringResource(Res.string.ltv_go_to_now)) { toNow++ }
        if (low) HubIconButton(Icons.Rounded.Tv, stringResource(Res.string.ltv_show_or_hide_video)) { video = !video; if (!video) s.closeVideo() }
        HubIconButton(Icons.Rounded.Search, stringResource(Res.string.live_tv_search_placeholder), onClick = search)
    }) {
        val c = s.shown.firstOrNull { it.key == picked?.first } ?: s.playing ?: s.last
        if ((video || !low) && c != null) {
            val p = picked?.let { (key, at) -> s.programs[key]?.firstOrNull { it.startMs == at } } ?: s.programs.on(c, s.now)
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(if (low) 112.dp else if (wide) 240.dp else 150.dp)) {
                    if (s.playing != null) s.video(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))) else Poster(s, c)
                }
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable(enabled = p != null) { if (p != null) onCell(c, p) }.padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    HubText(c.name, size = 13, color = Hub.muted, maxLines = 1)
                    HubText(p?.displayTitle() ?: stringResource(Res.string.live_tv_ui_no_guide_for_this_channel), size = 17, weight = FontWeight.SemiBold, maxLines = if (low) 1 else 2, lineHeight = 1.2f)
                    if (p != null) HubText(span(clock, p), size = 13, color = Hub.muted, maxLines = 1)
                }
            }
        }
        HubLine()
        if (s.shown.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth().padding(32.dp), contentAlignment = Alignment.TopCenter) {
            if (!s.ready || s.loading) Spinner() else HubText(stringResource(Res.string.live_tv_ui_no_channels_yet_2), color = Hub.muted)
        } else GuideGrid(s, wide, low, toNow, picked, clock, Modifier.weight(1f)) { ch, p -> picked = ch.key to p.startMs; onCell(ch, p) }
    }
}

/** Channels down the side and the time across. Every row moves together; the channels stay where they are. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GuideGrid(
    s: LivePagesState, wide: Boolean, low: Boolean, toNow: Int, picked: Pair<String, Long>?, clock: SimpleDateFormat, modifier: Modifier, onCell: (LiveChannel, EpgProgram) -> Unit
) {
    val past = s.settings.epgPastHours.coerceAtLeast(1)
    val hours = past + AHEAD_HOURS
    val hour = if (wide && !low) 300.dp else 230.dp
    val side = if (!wide) 74.dp else if (low) 136.dp else 184.dp
    val height = when (LiveTvDisplay.guideSize) { "COMPACT" -> 50.dp; "LARGE" -> 76.dp; "XLARGE" -> 90.dp; else -> if (low) 52.dp else 62.dp }
    val from = remember(past) { ((System.currentTimeMillis() - past * HOUR) / HALF_HOUR) * HALF_HOUR }
    val to = from + hours * HOUR
    val scroll = rememberScrollState()
    val rows = rememberLazyListState()
    val density = LocalDensity.current
    val day = remember { SimpleDateFormat("EEE d", Locale.getDefault()) }
    suspend fun goToNow(slide: Boolean) {
        val x = with(density) { (hour * ((System.currentTimeMillis() - from) / HOUR.toFloat()) - 26.dp).roundToPx() }.coerceAtLeast(0)
        if (slide) scroll.animateScrollTo(x) else scroll.scrollTo(x)
    }
    LaunchedEffect(Unit) { snapshotFlow { scroll.maxValue }.first { it in 1 until Int.MAX_VALUE }; goToNow(false) }
    LaunchedEffect(toNow) { if (toNow > 0) goToNow(true) }
    // What aired before now, from the provider, for the channels on screen.
    LaunchedEffect(s.shown, rows) {
        snapshotFlow { rows.layoutInfo.visibleItemsInfo.map { it.index } }.distinctUntilChanged().collect { seen ->
            val on = seen.mapNotNull { s.shown.getOrNull(it) }
            if (on.isNotEmpty()) s.loadArchive(on)
        }
    }
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().height(30.dp)) {
            Spacer(Modifier.width(side))
            Box(Modifier.weight(1f).horizontalScroll(scroll)) {
                Box(Modifier.width(hour * hours).fillMaxHeight()) {
                    for (i in 0 until hours * 2) {
                        val at = from + i * HALF_HOUR
                        val cal = java.util.Calendar.getInstance().apply { timeInMillis = at }
                        val midnight = cal.get(java.util.Calendar.HOUR_OF_DAY) == 0 && cal.get(java.util.Calendar.MINUTE) == 0
                        HubText(
                            (if (midnight) day else clock).format(Date(at)), Modifier.offset(x = hour * (i / 2f)).padding(start = 8.dp, top = 6.dp), 12,
                            if (midnight) FontWeight.Bold else FontWeight.Normal, if (midnight) Hub.text else Hub.muted, 1
                        )
                    }
                }
            }
        }
        LazyColumn(Modifier.weight(1f), rows, contentPadding = PaddingValues(bottom = EndRoom)) {
            items(s.shown, key = { it.key }) { c ->
                Column {
                    Row(Modifier.fillMaxWidth().height(height)) {
                        val on = s.playing?.key == c.key
                        Row(
                            Modifier.width(side).fillMaxHeight().combinedClickable(role = Role.Button, onLongClick = { s.hold(c) }) { if (on) s.fullScreen(c) else s.tap(c) },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.width(3.dp).fillMaxHeight().background(if (on) Hub.text else Color.Transparent))
                            Row(Modifier.weight(1f).padding(horizontal = 6.dp), Arrangement.spacedBy(8.dp, if (wide) Alignment.Start else Alignment.CenterHorizontally), Alignment.CenterVertically) {
                                if (s.connecting == c.key) Spinner() else ChannelMark(c, 40.dp)
                                if (wide) HubText(c.name, Modifier.weight(1f), 12, maxLines = 2, lineHeight = 1.2f)
                            }
                        }
                        GuideCells(s, c, from, to, hour, hours, scroll, picked, clock, onCell)
                    }
                    HubLine()
                }
            }
        }
    }
}

@Composable
private fun RowScope.GuideCells(
    s: LivePagesState, c: LiveChannel, from: Long, to: Long, hour: Dp, hours: Int, scroll: androidx.compose.foundation.ScrollState,
    picked: Pair<String, Long>?, clock: SimpleDateFormat, onCell: (LiveChannel, EpgProgram) -> Unit
) = Box(Modifier.weight(1f).fillMaxHeight().horizontalScroll(scroll)) {
    val density = LocalDensity.current
    val live = Hub.text.copy(alpha = .16f).compositeOver(Hub.page)
    Box(Modifier.width(hour * hours).fillMaxHeight()) {
        val list = remember(s.programs[c.key], from, to) { s.programs[c.key].orEmpty().filter { it.stopMs > from && it.startMs < to } }
        if (list.isEmpty()) {
            val x = hour * ((s.now - from) / HOUR.toFloat())
            HubText(stringResource(Res.string.live_tv_ui_no_guide_for_this_channel), Modifier.offset(x = x).align(Alignment.CenterStart), 13, color = Hub.muted)
        }
        list.forEach { p ->
            val a = maxOf(p.startMs, from)
            val aired = p.stopMs <= s.now
            val on = p.isLive(s.now)
            val sel = picked?.first == c.key && picked.second == p.startMs
            val again = aired && CatchupUrlBuilder.isAvailable(c.catchup, p.startMs, s.now)
            val x = hour * ((a - from) / HOUR.toFloat())
            val w = (hour * ((minOf(p.stopMs, to) - a) / HOUR.toFloat()) - 3.dp).coerceAtLeast(4.dp)
            // A show that began off to the left keeps its title in view while you scroll.
            val shift = with(density) { (scroll.value - x.roundToPx()).coerceIn(0, (w - 96.dp).roundToPx().coerceAtLeast(0)).toDp() }
            Column(
                Modifier.offset(x = x).width(w).fillMaxHeight().padding(vertical = 2.dp).clip(RoundedCornerShape(8.dp))
                    .background(if (sel) Hub.text else if (on) live else Hub.raised.copy(alpha = if (aired) .6f else 1f))
                    .clickable(role = Role.Button) { onCell(c, p) }.padding(start = 10.dp + shift, end = 8.dp),
                verticalArrangement = Arrangement.Center
            ) {
                val text = if (sel) Hub.page else Hub.text.copy(alpha = if (aired) .7f else 1f)
                HubText(p.displayTitle(), size = 13, weight = FontWeight.SemiBold, color = text, maxLines = 1)
                val small = listOfNotNull(
                    if (LiveTvDisplay.showTimes) span(clock, p) else clock.format(Date(p.startMs)),
                    p.episode?.takeIf { LiveTvDisplay.showEpisodes && it.isNotBlank() },
                    when {
                        again -> stringResource(Res.string.ltv_watch_again)
                        s.user.reminders.any { it.channelKey == c.key && it.startMs == p.startMs } -> stringResource(Res.string.ltv_reminder)
                        else -> null
                    }
                ).joinToString(", ")
                HubText(small, size = 12, color = text.copy(alpha = text.alpha * .7f), maxLines = 1)
            }
        }
        if (LiveTvDisplay.showNowLine && s.now in from..to) Box(Modifier.offset(x = hour * ((s.now - from) / HOUR.toFloat())).width(2.dp).fillMaxHeight().background(LiveRed))
    }
}

@Composable
private fun ProgramSheet(s: LivePagesState, c: LiveChannel, p: EpgProgram, onDismiss: () -> Unit, onFind: () -> Unit) {
    val clock = rememberClock(s)
    val now = System.currentTimeMillis()
    val on = p.isLive(now)
    val aired = p.stopMs <= now
    val again = CatchupUrlBuilder.isAvailable(c.catchup, p.startMs, now)
    HubSheet(p.displayTitle(), onDismiss, c.name + ", " + span(clock, p)) {
        val about = listOfNotNull(p.episode, p.category).filter { it.isNotBlank() }.joinToString(", ")
        if (about.isNotBlank()) HubText(about, size = 13, color = Hub.muted)
        p.description?.takeIf { it.isNotBlank() }?.let { HubText(it, size = 14, maxLines = 6) }
        HubGroup(inSheet = true) {
            if (on) HubItem(stringResource(Res.string.ltv_watch_now), icon = Icons.Rounded.PlayArrow) { close { onDismiss(); s.tap(c) } }
            if (again) HubItem(
                stringResource(if (on) Res.string.ltv_from_the_start else Res.string.ltv_watch_again), icon = Icons.Rounded.Replay,
                sub = stringResource(Res.string.ltv_saved_by_provider)
            ) { close { onDismiss(); s.replay(c, p) } }
            if (p.startMs > now) {
                val set = s.user.reminders.any { it.channelKey == c.key && it.startMs == p.startMs }
                HubItem(stringResource(if (set) Res.string.live_tv_ui_remove_reminder else Res.string.live_tv_ui_remind_me), icon = Icons.Rounded.Notifications) { close { onDismiss(); s.remind(c, p, !set) } }
            }
            if (!aired && !com.nuvio.app.livetv.data.SeriesChannels.is24Ref(c.url)) {
                val set = s.recordSet(c, p)
                HubItem(
                    stringResource(if (set) Res.string.live_tv_ui_cancel_recording else if (on) Res.string.ltv_record_the_rest else Res.string.live_tv_ui_record), icon = Icons.Rounded.FiberManualRecord
                ) { close { onDismiss(); s.record(c, p, !set) } }
                HubItem(stringResource(Res.string.ltv_record_every_time), icon = Icons.Rounded.FiberManualRecord) { close { onDismiss(); s.recordEvery(c, p) } }
            }
            if (!on) HubItem(stringResource(Res.string.live_tv_ui_watch_channel), icon = Icons.Rounded.Tv) { close { onDismiss(); s.tap(c) } }
            HubItem(stringResource(Res.string.ltv_find_elsewhere), icon = Icons.Rounded.Search) { close { onDismiss(); onFind() } }
        }
    }
}

// ------------------------------------------------------------------ search and reminders

@Composable
private fun SearchPage(s: LivePagesState, query: String, onQuery: (String) -> Unit, onBack: () -> Unit) =
    HubScreen(stringResource(Res.string.compose_nav_search), onBack) {
        HubSearch(query, stringResource(Res.string.ltv_channels_and_shows), Modifier.padding(horizontal = 12.dp, vertical = 4.dp), onQuery)
        val words = query.trim()
        // A big list with its whole guide is too much to go through between two letters.
        val found by produceState<List<LiveChannel>?>(null, words, s.everything, s.programs) {
            if (words.length < 2) { value = null; return@produceState }
            kotlinx.coroutines.delay(150)
            value = withContext(Dispatchers.Default) {
                val now = System.currentTimeMillis()
                val named = s.everything.filter { it.name.contains(words, true) }
                val keys = named.mapTo(HashSet()) { it.key }
                named + s.everything.filter { c -> c.key !in keys && s.programs[c.key].orEmpty().any { it.stopMs > now && it.displayTitle().contains(words, true) } }.take(200)
            }
        }
        val recent = remember(s.user.recent, s.everything) { s.user.recent.mapNotNull { k -> s.everything.firstOrNull { it.key == k } }.take(20) }
        val list = found
        when {
            list == null -> LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = EndRoom)) {
                if (recent.isNotEmpty()) item { HubHeading(stringResource(Res.string.ltv_recently_watched), first = true) }
                items(recent, key = { it.key }) { c -> ChannelLine(s, c, false) { s.fullScreen(c) } }
            }
            list.isEmpty() -> HubText(stringResource(Res.string.ltv_nothing_found), Modifier.fillMaxWidth().padding(32.dp), color = Hub.muted, align = androidx.compose.ui.text.style.TextAlign.Center)
            else -> LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = EndRoom)) {
                items(list, key = { it.key }) { c ->
                    val later = s.programs[c.key].orEmpty().firstOrNull { it.startMs > s.now && it.displayTitle().contains(words, true) }
                    Column {
                        ChannelLine(s, c, false) { s.fullScreen(c) }
                        if (later != null && !c.name.contains(words, true)) HubText(
                            later.displayTitle() + ", " + SimpleDateFormat("EEE", Locale.getDefault()).format(Date(later.startMs)) + " " + rememberClock(s).format(Date(later.startMs)),
                            Modifier.padding(start = 72.dp, end = 16.dp, top = 5.dp, bottom = 9.dp), 13, color = Hub.accent, maxLines = 1
                        )
                    }
                }
            }
        }
    }

@Composable
private fun RemindersPage(s: LivePagesState, onBack: () -> Unit) = HubScreen(stringResource(Res.string.ltv_reminders), onBack) {
    val list = s.user.reminders.filter { it.startMs > s.now }.sortedBy { it.startMs }
    if (list.isEmpty()) HubText(stringResource(Res.string.ltv_no_reminders), Modifier.fillMaxWidth().padding(32.dp), color = Hub.muted, align = androidx.compose.ui.text.style.TextAlign.Center)
    else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = EndRoom)) {
        items(list, key = { it.channelKey + it.startMs }) { r ->
            HubItem(
                r.title, sub = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(r.startMs)) + ", " + rememberClock(s).format(Date(r.startMs)) + ", " + r.channelName,
                icon = Icons.Rounded.Notifications,
                end = { HubIconButton(Icons.Rounded.Close, stringResource(Res.string.live_tv_ui_remove_reminder), tint = Hub.muted) { s.dropReminder(r) } }, onClick = null
            )
            HubLine()
        }
    }
}

// ------------------------------------------------------------------ sheets

@Composable
private fun MoreSheet(s: LivePagesState, onDismiss: () -> Unit, open: (String) -> Unit) {
    val lists = s.playlists.filterNot { it.isSeries }
    val at = lists.maxOfOrNull { it.lastUpdatedMs } ?: 0L
    val ago = if (at <= 0L) null else stringResource(Res.string.ltv_updated_at, android.text.format.DateUtils.getRelativeTimeSpanString(at, s.now.coerceAtLeast(at), android.text.format.DateUtils.MINUTE_IN_MILLIS).toString())
    val from = lists.singleOrNull()?.name ?: stringResource(Res.string.ltv_playlists_count, lists.size)
    HubSheet(stringResource(Res.string.live_tv_title), onDismiss, listOfNotNull(from, ago).joinToString(". ")) {
        LiveQuicks(
            listOf(
                LiveQuick(Icons.Rounded.GridView, stringResource(Res.string.live_tv_ui_multiview) + if (s.multiviewReady > 0) " (${s.multiviewReady})" else "") { close { onDismiss(); s.multiview() } },
                LiveQuick(Icons.Rounded.CalendarMonth, stringResource(Res.string.library_calendar_title)) { close { onDismiss(); open(LivePage.CALENDAR) } },
                LiveQuick(Icons.Rounded.FiberManualRecord, stringResource(Res.string.live_tv_ui_recordings)) { close { onDismiss(); open(LivePage.RECORDINGS) } },
                LiveQuick(Icons.Rounded.Notifications, stringResource(Res.string.ltv_reminders)) { close { onDismiss(); open(LivePage.REMINDERS) } },
            )
        )
        HubGroup(inSheet = true) {
            HubItem(
                stringResource(Res.string.ltv_playlists_and_guides), sub = stringResource(Res.string.ltv_playlists_count, lists.size),
                icon = Icons.Rounded.PlaylistPlay, opens = true
            ) { close { onDismiss(); s.settingsPage(LiveSettingsPage.SOURCES) } }
            HubItem(stringResource(Res.string.live_tv_ui_update_all), icon = Icons.Rounded.Refresh) { close { onDismiss(); s.refresh() } }
            HubItem(
                stringResource(Res.string.live_tv_ui_show_or_hide_groups), sub = s.user.hiddenGroups.size.takeIf { it > 0 }?.let { stringResource(Res.string.ltv_hidden_count, it) },
                icon = Icons.Rounded.Visibility, opens = true
            ) { close { onDismiss(); s.settingsPage(LiveSettingsPage.GROUPS) } }
            HubItem(stringResource(Res.string.live_tv_ui_order_of_groups), icon = Icons.Rounded.SwapVert, opens = true) { close { onDismiss(); s.settingsPage(LiveSettingsPage.ORDER) } }
            HubItem(stringResource(Res.string.live_tv_ui_new_group), icon = Icons.Rounded.CreateNewFolder) { close { onDismiss(); s.newFolder() } }
            if (s.user.hiddenChannels.isNotEmpty() || s.user.hiddenGroups.isNotEmpty())
                HubItem(stringResource(Res.string.ltv_hidden_channels), icon = Icons.Rounded.VisibilityOff, opens = true) { close { onDismiss(); s.settingsPage(LiveSettingsPage.HIDDEN) } }
        }
        HubGroup(inSheet = true) {
            HubItem(stringResource(Res.string.hub_your_24_7_channels), icon = Icons.Rounded.DashboardCustomize, opens = true) { close { onDismiss(); HubHost.open?.invoke(HubPages.CHANNELS, "") } }
            HubItem(stringResource(Res.string.ltv_browse_community), icon = Icons.Rounded.People, opens = true) { close { onDismiss(); HubHost.open?.invoke(HubPages.COMMUNITY, "") } }
        }
        HubGroup(inSheet = true) { HubItem(stringResource(Res.string.ltv_settings), icon = Icons.Rounded.Settings, opens = true) { close { onDismiss(); open(LivePage.SETTINGS) } } }
    }
}

/** Two playlists can carry the same name, so each also says what it is and how many channels it has. */
@Composable
private fun SourceSheet(s: LivePagesState, onDismiss: () -> Unit) = HubSheet(stringResource(Res.string.live_tv_ui_playlists), onDismiss, stringResource(Res.string.ltv_pick_playlist)) {
    HubGroup(inSheet = true) {
        HubChoice(stringResource(Res.string.live_tv_ui_all_playlists), s.source == null) { close { onDismiss(); s.pickSource(null) } }
        s.playlists.filter { it.enabled && !it.isSeries && it.id !in s.user.hiddenPlaylists }.forEach { p ->
            HubChoice(p.name, s.source == p.id, channelsText( p.channelCount) + ", " + playlistKind(p)) { close { onDismiss(); s.pickSource(p.id) } }
        }
    }
    HubButton(stringResource(Res.string.live_tv_ui_manage_playlists), Modifier.fillMaxWidth()) { close { onDismiss(); s.settingsPage(LiveSettingsPage.SOURCES) } }
}

// ------------------------------------------------------------------ small parts

internal val LiveRed = Color(0xFFFF4338)

internal fun Map<String, List<EpgProgram>>.on(c: LiveChannel, now: Long): EpgProgram? = this[c.key]?.firstOrNull { it.isLive(now) }
internal fun Map<String, List<EpgProgram>>.after(c: LiveChannel, now: Long): EpgProgram? = this[c.key]?.firstOrNull { it.startMs > now }

@Composable
private fun minutesLeft(p: EpgProgram, now: Long): String = stringResource(Res.string.live_tv_epg_minutes_left, ((p.stopMs - now + 59_999) / 60_000).toInt().coerceAtLeast(1))

@Composable
private fun rememberClock(s: LivePagesState): SimpleDateFormat = rememberClock(s.settings.use24HourClock)

@Composable
internal fun rememberClock(use24: Boolean): SimpleDateFormat = remember(use24) { SimpleDateFormat(if (use24) "HH:mm" else "h:mm a", Locale.getDefault()) }

private fun span(clock: SimpleDateFormat, p: EpgProgram) = clock.format(Date(p.startMs)) + " \u2013 " + clock.format(Date(p.stopMs))

@Composable
internal fun Spinner(color: Color = Hub.accent) = CircularProgressIndicator(Modifier.size(24.dp), color = color, strokeWidth = 2.5.dp)

/** The channel's logo, or its first letters. */
@Composable
internal fun ChannelMark(c: LiveChannel, size: Dp = 38.dp) = Box(
    Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2B2F33)), contentAlignment = Alignment.Center
) {
    var loaded by remember(c.logo) { mutableStateOf(false) }
    if (!loaded) HubText(c.name.filter { it.isLetterOrDigit() }.take(2).uppercase(), size = 13, weight = FontWeight.Bold, color = Color(0xFFD5DADC), maxLines = 1)
    if (!c.logo.isNullOrBlank()) AsyncImage(c.logo, null, Modifier.fillMaxSize().padding(4.dp), contentScale = ContentScale.Fit, onSuccess = { loaded = true })
}
