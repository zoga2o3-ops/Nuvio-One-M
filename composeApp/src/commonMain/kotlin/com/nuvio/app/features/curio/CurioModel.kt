package com.nuvio.app.features.curio

import com.nuvio.app.features.home.MetaPreview

/**
 * Curio's types, ported from the TV app (core/curio/CurioEngine.kt). Everything here is pure: the engine has no
 * network, no storage and no UI, so it can be unit tested and stays identical to the TV ranking.
 */

/** Which half of the shelf a title belongs to. An anime is a series as far as the shelf is concerned. */
enum class CurioKind(val key: String) {
    Movie("movie"),
    Series("series"),
}

/** The filters beside All, Films and Series. Each is a fixed rule over how a title is tagged. */
enum class CurioFilter { Documentary, Anime }

/** The chips above the page: All, Movies and Series choose a kind; Documentary and Anime choose a filter. */
enum class CurioContentType(val kind: CurioKind?, val filter: CurioFilter?) {
    All(null, null),
    Movies(CurioKind.Movie, null),
    Series(CurioKind.Series, null),
    Documentary(null, CurioFilter.Documentary),
    Anime(null, CurioFilter.Anime),
}

/** The quick answer to "what do I feel like", which reorders the shelf. */
enum class CurioMood(val storageKey: String) {
    ForYou("for_you"),
    FeelGood("feel_good"),
    Cozy("cozy"),
    Funny("funny"),
    Romantic("romantic"),
    Moving("moving"),
    Scary("scary"),
    Thriller("thriller"),
    Gritty("gritty"),
    MindBending("mind_bending"),
    Strange("strange"),
    HiddenGems("hidden_gems"),
    Family("family"),
    International("international"),
    Quick("quick");

    companion object {
        fun fromStorageKey(value: String?): CurioMood =
            entries.firstOrNull { it.storageKey == value } ?: ForYou
    }
}

/** Why a title is on the shelf, so the row can say it in plain words. */
sealed interface CurioReason {
    /** The row itself is a taste, so no per-title reason is needed. */
    data class Taste(val cluster: String) : CurioReason
    data class Genre(val genre: String) : CurioReason
    data object HiddenGem : CurioReason
    data object NewRelease : CurioReason
    data object Popular : CurioReason
}

/** One watched title, weighted by how it was watched and how it was rated. */
data class CurioSeed(
    val id: String,
    val name: String,
    val kind: CurioKind,
    val genres: Set<String>,
    val weight: Double,
    /** Position in the history, 0 being the most recent. Recency decays the weight. */
    val recency: Int,
) {
    /** A recent, finished, loved title pulls much harder than an old one abandoned early. */
    val strength: Double get() = weight / (recency.coerceAtLeast(0) + 1.0)
}

/** Watched titles that belong together, with a name built from what they share. */
data class CurioTaste(
    val name: String,
    val seeds: List<CurioSeed>,
    val genres: Set<String>,
)

data class CurioCandidate(
    val item: MetaPreview,
    val kind: CurioKind,
    /** Names of the seeds this title was recommended from, where the source said so. */
    val relatedTo: Set<String> = emptySet(),
)

data class CurioPick(
    val item: MetaPreview,
    val reason: CurioReason,
    /** The taste the title was ranked under, so the page can say which watched titles it came from. */
    val taste: CurioTaste? = null,
)

data class CurioRow(
    val taste: CurioTaste?,
    val kind: CurioKind?,
    val picks: List<CurioPick>,
)

/** The whole shelf: rows for films and rows for series, built once per refresh. */
data class CurioDeck(
    val movieRows: List<CurioRow> = emptyList(),
    val seriesRows: List<CurioRow> = emptyList(),
) {
    val isEmpty: Boolean get() = movieRows.isEmpty() && seriesRows.isEmpty()

    fun rowsFor(kind: CurioKind?): List<CurioRow> = when (kind) {
        CurioKind.Movie -> movieRows
        CurioKind.Series -> seriesRows
        null -> movieRows + seriesRows
    }
}

/** One entry of the profile's watch history, as the engine reads it. */
data class CurioHistoryEntry(
    val contentId: String,
    val name: String,
    val contentType: String,
    val season: Int?,
    val episode: Int?,
    val lastWatched: Long,
    /** Share of the title watched, 0..1. */
    val progressFraction: Float,
    /** Playback position in ms; anything above zero means it was started. */
    val position: Long,
    /** Whether the title was marked finished. */
    val completed: Boolean,
)

/** What this profile has said about titles: loved, liked, or never show me this again. */
data class CurioReactions(
    val loved: Set<String> = emptySet(),
    val liked: Set<String> = emptySet(),
    val hidden: Set<String> = emptySet(),
) {
    fun isHidden(key: String): Boolean = key in hidden

    /** How much a reaction lifts a title in the ranking. Hidden titles are never scored. */
    fun strength(key: String): Double = when (key) {
        in loved -> 1.5
        in liked -> 0.8
        else -> 0.0
    }

    /**
     * Genres this profile has turned down, counted from the titles it hid. A lean rather than a rule: a few
     * rejected films say "not this one", not "never this kind".
     */
    fun dislikedGenres(titles: Collection<List<String>>): Map<String, Int> {
        val counts = HashMap<String, Int>()
        titles.forEach { genres ->
            genres.map(::normalize).distinct().forEach { genre ->
                counts[genre] = (counts[genre] ?: 0) + 1
            }
        }
        return counts
    }

    /** How much a title is held back for the genres this profile turned down, 0 down to -1. */
    fun dislikePenalty(genres: Collection<String>, disliked: Map<String, Int>): Double {
        if (disliked.isEmpty()) return 0.0
        val hits = genres.map(::normalize).distinct().sumOf { disliked[it] ?: 0 }
        return -(hits.coerceAtMost(CURIO_DISLIKE_MAX_HITS) * CURIO_DISLIKE_PER_HIT)
    }

    /**
     * Applies a reaction, clearing any opposing one: a title cannot be both loved and liked, and hiding it
     * removes it from both.
     */
    fun withReaction(key: String, reaction: CurioReaction): CurioReactions = when (reaction) {
        CurioReaction.Loved -> copy(loved = loved + key, liked = liked - key, hidden = hidden - key)
        CurioReaction.Liked -> copy(liked = liked + key, loved = loved - key, hidden = hidden - key)
        CurioReaction.Hidden -> copy(hidden = hidden + key, loved = loved - key, liked = liked - key)
        CurioReaction.Cleared -> copy(loved = loved - key, liked = liked - key, hidden = hidden - key)
    }
}

enum class CurioReaction { Loved, Liked, Hidden, Cleared }

/** One rejection is worth this much against a title of the same genre. Small on purpose: it reorders, not excludes. */
internal const val CURIO_DISLIKE_PER_HIT = 0.22

/** Rejections stop counting past this many, so a whole genre cannot be buried by sheer volume. */
internal const val CURIO_DISLIKE_MAX_HITS = 4

/** The stable identity of a title across sources: kind plus id, lowercased. */
internal fun curioKeyFor(kind: CurioKind, id: String): String = "${kind.key}:${id.trim().lowercase()}"

/** The key a title is remembered under, or null when Curio does not rank it (only films and series are). */
internal fun curioKeyOf(item: MetaPreview): String? = curioKindOf(item.type)?.let { curioKeyFor(it, item.id) }

internal fun curioKindOf(type: String): CurioKind? = when (type.trim().lowercase()) {
    "movie", "film" -> CurioKind.Movie
    "series", "show", "tv", "tvshow", "anime" -> CurioKind.Series
    else -> null
}

internal fun normalize(value: String): String = value.trim().lowercase()

/** The title's IMDb-style rating as a number, or null when it has none. */
internal fun curioRatingOf(item: MetaPreview): Double? = item.imdbRating?.trim()?.toDoubleOrNull()
