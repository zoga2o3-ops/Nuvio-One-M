package com.nuvio.app.features.curio

import com.nuvio.app.features.curio.engine.CurioPick as EnginePick
import com.nuvio.app.features.curio.engine.TitleKeys
import com.nuvio.app.features.curio.engine.curioOneDecimal
import com.nuvio.app.features.home.MetaPreview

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

/** One title Curio picked, as the page and Home draw it. */
data class CurioPick(
    val item: MetaPreview,
    /** Why it was picked, in one line: "Because you loved Arrival", "Hidden gem · 7.9". */
    val reason: String,
    /** The engine's own key for the title, which ratings and reports are filed under. */
    val key: String,
)

/** An engine pick as the rest of the app shows a title. */
internal fun EnginePick.toPhonePick(): CurioPick = CurioPick(
    item = MetaPreview(
        id = metaId,
        type = metaType,
        name = title,
        poster = poster,
        banner = backdrop,
        logo = logo,
        landscapePoster = backdrop,
        description = overview,
        releaseInfo = year?.toString(),
        imdbRating = rating?.takeIf { it > 0f }?.let(::curioOneDecimal),
        genres = genres,
        runtime = runtimeMinutes?.takeIf { it > 0 }?.let { if (it >= 60) "${it / 60}h ${it % 60}m" else "${it}m" },
        ageRating = certification,
    ),
    reason = reason,
    key = key,
)

/** What this profile has said about titles: loved, liked, or never show me this again. */
data class CurioReactions(
    val loved: Set<String> = emptySet(),
    val liked: Set<String> = emptySet(),
    val hidden: Set<String> = emptySet(),
) {
    fun isHidden(key: String): Boolean = key in hidden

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

/** The stable identity of a title across sources: kind plus id, lowercased. */
internal fun curioKeyFor(kind: CurioKind, id: String): String = "${kind.key}:${TitleKeys.normalizeId(id)}"

/** The key for a title of any addon's [type], so "tv" and "anime" are filed with series. */
internal fun curioKeyFor(type: String, id: String): String =
    curioKindOf(type)?.let { curioKeyFor(it, id) } ?: "${type.trim().lowercase()}:${id.trim().lowercase()}"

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
