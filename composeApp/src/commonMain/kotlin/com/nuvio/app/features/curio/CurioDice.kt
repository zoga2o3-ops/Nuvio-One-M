package com.nuvio.app.features.curio

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.app.features.curio.engine.CurioDiceEra as EngineEra
import com.nuvio.app.features.curio.engine.CurioDiceFilter as EngineFilter
import com.nuvio.app.features.curio.engine.CurioDiceLength as EngineLength
import com.nuvio.app.features.curio.engine.CurioDiceLoosen as EngineLoosen
import com.nuvio.app.features.curio.engine.CurioMoodId
import com.nuvio.app.features.curio.engine.CurioPicksStore
import com.nuvio.app.features.curio.engine.CurioTitleKind
import com.nuvio.app.features.home.MetaPreview
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Roll the dice, as the TV app does (ui/screens/curio/CurioDiceModel.kt). One random pick that still fits the profile's
// taste, for when nobody can decide. It draws from the engine's saved candidates, so a roll makes no network calls.

internal enum class CurioDiceLength { Under90, From90To120, Over120 }

internal enum class CurioDiceEra { Seventies, Eighties, Nineties, TwoThousands, TwentyTens, Recent }

/** The five questions, in the order they are asked, then the summary. */
internal enum class DiceStep { Type, Mood, Length, Genre, Era, Ready }

/** Where the dice is: choosing filters, spinning the reel, showing the pick, or showing that nothing matches. */
internal enum class DicePhase { Filters, Spinning, Reveal, NoMatch }

internal data class CurioDiceFilter(
    val kind: CurioKind? = null,
    val anime: Boolean = false,
    val mood: CurioMood? = null,
    val length: CurioDiceLength? = null,
    /** A genre name, as the engine spells it. */
    val genre: String? = null,
    val era: CurioDiceEra? = null,
)

/** The one answer to drop to get more matches, and how many that would give. */
internal data class CurioDiceLoosen(val step: DiceStep, val matchesIfLoosened: Int)

internal data class CurioDiceResult(
    val pick: CurioPick?,
    val backups: List<CurioPick>,
    val matchCount: Int,
    val loosen: CurioDiceLoosen?,
)

/** The engine's dice, in the phone's own types. */
internal object CurioDice {
    const val FEW_MATCHES = 5

    fun genres(): List<String> = CurioPicksStore.diceGenres()

    fun count(filter: CurioDiceFilter): Int = CurioPicksStore.diceMatches(filter.toEngine())

    /** The best few titles that match, for the covers beside the count. */
    fun sample(filter: CurioDiceFilter, limit: Int): List<CurioPick> =
        CurioPicksStore.diceSample(filter.toEngine(), limit).map { it.toPhonePick() }

    suspend fun roll(filter: CurioDiceFilter, exclude: Set<String>): CurioDiceResult {
        val result = CurioPicksStore.roll(filter.toEngine(), exclude)
        return CurioDiceResult(
            pick = result.pick?.toPhonePick(),
            backups = result.backups.map { it.toPhonePick() },
            matchCount = result.matchCount,
            loosen = result.loosen?.toPhone(),
        )
    }

    fun loosen(filter: CurioDiceFilter): CurioDiceLoosen? = CurioPicksStore.diceLoosen(filter.toEngine())?.toPhone()

    fun yearOf(item: MetaPreview): Int? {
        val text = item.releaseInfo?.takeIf { it.isNotBlank() } ?: item.rawReleaseDate
        return text?.let { Regex("(\\d{4})").find(it)?.value?.toIntOrNull() }
    }

    private fun CurioDiceFilter.toEngine() = EngineFilter(
        genre = genre,
        era = era?.let { chosen -> EngineEra.entries.first { it.name == chosen.name } },
        length = length?.let { chosen -> EngineLength.entries.first { it.name == chosen.name } },
        kind = when (kind) {
            CurioKind.Movie -> CurioTitleKind.Movie
            CurioKind.Series -> CurioTitleKind.Series
            null -> null
        },
        mood = mood?.let { chosen -> CurioMoodId.entries.first { it.name == chosen.name } },
        anime = anime,
    )

    private fun EngineLoosen.toPhone(): CurioDiceLoosen = CurioDiceLoosen(
        step = when (field) {
            "genre" -> DiceStep.Genre
            "era" -> DiceStep.Era
            "length" -> DiceStep.Length
            "mood" -> DiceStep.Mood
            else -> DiceStep.Type
        },
        matchesIfLoosened = matchesIfLoosened,
    )
}

/**
 * The dice, apart from the screen: the answers, the roll, the reel and the history, kept for the visit so closing the
 * dice and opening it again picks up where it was. Every roll comes back with up to four backups; a reroll uses those
 * first, so it is instant, and nothing comes up twice.
 */
@Stable
internal class CurioDiceModel(private val scope: CoroutineScope) {
    /** Whether the engine's picks are loaded, so there is something to roll. */
    var ready by mutableStateOf(false)
        private set
    var phase by mutableStateOf(DicePhase.Filters)
        private set
    /** How many of the questions are on the sheet: the first at the start, one more as each is answered. */
    var unlocked by mutableIntStateOf(1)
        private set
    var filter by mutableStateOf(CurioDiceFilter())
        private set
    var genres by mutableStateOf<List<String>>(emptyList())
        private set
    var matches by mutableIntStateOf(0)
        private set
    var preview by mutableStateOf<List<CurioPick>>(emptyList())
        private set
    var current by mutableStateOf<CurioPick?>(null)
        private set
    var history by mutableStateOf<List<CurioPick>>(emptyList())
        private set
    var rerolls by mutableIntStateOf(0)
        private set
    var reel by mutableStateOf<List<CurioPick>>(emptyList())
        private set
    var landing by mutableStateOf<CurioPick?>(null)
        private set
    var loosen by mutableStateOf<CurioDiceLoosen?>(null)
        private set
    var rollId by mutableIntStateOf(0)
        private set

    private val rolled = LinkedHashSet<String>()
    private val backups = ArrayDeque<CurioPick>()
    private var job: Job? = null

    val questions: List<DiceStep> = listOf(DiceStep.Type, DiceStep.Mood, DiceStep.Length, DiceStep.Genre, DiceStep.Era)
    val canRoll: Boolean get() = matches > 0
    val fewMatches: Boolean get() = matches in 1 until CurioDice.FEW_MATCHES
    val showHistory: Boolean get() = rerolls >= 3 && history.isNotEmpty()

    /** A genre asked for before the pool was built; it is applied once the pool arrives. */
    private var pendingGenre: String? = null

    /** Called once the engine's picks are loaded. */
    fun load() {
        ready = true
        genres = CurioDice.genres()
        val pending = pendingGenre
        if (pending != null) {
            pendingGenre = null
            applyFilter(CurioDiceFilter(genre = resolveGenre(pending)))
        } else {
            refresh()
        }
    }

    /** Opens the questions with only [genre] answered, as "Roll one like this" on Watch stats asks. */
    fun openWithGenre(genre: String) {
        job?.cancel()
        backups.clear()
        current = null
        history = emptyList()
        rerolls = 0
        landing = null
        phase = DicePhase.Filters
        unlocked = questions.size
        if (ready) {
            applyFilter(CurioDiceFilter(genre = resolveGenre(genre)))
        } else {
            pendingGenre = genre
            applyFilter(CurioDiceFilter())
        }
    }

    /** The pool's own spelling of a genre, since the stats page and the pool normalise it a little differently. */
    private fun resolveGenre(genre: String): String =
        genres.firstOrNull { it.equals(genre, ignoreCase = true) } ?: genre

    /** Opens on the questions, or on the last pick when there is one. */
    fun open() {
        phase = if (current != null) DicePhase.Reveal else DicePhase.Filters
        if (ready) genres = CurioDice.genres()
        refresh()
    }

    /** Back closes the pick and the reel, returning to the questions. Returns true when it did something other than close. */
    fun back(): Boolean = when (phase) {
        DicePhase.Reveal, DicePhase.NoMatch -> {
            job?.cancel()
            phase = DicePhase.Filters
            refresh()
            true
        }
        DicePhase.Spinning -> {
            job?.cancel()
            phase = if (current != null) DicePhase.Reveal else DicePhase.Filters
            landing = null
            true
        }
        DicePhase.Filters -> false
    }

    fun countFor(candidate: CurioDiceFilter): Int = if (ready) CurioDice.count(candidate) else 0

    /** An answer to [from]: keeps it and brings the next question onto the sheet. */
    fun answer(next: CurioDiceFilter, from: DiceStep) {
        applyFilter(next)
        unlocked = maxOf(unlocked, (from.ordinal + 2).coerceAtMost(questions.size))
    }

    /** Clears every answer and goes back to the first question. */
    fun reset() {
        applyFilter(CurioDiceFilter())
        unlocked = 1
    }

    /** Drops the answer the engine suggested, to get more matches. */
    fun loosen() {
        val suggestion = loosen ?: return
        val f = filter
        applyFilter(
            when (suggestion.step) {
                DiceStep.Genre -> f.copy(genre = null)
                DiceStep.Era -> f.copy(era = null)
                DiceStep.Length -> f.copy(length = null)
                DiceStep.Mood -> f.copy(mood = null)
                else -> f.copy(kind = null, anime = false)
            },
        )
        phase = DicePhase.Filters
        unlocked = questions.size
    }

    /** The first roll, and every roll after it. */
    fun roll() {
        if (!ready || phase == DicePhase.Spinning) return
        job?.cancel()
        unlocked = questions.size
        val before = current
        val snapshot = filter
        job = scope.launch {
            val next = backups.removeFirstOrNull()?.let { backup ->
                CurioDiceResult(backup, emptyList(), matches, loosen)
            } ?: CurioDice.roll(snapshot, rolled.toSet())
            if (next.pick != null && next.backups.isNotEmpty()) {
                backups.addAll(next.backups.filter { it.key !in rolled })
            }
            val pick = next.pick
            if (pick == null) {
                phase = DicePhase.NoMatch
                matches = next.matchCount
                loosen = next.loosen
                return@launch
            }
            // The pick is known before the reel spins, so the reel can land on it.
            reel = reelFor(snapshot, before)
            landing = pick
            rollId += 1
            phase = DicePhase.Spinning
            delay(SPIN_MS)
            rolled += pick.key
            if (before != null) {
                history = (history + before).takeLast(MAX_HISTORY)
                rerolls += 1
            }
            current = pick
            landing = null
            matches = next.matchCount
            loosen = next.loosen
            phase = DicePhase.Reveal
        }
    }

    /** Skips the rest of the reel. */
    fun skipReel() {
        if (phase != DicePhase.Spinning) return
        job?.cancel()
        val pick = landing ?: return
        val before = current
        rolled += pick.key
        if (before != null) {
            history = (history + before).takeLast(MAX_HISTORY)
            rerolls += 1
        }
        current = pick
        landing = null
        phase = DicePhase.Reveal
    }

    /** Not for me: the caller hides the title for good, and the dice rolls again. */
    fun notForMe() {
        val pick = current ?: return
        val key = pick.key
        backups.removeAll { it.key == key }
        history = history.filter { it.item.id != pick.item.id }
        current = null
        matches = (matches - 1).coerceAtLeast(0)
        roll()
    }

    /** Goes back to an earlier roll from the "Rolled before" strip. */
    fun goTo(pick: CurioPick) {
        val shown = current ?: return
        if (pick.item.id == shown.item.id) return
        history = (history.filter { it.item.id != pick.item.id } + shown).takeLast(MAX_HISTORY)
        current = pick
        phase = DicePhase.Reveal
    }

    private fun applyFilter(next: CurioDiceFilter) {
        // Backups were drawn for the old answers, so they no longer apply.
        backups.clear()
        filter = next
        loosen = null
        refresh()
    }

    private fun refresh() {
        if (!ready) return
        matches = CurioDice.count(filter)
        preview = CurioDice.sample(filter, PREVIEW_SIZE)
        if (matches == 0) loosen = CurioDice.loosen(filter)
    }

    private fun reelFor(f: CurioDiceFilter, shown: CurioPick?): List<CurioPick> {
        val wide = CurioDice.sample(f, REEL_POOL).shuffled()
        return (backups.toList() + history + listOfNotNull(shown) + wide)
            .filter { !it.item.poster.isNullOrBlank() }
            .distinctBy { it.item.id }
            .take(REEL_SIZE)
    }

    private companion object {
        /** How long the reel runs before the pick shows. */
        const val SPIN_MS = 2_900L
        const val PREVIEW_SIZE = 6
        const val MAX_HISTORY = 12
        const val REEL_SIZE = 17
        const val REEL_POOL = 60
    }
}
