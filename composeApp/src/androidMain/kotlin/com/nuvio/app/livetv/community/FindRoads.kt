package com.nuvio.app.livetv.community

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.hub.*
import com.nuvio.app.roads.RoadLanguage
import com.nuvio.app.roads.RoadNames
import com.nuvio.app.roads.SharedCard
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

// ------------------------------------------------------------------ words

private fun RoadSort.label(): StringResource = when (this) {
    RoadSort.POPULAR -> Res.string.hub_popular
    RoadSort.NEWEST -> Res.string.hub_newest
    RoadSort.LIKED -> Res.string.community_liked_most
    RoadSort.NAME -> Res.string.community_a_to_z
}

private fun RoadGenre.label(): StringResource = when (this) {
    RoadGenre.ACTION -> Res.string.community_genre_action
    RoadGenre.ADVENTURE -> Res.string.community_genre_adventure
    RoadGenre.ANIMATION -> Res.string.community_genre_animation
    RoadGenre.COMEDY -> Res.string.community_genre_comedy
    RoadGenre.CRIME -> Res.string.community_genre_crime
    RoadGenre.DOCUMENTARY -> Res.string.community_genre_documentary
    RoadGenre.DRAMA -> Res.string.community_genre_drama
    RoadGenre.FAMILY -> Res.string.community_genre_family
    RoadGenre.FANTASY -> Res.string.community_genre_fantasy
    RoadGenre.HISTORY -> Res.string.community_genre_history
    RoadGenre.HORROR -> Res.string.community_genre_horror
    RoadGenre.MUSIC -> Res.string.community_genre_music
    RoadGenre.MYSTERY -> Res.string.community_genre_mystery
    RoadGenre.ROMANCE -> Res.string.community_genre_romance
    RoadGenre.SCIFI -> Res.string.community_genre_scifi
    RoadGenre.SPORTS -> Res.string.community_genre_sports
    RoadGenre.SUPERHERO -> Res.string.community_genre_superhero
    RoadGenre.THRILLER -> Res.string.community_genre_thriller
    RoadGenre.WAR -> Res.string.community_genre_war
    RoadGenre.WESTERN -> Res.string.community_genre_western
}

@Composable
private fun choiceWords(choice: Any): String = when (choice) {
    is RoadGenre -> stringResource(choice.label())
    RoadKind.MOVIES -> stringResource(Res.string.community_kind_movies)
    RoadKind.SHOWS -> stringResource(Res.string.community_kind_shows)
    RoadKind.BOTH -> stringResource(Res.string.community_kind_both)
    RoadSize.SHORT -> stringResource(Res.string.community_size_short, RoadSize.SHORT.to)
    RoadSize.MEDIUM -> stringResource(Res.string.community_size_medium, RoadSize.MEDIUM.from, RoadSize.MEDIUM.to)
    RoadSize.LONG -> stringResource(Res.string.community_size_long, RoadSize.LONG.from)
    is String -> RoadLanguage.ownName(choice)
    else -> stringResource(Res.string.community_not_added)
}

// ------------------------------------------------------------------ the page

/** What people look for most, one tap away while nothing is picked. */
private val QUICK = listOf(RoadGenre.SUPERHERO, RoadGenre.FAMILY, RoadGenre.HORROR, RoadGenre.SCIFI, RoadGenre.SPORTS)

/** Every shared road map, with a search and filters above them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FindRoads(
    finder: RoadFinder, added: Set<String>, names: RoadNames, loading: Boolean, reload: () -> Unit, spots: List<SharedCard>, spotlight: @Composable () -> Unit,
    card: @Composable (Modifier, SharedCard, RoadHit?) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    var filters by rememberSaveable { mutableStateOf(RoadFilters()) }
    var sort by rememberSaveable { mutableStateOf(RoadSort.POPULAR) }
    var sheet by rememberSaveable { mutableStateOf(false) }
    val search = remember(finder, query, filters, sort, added, names) { RoadSearch(finder, query, filters, sort, added, names) }
    val picked = filters.picked
    val plain = query.isBlank() && picked.isEmpty()
    val state = rememberLazyListState()
    // Something else is looked for: from the top again. Coming back to the page isn't.
    val asked = Triple(query, filters, sort)
    var answered by remember { mutableStateOf(asked) }
    LaunchedEffect(asked) { if (answered != asked) { answered = asked; state.scrollToItem(0) } }
    var pulled by remember { mutableStateOf(false) }
    LaunchedEffect(loading) { if (!loading) pulled = false }
    val columns = hubAcross(180, 2)
    PullToRefreshBox(pulled && loading, { pulled = true; reload() }, Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(bottom = hubEnd().calculateBottomPadding()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item("find") {
                Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    HubSearch(query, stringResource(Res.string.community_search_hint), Modifier.padding(horizontal = 16.dp)) { query = it.take(80) }
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FindChip(stringResource(Res.string.community_filters), Icons.Rounded.Tune, badge = picked.size) { sheet = true }
                        FindChip(stringResource(sort.label()), Icons.Rounded.SwapVert) { sort = RoadSort.entries[(sort.ordinal + 1) % RoadSort.entries.size] }
                        picked.forEach { c -> FindChip(choiceWords(c), Icons.Rounded.Close, on = true, after = true) { filters = filters.flip(c) } }
                        if (picked.isEmpty()) QUICK.filter { it in finder.genres }.forEach { g -> FindChip(choiceWords(g)) { filters = filters.flip(g) } }
                    }
                }
            }
            if (plain && spots.isNotEmpty()) item("spot") { spotlight() }
            if (search.cards.isEmpty()) item("none") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HubText(stringResource(Res.string.community_found_none), size = 18, weight = FontWeight.Bold)
                    HubText(stringResource(if (query.isBlank()) Res.string.community_found_none_filters else Res.string.community_found_none_search), size = 14, color = Hub.muted)
                    if (picked.isNotEmpty()) {
                        if (query.isNotBlank()) HubText(stringResource(Res.string.community_found_still_on), size = 14, color = Hub.muted)
                        HubButton(stringResource(Res.string.community_clear_filters), Modifier.padding(top = 8.dp)) { filters = RoadFilters() }
                    }
                }
            } else item("heading") {
                HubText(if (plain) stringResource(Res.string.hub_all_road_maps) else pluralStringResource(Res.plurals.community_n_maps, search.cards.size, search.cards.size), Modifier.padding(horizontal = 16.dp), 17, FontWeight.Bold)
            }
            items(search.cards.chunked(columns), key = { it.first().id }) { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { card(Modifier.weight(1f), it, if (query.isBlank()) null else search.hit(it.id)) }
                    repeat(columns - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    }
    if (sheet) FilterSheet(finder, search, { filters = it }) { sheet = false }
}

/** Under a road map that was found by something other than its name. */
@Composable
internal fun WhyFound(hit: RoadHit?) {
    if (hit == null || hit.rank == 0) return
    Column(Modifier.padding(top = 8.dp, start = 2.dp)) {
        HubText(if (hit.title != null) stringResource(Res.string.community_has, hit.title) else stringResource(Res.string.community_made_by, hit.by.orEmpty()), size = 13, maxLines = 2)
        if (hit.more > 0) HubText(stringResource(Res.string.community_has_more, hit.more), size = 12, color = Hub.muted)
    }
}

@Composable
private fun FindChip(text: String, icon: ImageVector? = null, on: Boolean = false, after: Boolean = false, badge: Int = 0, onClick: () -> Unit) = Row(
    Modifier.clip(CircleShape).background(if (on) Hub.text else Hub.card).clickable(role = Role.Button, onClick = onClick).heightIn(min = 44.dp).padding(horizontal = 14.dp),
    horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically
) {
    val color = if (on) Hub.page else Hub.text
    if (icon != null && !after) HubIcon(icon, color, 18.dp)
    HubText(text, size = 14, weight = FontWeight.SemiBold, color = color, maxLines = 1)
    if (icon != null && after) HubIcon(icon, color, 16.dp)
    if (badge > 0) Box(Modifier.size(20.dp).background(Hub.accent, CircleShape), contentAlignment = Alignment.Center) { HubText(numberText(badge), size = 12, weight = FontWeight.Bold, color = Hub.onAccent) }
}

// ------------------------------------------------------------------ the filters

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterSheet(finder: RoadFinder, search: RoadSearch, onFilter: (RoadFilters) -> Unit, onClose: () -> Unit) {
    val now = search.filters
    val n = search.cards.size
    HubSheet(stringResource(Res.string.community_filters), onClose, footer = {
        if (now.picked.isNotEmpty()) HubButton(stringResource(Res.string.community_clear_all), Modifier.weight(1f)) { onFilter(RoadFilters()) }
        HubButton(if (n == 0) stringResource(Res.string.community_found_none) else pluralStringResource(Res.plurals.community_show_maps, n, n), Modifier.weight(1.4f), primary = true) { close(onClose) }
    }) {
        listOf(
            Res.string.community_filter_genre to finder.genres, Res.string.community_filter_kind to finder.kinds,
            Res.string.community_filter_length to finder.sizes, Res.string.community_filter_language to finder.languages
        ).forEach { (name, choices) ->
            if (choices.isEmpty()) return@forEach
            HubText(stringResource(name), Modifier.padding(top = 4.dp), 14, FontWeight.SemiBold, color = Hub.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                choices.forEach { c ->
                    val on = c in now.picked
                    val count = remember(search, c) { search.count(c) }
                    val color = if (on) Hub.page else Hub.text
                    Row(
                        Modifier.clip(CircleShape).background(if (on) Hub.text else Hub.card).then(if (on) Modifier else Modifier.border(1.dp, Hub.line, CircleShape))
                            .selectable(on, enabled = on || count > 0, role = Role.Checkbox) { onFilter(now.flip(c)) }.alpha(if (on || count > 0) 1f else .4f).heightIn(min = 44.dp).padding(horizontal = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically
                    ) {
                        HubText(choiceWords(c), size = 14, weight = FontWeight.SemiBold, color = color)
                        HubText(numberText(count), size = 13, color = color.copy(alpha = .65f))
                    }
                }
            }
        }
        HubGroup(Modifier.padding(top = 4.dp), inSheet = true) { HubSwitchItem(stringResource(Res.string.community_hide_added), now.hideAdded) { onFilter(now.flip(RoadFilters.NotAdded)) } }
    }
}
