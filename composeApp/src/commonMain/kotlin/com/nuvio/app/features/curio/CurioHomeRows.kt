package com.nuvio.app.features.curio

/**
 * The Curio rows on Home and their settings keys, ported from the TV app (core/curio/CurioHomePicks.kt).
 * Movies and Series have a row for every mood; Documentaries and Anime have one row each.
 */
enum class CurioHomeType(val storageKey: String) {
    Movie("movie"),
    Series("series"),
    Documentary("documentary"),
    Anime("anime");

    /** Whether this kind has a row for each mood. */
    val hasMoods: Boolean get() = this == Movie || this == Series
}

/** The settings key of a Curio Home row. A kind without moods has one row, which is For you. */
fun curioRowHomeKey(section: CurioHomeType, mood: CurioMood): String =
    if (section.hasMoods) "curio_home_${section.storageKey}_${mood.storageKey}"
    else "curio_home_${section.storageKey}"

/** Every Curio row key, in the order Curio settings lists them. */
internal fun curioAllRowKeys(): List<String> = CurioHomeType.entries.flatMap { section ->
    if (section.hasMoods) CurioMood.entries.map { mood -> curioRowHomeKey(section, mood) }
    else listOf(curioRowHomeKey(section, CurioMood.ForYou))
}

/** The name of a mood in Curio settings and on its Home row. */
internal fun CurioMood.homeRowTitle(): String = when (this) {
    CurioMood.ForYou -> "For you"
    CurioMood.FeelGood -> "Feel-good"
    CurioMood.Cozy -> "Cozy"
    CurioMood.Funny -> "Funny"
    CurioMood.Romantic -> "Romantic"
    CurioMood.Moving -> "Moving"
    CurioMood.Scary -> "Scary"
    CurioMood.Thriller -> "Thriller"
    CurioMood.Gritty -> "Gritty"
    CurioMood.MindBending -> "Mind-bending"
    CurioMood.Strange -> "Strange"
    CurioMood.HiddenGems -> "Hidden gems"
    CurioMood.Family -> "Family"
    CurioMood.International -> "International"
    CurioMood.Quick -> "Quick"
}

/** The name of a kind in Curio settings. */
internal fun CurioHomeType.homeRowTitle(): String = when (this) {
    CurioHomeType.Movie -> "Movies"
    CurioHomeType.Series -> "Series"
    CurioHomeType.Documentary -> "Documentaries"
    CurioHomeType.Anime -> "Anime"
}
