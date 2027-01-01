package com.nuvio.app.features.kids

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioAsyncImage
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** The parent's pages: what one kids profile can use. They open over whatever is on screen. */
object KidsSetup {
    enum class Page { MAIN, CODE, LIMIT, HOURS, RATINGS, TITLES, LIVE, TUBE, ROADS }
    internal data class Open(val profile: Int, val name: String, val page: Page = Page.MAIN, val code: String = "")

    internal val open = MutableStateFlow<Open?>(null)
    /** What has to be finished after the page is closed. */
    private val kept = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun show(profile: Int, name: String) { open.value = Open(profile, name) }

    /** Asks for a new PIN, saves it, and shows the code that works without it. */
    fun choosePin(profile: Int, name: String) = KidsGate.newPin { pin ->
        val code = KidsSeal.newCode()
        KidsProfiles.change(profile) { it.copy(on = true, pin = KidsSeal.seal(pin), recovery = KidsSeal.seal(code)) }
        open.value = Open(profile, name, Page.CODE, KidsSeal.shownCode(code))
    }

    internal fun change(profile: Int, how: (KidsRules) -> KidsRules) = KidsProfiles.change(profile) { before ->
        // What was picked comes from the profile in use.
        val from = ProfileRepository.activeProfileId
        how(before).let { if (it != before && from != profile) it.copy(from = from) else it }
    }

    internal fun flipRoad(profile: Int, road: KidsRoadChoice) {
        val was = road.id in KidsProfiles.rules(profile).roads
        change(profile) { r ->
            r.copy(roads = if (was) r.roads - road.id else r.roads + (road.id to KidsRoad(road.name, road.titles.flatMapTo(LinkedHashSet()) { it.ids })))
        }
        // One you made or added is only in your own profile, so the child gets a copy.
        val from = ProfileRepository.activeProfileId
        if (!was && from != profile) kept.launch { runCatching { KidsHost.giveRoads?.invoke(setOf(road.id), from, profile) } }
    }
}

@Composable
internal fun KidsSetupHost() {
    val open = KidsSetup.open.collectAsStateWithLifecycle().value ?: return
    val all by KidsProfiles.all.collectAsStateWithLifecycle()
    val rules = all[open.profile] ?: KidsRules()
    val back = {
        KidsSetup.open.value = when (open.page) {
            KidsSetup.Page.MAIN -> null
            // Only left with the button under it: the code isn't shown again.
            KidsSetup.Page.CODE -> open
            else -> open.copy(page = KidsSetup.Page.MAIN)
        }
    }
    PlatformBackHandler(enabled = true, onBack = back)
    val go: (KidsSetup.Page) -> Unit = { KidsSetup.open.value = open.copy(page = it) }
    Box(Modifier.fillMaxSize().background(MaterialTheme.nuvio.colors.background).clickable(enabled = false) {}) {
        when (open.page) {
            KidsSetup.Page.MAIN -> KidsMainPage(open, rules, go, back)
            KidsSetup.Page.CODE -> KidsCodePage(open.code) { go(KidsSetup.Page.MAIN) }
            KidsSetup.Page.LIMIT -> KidsLimitPage(open, rules, back)
            KidsSetup.Page.HOURS -> KidsHoursPage(open, rules, back)
            KidsSetup.Page.RATINGS -> KidsRatingsPage(open, rules, back)
            KidsSetup.Page.TITLES -> KidsTitlesPage(open, rules, back)
            KidsSetup.Page.LIVE -> KidsLivePage(open, rules, back)
            KidsSetup.Page.TUBE -> KidsTubePage(open, rules, back)
            KidsSetup.Page.ROADS -> KidsRoadsPage(open, rules, back)
        }
    }
}

@Composable
private fun KidsMainPage(open: KidsSetup.Open, rules: KidsRules, go: (KidsSetup.Page) -> Unit, onBack: () -> Unit) = KidsList(stringResource(Res.string.kids_setup_title, open.name), onBack) {
    if (rules.time.any) {
        item { KidsHeading(stringResource(Res.string.kids_today)) }
        item { KidsTodayCard(open.profile, rules.time) }
    }
    item {
        KidsGroup {
            KidsRow(stringResource(Res.string.kids_time), kidsLimitLine(rules.time), icon = Icons.Rounded.Timer, onClick = { go(KidsSetup.Page.LIMIT) }) { KidsGo() }
            KidsRow(stringResource(Res.string.kids_hours), kidsHoursLine(rules.time), line = true, icon = Icons.Rounded.Schedule, onClick = { go(KidsSetup.Page.HOURS) }) { KidsGo() }
        }
    }
    item { KidsHeading(stringResource(Res.string.kids_titles_head)) }
    item {
        KidsAgePicker(rules.ratings) { ages -> KidsSetup.change(open.profile) { it.copy(ratings = ages) } }
    }
    item {
        KidsGroup {
            val picked = (KidsAges.MOVIES + KidsAges.SHOWS).filter { it in rules.ratings }
            KidsRow(stringResource(Res.string.kids_ratings), picked.joinToString().ifEmpty { stringResource(Res.string.kids_ratings_none) }, onClick = { go(KidsSetup.Page.RATINGS) }) { KidsGo() }
            KidsRow(
                stringResource(Res.string.kids_unrated), stringResource(Res.string.kids_unrated_note), line = true,
                onClick = { KidsSetup.change(open.profile) { it.copy(hideUnrated = !it.hideUnrated) } },
            ) { KidsSwitch(rules.hideUnrated) }
            KidsRow(stringResource(Res.string.kids_titles), stringResource(Res.string.kids_titles_line), line = true, onClick = { go(KidsSetup.Page.TITLES) }) { KidsGo("${rules.titles.size}") }
        }
    }
    item { KidsHeading(stringResource(Res.string.kids_more)) }
    item {
        KidsGroup {
            if (KidsHost.channels != null) KidsRow(stringResource(Res.string.kids_live), stringResource(Res.string.kids_live_note), icon = Icons.Rounded.LiveTv, onClick = { go(KidsSetup.Page.LIVE) }) { KidsGo("${rules.live.size}") }
            if (KidsHost.searchTube != null) KidsRow("OneTube", stringResource(Res.string.kids_tube_note), line = true, icon = Icons.Rounded.PlayCircle, onClick = { go(KidsSetup.Page.TUBE) }) { KidsGo("${rules.tube.size}") }
            if (KidsHost.roads != null) KidsRow(stringResource(Res.string.kids_roads), stringResource(Res.string.kids_roads_line), line = true, icon = Icons.Rounded.Map, onClick = { go(KidsSetup.Page.ROADS) }) { KidsGo("${rules.roads.size}") }
        }
    }
    item { KidsNote(stringResource(Res.string.kids_stays_off)) }
    item { KidsNote(stringResource(Res.string.kids_setup_note)) }
    item { KidsButton(stringResource(Res.string.kids_done), main = true, onClick = onBack) }
}

@Composable
private fun KidsCodePage(code: String, onDone: () -> Unit) = KidsList(stringResource(Res.string.kids_code_title), onBack = null) {
    item { KidsNote(stringResource(Res.string.kids_recovery_note)) }
    item {
        Text(
            code,
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.nuvio.colors.surfaceCard).padding(18.dp),
            color = MaterialTheme.nuvio.colors.textPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, textAlign = TextAlign.Center,
        )
    }
    item { KidsButton(stringResource(Res.string.kids_code_done), main = true, onClick = onDone) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KidsRatingsPage(open: KidsSetup.Open, rules: KidsRules, onBack: () -> Unit) = KidsList(stringResource(Res.string.kids_ratings), onBack) {
    item { KidsNote(stringResource(Res.string.kids_ratings_note)) }
    listOf(Res.string.kids_movies to KidsAges.MOVIES, Res.string.kids_tv_shows to KidsAges.SHOWS).forEach { (head, list) ->
        item { KidsHeading(stringResource(head)) }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                list.forEach { r ->
                    KidsChip(r, r in rules.ratings) { KidsSetup.change(open.profile) { it.copy(ratings = if (r in it.ratings) it.ratings - r else it.ratings + r) } }
                }
            }
        }
    }
}

@Composable
private fun KidsTitlesPage(open: KidsSetup.Open, rules: KidsRules, onBack: () -> Unit) = KidsList(stringResource(Res.string.kids_titles), onBack) {
    if (rules.titles.isEmpty()) {
        item { KidsHeading(stringResource(Res.string.kids_titles_empty)) }
        item { KidsNote(stringResource(Res.string.kids_titles_empty_note, open.name)) }
    } else item {
        KidsGroup {
            rules.titles.keys.forEachIndexed { i, name ->
                KidsRow(name, line = i > 0, onClick = { KidsSetup.change(open.profile) { it.copy(titles = it.titles - name) } }) {
                    Text(stringResource(Res.string.kids_remove), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.nuvio.colors.textSecondary)
                }
            }
        }
    }
}

@Composable
private fun KidsLivePage(open: KidsSetup.Open, rules: KidsRules, onBack: () -> Unit) {
    val channels by remember { KidsHost.channels?.invoke() ?: flowOf(emptyList()) }.collectAsStateWithLifecycle(emptyList())
    val groups = remember(channels) { channels.groupBy { it.group } }
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<String?>(null) }
    val group = picked?.takeIf { it in groups } ?: groups.keys.firstOrNull()
    val shown = remember(groups, group, query) {
        if (query.isBlank()) groups[group].orEmpty() else channels.filter { it.name.contains(query.trim(), ignoreCase = true) }.take(200)
    }
    val other = stringResource(Res.string.kids_live_other)
    KidsList(stringResource(Res.string.kids_live_for, open.name), onBack, end = "${rules.live.size}") {
        item { NuvioInputField(query, { query = it }, stringResource(Res.string.kids_live_search)) }
        if (query.isBlank() && groups.size > 1) item {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                groups.keys.take(200).forEach { g -> KidsChip(g.ifBlank { other }, g == group) { picked = g } }
            }
        }
        if (shown.isEmpty()) item { KidsNote(stringResource(if (channels.isEmpty()) Res.string.kids_live_none else Res.string.kids_none_found)) }
        else {
            if (query.isBlank()) item(key = "all") {
                val every = shown.all { it.key in rules.live }
                KidsGroup {
                    KidsRow(stringResource(Res.string.kids_live_all, group.orEmpty().ifBlank { other }), stringResource(Res.string.kids_live_all_note), onClick = {
                        val keys = shown.mapTo(HashSet()) { it.key }
                        KidsSetup.change(open.profile) { it.copy(live = if (every) it.live - keys else it.live + keys) }
                    }) { KidsTick(every) }
                }
            }
            items(shown, key = { "c" + it.key }) { c ->
                KidsGroup {
                    KidsRow(c.name, picture = c.logo, letter = c.name, onClick = {
                        KidsSetup.change(open.profile) { it.copy(live = if (c.key in it.live) it.live - c.key else it.live + c.key) }
                    }) { KidsTick(c.key in rules.live) }
                }
            }
        }
    }
}

@Composable
private fun KidsTubePage(open: KidsSetup.Open, rules: KidsRules, onBack: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var followed by remember { mutableStateOf<List<KidsTubeChannel>?>(null) }
    var found by remember { mutableStateOf<List<KidsTubeChannel>?>(null) }
    var failed by remember { mutableStateOf(false) }
    // Picked ones stay in their place while they are switched off and on again.
    val before = remember { rules.tube }
    LaunchedEffect(Unit) {
        followed = try {
            KidsHost.followedTube?.invoke().orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }
    LaunchedEffect(query) {
        found = null
        failed = false
        if (query.isBlank()) return@LaunchedEffect
        delay(500)
        try {
            found = KidsHost.searchTube?.invoke(query.trim()).orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    val own = (before + followed.orEmpty()).let { l -> (l + rules.tube).distinctBy { it.id } }
    val shown = if (query.isBlank()) own else found
    KidsList(stringResource(Res.string.kids_tube_for, open.name), onBack, end = "${rules.tube.size}") {
        item { NuvioInputField(query, { query = it }, stringResource(Res.string.kids_tube_search)) }
        item { KidsNote(stringResource(Res.string.kids_tube_about, open.name)) }
        if (query.isBlank() && own.isNotEmpty()) item { KidsHeading(stringResource(Res.string.kids_tube_followed)) }
        when {
            failed -> item { KidsNote(stringResource(Res.string.kids_tube_failed)) }
            shown == null || (query.isBlank() && followed == null && own.isEmpty()) -> item { KidsWait() }
            shown.isEmpty() -> item { KidsNote(stringResource(if (query.isBlank()) Res.string.kids_tube_empty else Res.string.kids_none_found)) }
            else -> items(shown, key = { it.id }) { c ->
                KidsGroup {
                    KidsRow(c.name, picture = c.image, letter = c.name, round = true, onClick = {
                        KidsSetup.change(open.profile) { r -> r.copy(tube = if (r.tube.any { it.id == c.id }) r.tube.filterNot { it.id == c.id } else r.tube + c) }
                    }) { KidsTick(rules.tube.any { it.id == c.id }) }
                }
            }
        }
    }
}

private data class RoadRating(val highest: String?, val unknown: Int)

@Composable
private fun KidsRoadsPage(open: KidsSetup.Open, rules: KidsRules, onBack: () -> Unit) {
    val roads by remember { KidsHost.roads?.invoke() ?: flowOf(emptyList()) }.collectAsStateWithLifecycle(null)
    val ratings = remember { mutableStateMapOf<String, RoadRating>() }
    KidsList(stringResource(Res.string.kids_roads_for, open.name), onBack, end = "${rules.roads.size}") {
        item { KidsNote(stringResource(Res.string.kids_roads_note)) }
        val list = roads
        if (list == null) item { KidsWait() }
        else items(list, key = { it.id }) { road ->
            // Looked up while its line is on screen.
            LaunchedEffect(road.id) {
                if (road.id in ratings) return@LaunchedEffect
                val found = coroutineScope {
                    road.titles.distinctBy { it.ids }.map { t -> async { KidsRatings.find(t.tmdb?.let { "tmdb:$it" } ?: t.imdb.orEmpty(), if (t.tv) "series" else "movie", imdb = t.imdb) } }.awaitAll()
                }
                if (found.none { it.failed }) ratings[road.id] = RoadRating(KidsAges.highest(found.mapNotNull { it.rating }), found.count { it.rating == null })
            }
            val rating = ratings[road.id]
            val note = listOfNotNull(
                rating?.highest?.let { stringResource(Res.string.kids_roads_highest, it) },
                rating?.unknown?.takeIf { it > 0 }?.let { pluralStringResource(Res.plurals.kids_roads_unrated, it, it) },
            ).joinToString(", ").replaceFirstChar { it.uppercase() }
            KidsGroup {
                KidsRow(road.name, note, picture = road.image, letter = road.name, poster = true, onClick = { KidsSetup.flipRoad(open.profile, road) }) { KidsTick(road.id in rules.roads) }
            }
        }
    }
}

/** The kids part of the profile's editing page. */
@Composable
fun KidsProfileCard(profile: Int, name: String) {
    val all by KidsProfiles.all.collectAsStateWithLifecycle()
    val on = all[profile]?.on == true
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        KidsGroup {
            KidsRow(stringResource(Res.string.kids_switch), stringResource(Res.string.kids_switch_note), onClick = {
                if (on) KidsGate.pin(Res.string.kids_pin_enter, profile) { KidsProfiles.change(profile) { it.copy(on = false) } }
                else KidsSetup.choosePin(profile, name)
            }) { KidsSwitch(on) }
            if (on) {
                KidsRow(stringResource(Res.string.kids_use, name), stringResource(Res.string.kids_use_note), line = true, onClick = { KidsSetup.show(profile, name) }) { KidsGo() }
                KidsRow(stringResource(Res.string.kids_pin), stringResource(Res.string.kids_pin_note), line = true, onClick = {
                    KidsGate.pin(Res.string.kids_pin_enter, profile) { KidsSetup.choosePin(profile, name) }
                }) { KidsGo(stringResource(Res.string.kids_pin_change)) }
            }
        }
        if (!on) KidsNote(stringResource(Res.string.kids_turn_on_note))
    }
}

// ---------------------------------------------------------------- parts

@Composable
internal fun KidsList(title: String, onBack: (() -> Unit)?, end: String = "", content: LazyListScope.() -> Unit) = NuvioScreen {
    stickyHeader {
        NuvioScreenHeader(title = title, onBack = onBack, actions = {
            if (end.isNotEmpty()) Text(end, Modifier.padding(end = 6.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.nuvio.colors.textSecondary)
        })
    }
    content()
}

@Composable
internal fun KidsHeading(text: String) =
    Text(text, Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.nuvio.colors.textPrimary)

@Composable
internal fun KidsNote(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.nuvio.colors.textSecondary)

@Composable
private fun KidsWait() = Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = MaterialTheme.nuvio.colors.accent) }

@Composable
internal fun KidsGroup(content: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.nuvio.colors.surfaceCard)) { content() }

@Composable
internal fun KidsRow(
    title: String, note: String = "", line: Boolean = false, icon: ImageVector? = null,
    picture: String? = null, letter: String? = null, round: Boolean = false, poster: Boolean = false,
    onClick: () -> Unit, end: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.nuvio.colors
    if (line) HorizontalDivider(color = colors.borderSubtle)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(13.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(22.dp), tint = colors.textSecondary)
        if (letter != null) {
            val shape: Shape = if (round) CircleShape else RoundedCornerShape(if (poster) 8.dp else 12.dp)
            Box(Modifier.size(if (poster) 42.dp else 44.dp, if (poster) 63.dp else 44.dp).clip(shape).background(colors.surfaceElevated), contentAlignment = Alignment.Center) {
                if (picture.isNullOrBlank()) Text(letter.trim().take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = colors.textSecondary)
                else NuvioAsyncImage(picture, "", Modifier.fillMaxSize().padding(if (round || poster) 0.dp else 5.dp), if (round || poster) ContentScale.Crop else ContentScale.Fit)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        end()
    }
}

@Composable
private fun KidsGo(value: String = "") = Row(verticalAlignment = Alignment.CenterVertically) {
    val muted = MaterialTheme.nuvio.colors.textSecondary
    if (value.isNotEmpty()) Text(value, style = MaterialTheme.typography.bodyMedium, color = muted)
    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(24.dp), tint = muted)
}

@Composable
internal fun KidsSwitch(on: Boolean) {
    val colors = MaterialTheme.nuvio.colors
    Switch(
        on, onCheckedChange = null,
        colors = SwitchDefaults.colors(checkedThumbColor = colors.onAccent, checkedTrackColor = colors.accent, uncheckedThumbColor = colors.textMuted, uncheckedTrackColor = colors.borderDefault),
    )
}

@Composable
private fun KidsTick(on: Boolean) {
    val colors = MaterialTheme.nuvio.colors
    Box(
        Modifier.size(26.dp).clip(CircleShape).then(if (on) Modifier.background(colors.accent) else Modifier.border(2.dp, colors.textMuted, CircleShape)).semantics { selected = on },
        contentAlignment = Alignment.Center,
    ) { if (on) Icon(Icons.Rounded.Check, null, Modifier.size(17.dp), tint = colors.onAccent) }
}

@Composable
internal fun KidsChip(text: String, on: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.nuvio.colors
    Box(
        Modifier.heightIn(min = 44.dp).clip(CircleShape).background(if (on) colors.accent else colors.surfaceCard)
            .clickable(role = Role.Button, onClick = onClick).semantics { selected = on }.padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = if (on) colors.onAccent else colors.textPrimary, maxLines = 1) }
}

@Composable
private fun KidsAgePicker(ratings: Set<String>, onPick: (Set<String>) -> Unit) {
    val colors = MaterialTheme.nuvio.colors
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(colors.surfaceCard).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(Res.string.kids_age_little to KidsAges.LITTLE, Res.string.kids_age_kids to KidsAges.KIDS, Res.string.kids_age_teens to KidsAges.TEENS).forEach { (name, ages) ->
            val on = ratings == ages
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(if (on) colors.accent else Color.Transparent)
                    .clickable(role = Role.RadioButton) { onPick(ages) }.semantics { selected = on }.padding(6.dp),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(name), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = if (on) colors.onAccent else colors.textSecondary, textAlign = TextAlign.Center) }
        }
    }
}
