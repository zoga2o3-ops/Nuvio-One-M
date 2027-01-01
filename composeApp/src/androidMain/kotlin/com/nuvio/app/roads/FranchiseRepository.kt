package com.nuvio.app.roads

import kotlinx.coroutines.flow.collectLatest
import android.content.Context
import android.util.Log
import com.nuvio.app.core.network.SharedOkHttpClient
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.buildTmdbUrl
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import java.util.concurrent.ConcurrentHashMap
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What this profile chose on its road maps. */
@Immutable
data class FranchiseChoices(
    /** Only hidden franchises are kept, so new ones show up by themselves. */
    val hidden: Set<String> = emptySet(),
    /** Newly added franchises this profile has already opened. */
    val opened: Set<String> = emptySet(),
    val routes: Map<String, String> = emptyMap(),
    /** The row on Home is switched off, in Add-ons. */
    val off: Boolean = false
) {
    fun encode(): String = JSONObject().apply { if (off) put("off", true) }.put("hidden", JSONArray(hidden)).put("opened", JSONArray(opened))
        .put("routes", JSONObject(routes)).toString()

    companion object {
        fun decode(json: String?): FranchiseChoices = runCatching {
            val o = JSONObject(json ?: return FranchiseChoices())
            fun set(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).mapTo(LinkedHashSet()) { a.getString(it) } }.orEmpty()
            fun map(k: String) = o.optJSONObject(k)?.let { m -> m.keys().asSequence().associateWith { m.getString(it) } }.orEmpty()
            FranchiseChoices(set("hidden"), set("opened"), map("routes"), o.optBoolean("off"))
        }.getOrDefault(FranchiseChoices())
    }
}

/** Everything the road maps are drawn from. */
@Immutable
data class FranchiseState(
    val packs: List<FranchisePack>,
    val choices: FranchiseChoices,
    val watched: WatchedSnapshot,
    val counts: Map<Int, Map<Int, Int>>,
    val added: Set<String>,
    /** When the saved packs were last current, set while GitHub can't be reached. */
    val offlineSince: Long?
) {
    fun pack(id: String): FranchisePack? = packs.firstOrNull { it.id == id }
    fun route(pack: FranchisePack): FranchiseRoute = pack.route(choices.routes[pack.id])
    fun stops(pack: FranchisePack, route: FranchiseRoute = route(pack)): List<FranchiseStop> =
        pack.nodesOf(route).map { FranchiseProgress.resolve(it, watched, it.tmdb?.let(counts::get)) }

    /** Your own road maps and the ones you added. */
    val own: List<FranchisePack> get() = packs.filter { it.origin != RoadOrigin.APP }

    fun isNew(pack: FranchisePack): Boolean = pack.id in added && pack.id !in choices.opened

    fun cover(p: FranchisePack): FranchiseCover {
        val route = route(p)
        val stops = stops(p, route)
        return FranchiseCover(p, route, stops, stops.count { it.isWatched }, isNew(p))
    }

    /** Franchises on Home: the ones under way first, then your own, then newly added ones, then by popularity. */
    fun covers(): List<FranchiseCover> = packs.filter { it.id !in choices.hidden }.map(::cover).sortedWith(
        compareByDescending<FranchiseCover> { it.underWay }.thenByDescending { it.pack.origin != RoadOrigin.APP }.thenByDescending { it.isNew }
    )
}

@Immutable
data class FranchiseCover(
    val pack: FranchisePack, val route: FranchiseRoute, val stops: List<FranchiseStop>, val watched: Int, val isNew: Boolean
) {
    val underWay: Boolean = watched < stops.size && (watched > 0 || stops.any { it.status == StopStatus.IN_PROGRESS })
    val nextUp: FranchiseStop? = FranchiseProgress.nextUp(stops)
    val share: Float get() = watched.toFloat() / stops.size
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class FranchiseRepository private constructor(context: Context) {
    private val context = context.applicationContext
    val icons = RoadIcons(this.context)
    val share = RoadShareService()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dir = File(this.context.filesDir, "franchises")
    private val store = FranchisePackStore(dir, { this.context.assets.open("franchises/$it") }, SharedOkHttpClient.base)

    private val loaded = MutableStateFlow<FranchisePackStore.Loaded?>(null)
    private val updateFailed = MutableStateFlow(false)

    /** Where titles go in their stories, from the app's own road maps. */
    @Volatile private var stories: Pair<List<FranchisePack>, RoadStory>? = null
    internal val story: RoadStory
        get() {
            val packs = loaded.value?.packs.orEmpty()
            return stories?.takeIf { it.first === packs }?.second ?: RoadStory(packs).also { stories = packs to it }
        }

    // ------------------------------------------------------------------ this profile

    private val profile: Flow<Int> = ProfileRepository.state.map { it.activeProfile?.profileIndex ?: 1 }.distinctUntilChanged()
    private fun choiceStore(profile: Int) = context.getSharedPreferences("franchise_roadmaps_$profile", Context.MODE_PRIVATE)
    /** Goes up with every change, so whoever reads them reads them again. */
    private val written = MutableStateFlow(0)
    private val writing = Mutex()

    private fun saved(key: String): Flow<String?> = combine(profile, written) { p, _ -> choiceStore(p).getString(key, null) }
        .distinctUntilChanged().flowOn(Dispatchers.IO)

    /** Changes one of this profile's lists or settings, one change at a time. */
    private suspend fun write(key: String, change: (String?) -> String) = withContext(Dispatchers.IO + NonCancellable) {
        val prefs = choiceStore(ProfileRepository.activeProfileId)
        writing.withLock { prefs.edit().putString(key, change(prefs.getString(key, null))).commit() }
        written.update { it + 1 }
    }

    private val choices: Flow<FranchiseChoices> = saved(CHOICES).map(FranchiseChoices::decode).distinctUntilChanged()

    /** Whether the row is on Home, for this profile. */
    val onHome: Flow<Boolean> = choices.map { !it.off }.distinctUntilChanged()
    fun setOnHome(on: Boolean) = choose { it.copy(off = !on) }

    private fun choose(change: (FranchiseChoices) -> FranchiseChoices) {
        scope.launch { write(CHOICES) { change(FranchiseChoices.decode(it)).encode() } }
    }

    fun setHidden(ids: Set<String>) = choose { it.copy(hidden = ids) }
    fun chooseRoute(pack: String, route: String) = choose { it.copy(routes = it.routes + (pack to route)) }
    fun markOpened(pack: String) {
        if (loaded.value?.added?.contains(pack) == true) choose { it.copy(opened = it.opened + pack) }
    }

    // ------------------------------------------------------------------ road maps people made

    /** The road maps this profile made, newest first. */
    val mine: Flow<List<RoadMap>> = roads(MINE, RoadMap::fromJson)
    /** The ones it added from the community. */
    val addedRoads: Flow<List<AddedRoad>> = roads(ADDED, AddedRoad::fromJson)
    /** The name others see on what this profile shares; empty = anonymous. */
    val makerName: Flow<String> = saved(MAKER).map { it.orEmpty() }

    private fun <T> roads(key: String, read: (JSONObject) -> T?): Flow<List<T>> = saved(key).map { json -> list(json, read) }.flowOn(Dispatchers.Default)

    private fun <T> list(json: String?, read: (JSONObject) -> T?): List<T> = runCatching {
        val a = JSONArray(json ?: return emptyList())
        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(read) }
    }.getOrDefault(emptyList())

    private suspend fun changeMine(change: (List<RoadMap>) -> List<RoadMap>) =
        write(MINE) { JSONArray(change(list(it, RoadMap::fromJson)).map { m -> m.toJson() }).toString() }

    /** Saves a new road map in front of the others, or a changed one in its place. */
    suspend fun saveRoad(map: RoadMap) {
        changeMine { l ->
            val old = l.firstOrNull { it.id == map.id }
            val new = map.copy(changed = RoadSync.after(old), keptBy = old?.keptBy)
            if (old != null) l.map { if (it.id == map.id) new else it } else listOf(new) + l
        }
        syncSoon()
    }

    suspend fun deleteRoad(id: String) {
        both(ProfileRepository.activeProfileId) { l, gone ->
            val m = l.firstOrNull { it.id == id }
            l.filterNot { it.id == id } to if (m?.keptBy == null) gone else gone + RoadGone(id, m.keptBy, RoadSync.after(m))
        }
        syncSoon()
    }

    suspend fun setShare(id: String, share: RoadShare?) {
        changeMine { l -> l.map { if (it.id == id) it.copy(share = share, changed = RoadSync.after(it)) else it } }
        syncSoon()
    }

    // ------------------------------------------------------------------ the same road maps on every device

    /** Changes [profile]'s own road maps and its list of deleted ones together. */
    private suspend fun both(profile: Int, change: (List<RoadMap>, List<RoadGone>) -> Pair<List<RoadMap>, List<RoadGone>>) = withContext(Dispatchers.IO + NonCancellable) {
        val prefs = choiceStore(profile)
        writing.withLock {
            val (l, gone) = change(list(prefs.getString(MINE, null), RoadMap::fromJson), RoadSync.gone(prefs.getString(GONE, null)))
            prefs.edit().putString(MINE, JSONArray(l.map { it.toJson() }).toString()).putString(GONE, RoadSync.gone(gone)).commit()
        }
        written.update { it + 1 }
    }

    private val syncLock = Mutex()
    /** Whether the account has this profile's road maps, as of the last try. */
    private val _synced = MutableStateFlow(false)
    val synced: StateFlow<Boolean> = _synced
    fun syncSoon() { scope.launch { syncRoads() } }

    /** Makes this profile's road maps the same here and on the account. The newest version of each one wins. */
    suspend fun syncRoads() = syncLock.withLock {
        val me = share.account
        if (me == null || !share.canShare) {
            _synced.value = false
            return@withLock
        }
        val profile = ProfileRepository.activeProfileId
        try {
            val there = share.kept(profile)
            var plan: RoadSync.Plan? = null
            both(profile) { l, gone -> RoadSync.plan(l, gone, there, me).also { plan = it }.let { it.maps to it.gone } }
            val todo = plan ?: return@withLock
            for (g in todo.gone) {
                if (g.account != me) continue
                share.keep(profile, g.id, g.at, null)
                both(profile) { l, gone -> l to gone.filterNot { it.id == g.id } }
            }
            for (m in todo.send) {
                val at = try {
                    share.keep(profile, m.id, m.changed, m.forAccount())
                } catch (e: RoadShareException) {
                    // One that is too large, or that changed somewhere else just now, doesn't hold up the others.
                    if (e.code in setOf(400, 409, 413)) continue else throw e
                }
                both(profile) { l, gone ->
                    // Changed again in the meantime: that version goes next time.
                    l.map { x -> if (x.id != m.id) x else if (x.changed == m.changed) x.copy(changed = at, keptBy = me) else x.copy(keptBy = me) } to gone
                }
            }
            _synced.value = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _synced.value = false
            Log.w(TAG, "Road maps not synced: ${(e as? RoadShareException)?.code ?: e.javaClass.simpleName}")
        }
    }

    /** Brings the shared ones up to date with what the server says. One it no longer has isn't shared anymore. */
    suspend fun updateShares(account: String, now: Map<String, RoadShare>) = changeMine { l ->
        l.map { m ->
            val s = m.share?.takeIf { it.account == account } ?: return@map m
            m.copy(share = now[s.id]?.copy(account = s.account, sent = s.sent))
        }
    }

    suspend fun addRoad(road: AddedRoad) = changeAdded { l -> if (l.any { it.id == road.id }) l.map { if (it.id == road.id) road else it } else listOf(road) + l }
    suspend fun removeRoad(id: String) = changeAdded { l -> l.filterNot { it.id == id } }
    private suspend fun changeAdded(change: (List<AddedRoad>) -> List<AddedRoad>) =
        write(ADDED) { JSONArray(change(list(it, AddedRoad::fromJson)).map { m -> m.toJson() }).toString() }

    suspend fun roadNow(id: String): RoadMap? = mine.first().firstOrNull { it.id == id }

    suspend fun setMakerName(name: String) = write(MAKER) { name }

    /** What this profile has watched. */
    private val watched: Flow<WatchedSnapshot?> = profile.flatMapLatest {
        WatchedRepository.ensureLoaded()
        WatchProgressRepository.ensureLoaded()
        combine(WatchedRepository.uiState, WatchProgressRepository.uiState) { w, p -> w to p }.debounce(150).conflate().map { (w, p) ->
            val (finished, started) = p.entries.filter { it.isEffectivelyCompleted || it.progressFraction > 0.01f }.partition { it.isEffectivelyCompleted }
            val episodes = HashMap<String, MutableSet<Pair<Int, Int>>>()
            val movies = HashSet<String>()
            val shows = HashSet<String>()
            w.items.forEach { x ->
                val s = x.season
                val e = x.episode
                val id = x.id.lowercase()
                if (s != null && e != null) episodes.getOrPut(id) { HashSet() } += s to e
                else if (x.type.lowercase() == "movie") movies += id
                else if (WatchedRepository.isFullyWatchedSeries(x.id, x.type)) shows += id
            }
            fun episodesOf(list: List<WatchProgressEntry>, into: MutableMap<String, MutableSet<Pair<Int, Int>>>) = list.forEach { x ->
                val s = x.seasonNumber
                val e = x.episodeNumber
                if (s != null && e != null) into.getOrPut(x.parentMetaId.lowercase()) { HashSet() } += s to e
            }
            episodesOf(finished, episodes)
            finished.filter { !it.isEpisode }.mapTo(movies) { it.parentMetaId.lowercase() }
            WatchedSnapshot(
                movies = movies,
                startedMovies = started.filter { !it.isEpisode }.associate { it.parentMetaId.lowercase() to it.progressFraction },
                episodes = episodes,
                startedEpisodes = HashMap<String, MutableSet<Pair<Int, Int>>>().also { episodesOf(started, it) },
                shows = shows
            )
        }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    // ------------------------------------------------------------------ episode counts, faces

    private val countsFile = File(dir, "episode_counts.json")
    private val facesFile = File(dir, "faces.json")

    /** TMDB show id -> episodes per season. */
    private val counts = MutableStateFlow<Map<Int, Map<Int, Int>>>(emptyMap())
    private val countsAt = ConcurrentHashMap<Int, Long>()

    private val _faces = MutableStateFlow<Map<String, String>>(emptyMap())
    /** An actor's portrait on TMDB by [faceKey]; blank when TMDB has none. */
    val faces: StateFlow<Map<String, String>> = _faces

    private val _names = MutableStateFlow(RoadNames())
    val names: StateFlow<RoadNames> = _names

    private val ownPacks: Flow<List<FranchisePack>> = combine(mine, addedRoads) { m, a -> m.mapNotNull { it.pack() } + a.mapNotNull { it.pack() } }
        .distinctUntilChanged()

    /** Every road map, with its titles called what they are in the viewer's language. */
    private val shownPacks = combine(loaded, ownPacks, names) { l, own, n -> l to (own + l?.packs.orEmpty()).map(n::of) }.flowOn(Dispatchers.Default)

    /** Every road map, also those a kids profile may not see. Null until they are read. */
    val everyPack: Flow<List<FranchisePack>?> = shownPacks.map { (l, packs) -> packs.takeIf { l != null } }

    /** Gives the profile [to] the road maps of [ids] that only [from] has. */
    suspend fun giveRoads(ids: Set<String>, from: Int, to: Int) = withContext(Dispatchers.IO + NonCancellable) {
        val source = choiceStore(from)
        val target = choiceStore(to)
        val given = list(source.getString(MINE, null), RoadMap::fromJson).filter { it.id in ids }.map { m -> m.copy(share = null) }
        val added = list(source.getString(ADDED, null), AddedRoad::fromJson).filter { it.id in ids }
        writing.withLock {
            val mine = list(target.getString(MINE, null), RoadMap::fromJson)
            val had = list(target.getString(ADDED, null), AddedRoad::fromJson)
            target.edit()
                .putString(MINE, JSONArray((mine.filterNot { m -> given.any { it.id == m.id } } + given).map { it.toJson() }).toString())
                .putString(ADDED, JSONArray((had.filterNot { m -> added.any { it.id == m.id } } + added).map { it.toJson() }).toString())
                .commit()
        }
        written.update { it + 1 }
    }

    val state: StateFlow<FranchiseState?> = combine(
        combine(shownPacks, updateFailed, com.nuvio.app.features.kids.KidsProfiles.active) { (l, packs), failed, kids ->
            Triple(l, failed, if (kids.on) packs.filter { it.id in kids.roads } else packs)
        },
        choices, watched, counts
    ) { (l, failed, packs), choice, seen, count ->
        if (l == null || seen == null) null
        else FranchiseState(packs, choice, seen, count, l.added, l.currentAt.takeIf { failed })
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    val covers: StateFlow<List<FranchiseCover>?> = state.map { it?.covers() }.distinctUntilChanged()
        .flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        scope.launch {
            readSaved()
            runCatching { loaded.value = store.load() }.onFailure { Log.e(TAG, "Packs could not be read", it) }
            launch { state.collect { s -> if (s != null) { wantHomeNames(s); fetchCounts(s) } } }
            launch {
                combine(share.signedIn, profile) { on, p -> on to p }.distinctUntilChanged().collectLatest { (on, _) ->
                    if (!on) return@collectLatest
                    delay(5_000)
                    syncRoads()
                }
            }
            keepCurrent()
        }
    }

    /** Checks GitHub once a day. */
    private suspend fun keepCurrent() {
        delay(60_000)
        while (true) {
            if (System.currentTimeMillis() - store.checkedAt() !in 0 until UPDATE_EVERY_MS) {
                try {
                    val changed = store.update()
                    updateFailed.value = false
                    if (changed) loaded.value = store.load()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Packs not updated, using the saved copy: ${e.message}")
                    updateFailed.value = true
                    // Packs that did arrive are kept.
                    runCatching { loaded.value = store.load() }
                }
            }
            delay(60 * 60_000L)
            syncRoads()
        }
    }

    private fun readSaved() {
        runCatching {
            val o = JSONObject(countsFile.readText())
            counts.value = o.keys().asSequence().associate { show ->
                val e = o.getJSONObject(show)
                countsAt[show.toInt()] = e.getLong("at")
                val s = e.getJSONObject("seasons")
                show.toInt() to s.keys().asSequence().associate { it.toInt() to s.getInt(it) }
            }
        }
        runCatching {
            val o = JSONObject(facesFile.readText())
            _faces.value = o.keys().asSequence().associateWith(o::getString)
        }
    }

    /** Episode counts, only for shows this profile has started: nothing else needs them. */
    private suspend fun fetchCounts(s: FranchiseState) {
        val cutoff = System.currentTimeMillis() - COUNTS_KEPT_MS
        val shows = s.packs.asSequence().flatMap { p -> p.nodes + listOfNotNull(p.finale?.node) }
            .filter { FranchiseProgress.needsEpisodeCounts(it, s.watched) }
            .mapNotNull { it.tmdb }.distinct().filter { (countsAt[it] ?: 0L) < cutoff }.toList()
        var changed = false
        for (show in shows) {
            // Tried once per app start at most, found or not.
            countsAt[show] = System.currentTimeMillis()
            val seasons = attempt { tmdb("tv/$show").seasons() }?.associate { it.first to it.second } ?: continue
            counts.update { it + (show to seasons) }
            changed = true
        }
        if (changed) runCatching {
            replace(countsFile, JSONObject().apply {
                counts.value.forEach { (show, seasons) ->
                    put("$show", JSONObject().put("at", countsAt[show] ?: 0L)
                        .put("seasons", JSONObject(seasons.mapKeys { it.key.toString() })))
                }
            }.toString())
        }
    }

    private val facesLock = Mutex()
    private val facesTried = ConcurrentHashMap.newKeySet<String>()

    /** Finds portraits for the characters these stops introduce. */
    fun wantFaces(nodes: List<FranchiseNode>) {
        scope.launch {
            facesLock.withLock {
                var changed = false
                for (n in nodes) {
                    val id = n.tmdb ?: continue
                    val wanted = n.introduces.filter { it.image == null && it.actor.isNotBlank() }.map { faceKey(it.actor) }
                    if (wanted.all { it in _faces.value } || !facesTried.add("${n.contentType}:$id")) continue
                    val cast = attempt {
                        tmdb(if (n.tv) "tv/$id/aggregate_credits" else "movie/$id/credits").list("cast").map { listOf(it.text("name"), it.text("original_name")) to it.text("profile_path") }
                    } ?: continue
                    val byName = cast.flatMap { (names, path) -> names.filterNotNull().map { faceKey(it) to path.orEmpty() } }
                        .filter { it.second.isNotEmpty() }.toMap()
                    _faces.update { known -> known + wanted.filter { known[it].isNullOrEmpty() }.associateWith { byName[it].orEmpty() } }
                    changed = true
                }
                if (changed) runCatching {
                    // Names without a portrait are looked up again next time.
                    replace(facesFile, JSONObject(_faces.value.filterValues { it.isNotEmpty() }).toString())
                }
            }
        }
    }

    // ------------------------------------------------------------------ who a road map somebody made introduces

    private val castFile = File(dir, "casts.json")
    private val castLock = Mutex()
    /** Main casts by movie, show ("t:1") or season ("t:1:2"), with when they were looked up. Null until read from this phone. */
    @Volatile private var billed: ConcurrentHashMap<String, Pair<Long, List<FranchiseCharacter>>>? = null

    private suspend fun billed(): ConcurrentHashMap<String, Pair<Long, List<FranchiseCharacter>>> = billed ?: castLock.withLock {
        billed ?: withContext(Dispatchers.IO) {
            val m = ConcurrentHashMap<String, Pair<Long, List<FranchiseCharacter>>>()
            runCatching {
                val o = JSONObject(castFile.readText())
                o.keys().forEach { k ->
                    val e = o.getJSONObject(k)
                    val a = e.getJSONArray("cast")
                    m[k] = e.getLong("at") to (0 until a.length()).map { a.getJSONArray(it) }.map { FranchiseCharacter(it.getString(0), it.getString(1), it.optString(2).ifEmpty { null }) }
                }
            }
            m
        }.also { billed = it }
    }

    private suspend fun saveBilled() = castLock.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                replace(castFile, JSONObject().apply {
                    billed.orEmpty().forEach { (k, v) ->
                        put(k, JSONObject().put("at", v.first).put("cast", JSONArray(v.second.map { JSONArray(listOf(it.name, it.actor, it.image.orEmpty())) })))
                    }
                }.toString())
            }
        }
    }

    /** One main cast, from this phone or TMDB; an old one does when TMDB can't be reached. The second says it is new. */
    private suspend fun billed(key: String, load: suspend () -> List<FranchiseCharacter?>?): Pair<List<FranchiseCharacter>?, Boolean> {
        val known = billed()[key]
        if (known != null && System.currentTimeMillis() - known.first in 0 until CAST_KEPT_MS) return known.second to false
        val l = attempt { load() } ?: return known?.second to false
        val list = l.filterNotNull().distinctBy(RoadCasting::key).take(RoadCasting.BILLED)
        billed()[key] = System.currentTimeMillis() to list
        return list to true
    }

    /** The cast of [n]; null when nothing is known about it now. The second says something new was looked up. */
    private suspend fun castOf(n: FranchiseNode, packs: List<FranchisePack>): Pair<TitleCast?, Boolean> {
        val id = n.tmdb ?: n.imdb?.let { attempt { TmdbService.ensureTmdbId(it, n.contentType)?.toIntOrNull() } }
        var fresh = false
        val parts: List<List<FranchiseCharacter>?> = when {
            id == null -> listOf(null)
            !n.tv -> listOf(billed("m:$id") {
                tmdb("movie/$id/credits").list("cast").map { RoadCasting.character(it.text("character"), it.text("name"), it.text("profile_path")) }
            }.also { fresh = it.second }.first)
            // A long run of seasons is the whole show's cast.
            n.seasons.isEmpty() || n.seasons.size > MAX_SEASON_CASTS -> listOf(billed("t:$id") {
                shown(tmdb("tv/$id/aggregate_credits"))
            }.also { fresh = it.second }.first)
            else -> n.seasons.map { s ->
                billed("t:$id:$s") { shown(tmdb("tv/$id/season/$s/aggregate_credits")) }.also { fresh = fresh || it.second }.first
            }
        }
        val list = ArrayList<FranchiseCharacter>()
        parts.forEach { p -> p.orEmpty().forEach { c -> if (list.none { RoadCasting.same(it, c) }) list += c } }
        val cast = RoadCasting.titleCast(n, packs, list)
        return cast.takeIf { parts.all { it != null } || it.auto.isNotEmpty() } to fresh
    }

    /** A show's cast, each by the part they played most. */
    private fun shown(r: JSONObject): List<FranchiseCharacter?> = r.list("cast").map { m ->
        RoadCasting.character(m.list("roles").maxByOrNull { it.optInt("episode_count") }?.text("character"), m.text("name"), m.text("profile_path"))
    }

    /** Looks up the casts of [nodes], telling [onSome] what is known each time more of them are. Titles that can't be looked up are left out. */
    suspend fun casts(nodes: List<FranchiseNode>, onSome: (Map<String, TitleCast>) -> Unit = {}): Map<String, TitleCast> = withContext(Dispatchers.Default) {
        val packs = loaded.value?.packs.orEmpty()
        val out = LinkedHashMap<String, TitleCast>()
        var fresh = false
        try {
            nodes.distinctBy(RoadCasting::castKey).chunked(6).forEach { group ->
                coroutineScope { group.map { n -> async { n to castOf(n, packs) } }.awaitAll() }.forEach { (n, r) ->
                    r.first?.let { out[RoadCasting.castKey(n)] = it }
                    fresh = fresh || r.second
                }
                onSome(out.toMap())
            }
        } finally {
            if (fresh) withContext(NonCancellable) { saveBilled() }
        }
        out
    }

    /** [pack] with the people it introduces, for one somebody made; the app's own have theirs already. */
    suspend fun withCast(pack: FranchisePack): FranchisePack {
        if (pack.origin == RoadOrigin.APP || pack.cast.off) return pack
        val order = pack.nodesOf(pack.routes.first())
        val filled = RoadCasting.fill(order, casts(order), pack.cast).associateBy { it.key }
        return pack.copy(nodes = pack.nodes.map { filled[it.key] ?: it })
    }

    /** The names each chapter of [map] introduces, for whoever approves it. */
    suspend fun introducing(map: RoadMap): List<List<String>> = if (map.cast.off) emptyList() else map.nodes().let { n ->
        RoadCasting.intros(n, casts(n), map.cast).map { c -> c.faces.filter { it.on }.map { it.who.name } }
    }

    /** One answer from TMDB. Throws when it can't be reached. */
    private suspend fun tmdb(path: String, vararg query: Pair<String, String>): JSONObject = withContext(Dispatchers.IO) {
        JSONObject(httpGetText(buildTmdbUrl(path, TmdbSettingsRepository.effectiveApiKey(), mapOf(*query))))
    }

    private fun JSONObject.list(key: String): List<JSONObject> = optJSONArray(key)?.let { a -> (0 until a.length()).mapNotNull(a::optJSONObject) }.orEmpty()
    private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).ifBlank { null }
    /** Number, episodes and first date of each season. */
    private fun JSONObject.seasons(): List<Triple<Int, Int, String?>> = list("seasons").filter { it.has("season_number") }.map { Triple(it.getInt("season_number"), it.optInt("episode_count"), it.text("air_date")) }

    private suspend fun <T> attempt(block: suspend () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    // ------------------------------------------------------------------ official names in the viewer's language

    private val namesFile = File(dir, "names.json")
    private val namesLock = Mutex()
    private val namesTried = ConcurrentHashMap<String, Long>()
    /** The language and country [_names] is for. */
    private var namesFor: String? = null

    private class Wanted(val key: String, val imdb: String?, val tmdb: Int?, val tv: Boolean?)

    /** Whether [pack] can have names in it that are called something else in the viewer's language. Titles are saved in English. */
    private fun foreign(pack: FranchisePack) = RoadLanguage.current != "en" || pack.written != null && pack.written != "en"

    /** Looks up what the titles of [pack] are called. */
    fun wantNames(pack: FranchisePack) {
        if (foreign(pack)) lookUp((pack.nodes + listOfNotNull(pack.finale?.node)).map { Wanted(RoadNames.keyOf(it), it.imdb, it.tmdb, it.tv) })
    }

    /** Looks up what listed road maps are called, where their name may be their first title's. */
    fun wantNames(cards: List<SharedCard>) =
        lookUp(cards.filter { it.first != null && it.lang != RoadLanguage.current && (RoadLanguage.current != "en" || it.lang != null) }.map { Wanted(it.first!!, it.first, null, null) })

    /** Looks up what titles are called by their IMDb ids, with whether each is a show where that is known. [lang] is what they are with is written in. */
    fun wantNames(ids: List<Pair<String, Boolean?>>, lang: String?) {
        if (RoadLanguage.current != "en" || lang != null && lang != "en") lookUp(ids.map { (id, tv) -> Wanted(id, id, null, tv) })
    }

    /** What the franchises on Home show: their names and what comes next. */
    private fun wantHomeNames(s: FranchiseState) = lookUp(
        s.packs.filter { it.id !in s.choices.hidden && foreign(it) }
            .flatMap { p -> listOfNotNull(p.nodesOf(s.route(p)).firstOrNull(), FranchiseProgress.nextUp(s.stops(p))?.node) }.map { Wanted(RoadNames.keyOf(it), it.imdb, it.tmdb, it.tv) }
    )

    private fun lookUp(titles: List<Wanted>) {
        if (titles.isEmpty()) return
        scope.launch {
            namesLock.withLock {
                val tag = "${RoadLanguage.current}-${RoadLanguage.country}"
                if (namesFor != tag) {
                    _names.value = runCatching { RoadNames.fromJson(namesFile.readText(), tag) }.getOrDefault(RoadNames())
                    namesFor = tag
                    namesTried.clear()
                }
                val now = System.currentTimeMillis()
                val old = titles.distinctBy { it.key }.filter { t -> (_names.value[t.key]?.at ?: 0L) !in now - NAMES_KEPT_MS..now && now - (namesTried[t.key] ?: 0L) > NAMES_AGAIN_MS }
                if (old.isEmpty()) return@withLock
                val new = LinkedHashMap<String, TitleNames>()
                old.chunked(6).forEach { group ->
                    coroutineScope { group.map { t -> async { namesTried[t.key] = now; t.key to attempt { namesOf(t.imdb, t.tmdb, t.tv, now) } } }.awaitAll() }.forEach { (k, n) -> if (n != null) new[k] = n }
                }
                if (new.isEmpty()) return@withLock
                // All at once: the page isn't drawn again for every title.
                _names.value = _names.value.plus(new)
                runCatching { replace(namesFile, _names.value.toJson(tag)) }
            }
        }
    }

    /** Everything TMDB says a title is called. [tv] null: only its IMDb id is known. */
    private suspend fun namesOf(imdb: String?, id: Int?, tv: Boolean?, now: Long): TitleNames? {
        val (n, show) = if (id != null && tv != null) id to tv else {
            val found = tmdb("find/${imdb ?: return null}", "external_source" to "imdb_id")
            val movie = found.list("movie_results").firstOrNull()?.optInt("id").takeIf { tv != true }
            val series = found.list("tv_results").firstOrNull()?.optInt("id").takeIf { tv != false }
            if (movie != null) movie to false else if (series != null) series to true else return TitleNames(null, emptySet(), now)
        }
        val r = tmdb("${if (show) "tv" else "movie"}/$n", "append_to_response" to "translations")
        val listed = r.optJSONObject("translations")?.list("translations").orEmpty().mapNotNull { x ->
            val data = x.optJSONObject("data") ?: return@mapNotNull null
            RoadNames.Companion.Listed(x.text("iso_639_1") ?: return@mapNotNull null, x.text("iso_3166_1").orEmpty(), data.text("title") ?: data.text("name") ?: return@mapNotNull null)
        }
        return RoadNames.pick(r.text("title") ?: r.text("name"), r.text("original_title") ?: r.text("original_name"), r.text("original_language"), listed, RoadLanguage.current, RoadLanguage.country, now)
    }

    // ------------------------------------------------------------------ pictures

    private val emblems = ConcurrentHashMap<String, String>()

    fun emblem(name: String): String = emblems[name] ?: store.emblem(name)?.also { emblems[name] = it }
        // One from the collection: shown from the service this time, and from this phone after that.
        ?: icons.url(name)?.also { icons.keep(name) } ?: DEFAULT_EMBLEM_URL

    /**
     * The franchise's own logo: one that comes with the app, or its first title's when that is what
     * the franchise is called. Null for newly added franchises.
     */
    fun logo(pack: String): String? =
        if (pack in ownLogos) "file:///android_asset/franchises/logos/$pack.webp"
        else titleLogos[pack]?.let { "https://images.metahub.space/logo/medium/$it/img" }

    /** TMDB's pictures of a title. */
    @Immutable
    data class Pictures(val poster: String?, val backdrop: String?)
    private val images = ConcurrentHashMap<String, Pictures>()

    /** TMDB's pictures, for a title the usual ones don't exist for. */
    suspend fun images(node: FranchiseNode): Pictures? = images[node.contentId] ?: attempt {
        val id = node.tmdb ?: node.imdb?.let { TmdbService.ensureTmdbId(it, node.contentType)?.toIntOrNull() } ?: return@attempt null
        tmdb(if (node.tv) "tv/$id" else "movie/$id").let { d -> Pictures(d.text("poster_path")?.let { tmdbImage(it, "w500") }, d.text("backdrop_path")?.let { tmdbImage(it, "w1280") }) }
    }?.also { images[node.contentId] = it }

    // ------------------------------------------------------------------ finding titles for the builder

    @Immutable
    data class Found(val stop: RoadItem.Stop, val poster: String?)
    @Immutable
    data class Collection(val id: Int, val name: String, val movies: List<RoadItem.Stop>)
    @Immutable
    data class Results(val titles: List<Found>, val collections: List<Collection>)

    /** Movies, shows and collections called [query], or what is popular now without one. Null when TMDB can't be reached. */
    suspend fun search(query: String): Results? = coroutineScope {
        val q = query.trim()
        val movies = async { if (q.isEmpty()) trending(false) else attempt { tmdb("search/movie", "query" to q).list("results") }?.let { found(it, false) } }
        val shows = async { if (q.isEmpty()) trending(true) else attempt { tmdb("search/tv", "query" to q).list("results") }?.let { found(it, true) } }
        val sets = async {
            if (q.isEmpty()) return@async emptyList()
            attempt { tmdb("search/collection", "query" to q).list("results") }.orEmpty().take(3).map { c -> async { collection(c.getInt("id")) } }.awaitAll().filterNotNull()
        }
        val m = movies.await()
        val s = shows.await()
        if (m == null && s == null) return@coroutineScope null
        // The better known one of two with the same name comes first.
        Results((m.orEmpty() + s.orEmpty()).sortedByDescending { it.second }.map { it.first }.take(36), sets.await())
    }

    private fun found(id: Int, title: String?, date: String?, poster: String?, tv: Boolean): Found? {
        val year = RoadEdit.yearOf(date) ?: return null
        return Found(RoadItem.Stop(null, id, tv, title?.takeIf { it.isNotBlank() }?.take(200) ?: return null, year, date = RoadEdit.dayOf(date)), poster?.let { tmdbImage(it, "w342") })
    }

    private fun found(r: JSONObject, tv: Boolean): Found? =
        found(r.optInt("id"), r.text(if (tv) "name" else "title"), r.text(if (tv) "first_air_date" else "release_date"), r.text("poster_path"), tv)

    private fun found(l: List<JSONObject>, tv: Boolean): List<Pair<Found, Double>> = l.mapNotNull { r -> found(r, tv)?.let { it to r.optDouble("vote_count", 0.0) } }

    /** This week's most watched, in their own order. */
    private suspend fun trending(tv: Boolean): List<Pair<Found, Double>>? =
        attempt { tmdb("trending/${if (tv) "tv" else "movie"}/week").list("results") }?.mapIndexedNotNull { i, r -> found(r, tv)?.let { it to -i.toDouble() } }

    private val collections = ConcurrentHashMap<Int, Collection>()
    private suspend fun collection(id: Int): Collection? = collections[id] ?: attempt { tmdb("collection/$id") }?.let { c ->
        val movies = c.list("parts").sortedBy { it.text("release_date") ?: "9999" }.mapNotNull { p ->
            RoadItem.Stop(null, p.optInt("id"), false, p.text("title")?.take(200) ?: return@mapNotNull null, RoadEdit.yearOf(p.text("release_date")) ?: return@mapNotNull null, date = RoadEdit.dayOf(p.text("release_date")))
        }
        Collection(id, c.text("name").orEmpty(), movies).takeIf { movies.size > 1 && it.name.isNotBlank() }?.also { collections[id] = it }
    }

    /** The IMDb id add-ons know [stop] by; null when it has none or it can't be looked up now. */
    suspend fun imdbOf(stop: RoadItem.Stop): String? = stop.imdb
        ?: stop.tmdb?.let { id -> attempt { TmdbService.tmdbToImdb(id, if (stop.tv) "series" else "movie") } }?.takeIf { it.startsWith("tt") }

    private val seasonLists = ConcurrentHashMap<String, List<SeasonInfo>>()

    /** The show's seasons that have episodes; its specials are season 0, at the end. Null when they can't be looked up now. */
    suspend fun seasons(stop: RoadItem.Stop): List<SeasonInfo>? {
        val key = stop.tmdb?.toString() ?: stop.imdb ?: return null
        seasonLists[key]?.let { return it }
        val id = stop.tmdb ?: attempt { TmdbService.ensureTmdbId(stop.imdb!!, "series")?.toIntOrNull() } ?: return null
        return attempt { tmdb("tv/$id").seasons() }?.mapNotNull { (n, episodes, date) ->
            if (n < 0 || episodes < 1) null else SeasonInfo(n, episodes, RoadEdit.yearOf(date), RoadEdit.dayOf(date))
        }?.sortedBy { if (it.number == 0) Int.MAX_VALUE else it.number }?.takeIf { it.isNotEmpty() }?.also { seasonLists[key] = it }
    }

    companion object {
        @android.annotation.SuppressLint("StaticFieldLeak") // the application's own context
        @Volatile private var made: FranchiseRepository? = null
        fun get(context: Context): FranchiseRepository = made ?: synchronized(this) { made ?: FranchiseRepository(context).also { made = it } }

        private const val TAG = "Franchises"
        private const val CHOICES = "choices"
        private const val MINE = "my_road_maps"
        private const val ADDED = "added_road_maps"
        /** Deleted here, but not yet on the account. */
        private const val GONE = "deleted_road_maps"
        private const val MAKER = "maker_name"
        private const val DAY_MS = 24 * 60 * 60_000L
        private const val UPDATE_EVERY_MS = DAY_MS
        private const val CAST_KEPT_MS = 30 * DAY_MS
        private const val MAX_SEASON_CASTS = 8
        private const val COUNTS_KEPT_MS = 7 * DAY_MS
        private const val NAMES_KEPT_MS = 60 * DAY_MS
        /** One that couldn't be looked up is tried again after this. */
        private const val NAMES_AGAIN_MS = 10 * 60_000L
        internal val ownLogos = setOf("mcu", "harry-potter", "middle-earth", "indiana-jones", "james-bond", "monsterverse",
            "dceu", "arrowverse", "dcau")
        internal val titleLogos = mapOf(
            "alien-predator" to "tt0370263", "avatar-last-airbender" to "tt0417299", "battlestar-galactica" to "tt0407362",
            "blade-runner" to "tt0083658", "breaking-bad" to "tt0903747", "conjuring" to "tt1457767", "doctor-who" to "tt0436992",
            "evil-dead" to "tt0083907", "fast-and-furious" to "tt1013752", "final-destination" to "tt0195714",
            "hunger-games" to "tt1392170", "john-wick" to "tt2911666", "jurassic-park" to "tt0107290", "mad-max" to "tt0079501",
            "matrix" to "tt0133093", "mission-impossible" to "tt0117060", "rocky" to "tt0075148", "stargate" to "tt0111282",
            "startrek" to "tt0060028", "starwars" to "tt0076759", "the-boys" to "tt1190634", "transformers" to "tt0418279",
            "unbreakable" to "tt0217869", "xmen" to "tt0120903"
        )
        fun faceKey(actor: String): String = actor.trim().lowercase()
    }
}

internal const val DEFAULT_EMBLEM_URL = "file:///android_asset/franchises/emblems/${FranchisePackParser.DEFAULT_EMBLEM}.svg"
internal fun tmdbImage(path: String, size: String) = "https://image.tmdb.org/t/p/$size/${path.trimStart('/')}"
