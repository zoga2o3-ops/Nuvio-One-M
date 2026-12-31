package com.nuvio.app.features.curio.engine

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.features.curio.CurioReaction
import com.nuvio.app.features.curio.CurioStateRepository
import com.nuvio.app.features.curio.CurioStoredState
import com.nuvio.app.features.curio.rawRatings
import com.nuvio.app.features.home.HomeRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.livetv.platform.LiveTvPlatform
import kotlin.concurrent.Volatile
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import nuvio.composeapp.generated.resources.Res

/** What is written to `curio/picks_<profile>.json`: the picks, and everything needed to re-lay them without the network. */
@Serializable
data class SavedBuild(
    val version: Int = SAVED_VERSION,
    val profileId: Int = 0,
    val builtAtMs: Long = 0L,
    val inputsHash: String = "",
    val picks: CurioPicks,
    val pool: List<ScoredCandidate>,
    val taste: TasteSnapshot,
    val summary: CurioTasteSummary,
    val playedKeys: List<String> = emptyList(),
    val finishedKeys: List<String> = emptyList(),
)

const val SAVED_VERSION = 11

/**
 * The engine behind the Curio page: it implements [CurioPicksSource] with saved picks.
 *
 * Reading is cheap: the page reads the last build from disk, so shelves are there in well under 300 ms and
 * switching mood is only a read. Building happens in the background: once a day, two minutes after a
 * rating or new watch history, on request, and never while the player is open. A rating or Hide re-lays the
 * shelves from the saved pool at once, with no network, and the full build catches up later. A build that
 * fails keeps the previous picks.
 */
internal object CurioPicksStore : CurioPicksSource {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val buildMutex = Mutex()
    private val lock = SynchronizedObject()

    private val factsStore = TitleFactsStore(CurioDeviceFolder)
    private val resolver = TitleIdResolver(CurioIdLookup, CurioDeviceFolder.file("aliases.txt"))
    private val searchCache = SearchCache(CurioDeviceFolder.file("search_cache.json"))
    private var madeBuilder: CurioBuilder? = null

    private suspend fun builder(): CurioBuilder = madeBuilder ?: run {
        val tagger = try {
            MoodTagger.parse(Res.readBytes("files/curio_moods.json").decodeToString())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            InAppLogger.warn(TAG, "curio_moods.json would not load: ${e::class.simpleName}")
            MoodTagger(emptyList())
        }
        val search = CandidateSearch(CurioTmdbGateway, searchCache, CurioTraktRecommendations { activeProfile() }, tagger.rules)
        CurioBuilder(CurioTmdbGateway, factsStore, resolver, search, tagger, stage = { InAppLogger.info(TAG, "build: $it") })
            .also { madeBuilder = it }
    }

    private fun activeProfile(): Int = ProfileRepository.activeProfileId

    private fun state(): CurioStoredState = CurioStateRepository.current(activeProfile())

    private class Loaded(
        val saved: SavedBuild,
        val profile: TasteProfile,
        val picks: CurioPicks,
        val dice: CurioDice,
    )

    private val current = MutableStateFlow<Loaded?>(null)
    private val build = MutableStateFlow(CurioBuildState.Idle)
    private val healthTick = MutableStateFlow(0)
    private val eventLogs = HashMap<Int, CurioEvents>()
    private var pending: Job? = null
    private var flushJob: Job? = null
    private var lastRatings: Map<String, CurioRating>? = null
    private var lastRatingsProfile: Int? = null
    /** Set when a rating or new history arrives while a build is running: one more build follows it. */
    @Volatile private var rebuildAfter = false
    @Volatile private var building = false
    private val startedAtMs = curioNowMs()

    override val picks: Flow<CurioPicks?> = current.map { it?.picks }
    override val buildState: Flow<CurioBuildState> = build.asStateFlow()
    override val taste: Flow<CurioTasteSummary?> = current.map { it?.saved?.summary }

    override val health: Flow<CurioHealth?> = combine(current, healthTick) { c, _ -> c }.map { c ->
        c?.let {
            events(it.saved.profileId).health(it.saved.playedKeys.toSet(), it.saved.finishedKeys.toSet())
        }
    }

    init {
        scope.launch {
            ProfileRepository.state.map { activeProfile() }.distinctUntilChanged().collectLatest { id ->
                current.value = null
                val loaded = load(id)
                current.value = loaded
                val age = if (loaded == null) Long.MAX_VALUE else curioNowMs() - loaded.saved.builtAtMs
                InAppLogger.info(TAG, "profile $id loaded, saved picks: ${if (loaded == null) "none" else "built " + age / 60000 + " min ago"}")
                // Wait a little after launch so the build does not compete with start-up.
                // On 2 GB devices let Home finish drawing and settling first.
                val lowMemory = LiveTvPlatform.isLowMemoryTier
                if (age >= DAY_MS) {
                    scheduleBuild(
                        when {
                            loaded == null && lowMemory -> LOW_MEMORY_FIRST_BUILD_DELAY_MS
                            loaded == null -> FIRST_BUILD_DELAY_MS
                            lowMemory -> LOW_MEMORY_STALE_BUILD_DELAY_MS
                            else -> STALE_BUILD_DELAY_MS
                        }
                    )
                }
            }
        }
        scope.launch {
            CurioStateRepository.revision.combine(ProfileRepository.state) { _, _ -> activeProfile() }
                .map { id ->
                    val s = CurioStateRepository.current(id)
                    RatingsSnapshot(
                        id,
                        s.loved.associateWith { CurioRating.Loved } + s.liked.associateWith { CurioRating.Liked } +
                            s.dismissed.associateWith { CurioRating.NotForMe },
                        s.ratedAt.orEmpty(),
                    )
                }
                .distinctUntilChanged()
                .collect { onRatingsChanged(it) }
        }
        scope.launch {
            // New watch history, from here or from a tracker, is a reason to rebuild, but not right away.
            combine(WatchProgressRepository.uiState, WatchedRepository.uiState) { progress, watched ->
                Triple(progress.entries.size, progress.entries.maxOfOrNull { it.lastUpdatedEpochMs } ?: 0L, watched.items.size)
            }
                .distinctUntilChanged()
                .drop(1)
                .collect { scheduleBuild(REBUILD_DELAY_MS) }
        }
    }

    /** Starts following the active profile. Calling it is enough: the first use of this object does the work. */
    fun start() = Unit

    // ── Reading ──────────────────────────────────────────────────────────────────────────────────────

    override fun ratingOf(key: String): Flow<CurioRating?> = CurioStateRepository.revision.map {
        val s = state()
        when (key) {
            in s.loved -> CurioRating.Loved
            in s.liked -> CurioRating.Liked
            in s.dismissed -> CurioRating.NotForMe
            else -> null
        }
    }.distinctUntilChanged()

    // ── Rating, hiding and reporting ─────────────────────────────────────────────────────────────────

    override suspend fun rate(key: String, rating: CurioRating) {
        val reaction = when (rating) {
            CurioRating.Loved -> CurioReaction.Loved
            CurioRating.Liked -> CurioReaction.Liked
            CurioRating.NotForMe -> CurioReaction.Hidden
            CurioRating.Cleared -> CurioReaction.Cleared
        }
        // Everything that follows a rating (the shelf re-laying itself, the log, Trakt, the next build) runs from
        // the store's own change, so a rating made on Home or the details page does the same as one made here.
        CurioStateRepository.react(activeProfile(), key, reaction)
    }

    /** What changed in the saved ratings since the last look, and what to do about it. */
    private fun onRatingsChanged(snapshot: RatingsSnapshot) {
        val profileId = snapshot.profileId
        // Another profile's ratings are loading, not changing: diffing them would read every title the old profile
        // rated as cleared, and send that to Trakt.
        if (lastRatingsProfile != profileId) {
            lastRatingsProfile = profileId
            lastRatings = snapshot.ratings
            return
        }
        val before = lastRatings
        lastRatings = snapshot.ratings
        if (before == null) return
        val now = snapshot.ratings
        val changed = (before.keys + now.keys).filter { before[it] != now[it] }
        if (changed.isEmpty()) return
        for (key in changed) {
            val rating = now[key]
            // Ratings that were already saved when the app started are only being loaded, not given now.
            val givenNow = rating == null || (snapshot.times[key] ?: 0L) >= startedAtMs
            if (!givenNow) continue
            when (rating) {
                CurioRating.NotForMe -> events(profileId).add(CurioEvents.HIDDEN, key)
                null -> {}
                else -> events(profileId).add(CurioEvents.RATED, key)
            }
            val ratedAt = snapshot.times[key]
            scope.launch { runCatching { CurioTraktSync.enqueue(profileId, key, rating ?: CurioRating.Cleared, ratedAt) } }
            // The other connected trackers take the rating too, when the user has turned that on.
            scope.launch { runCatching { CurioTrackerRatings.send(profileId, key, rating ?: CurioRating.Cleared) } }
        }
        healthTick.value++
        scheduleFlush()
        // The shelf reacts at once: the saved pool is laid out again without what was hidden.
        reassemble()
        scheduleBuild(REBUILD_DELAY_MS)
    }

    private data class RatingsSnapshot(val profileId: Int, val ratings: Map<String, CurioRating>, val times: Map<String, Long>)

    override fun reportShown(keys: List<String>) {
        if (keys.isEmpty()) return
        events(activeProfile()).addAll(CurioEvents.SHOWN, keys)
        healthTick.value++
        scheduleFlush()
    }

    override fun reportOpened(key: String) {
        events(activeProfile()).add(CurioEvents.OPENED, key)
        healthTick.value++
        scheduleFlush()
    }

    override fun requestRebuild() {
        if (build.value == CurioBuildState.Building) return
        scheduleBuild(0L)
    }

    // ── Roll the dice ────────────────────────────────────────────────────────────────────────────────

    override suspend fun roll(filter: CurioDiceFilter, exclude: Set<String>): CurioDiceResult {
        val loaded = current.value
            ?: return CurioDiceResult(pick = null, backups = emptyList(), matchCount = 0, loosen = null)
        // Rolling past a title counts as a light skip: one more showing that was not opened.
        exclude.lastOrNull()?.let { events(loaded.saved.profileId).add(CurioEvents.SHOWN, it, source = "dice") }
        return withContext(Dispatchers.Default) { diceFor(loaded).roll(filter, exclude) }
    }

    override fun diceMatches(filter: CurioDiceFilter): Int =
        current.value?.let { diceFor(it).count(filter) } ?: 0

    override fun diceGenres(): List<String> = current.value?.let { diceFor(it).genres() } ?: emptyList()

    override fun diceSample(filter: CurioDiceFilter, limit: Int): List<CurioPick> =
        current.value?.let { loaded ->
            diceFor(loaded).matches(filter).sortedByDescending { it.score }.take(limit).map { ShelfAssembler.pickOf(it, loaded.profile) }
        } ?: emptyList()

    override fun ratedTitles(keys: List<String>): List<CurioRatedTitle> =
        keys.mapNotNull { key ->
            factsStore.get(key)?.let { f -> CurioRatedTitle(key, f.name, Art.poster(f.poster)) }
        }

    private var lastDice: Triple<Loaded, Set<String>, CurioDice>? = null

    /** The dice for these picks, made again only when the picks or the hidden titles change. */
    private fun diceFor(loaded: Loaded): CurioDice {
        val hidden = hiddenNow()
        lastDice?.let { (from, without, dice) -> if (from.saved === loaded.saved && without == hidden) return dice }
        return CurioDice(loaded.profile, loaded.saved.pool, hidden, curioNowMs()).also { lastDice = Triple(loaded, hidden, it) }
    }

    /** What dropping one answer would give, for the line under a filter that matches nothing. */
    fun diceLoosen(filter: CurioDiceFilter): CurioDiceLoosen? = current.value?.let { diceFor(it).roll(filter, emptySet()).loosen }

    // ── Building ─────────────────────────────────────────────────────────────────────────────────────

    /** Builds after [delayMs], when the player is closed. A later request replaces an earlier one. */
    fun scheduleBuild(delayMs: Long): Unit = synchronized(lock) {
        // A build that is already running is never cancelled: what changed is picked up by one more build after it.
        if (building) { rebuildAfter = true; return }
        pending?.cancel()
        pending = scope.launch {
            delay(delayMs)
            CurioPlayerGate.openPlayers.first { open -> open == 0 }
            runBuild()
            if (rebuildAfter) { rebuildAfter = false; scheduleBuild(REBUILD_DELAY_MS) }
        }
    }

    private suspend fun runBuild() = buildMutex.withLock {
        val profileId = activeProfile()
        building = true
        build.value = CurioBuildState.Building
        try {
            // What was rated here goes out first, so an import cannot bring back a rating that was just cleared.
            runCatching { CurioTraktSync.flushQueue(profileId) }
            runCatching { CurioTraktSync.importRatings(profileId) }

            val now = curioNowMs()
            val state = CurioStateRepository.current(profileId)
            val log = events(profileId)
            InAppLogger.info(TAG, "reading watch history memory=${(LiveTvPlatform.memoryUsedBytes() / 1_048_576L).coerceAtLeast(0L)} MB")
            val inputs = BuildInputs(
                watched = CurioHistoryReader.read(now),
                ratings = state.rawRatings(now),
                impressions = log.impressions(),
                ignoredKeys = log.ignored(),
                addonFacts = addonFacts(),
            )
            val result = builder().build(profileId, inputs)
            InAppLogger.info(TAG, "build: done memory=${(LiveTvPlatform.memoryUsedBytes() / 1_048_576L).coerceAtLeast(0L)} MB")
            // A build with nothing in it (TMDB unreachable, say) must not replace the last good picks or count as today's.
            check(result.pool.isNotEmpty()) { "the build produced no candidates" }
            // A build made while TMDB was out of reach comes back thin or with no taste. It must not replace good picks
            // and must not count as today's.
            current.value?.takeIf { it.saved.profileId == profileId }?.let { previous ->
                val lostTaste = !previous.picks.coldStart && result.picks.coldStart
                val shrunk = previous.saved.pool.size >= 200 && result.pool.size < previous.saved.pool.size / 2
                check(!lostTaste && !shrunk) { "the build came back degraded (cold=$lostTaste, pool ${result.pool.size} vs ${previous.saved.pool.size})" }
            }
            searchCache.flush()

            val saved = SavedBuild(
                profileId = profileId,
                builtAtMs = now,
                inputsHash = "${inputs.watched.size}:${inputs.ratings.size}",
                picks = result.picks,
                pool = result.pool,
                taste = result.taste.snapshot(),
                summary = result.summary,
                playedKeys = result.playedKeys.toList(),
                finishedKeys = result.finishedKeys.toList(),
            )
            write(saved)
            if (activeProfile() == profileId) current.value = loadedFrom(saved)
            InAppLogger.info(TAG, "build for profile $profileId: ${result.pool.size} candidates, ${result.requests} requests, ${curioNowMs() - now} ms")
            result.picks.shelves.forEach { s -> InAppLogger.info(TAG, "shelf ${s.view}/${s.mood ?: "-"} (${s.picks.size}): " + s.picks.take(10).joinToString(" | ") { it.title }) }
            build.value = CurioBuildState.Idle
        } catch (e: CancellationException) {
            build.value = CurioBuildState.Idle
            throw e
        } catch (e: Exception) {
            // A build that fails keeps the previous picks.
            InAppLogger.warn(TAG, "Curio build failed: ${e::class.simpleName} ${if (e is IllegalStateException || e is CurioTmdbUnavailable) e.message.orEmpty() else ""}")
            build.value = CurioBuildState.Failed
        } finally {
            building = false
        }
    }

    /** Titles already on Home's rows and already on file: they join the candidates without a request. */
    private fun addonFacts(): List<TitleFacts> =
        HomeRepository.uiState.value.sections.flatMap { it.items }.mapNotNull { item ->
            val kind = when (item.type.trim().lowercase()) {
                "movie" -> TitleKind.Movie
                "series", "tv" -> TitleKind.Series
                else -> return@mapNotNull null
            }
            val id = item.id.takeIf { TitleKeys.isImdb(it) } ?: return@mapNotNull null
            factsStore.get(TitleRef(kind, imdb = id))?.takeIf { !it.partial }
        }.distinctBy { it.key }

    /** Lays the saved pool out again with what has been hidden since the build. */
    private fun reassemble() {
        // Compare-and-set, so a build that finishes at the same moment is not thrown away.
        while (true) {
            val loaded = current.value ?: return
            val picks = ShelfAssembler(loaded.profile, hiddenNow()).assemble(loaded.saved.pool, loaded.saved.profileId, loaded.saved.builtAtMs)
            if (current.compareAndSet(loaded, Loaded(loaded.saved, loaded.profile, picks, loaded.dice))) return
        }
    }

    private fun hiddenNow(): Set<String> = state().dismissed.toSet()

    // ── Saved builds ─────────────────────────────────────────────────────────────────────────────────

    private fun file(profileId: Int): CurioFile = CurioDeviceFolder.file("picks_$profileId.json")

    private fun load(profileId: Int): Loaded? = runCatching {
        file(profileId).read()?.let { curioJson.decodeFromString<SavedBuild>(it) }
            ?.takeIf { it.version == SAVED_VERSION }
            ?.let { loadedFrom(it) }
    }.getOrNull()

    private fun loadedFrom(saved: SavedBuild): Loaded {
        val profile = TasteProfile.restore(saved.taste)
        // What was hidden since the build is applied now, so the page never shows it.
        val picks = ShelfAssembler(profile, hiddenNow()).assemble(saved.pool, saved.profileId, saved.builtAtMs)
        InAppLogger.info(TAG, "loaded: coldStart=${picks.coldStart}, pool ${saved.pool.size}, shelves " + picks.shelves.joinToString(" ") { "${it.view}/${it.mood ?: "-"}=${it.picks.size}" })
        return Loaded(saved, profile, picks, CurioDice(profile, saved.pool, hiddenNow(), saved.builtAtMs))
    }

    private fun write(saved: SavedBuild) = file(saved.profileId).write(curioJson.encodeToString(saved))

    private fun events(profileId: Int): CurioEvents = synchronized(lock) {
        eventLogs.getOrPut(profileId) { CurioEvents(CurioDeviceFolder.file("events_$profileId.json")) }
    }

    private fun scheduleFlush() {
        flushJob?.cancel()
        flushJob = scope.launch {
            delay(FLUSH_DELAY_MS)
            synchronized(lock) { eventLogs.values.toList() }.forEach { it.flush() }
        }
    }

    private const val TAG = "CurioPicks"
    private const val DAY_MS = 24L * 3600 * 1000
    private const val FIRST_BUILD_DELAY_MS = 5_000L
    private const val LOW_MEMORY_FIRST_BUILD_DELAY_MS = 30_000L
    private const val STALE_BUILD_DELAY_MS = 20_000L
    private const val LOW_MEMORY_STALE_BUILD_DELAY_MS = 60_000L
    private const val REBUILD_DELAY_MS = 2L * 60 * 1000
    private const val FLUSH_DELAY_MS = 5_000L
}

/** How many players are on screen. A build waits until there are none, so it never competes with playback. */
object CurioPlayerGate {
    private val open = MutableStateFlow(0)
    val openPlayers: StateFlow<Int> = open.asStateFlow()

    fun opened() = open.update { it + 1 }
    fun closed() = open.update { (it - 1).coerceAtLeast(0) }
}
