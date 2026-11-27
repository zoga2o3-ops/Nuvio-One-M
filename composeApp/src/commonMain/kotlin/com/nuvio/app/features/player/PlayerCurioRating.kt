package com.nuvio.app.features.player

import com.nuvio.app.features.curio.CurioRatingTarget
import com.nuvio.app.features.curio.CurioStateRepository
import com.nuvio.app.features.curio.curioRatingAtSeasonBoundary
import com.nuvio.app.features.curio.shouldOfferCurioRating

internal fun PlayerScreenRuntime.isCurioRatingAtBoundary(): Boolean =
    curioRatingAtSeasonBoundary(
        isLiveTv = isLiveTvPlayback,
        isMovie = isMoviePlayback,
        isSeries = isSeries,
        activeSeasonNumber = activeSeasonNumber,
        nextEpisodeSeason = nextEpisodeInfo?.season,
        episodeListKnown = playerMetaVideos.isNotEmpty(),
    )

internal fun PlayerScreenRuntime.curioRatingTarget(): CurioRatingTarget? {
    if (!shouldOfferCurioRating(
            isEnded = playbackSnapshot.isEnded,
            isLiveTv = isLiveTvPlayback,
            isMovie = isMoviePlayback,
            isSeries = isSeries,
            activeSeasonNumber = activeSeasonNumber,
            nextEpisodeSeason = nextEpisodeInfo?.season,
            episodeListKnown = playerMetaVideos.isNotEmpty(),
        )
    ) {
        return null
    }
    return CurioRatingTarget(
        profileId = profileId,
        type = parentMetaType,
        id = parentMetaId,
        title = title,
        isSeries = isSeries,
        seasonNumber = activeSeasonNumber,
    )
}

/** Whether the end-of-playback prompt should keep automatic next-episode play waiting. */
internal fun PlayerScreenRuntime.isCurioRatingDue(): Boolean {
    if (!isCurioRatingAtBoundary()) return false
    val reactionKey = "${parentMetaType.trim().lowercase()}:${parentMetaId.trim().lowercase()}"
    val promptKey = if (isSeries && activeSeasonNumber != null) {
        "$reactionKey:season:$activeSeasonNumber"
    } else {
        reactionKey
    }
    return CurioStateRepository.isRatingPromptDue(profileId, promptKey, reactionKey)
}
