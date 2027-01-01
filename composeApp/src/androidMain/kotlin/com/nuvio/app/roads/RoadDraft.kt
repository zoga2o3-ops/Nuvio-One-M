package com.nuvio.app.roads

import org.jetbrains.compose.resources.getPluralString
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.app.hub.Hub
import com.nuvio.app.livetv.community.CommunityModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString

internal enum class DraftPage { BUILDER, TITLES, LOOK, ICONS, CAST, PREVIEW, PICKS }

/** A road map while it is being built. */
internal class RoadDraft(val model: CommunityModel, start: RoadMap, /** It is one of yours already. */ val known: Boolean) {
    private val roads get() = model.roads
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val before = start.content()
    /** A copy is worth keeping even when nothing was changed yet. */
    val changed: Boolean get() = map.size > 0 && (map.content() != before)

    var map by mutableStateOf(start.opened(0))
        private set
    var page by mutableStateOf(DraftPage.BUILDER)
    /** What a chapter without a name is called; set by the page, in the app's language. */
    var unnamed by mutableStateOf("Chapter")
    var needName by mutableStateOf(false)
        private set
    /** The franchise's own logo, for a road map copied from one of the app's. */
    val ownLogo: String? = start.logo?.takeIf { l -> RoadLogo.packId(l).isNotEmpty() || l.isNotEmpty() && start.stops.none { it.imdb == l } }

    /** Back inside the builder. False when Back should leave it. */
    fun back(): Boolean {
        if (page == DraftPage.BUILDER) return false
        if (page == DraftPage.CAST) castSaving = false
        needName = false
        page = if (page == DraftPage.ICONS) DraftPage.LOOK else DraftPage.BUILDER
        return true
    }

    fun close() = scope.cancel()

    private fun items(l: List<RoadItem>) = change(RoadOrders.settle(map.copy(items = l), roads.story))
    private fun change(m: RoadMap) {
        map = m
        findCast()
    }
    private fun say(what: org.jetbrains.compose.resources.StringResource, vararg args: Any) { scope.launch { Hub.say(getString(what, *args)) } }

    // ------------------------------------------------------------------ its orders

    /** What its own order is called when it isn't named; set by the page, in the app's language. */
    var unnamedOrder by mutableStateOf("My order")
    val order: RoadOrder get() = map.orders[map.open]
    val ordersLeft: List<OrderKind> get() = RoadOrders.left(map)
    /** How many titles at the end of Chronological nothing is known about. */
    val lost: Int by derivedStateOf { if (order.kind == OrderKind.STORY && order.auto) roads.story.unknown(map.stops).size else 0 }

    fun openOrder(at: Int) { map = map.opened(at) }
    fun addOrder(kind: OrderKind) {
        change(RoadOrders.make(map, kind, roads.story))
        if (kind == OrderKind.OWN) return
        val n = lost
        scope.launch { Hub.say(if (n == 0) getString(Res.string.hub_order_sorted) else getPluralString(Res.plurals.hub_order_sorted_except, n, n)) }
    }
    fun renameOrder(s: String) { map = RoadOrders.set(map) { it.copy(name = s) } }
    fun openFirst() { change(RoadOrders.first(map, map.open)); say(Res.string.hub_order_first_done) }
    fun removeOrder() { if (map.orders.size > 1) { change(RoadOrders.remove(map, map.open)); say(Res.string.hub_order_removed) } }

    /** The titles to choose the essentials from, and the ones chosen. */
    var pool by mutableStateOf<List<RoadItem.Stop>>(emptyList())
        private set
    var picked by mutableStateOf<Set<Int>>(emptySet())
        private set
    fun openPicks() {
        pool = RoadOrders.full(map).stops
        val now = map.all().firstOrNull { it.kind == OrderKind.SHORT }?.stops.orEmpty().mapTo(HashSet()) { it.part }
        picked = pool.filter { it.part in now }.mapTo(HashSet()) { it.uid }
        page = DraftPage.PICKS
    }
    fun pick(s: RoadItem.Stop) { picked = if (s.uid in picked) picked - s.uid else picked + s.uid }
    fun picksDone() {
        if (picked.isEmpty()) return
        val l = pool.filter { it.uid in picked }
        val at = map.orders.indexOfFirst { it.kind == OrderKind.SHORT }
        if (at < 0) change(RoadOrders.make(map, OrderKind.SHORT, roads.story, l))
        else {
            // What was chosen before stays where it was put; the rest goes to the end.
            val parts = l.mapTo(HashSet()) { it.part }
            val open = map.opened(at)
            val stay = open.items.filter { it !is RoadItem.Stop || it.part in parts }
            val has = stay.filterIsInstance<RoadItem.Stop>().mapTo(HashSet()) { it.part }
            change(open.copy(items = stay + RoadOrders.fresh(l.filter { it.part !in has })))
        }
        page = DraftPage.BUILDER
    }

    fun item(uid: Int): RoadItem? = map.items.firstOrNull { it.uid == uid }
    fun put(x: RoadItem) = items(map.items.map { if (it.uid == x.uid) x else it })
    fun move(from: Int, to: Int) {
        if (from !in map.items.indices || to !in map.items.indices) return
        // From here on it is theirs to arrange.
        if (order.kind == OrderKind.STORY && order.auto) {
            map = RoadOrders.set(map) { it.copy(auto = false) }
            say(Res.string.hub_order_yours)
        }
        items(RoadEdit.move(map.items, from, to - from))
    }
    fun remove(uid: Int) = items(map.items.filter { it.uid != uid })
    /** Takes the title off every order, not only this one. */
    fun removeEverywhere(s: RoadItem.Stop) = change(RoadOrders.drop(map, listOf(s), roads.story))
    /** Chronological goes back to sorting itself; the others are put in release order once. */
    fun sort() {
        val story = order.kind == OrderKind.STORY
        if (story) map = RoadOrders.set(map) { it.copy(auto = true) }
        items(RoadEdit.byYear(map.items))
        say(if (story) Res.string.hub_order_sorted_story else Res.string.hub_sorted_by_year)
    }

    /** Returns the new chapter. */
    fun startChapter(uid: Int): Int {
        val c = RoadItem.Chapter("")
        items(map.items.flatMap { if (it.uid == uid) listOf(c, it) else listOf(it) })
        return c.uid
    }

    // ------------------------------------------------------------------ titles

    fun has(s: RoadItem.Stop): Boolean = map.stops.any { it.isSame(s) }
    fun toggle(s: RoadItem.Stop) = addTo(listOf(s))
    fun toggleAll(c: FranchiseRepository.Collection) = addTo(c.movies)

    private fun addTo(l: List<RoadItem.Stop>) {
        val m = RoadOrders.toggle(map, l, roads.story)
        if (m.size > RoadMap.MAX_STOPS && m.size > map.size) return say(Res.string.hub_a_road_map_can_have_up_to_titles, RoadMap.MAX_STOPS)
        change(m)
        // Posters and add-ons go by the IMDb id, so it is looked up while the person carries on.
        scope.launch { identify() }
    }

    private val identifying = Mutex()
    private suspend fun identify() = identifying.withLock {
        map.all().flatMap { it.stops }.filter { it.imdb == null }.distinctBy { it.tv to it.tmdb }.chunked(6).forEach { group ->
            val found = coroutineScope { group.map { s -> async { s to roads.imdbOf(s) } }.awaitAll() }.filter { it.second != null }
            if (found.isNotEmpty()) change(map.with(map.all().map { o ->
                o.copy(items = o.items.map { x ->
                    if (x is RoadItem.Stop && x.imdb == null) found.firstOrNull { it.first.tv == x.tv && it.first.tmdb == x.tmdb }?.let { x.copy(imdb = it.second) } ?: x else x
                })
            }))
        }
    }

    /** Seasons by show, as they are looked up. */
    val seasons = mutableStateMapOf<String, List<SeasonInfo>>()
    fun seasonsOf(s: RoadItem.Stop): List<SeasonInfo>? = seasons[showKey(s)]
    suspend fun loadSeasons(s: RoadItem.Stop): Boolean {
        val l = roads.seasons(s) ?: return false
        seasons[showKey(s)] = l
        return true
    }
    private fun showKey(s: RoadItem.Stop) = "${s.tmdb ?: s.imdb}"

    fun toggleSeason(s: RoadItem.Stop, n: Int) {
        val all = seasonsOf(s) ?: return
        val now = s.seasons.ifEmpty { all.map { it.number } }
        val next = if (n in now) now - n else now + n
        if (next.isEmpty()) scope.launch { Hub.say(getString(Res.string.hub_keep_at_least_one_season)) } else put(RoadEdit.withSeasons(s, next, all))
    }

    fun perSeason(s: RoadItem.Stop) { items(RoadEdit.perSeason(map.items, s, seasonsOf(s) ?: return)) }

    // ------------------------------------------------------------------ name and look

    fun rename(s: String) { map = map.copy(name = s); if (s.isNotBlank()) needName = false }
    fun color(c: Int) { map = map.copy(accent = c) }
    fun logo(choice: String?) { map = map.copy(logo = choice) }
    fun icon(id: String) {
        map = map.copy(emblem = id)
        if (id !in ICONS) roads.icons.keep(id)
    }

    // ------------------------------------------------------------------ who the chapters introduce

    private var casts by mutableStateOf<Map<String, TitleCast>>(emptyMap())
    private var castJob: Job? = null
    private val castItems by derivedStateOf { RoadEdit.tidy(map.first, unnamed) }
    val intros: List<RoadIntro> by derivedStateOf { RoadCasting.intros(map.opened(0).copy(items = castItems).nodes(), casts, map.cast) }
    val hasCast: Boolean by derivedStateOf { intros.any { it.faces.isNotEmpty() } }
    /** The cast is being looked over on the way to saving. */
    var castSaving by mutableStateOf(false)
        private set

    private fun findCast() {
        val missing = map.nodes().filter { RoadCasting.castKey(it) !in casts }
        if (missing.isEmpty()) return
        castJob?.cancel()
        castJob = scope.launch {
            // Seasons are often changed a few at a time.
            delay(400)
            roads.casts(missing) { some -> scope.launch { casts = casts + some } }
        }
    }

    fun wantFaces() = roads.wantFaces(intros.flatMap { c -> c.faces.filter { it.who.image == null } }.groupBy({ it.node }, { it.who }).map { (n, l) -> n.copy(introduces = l) })
    fun toggleCast() { map = map.copy(cast = map.cast.copy(off = !map.cast.off)) }
    fun toggleFace(c: RoadIntro, f: RoadFace) {
        if (!f.on && c.chosen >= RoadCasting.MAX) { scope.launch { Hub.say(getString(Res.string.hub_that_chapter_has_already_take_someone_out_first, RoadCasting.MAX)) }; return }
        map = map.copy(cast = RoadCasting.toggle(map.cast, f))
    }

    // ------------------------------------------------------------------ saving

    var saving by mutableStateOf(false)
        private set
    fun tidied() = RoadOrders.tidy(map, unnamed, unnamedOrder).copy(name = map.name.trim())

    /** [onSaved] also hears whether it is a moment to ask about sharing. */
    fun save(onSaved: (RoadMap, asks: Boolean) -> Unit) {
        if (saving || map.size == 0) return
        // Splitting a season in one order and not in another can make it too long for the format.
        if (map.size > RoadMap.MAX_STOPS) return say(Res.string.hub_a_road_map_can_have_up_to_titles, RoadMap.MAX_STOPS)
        if (map.name.isBlank()) { needName = true; page = DraftPage.LOOK; return }
        saving = true
        scope.launch {
            try {
                // Whatever can't be found quickly is saved without; it is only slower to open.
                withTimeoutOrNull(6_000) { identify() }
                if (page == DraftPage.CAST) map = map.copy(castChecked = RoadCasting.checked(castItems))
                else if (!map.cast.off && map.castChecked != RoadCasting.checked(castItems)) {
                    withTimeoutOrNull(6_000) { castJob?.join() }
                    if (hasCast) { castSaving = true; page = DraftPage.CAST; return@launch }
                }
                castSaving = false
                // It may have been approved, or added to, since it was opened.
                val share = roads.roadNow(map.id)?.share ?: map.share
                val m = tidied().copy(share = share)
                val s = share?.takeIf { it.account == model.account || !model.signedIn.value }
                // A shared one is asked about when it changed; any other only the first time.
                val asks = model.canShare && if (s != null && s.status != ShareStatus.DENIED) s.sent != m.content() else !m.asked
                val saved = m.copy(asked = m.asked || model.canShare)
                roads.saveRoad(saved)
                onSaved(saved, asks)
            } finally {
                saving = false
            }
        }
    }

    /** Done with the cast without saving yet. */
    fun castOk() { map = map.copy(castChecked = RoadCasting.checked(castItems)); page = DraftPage.BUILDER }

    // Last, so that everything these read is there.
    init { findCast(); scope.launch { identify() } }

    companion object {
        val COLORS = listOf(0xFFE62429, 0xFFE0762B, 0xFFE8B71A, 0xFF2FBF71, 0xFF22C7D6, 0xFF3AA0FF, 0xFFB04BE0, 0xFFEF5DA8).map { it.toInt() }
        /** The icons that come with the app. The rest are in the icon collection. */
        val ICONS = listOf(
            "starfighter", "rocket", "ufo", "ringed-planet", "portal", "alien-skull", "robot-helmet", "mecha-mask", "time-bomb",
            "mask", "domino-mask", "high-shot", "focused-lightning", "divided-spiral", "steelwing-emblem", "gargoyle", "crossed-swords", "crown",
            "ring", "dragon-head", "unicorn", "fluffy-swirl", "sparrow", "outback-hat", "revolver", "james-bond-aperture", "magnifying-glass",
            "steering-wheel", "jerrycan", "boxing-glove", "velociraptor-tracks", "footprint", "sitting-dog", "dna1", "bubbling-flask", "pill",
            "ghost", "holy-water", "skull-crack", "chainsaw", "cracked-glass", "hearts", "popcorn", "clapperboard", "tv",
            "wizard-staff", "castle", "viking-helmet", "samurai-helmet", "ninja-mask", "spartan-helmet", "pirate-flag", "treasure-map", "wolf-howl",
            "shark-jaws", "spider-web", "werewolf", "pumpkin-lantern", "crystal-ball", "submarine", "race-car", "handcuffs", "spy",
            "gamepad", "musical-notes", "drama-masks", "sunglasses", "snowflake-1", "palm-tree", "octopus", "hourglass", "brain"
        )
        fun empty() = RoadMap(RoadMap.newId(), "", COLORS[0], ICONS[0], emptyList())
    }
}
