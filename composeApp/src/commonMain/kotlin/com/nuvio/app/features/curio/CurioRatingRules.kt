package com.nuvio.app.features.curio

/** The title a finished playback should ask about. */
data class CurioRatingTarget(
    val profileId: Int,
    val type: String,
    val id: String,
    val title: String,
    val isSeries: Boolean,
    val seasonNumber: Int? = null,
) {
    /** Reactions always belong to the whole show or movie. */
    val reactionKey: String get() = "${type.trim().lowercase()}:${id.trim().lowercase()}"

    /** The prompt is remembered once per season for a series, once per movie otherwise. */
    val promptKey: String
        get() = if (isSeries && seasonNumber != null) "$reactionKey:season:$seasonNumber" else reactionKey
}

internal fun shouldOfferCurioRating(
    isEnded: Boolean,
    isLiveTv: Boolean,
    isMovie: Boolean,
    isSeries: Boolean,
    activeSeasonNumber: Int?,
    nextEpisodeSeason: Int?,
    episodeListKnown: Boolean,
): Boolean = isEnded && curioRatingAtSeasonBoundary(
    isLiveTv = isLiveTv,
    isMovie = isMovie,
    isSeries = isSeries,
    activeSeasonNumber = activeSeasonNumber,
    nextEpisodeSeason = nextEpisodeSeason,
    episodeListKnown = episodeListKnown,
)

/**
 * True when the current episode is the last of its season (or of the series), or when the
 * playback is a movie. Used both for the prompt and to hold off automatic next-episode play.
 */
internal fun curioRatingAtSeasonBoundary(
    isLiveTv: Boolean,
    isMovie: Boolean,
    isSeries: Boolean,
    activeSeasonNumber: Int?,
    nextEpisodeSeason: Int?,
    episodeListKnown: Boolean,
): Boolean {
    if (isLiveTv) return false
    if (isMovie) return true
    if (!isSeries) return false
    return when {
        episodeListKnown -> nextEpisodeSeason == null ||
            (activeSeasonNumber != null && nextEpisodeSeason != activeSeasonNumber)
        else -> activeSeasonNumber != null &&
            nextEpisodeSeason != null &&
            nextEpisodeSeason != activeSeasonNumber
    }
}

/** True once the viewer is far enough through a title that backing out should offer a rating. */
internal fun isCurioPromptNearEnd(positionMs: Long, durationMs: Long): Boolean {
    if (durationMs <= 0L) return false
    val position = positionMs.coerceIn(0L, durationMs)
    return position.toDouble() / durationMs >= CURIO_PROMPT_NEAR_END_FRACTION
}

private const val CURIO_PROMPT_NEAR_END_FRACTION = 0.88
