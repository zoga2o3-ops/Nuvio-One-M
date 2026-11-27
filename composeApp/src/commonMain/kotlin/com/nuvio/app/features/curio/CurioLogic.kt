package com.nuvio.app.features.curio

import com.nuvio.app.features.home.MetaPreview
import kotlin.math.ln1p

/** Which Curio section a catalog item belongs to. */
enum class CurioContentType {
    All,
    Movies,
    Series,
}

internal fun curioSectionType(type: String): CurioContentType? = when (type.trim().lowercase()) {
    "movie", "film" -> CurioContentType.Movies
    "series", "show", "tv", "tvshow", "anime" -> CurioContentType.Series
    else -> null
}

/** The user's quick answer about what they feel like watching. */
enum class CurioMood(val storageKey: String) {
    ForYou("for_you"),
    Lighter("lighter"),
    Darker("darker"),
    Newer("newer"),
    Older("older"),
    HiddenGems("hidden_gems"),
    Family("family"),
    International("international"),
    Quick("quick");

    companion object {
        fun fromStorageKey(value: String?): CurioMood =
            entries.firstOrNull { it.storageKey == value } ?: ForYou
    }
}

enum class CurioReasonKind {
    WatchedTitle,
    Genre,
    HiddenGem,
    NewRelease,
    Trending,
    Popular,
}

enum class CurioRowKind {
    PickedForYou,
    BecauseYouWatched,
    HiddenGems,
    NewForYou,
    TrendingForYou,
}

/** One title the profile recently watched, used as a taste anchor. */
data class CurioSeed(
    val name: String,
    val type: String,
    val genres: Set<String>,
    val recency: Int,
    /** Stronger for finished or rewatched titles, weaker for titles that were stopped early. */
    val weight: Double = 1.0,
)

data class CurioCandidate(
    val item: MetaPreview,
    val relatedTo: Set<String> = emptySet(),
)

data class CurioPick(
    val item: MetaPreview,
    val reasonSeedName: String? = null,
    val reasonGenre: String? = null,
    val reasonKind: CurioReasonKind = CurioReasonKind.Popular,
)

/** Local love/like signals plus titles the profile never wants to see in Curio. */
data class CurioReactions(
    val loved: Set<String> = emptySet(),
    val liked: Set<String> = emptySet(),
    val hidden: Set<String> = emptySet(),
) {
    fun isHidden(key: String): Boolean = key in hidden

    fun strength(key: String): Double = when (key) {
        in loved -> 1.5
        in liked -> 0.8
        else -> 0.0
    }
}

data class CurioRow(
    val kind: CurioRowKind,
    val seedName: String? = null,
    val picks: List<CurioPick>,
)

/**
 * Rank catalog candidates using local watch signals. Every input is on-device: no account,
 * key or network recommendation service is involved.
 */
internal fun rankCurioPicks(
    candidates: List<CurioCandidate>,
    seeds: List<CurioSeed>,
    dismissedKeys: Set<String> = emptySet(),
    mood: CurioMood = CurioMood.ForYou,
    reactions: CurioReactions = CurioReactions(),
    rotationSeed: Int = 0,
    nowYear: Int? = null,
    limit: Int = CURIO_ROW_SIZE,
): List<CurioPick> {
    if (limit <= 0) return emptyList()

    val seedByName = seeds.associateBy { it.name.normalizedCurioText() }
    val seedGenres = seeds.map { seed -> seed.genres.mapTo(linkedSetOf(), String::normalizedCurioText) }
    val unique = candidates
        .asSequence()
        .filter { it.item.id.isNotBlank() && it.item.name.isNotBlank() }
        .filterNot { it.item.stableCurioKey() in dismissedKeys }
        .filterNot { reactions.isHidden(it.item.stableCurioKey()) }
        .filter { curioMoodAllows(it.item, mood) }
        .distinctBy { it.item.stableCurioKey() }
        .map { candidate ->
            val key = candidate.item.stableCurioKey()
            val genres = candidate.item.genres.mapTo(linkedSetOf(), String::normalizedCurioText)
            val links = candidate.relatedTo.mapNotNull { seedByName[it.normalizedCurioText()] }
            val affinity = seeds.sumOf { seed ->
                val overlap = genres.intersect(seed.genres.normalizedCurioGenres()).size
                if (overlap == 0) 0.0 else overlap.toDouble() / genres.size.coerceAtLeast(1) * seedWeight(seed)
            }
            val direct = links.maxByOrNull(::seedWeight)
            val quality = candidate.item.imdbRating?.toDoubleOrNull()?.coerceIn(0.0, 10.0)?.div(10.0) ?: 0.0
            val popularity = candidate.item.popularity
                ?.let { (ln1p(it.coerceAtLeast(0.0)) / 12.0).coerceIn(0.0, 1.0) }
                ?: 0.0
            RankedCurioCandidate(
                candidate = candidate,
                genres = genres,
                score = affinity * 4.0 +
                    (if (direct != null) 3.0 * seedWeight(direct) else 0.0) +
                    quality * 0.25 +
                    popularity * 0.15 +
                    reactions.strength(key) * 0.75 +
                    curioMoodScore(candidate.item, genres, mood, nowYear) +
                    curioRotationValue(key, rotationSeed),
                matchedGenre = genres.firstOrNull { genre -> seedGenres.any { genre in it } },
                directSeed = direct,
            )
        }
        .sortedWith(
            compareByDescending<RankedCurioCandidate> { it.score }
                .thenBy { it.candidate.item.name.lowercase() },
        )
        .toList()

    val picked = mutableListOf<RankedCurioCandidate>()
    val deferred = mutableListOf<RankedCurioCandidate>()
    for (candidate in unique) {
        if (picked.size >= limit) break
        if (picked.any { previous -> curioGenreOverlap(candidate.genres, previous.genres) >= CURIO_DIVERSITY_THRESHOLD }) {
            deferred += candidate
        } else {
            picked += candidate
        }
    }
    if (picked.size < limit) {
        for (candidate in deferred) {
            if (picked.size >= limit) break
            picked += candidate
        }
    }

    return picked.map { ranked ->
        CurioPick(
            item = ranked.candidate.item,
            reasonSeedName = ranked.directSeed?.name,
            reasonGenre = ranked.matchedGenre,
            reasonKind = when {
                ranked.directSeed != null -> CurioReasonKind.WatchedTitle
                mood == CurioMood.HiddenGems && ranked.candidate.item.isCurioHiddenGem() -> CurioReasonKind.HiddenGem
                ranked.matchedGenre != null -> CurioReasonKind.Genre
                else -> CurioReasonKind.Popular
            },
        )
    }
}

/** Builds the named rows shown on the Curio page and the first one shown on Home. */
internal fun buildCurioRows(
    candidates: List<CurioCandidate>,
    seeds: List<CurioSeed>,
    dismissedKeys: Set<String> = emptySet(),
    reactions: CurioReactions = CurioReactions(),
    mood: CurioMood = CurioMood.ForYou,
    rotationSeed: Int = 0,
    nowYear: Int? = null,
    rowSize: Int = CURIO_ROW_SIZE,
): List<CurioRow> {
    if (candidates.isEmpty() || rowSize <= 0) return emptyList()
    val rows = mutableListOf<CurioRow>()

    val primary = rankCurioPicks(
        candidates = candidates,
        seeds = seeds,
        dismissedKeys = dismissedKeys,
        mood = mood,
        reactions = reactions,
        rotationSeed = rotationSeed,
        nowYear = nowYear,
        limit = rowSize,
    )
    if (primary.isNotEmpty()) rows += CurioRow(CurioRowKind.PickedForYou, picks = primary)

    val topSeed = seeds.minByOrNull { it.recency }
    if (topSeed != null) {
        val related = candidates.filter { candidate ->
            candidate.relatedTo.any { it.normalizedCurioText() == topSeed.name.normalizedCurioText() }
        }
        if (related.isNotEmpty()) {
            val picks = rankCurioPicks(
                candidates = related,
                seeds = seeds,
                dismissedKeys = dismissedKeys,
                reactions = reactions,
                rotationSeed = rotationSeed,
                nowYear = nowYear,
                limit = rowSize,
            ).map { pick ->
                pick.copy(
                    reasonKind = CurioReasonKind.WatchedTitle,
                    reasonSeedName = topSeed.name,
                )
            }
            if (picks.size >= CURIO_MIN_ROW_SIZE) {
                rows += CurioRow(CurioRowKind.BecauseYouWatched, seedName = topSeed.name, picks = picks)
            }
        }
    }

    val hiddenGemCandidates = candidates.filter { it.item.isCurioHiddenGem() }
    if (hiddenGemCandidates.size >= CURIO_MIN_ROW_SIZE) {
        val picks = rankCurioPicks(
            candidates = hiddenGemCandidates,
            seeds = seeds,
            dismissedKeys = dismissedKeys,
            mood = CurioMood.HiddenGems,
            reactions = reactions,
            rotationSeed = rotationSeed,
            nowYear = nowYear,
            limit = rowSize,
        )
        if (picks.size >= CURIO_MIN_ROW_SIZE) {
            rows += CurioRow(CurioRowKind.HiddenGems, picks = picks)
        }
    }

    if (nowYear != null) {
        val recentCandidates = candidates.filter { candidate ->
            val year = curioReleaseYear(candidate.item)
            year != null && year >= nowYear - 1
        }
        if (recentCandidates.size >= CURIO_MIN_ROW_SIZE) {
            val picks = rankCurioPicks(
                candidates = recentCandidates,
                seeds = seeds,
                dismissedKeys = dismissedKeys,
                mood = CurioMood.Newer,
                reactions = reactions,
                rotationSeed = rotationSeed,
                nowYear = nowYear,
                limit = rowSize,
            ).map { it.copy(reasonKind = CurioReasonKind.NewRelease) }
            if (picks.size >= CURIO_MIN_ROW_SIZE) {
                rows += CurioRow(CurioRowKind.NewForYou, picks = picks)
            }
        }
    }

    val trendingCandidates = candidates.filter { it.item.popularity != null }
    if (trendingCandidates.size >= CURIO_MIN_ROW_SIZE) {
        val picks = rankCurioPicks(
            candidates = trendingCandidates,
            seeds = seeds,
            dismissedKeys = dismissedKeys,
            reactions = reactions,
            rotationSeed = 0,
            nowYear = nowYear,
            limit = rowSize,
        )
            .sortedByDescending { it.item.popularity ?: 0.0 }
            .map { it.copy(reasonKind = CurioReasonKind.Trending) }
        if (picks.size >= CURIO_MIN_ROW_SIZE) {
            rows += CurioRow(CurioRowKind.TrendingForYou, picks = picks)
        }
    }

    return rows
}

internal fun filterUnwatchedCurioCandidates(
    candidates: List<CurioCandidate>,
    isWatched: (MetaPreview) -> Boolean,
): List<CurioCandidate> = candidates.filterNot { isWatched(it.item) }

internal fun MetaPreview.stableCurioKey(): String =
    "${type.trim().lowercase()}:${id.trim().lowercase()}"

internal fun curioReleaseYear(item: MetaPreview): Int? {
    val raw = item.rawReleaseDate?.trim().orEmpty()
    if (raw.length >= 4) {
        raw.take(4).toIntOrNull()?.let { if (it in 1888..2200) return it }
    }
    return CurioYearRegex.find(item.releaseInfo?.trim().orEmpty())?.value?.toIntOrNull()
}

internal fun curioRuntimeMinutes(runtime: String?): Int? {
    val text = runtime?.trim()?.lowercase()?.takeIf(String::isNotEmpty) ?: return null
    val hours = Regex("(\\d+)\\s*h").find(text)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    val minutesFromUnit = Regex("(\\d+)\\s*m").find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
    val minutes = when {
        minutesFromUnit != null -> minutesFromUnit
        hours > 0 -> 0
        else -> Regex("(\\d+)").find(text)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    }
    val total = hours * 60 + minutes
    return total.takeIf { it > 0 }
}

internal fun MetaPreview.isCurioHiddenGem(): Boolean {
    val rating = imdbRating?.toDoubleOrNull() ?: return false
    if (rating < 7.5) return false
    val votes = voteCount
    if (votes != null) return votes in 1..CURIO_HIDDEN_GEM_MAX_VOTES
    val popularity = popularity
    return popularity == null || popularity < CURIO_HIDDEN_GEM_MAX_POPULARITY
}

internal fun curioRotationValue(key: String, rotationSeed: Int): Double {
    if (rotationSeed == 0) return 0.0
    var hash = 2166136261L
    for (character in key) {
        hash = hash xor character.code.toLong()
        hash = (hash * 16777619L) and 0xFFFFFFFFL
    }
    val mixed = (hash xor rotationSeed.toLong()) and 0xFFFFFFFFL
    return (mixed % 1000L) / 1000.0 * CURIO_ROTATION_WEIGHT
}

private data class RankedCurioCandidate(
    val candidate: CurioCandidate,
    val genres: Set<String>,
    val score: Double,
    val matchedGenre: String?,
    val directSeed: CurioSeed?,
)

private fun seedWeight(seed: CurioSeed): Double =
    seed.weight / (seed.recency.coerceAtLeast(0) + 1.0)

private fun curioGenreOverlap(left: Set<String>, right: Set<String>): Double {
    if (left.isEmpty() || right.isEmpty()) return 0.0
    return left.intersect(right).size.toDouble() / left.union(right).size.coerceAtLeast(1)
}

private fun Set<String>.normalizedCurioGenres(): Set<String> =
    mapTo(linkedSetOf(), String::normalizedCurioText)

private fun String.normalizedCurioText(): String = trim().lowercase()

private fun curioMoodAllows(item: MetaPreview, mood: CurioMood): Boolean {
    if (mood == CurioMood.Family) {
        val rating = item.ageRating?.trim()?.lowercase()
        if (rating != null && rating in CurioAdultRatings) return false
        if (item.genres.any { it.trim().equals("horror", ignoreCase = true) }) return false
    }
    if (mood == CurioMood.Quick) {
        val minutes = curioRuntimeMinutes(item.runtime)
        if (minutes != null && minutes > CURIO_QUICK_MAX_MINUTES && item.isMovieType()) return false
    }
    return true
}

private fun curioMoodScore(
    item: MetaPreview,
    genres: Set<String>,
    mood: CurioMood,
    nowYear: Int?,
): Double = when (mood) {
    CurioMood.ForYou -> 0.0
    CurioMood.Lighter ->
        genres.count { it in CurioLightGenres } * 0.9 - genres.count { it in CurioDarkGenres } * 0.55
    CurioMood.Darker ->
        genres.count { it in CurioDarkGenres } * 0.7 - genres.count { it in CurioLightGenres } * 0.35
    CurioMood.Newer -> {
        val year = curioReleaseYear(item)
        val current = nowYear
        if (year == null || current == null) 0.0 else when (current - year) {
            in Int.MIN_VALUE..1 -> 1.4
            in 2..3 -> 0.9
            in 4..6 -> 0.3
            else -> -0.4
        }
    }
    CurioMood.Older -> {
        val year = curioReleaseYear(item)
        val current = nowYear
        if (year == null || current == null) 0.0 else when {
            current - year >= 20 -> 1.0
            current - year >= 10 -> 0.6
            current - year <= 3 -> -0.6
            else -> 0.0
        }
    }
    CurioMood.HiddenGems -> if (item.isCurioHiddenGem()) 1.5 else -0.4
    CurioMood.Family ->
        (if (item.ageRating.isCurioFamilyRating()) 0.9 else 0.0) +
            (if ("family" in genres || "animation" in genres) 0.7 else 0.0)
    CurioMood.International -> {
        val language = item.language?.trim()?.lowercase()
        when {
            language == null -> -0.1
            language in CurioEnglishLanguages -> -0.5
            else -> 1.2
        }
    }
    CurioMood.Quick -> {
        val minutes = curioRuntimeMinutes(item.runtime)
        when {
            minutes == null -> 0.0
            minutes <= CURIO_QUICK_MAX_MINUTES -> 0.6
            minutes <= CURIO_QUICK_MAX_MINUTES + 20 -> -0.6
            else -> -1.6
        }
    }
}

private fun String?.isCurioFamilyRating(): Boolean {
    val value = this?.trim()?.lowercase() ?: return false
    return value in CurioFamilyRatings
}

private fun MetaPreview.isMovieType(): Boolean =
    type.trim().lowercase() in CurioMovieTypes

private const val CURIO_ROW_SIZE = 12
private const val CURIO_MIN_ROW_SIZE = 3
private const val CURIO_DIVERSITY_THRESHOLD = 0.6
private const val CURIO_ROTATION_WEIGHT = 0.35
private const val CURIO_HIDDEN_GEM_MAX_VOTES = 20_000
private const val CURIO_HIDDEN_GEM_MAX_POPULARITY = 30.0
private const val CURIO_QUICK_MAX_MINUTES = 100

private val CurioYearRegex = Regex("(18|19|20|21)\\d{2}")
private val CurioMovieTypes = setOf("movie", "film")
private val CurioLightGenres = setOf("comedy", "family", "animation", "romance", "music")
private val CurioDarkGenres = setOf("horror", "thriller", "crime", "mystery", "drama", "war")
private val CurioEnglishLanguages = setOf("en", "eng", "english")
private val CurioAdultRatings = setOf("r", "tv-ma", "nc-17", "18", "18+", "mature")
private val CurioFamilyRatings = setOf(
    "g",
    "pg",
    "tv-g",
    "tv-y",
    "tv-y7",
    "tv-pg",
    "u",
    "all",
    "0+",
    "6+",
    "7+",
)
