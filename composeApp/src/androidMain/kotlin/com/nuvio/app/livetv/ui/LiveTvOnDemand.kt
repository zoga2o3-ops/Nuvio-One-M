package com.nuvio.app.livetv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import androidx.compose.material.icons.rounded.*
import com.nuvio.app.hub.*
import com.nuvio.app.features.livetv.LiveTvPlayRequest
import com.nuvio.app.features.livetv.VodNextEpisode
import com.nuvio.app.livetv.ondemand.OnDemandRepository
import com.nuvio.app.livetv.ondemand.VodCategory
import com.nuvio.app.livetv.ondemand.VodEpisode
import com.nuvio.app.livetv.ondemand.VodInfo
import com.nuvio.app.livetv.ondemand.VodItem
import com.nuvio.app.livetv.ondemand.VodKind
import com.nuvio.app.livetv.ondemand.VodSort
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.getString

private const val PAGE = 60

/**
 * On Demand: the movies and series your Xtream logins offer, by category, with search and sort.
 * Tap a title for its details; a movie plays, a series opens its seasons and episodes.
 */
@Composable
fun OnDemandPage(
    repo: OnDemandRepository,
    groupOrder: List<String> = emptyList(),
    groupNames: Map<String, String> = emptyMap(),
    onSaveGroups: (hidden: Set<String>, order: List<String>, names: Map<String, String>) -> Unit = { _, _, _ -> },
    hiddenCategories: Set<String>,
    onHideCategory: (VodCategory) -> Unit,
    onShowAllCategories: () -> Unit,
    onPlay: (LiveTvPlayRequest) -> Unit,
    sorts: Map<String, String> = emptyMap(),
    defaultSort: String = "DEFAULT",
    onSortPicked: (uid: String, sort: String?) -> Unit = { _, _ -> },
    lockedCategories: Set<String> = emptySet(),
    pin: String = "",
    relockMinutes: Int = -1,
    onLockCategory: (uid: String, locked: Boolean) -> Unit = { _, _ -> },
    onSetPin: (String) -> Unit = {},
) {
    val hasContent by repo.hasContent.collectAsStateWithLifecycle()
    val version by repo.version.collectAsStateWithLifecycle()
    val status by repo.status.collectAsStateWithLifecycle()
    var kind by remember { mutableStateOf(VodKind.MOVIE) }
    var category by remember { mutableStateOf<VodCategory?>(null) }
    var sort by remember { mutableStateOf(VodSort.DEFAULT) }
    var sortSeed by remember { mutableStateOf(1L) }
    var query by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var pickSort by remember { mutableStateOf(false) }
    var pickCategory by remember { mutableStateOf(false) }
    var categoryQuery by remember { mutableStateOf("") }
    var categoryActions by remember { mutableStateOf<VodCategory?>(null) }
    var genre by remember { mutableStateOf<String?>(null) }
    var pickGenre by remember { mutableStateOf(false) }
    var genres by remember { mutableStateOf<List<Pair<String, Int>>>(emptyList()) }
    // Categories you've opened with the PIN since this page opened.
    var openedTick by remember { mutableStateOf(0) }
    val opened = remember(openedTick, relockMinutes) { com.nuvio.app.livetv.parental.LiveTvUnlocks.active(relockMinutes) }
    LaunchedEffect(relockMinutes) { while (true) { kotlinx.coroutines.delay(15_000); openedTick++ } }
    var askPinFor by remember { mutableStateOf<VodCategory?>(null) }
    var setPinFor by remember { mutableStateOf<VodCategory?>(null) }
    var unlockFor by remember { mutableStateOf<VodCategory?>(null) }
    // What's hidden from every list: categories you hid, and locked ones not opened yet.
    val hiddenNow = remember(hiddenCategories, lockedCategories, opened) { hiddenCategories + (lockedCategories - opened) }
    var openedItem by remember { mutableStateOf<VodItem?>(null) }

    var allCategories by remember { mutableStateOf<List<VodCategory>>(emptyList()) }
    var manageGroups by remember { mutableStateOf(false) }
    // Your names and order for the groups (Manage groups), over the provider's.
    fun nameOf(c: VodCategory) = groupNames[c.uid] ?: c.name
    var categories by remember { mutableStateOf<List<VodCategory>>(emptyList()) }
    var items by remember { mutableStateOf<List<VodItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(true) }

    LaunchedEffect(kind, version) { genres = repo.genres(kind).filter { it.first.isNotBlank() }.take(60); genre = null }
    // Each category remembers the sort you chose there.
    LaunchedEffect(category?.uid) {
        val saved = VodSort.parse(sorts[category?.uid ?: "all:" + kind.key] ?: defaultSort.takeIf { it != "DEFAULT" })
        if (saved != null) { sort = saved.first; sortSeed = saved.second } else sort = VodSort.DEFAULT
    }
    LaunchedEffect(kind, version, hiddenNow, groupOrder, groupNames) {
        allCategories = repo.categories(kind)
        val rank = groupOrder.withIndex().associate { it.value to it.index }
        categories = allCategories.filter { it.uid !in hiddenCategories }
            .sortedBy { rank[it.uid] ?: Int.MAX_VALUE }
            .map { c -> groupNames[c.uid]?.let { c.copy(name = it) } ?: c }
        if (category != null && categories.none { it.uid == category?.uid }) category = null
    }
    // First page, again whenever what's asked for changes. A short wait while typing.
    LaunchedEffect(kind, category, sort, sortSeed, query, version, hiddenNow, genre) {
        if (query.isNotBlank()) delay(350)
        loading = true
        val first = if (query.isNotBlank()) {
            runCatching { repo.search(kind, query.trim(), hiddenNow, sort) }.getOrDefault(emptyList())
        } else {
            repo.items(kind, category, hiddenNow, false, PAGE, 0, sort, genre, true, sortSeed)
        }
        items = first
        more = query.isBlank() && first.size >= PAGE
        loading = false
    }
    val gridState = rememberLazyGridState()
    LaunchedEffect(gridState, items.size, more) {
        snapshotFlow {
            val info = gridState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 12
        }.collect { near ->
            if (near && more && !loading) {
                loading = true
                val next = repo.items(kind, category, hiddenNow, false, PAGE, items.size, sort, genre, true, sortSeed)
                items = items + next
                more = next.size >= PAGE
                loading = false
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (!hasContent) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (status.loading) CircularProgressIndicator()
                    Text(
                        status.message ?: "No movies or series yet.",
                        style = textAlignmentCentre(),
                        color = LocalContentColor.current.copy(alpha = 0.75f),
                    )
                    Text(
                        "Add an Xtream login in Sources. Its movies and series are imported automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalContentColor.current.copy(alpha = 0.55f),
                    )
                }
            }
            return@Column
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Chip(stringResource(Res.string.profile_insights_type_movie), kind == VodKind.MOVIE) { kind = VodKind.MOVIE; category = null }
            Chip(stringResource(Res.string.profile_insights_type_series), kind == VodKind.SERIES) { kind = VodKind.SERIES; category = null }
            Spacer(Modifier.weight(1f))
            IconButton(
                onClick = {
                    searchOpen = !searchOpen
                    if (!searchOpen) query = ""
                },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    if (searchOpen) Icons.Default.Close else Icons.Default.Search,
                    contentDescription = stringResource(if (searchOpen) Res.string.live_tv_ui_hide_search else Res.string.live_tv_search_placeholder),
                    tint = if (searchOpen || query.isNotBlank()) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                )
            }
            if (genres.isNotEmpty()) {
                IconButton(onClick = { pickGenre = true }, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Default.FilterList,
                        contentDescription = stringResource(Res.string.live_tv_ui_genre),
                        tint = if (genre != null) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                    )
                }
            }
            IconButton(onClick = { pickSort = true }, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Default.Sort,
                    contentDescription = stringResource(Res.string.live_tv_ui_sort_by),
                    tint = if (sort != VodSort.DEFAULT) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                )
            }
        }
        if (searchOpen) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text(stringResource(Res.string.collections_editor_tmdb_search)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(Res.string.action_clear), modifier = Modifier.size(18.dp))
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp),
                shape = RoundedCornerShape(12.dp),
                colors = fieldColors(),
            )
        }
        if (!searchOpen && query.isBlank()) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp)) {
                val totalCount = categories.filter { it.uid !in hiddenNow }.sumOf { it.count }
                OutlinedButton(
                    onClick = { pickCategory = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Icon(Icons.Default.GridView, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        category?.let { nameOf(it) } ?: stringResource(Res.string.live_tv_ui_all_categories),
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        (category?.count ?: totalCount).toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalContentColor.current.copy(alpha = 0.55f),
                    )
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
        }
        if (!searchOpen && genre != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val shape = RoundedCornerShape(8.dp)
                Row(
                    Modifier.clip(shape)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                        .clickable { genre = null }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        stringResource(Res.string.live_tv_ui_genre) + ": " + genre,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                    )
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource(Res.string.action_clear),
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        // stringResource(Res.string.collections_tab_all) with nothing searched or sorted: a row for each category, like Nuvio's Home. A row's stringResource(Res.string.live_tv_ui_see_all) opens that category.
        val rowsMode = category == null && query.isBlank() && genre == null && sort == VodSort.DEFAULT
        if (rowsMode) {
            OnDemandRows(
                repo = repo, kind = kind, categories = categories.filter { it.uid !in lockedCategories },
                hidden = hiddenNow, version = version,
                onOpen = { openedItem = it }, onSeeAll = { category = it },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        } else Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = 120.dp),
                contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 96.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                gridItems(items, key = { it.uid }) { item -> Poster(item) { openedItem = item } }
            }
            if (loading && items.isEmpty()) CircularProgressIndicator(Modifier.align(Alignment.Center))
            if (!loading && items.isEmpty()) {
                Text(
                    if (query.isNotBlank()) "Nothing matches." else "Nothing in this category.",
                    modifier = Modifier.align(Alignment.Center),
                    color = LocalContentColor.current.copy(alpha = 0.6f),
                )
            }
        }
    }

    if (pickCategory) {
        val done = { pickCategory = false; categoryQuery = "" }
        val total = categories.filter { it.uid !in hiddenNow }.sumOf { it.count }
        LiveFullPage(stringResource(Res.string.ltv_categories), done, stringResource(Res.string.ltv_hold_for_more), actions = {
            LiveTopButton(stringResource(Res.string.ltv_arrange)) { done(); manageGroups = true }
        }) {
            HubSearch(categoryQuery, stringResource(Res.string.live_tv_ui_search_categories), Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { categoryQuery = it }
            LazyColumn(Modifier.weight(1f), contentPadding = hubEnd()) {
                if (categoryQuery.isBlank()) item {
                    HubItem(
                        stringResource(Res.string.live_tv_ui_all_categories), sub = stringResource(Res.string.ltv_titles_count, total), on = category == null, role = androidx.compose.ui.semantics.Role.RadioButton,
                        end = { HubTick(category == null, round = true) }
                    ) { category = null; query = ""; done() }
                    HubLine()
                }
                items(categories.filter { categoryQuery.isBlank() || nameOf(it).contains(categoryQuery.trim(), true) }, key = { it.uid }) { c ->
                    val locked = c.uid in lockedCategories && c.uid !in opened
                    CategoryRow(nameOf(c), stringResource(Res.string.ltv_titles_count, c.count), locked, category?.uid == c.uid, { categoryActions = c }) {
                        done()
                        if (locked) askPinFor = c else category = c
                    }
                    HubLine()
                }
                if (hiddenCategories.isNotEmpty() && categoryQuery.isBlank()) item {
                    HubItem(stringResource(Res.string.ltv_show_hidden_categories), icon = Icons.Rounded.Visibility) { done(); onShowAllCategories() }
                }
            }
        }
    }
    if (pickSort) {
        LiveChoices(stringResource(Res.string.live_tv_ui_sort_by), VodSort.entries.map { it.label to it }, { it == sort }, { pickSort = false }) { s ->
            sort = s
            if (s == VodSort.SHUFFLE) sortSeed = System.nanoTime() % 1_999_999_999L + 1
            onSortPicked(category?.uid ?: "all:" + kind.key, VodSort.encode(s).let { e -> if (s == VodSort.SHUFFLE) "SHUFFLE:$sortSeed" else e })
        }
    }
    // Only the categories on this page change; the other kind keeps its own.
    val here = allCategories.mapTo(HashSet()) { it.uid }
    if (manageGroups) {
        val rank = groupOrder.withIndex().associate { it.value to it.index }
        val list = remember(allCategories, groupOrder) { allCategories.sortedBy { rank[it.uid] ?: Int.MAX_VALUE } }
        LiveFullPage(stringResource(Res.string.ltv_arrange_categories), { manageGroups = false }, actions = {
            LiveTopButton(stringResource(Res.string.compose_player_reset)) {
                onSaveGroups(hiddenCategories.filterNot { it in here }.toSet(), groupOrder.filterNot { it in here }, groupNames.filterKeys { it !in here })
            }
        }) {
            LiveDragList(list, { it.uid }, { now -> onSaveGroups(hiddenCategories, now.map { it.uid } + groupOrder.filterNot { it in here }, groupNames) }, Modifier.weight(1f), header = { item { HubNote(stringResource(Res.string.ltv_drag_note)) } }) { c ->
                val off = c.uid in hiddenCategories
                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    HubText(nameOf(c), weight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = if (off) Hub.muted else Hub.text, maxLines = 1)
                    HubText(if (off) stringResource(Res.string.settings_homescreen_hidden) else stringResource(Res.string.ltv_titles_count, c.count), size = 13, color = Hub.muted)
                }
                HubIconButton(Icons.Rounded.MoreVert, stringResource(Res.string.ltv_more) + ", " + nameOf(c), tint = Hub.muted) { categoryActions = c }
            }
        }
    }
    categoryActions?.let { c ->
        val isLocked = c.uid in lockedCategories
        val off = c.uid in hiddenCategories
        var naming by remember(c.uid) { mutableStateOf(false) }
        var name by remember(c.uid) { mutableStateOf(nameOf(c)) }
        val done = { categoryActions = null }
        HubSheet(
            if (naming) stringResource(Res.string.live_tv_ui_rename) else nameOf(c), done,
            if (naming) stringResource(Res.string.live_tv_ui_leave_it_empty_to_go_back_to_the_provider_s_name) else stringResource(Res.string.ltv_titles_count, c.count),
            onBack = if (naming) ({ naming = false }) else null,
            footer = if (!naming) null else ({
                HubButton(stringResource(Res.string.action_cancel), Modifier.weight(1f)) { naming = false }
                HubButton(stringResource(Res.string.action_save), Modifier.weight(1f), primary = true) {
                    close { onSaveGroups(hiddenCategories, groupOrder, name.trim().let { if (it.isBlank()) groupNames - c.uid else groupNames + (c.uid to it) }); done() }
                }
            })
        ) {
            if (naming) HubField("", name, 200) { name = it }
            else {
                HubGroup(inSheet = true) {
                    HubItem(stringResource(Res.string.live_tv_ui_rename), icon = Icons.Rounded.Edit, opens = true) { naming = true }
                    HubItem(stringResource(if (isLocked) Res.string.live_tv_ui_remove_pin_lock else Res.string.live_tv_ui_lock_with_pin), icon = if (isLocked) Icons.Rounded.LockOpen else Icons.Rounded.Lock) {
                        close { done(); if (isLocked) unlockFor = c else if (pin.length < 4) setPinFor = c else onLockCategory(c.uid, true) }
                    }
                }
                HubGroup(inSheet = true) {
                    if (off) HubItem(stringResource(Res.string.ltv_show_category), icon = Icons.Rounded.Visibility) { close { done(); onSaveGroups(hiddenCategories - c.uid, groupOrder, groupNames) } }
                    else HubItem(stringResource(Res.string.ltv_hide_category), sub = stringResource(Res.string.ltv_hide_category_line), icon = Icons.Rounded.VisibilityOff, bad = true) { close { done(); onHideCategory(c) } }
                }
            }
        }
    }
    unlockFor?.let { c ->
        PinDialog(title = stringResource(Res.string.live_tv_ui_enter_your_pin), expected = pin.takeIf { it.isNotBlank() }, onPin = { onLockCategory(c.uid, false); unlockFor = null }, onDismiss = { unlockFor = null })
    }
    if (pickGenre) {
        LivePick(
            title = stringResource(Res.string.live_tv_ui_genre),
            options = listOf("" to stringResource(Res.string.collections_editor_all_genres)) + genres.map { it.first to "${it.first} (${it.second})" }, picked = genre.orEmpty(),
            onPick = { g -> genre = g.ifEmpty { null }; pickGenre = false },
            onDismiss = { pickGenre = false },
        )
    }
    askPinFor?.let { c ->
        PinDialog(
            title = stringResource(Res.string.live_tv_ui_enter_your_pin),
            expected = pin,
            onPin = { com.nuvio.app.livetv.parental.LiveTvUnlocks.unlock(c.uid); openedTick++; category = c; askPinFor = null },
            onDismiss = { askPinFor = null },
        )
    }
    setPinFor?.let { c ->
        PinDialog(
            title = stringResource(Res.string.live_tv_ui_set_a_pin),
            setting = true,
            onPin = { newPin -> onSetPin(newPin); onLockCategory(c.uid, true); setPinFor = null },
            onDismiss = { setPinFor = null },
        )
    }
    openedItem?.let { item -> OnDemandDetails(repo, item, onPlay) { openedItem = null } }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun CategoryRow(name: String, sub: String, locked: Boolean, on: Boolean, onHold: () -> Unit, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().combinedClickable(role = androidx.compose.ui.semantics.Role.Button, onLongClick = onHold, onClick = onClick).padding(horizontal = 16.dp, vertical = 11.dp),
    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically
) {
    Column(Modifier.weight(1f)) {
        HubText(name, weight = androidx.compose.ui.text.font.FontWeight.SemiBold, maxLines = 1)
        HubText(sub, size = 13, color = Hub.muted)
    }
    if (locked) HubIcon(Icons.Rounded.Lock, Hub.muted, 18.dp) else HubTick(on, round = true)
}

private fun textAlignmentCentre() = androidx.compose.ui.text.TextStyle(textAlign = androidx.compose.ui.text.style.TextAlign.Center)

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Chip(label: String, selected: Boolean, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) { Text(label, maxLines = 1, style = MaterialTheme.typography.labelLarge) }
}

@Composable
private fun Poster(item: VodItem, onClick: () -> Unit) {
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    // A poster you fixed (Fix poster) wins over the provider's own.
    val fixed by produceState<String?>(null, item.uid) {
        value = runCatching { com.nuvio.app.livetv.LiveTv.get(appContext).onDemand.cachedPoster(item)?.first?.takeIf { it.isNotBlank() } }.getOrNull()
    }
    val art = fixed ?: item.icon
    Column(Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)).background(Color(0xFF222226))) {
            if (!art.isNullOrBlank()) {
                AsyncImage(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(
                    item.name.take(2).uppercase(),
                    modifier = Modifier.align(Alignment.Center),
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color(0xFF8A8A90),
                )
            }
            if (item.copies > 1) {
                Text(
                    "${item.copies}",
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                        .background(Color(0xCC000000), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                )
            }
        }
        Text(
            com.nuvio.app.livetv.ondemand.OnDemandDatabase.displayTitle(item.name),
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 4.dp),
        )
        item.year?.let {
            Text("$it", style = MaterialTheme.typography.labelSmall, color = LocalContentColor.current.copy(alpha = 0.55f))
        }
    }
}

@Composable
internal fun OnDemandDetails(repo: OnDemandRepository, item: VodItem, onPlay: (LiveTvPlayRequest) -> Unit, onDismiss: () -> Unit) {
    var info by remember(item.uid) { mutableStateOf<VodInfo?>(null) }
    var failed by remember(item.uid) { mutableStateOf(false) }
    var season by remember(item.uid) { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    var versions by remember(item.uid) { mutableStateOf<List<OnDemandRepository.Version>?>(null) }
    LaunchedEffect(item.uid) {
        info = repo.info(item)
        failed = info == null
        season = info?.episodes?.firstOrNull()?.season
    }
    val title = com.nuvio.app.livetv.ondemand.OnDemandDatabase.displayTitle(item.name)
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    var fixing by remember(item.uid) { mutableStateOf(false) }
    if (fixing) {
        TextPromptDialog(
            title = stringResource(Res.string.live_tv_ui_fix_poster),
            initial = title + (item.year?.let { " ($it)" } ?: ""),
            hint = stringResource(Res.string.live_tv_ui_the_right_name_and_the_year_if_it_helps_name_2015_leave_it_e),
            onOk = { text ->
                fixing = false
                scope.launch {
                    val ok = repo.fixPoster(item, text)
                    android.widget.Toast.makeText(appContext, if (ok) getString(Res.string.live_tv_ui_poster_updated_it_shows_next_time_the_list_opens) else getString(Res.string.live_tv_ui_no_poster_found_for_that), android.widget.Toast.LENGTH_LONG).show()
                }
            },
            onDismiss = { fixing = false },
        )
    }
    fun play(url: String, name: String, poster: String?) {
        val art = poster ?: item.icon
        com.nuvio.app.livetv.ondemand.VodResume.remember(name, art, url, emptyMap())
        onPlay(LiveTvPlayRequest(
            url = url, title = name, poster = art, channelKey = com.nuvio.app.livetv.ondemand.VodResume.keyFor(url),
            startPositionMs = com.nuvio.app.livetv.ondemand.VodResume.positionFor(url).takeIf { it > 0 },
        ))
        onDismiss()
    }

    /** An episode, plus the one after it so the player can keep the run going. */
    fun playEpisode(ep: VodEpisode, episodes: List<VodEpisode>) {
        val art = ep.image ?: info?.cover ?: item.icon
        val index = episodes.indexOfFirst { it.id == ep.id }
        val next = episodes.getOrNull(index + 1)
        val following = if (index >= 0) {
            episodes.drop(index + 2).map { later ->
                VodNextEpisode(
                    url = later.url,
                    title = "$title  S${later.season}E${later.episode}",
                    poster = later.image ?: info?.cover ?: item.icon,
                    season = later.season,
                    episode = later.episode,
                    episodeCount = episodes.size,
                )
            }
        } else emptyList()
        onPlay(
            LiveTvPlayRequest(
                url = ep.url,
                title = "$title  S${ep.season}E${ep.episode}",
                poster = art,
                channelKey = com.nuvio.app.livetv.ondemand.VodResume.keyFor(ep.url),
                startPositionMs = com.nuvio.app.livetv.ondemand.VodResume.positionFor(ep.url)
                    .takeIf { it > 0 },
                vod = true,
                vodSeriesTitle = title,
                vodSeriesPoster = info?.cover ?: item.icon,
                vodSeason = ep.season,
                vodEpisode = ep.episode,
                vodEpisodeCount = episodes.size,
                vodEpisodeTitle = ep.title,
                vodNext = next?.let { following ->
                    VodNextEpisode(
                        url = following.url,
                        title = "$title  S${following.season}E${following.episode}",
                        poster = following.image ?: info?.cover ?: item.icon,
                        season = following.season,
                        episode = following.episode,
                        episodeCount = episodes.size,
                    )
                },
                vodFollowing = following,
            )
        )
        onDismiss()
    }
    versions?.let { list ->
        LivePick(
            title = stringResource(Res.string.live_tv_ui_choose_a_version),
            options = list.mapIndexed { i, v -> i.toString() to (v.label + if (v.detail.isNotBlank()) ", ${v.detail}" else "") }, icon = Icons.Rounded.PlayArrow,
            onPick = { idx ->
                val chosen = list[idx.toInt()].item
                versions = null
                scope.launch { repo.movieUrl(chosen)?.let { play(it, title, info?.cover) } }
            },
            onDismiss = { versions = null },
        )
    }
    val poster = info?.cover ?: item.icon
    val meta = listOfNotNull(
        item.year?.toString(), info?.genre?.takeIf { it.isNotBlank() }, info?.durationText, info?.tech?.quality,
        item.rating?.takeIf { it.isNotBlank() && it != "0" }?.let { "\u2605 $it" },
    ).joinToString(", ")
    // A version or a new name is asked for in the place of this sheet, not on top of it.
    if (versions != null || fixing) return
    HubSheet(title, onDismiss, meta.takeIf { it.isNotBlank() }, lead = if (poster.isNullOrBlank()) null else ({ HubPoster(poster, title, Modifier.width(72.dp)) })) {
        if (info == null && !failed) Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { Spinner() }
        if (failed) HubText(stringResource(Res.string.live_tv_ui_the_provider_didn_t_send_details_for_this_one), color = Hub.muted)
        info?.plot?.takeIf { it.isNotBlank() }?.let { HubText(it, size = 14, maxLines = 6) }
        if (item.kind == VodKind.MOVIE) HubButton(stringResource(Res.string.action_play), Modifier.fillMaxWidth(), Icons.Rounded.PlayArrow, primary = true) {
            scope.launch {
                val copies = if (item.copies > 1) repo.versions(item) else emptyList()
                if (copies.size > 1) versions = copies
                else repo.movieUrl(item)?.let { play(it, title, info?.cover) }
            }
        }
        val episodes = info?.episodes.orEmpty()
        if (item.kind == VodKind.SERIES && episodes.isNotEmpty()) {
            val seasons = episodes.map { it.season }.distinct()
            if (seasons.size > 1) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(seasons) { s -> HubChip(stringResource(Res.string.ltv_season, s), season == s) { season = s } }
            }
            HubGroup(inSheet = true) {
                episodes.filter { it.season == season }.forEach { ep ->
                    HubItem(ep.title, lead = { HubText("${ep.episode}", Modifier.width(28.dp), weight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = Hub.muted) }) { close { playEpisode(ep, episodes) } }
                }
            }
        }
        HubGroup(inSheet = true) {
            if (item.copies > 1 && item.kind == VodKind.MOVIE) HubItem(stringResource(Res.string.live_tv_ui_choose_a_version), icon = Icons.Rounded.Layers, value = item.copies.toString(), opens = true) {
                scope.launch { versions = repo.versions(item) }
            }
            HubItem(stringResource(Res.string.live_tv_ui_fix_poster), icon = Icons.Rounded.Image, opens = true) { fixing = true }
        }
    }
}

/** On Demand as rows: Recently added, then each category with its first titles. */
@Composable
private fun OnDemandRows(
    repo: OnDemandRepository,
    kind: VodKind,
    categories: List<VodCategory>,
    hidden: Set<String>,
    version: Int,
    onOpen: (VodItem) -> Unit,
    onSeeAll: (VodCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier, contentPadding = PaddingValues(top = 4.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item(key = "recent") {
            var recent by remember(kind, version, hidden) { mutableStateOf<List<VodItem>>(emptyList()) }
            LaunchedEffect(kind, version, hidden) { recent = runCatching { repo.items(kind, null, hidden, true, ROW_SIZE, 0) }.getOrDefault(emptyList()) }
            VodRow(stringResource(Res.string.library_sort_added_desc), recent, onOpen, null)
        }
        items(categories, key = { it.uid }) { c ->
            var row by remember(c.uid, version, hidden) { mutableStateOf<List<VodItem>>(emptyList()) }
            LaunchedEffect(c.uid, version, hidden) { row = runCatching { repo.items(kind, c, hidden, false, ROW_SIZE, 0) }.getOrDefault(emptyList()) }
            VodRow(c.name, row, onOpen) { onSeeAll(c) }
        }
    }
}

@Composable
private fun VodRow(title: String, items: List<VodItem>, onOpen: (VodItem) -> Unit, onSeeAll: (() -> Unit)?) {
    if (items.isEmpty()) return
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (onSeeAll != null) TextButton(onClick = onSeeAll) { Text(stringResource(Res.string.live_tv_ui_see_all)) }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(items, key = { it.uid }) { item -> Box(Modifier.width(112.dp)) { Poster(item) { onOpen(item) } } }
        }
    }
}

private const val ROW_SIZE = 16
