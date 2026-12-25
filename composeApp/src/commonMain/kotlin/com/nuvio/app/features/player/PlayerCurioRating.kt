package com.nuvio.app.features.player

import com.nuvio.app.features.curio.CurioRatingTarget
import com.nuvio.app.features.curio.CurioStateRepository
import com.nuvio.app.features.curio.curioKeyFor
import com.nuvio.app.features.curio.curioRatingAtSeasonBoundary
import com.nuvio.app.features.curio.isCurioPromptNearEnd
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
    return CurioStateRepository.isRatingPromptDue(profileId, curioPromptKey(), curioReactionKey())
}

internal fun PlayerScreenRuntime.curioExitTarget(): CurioRatingTarget? =
    if (showCurioExitPrompt) {
        CurioRatingTarget(
            profileId = profileId,
            type = parentMetaType,
            id = parentMetaId,
            title = title,
            isSeries = isSeries,
            seasonNumber = activeSeasonNumber,
        )
    } else {
        null
    }

/** Backing out near the end offers the same prompt instead of waiting for the credits. */
internal fun PlayerScreenRuntime.isCurioExitPromptDue(): Boolean {
    if (isMiniPresentation || isPartyControlLocked || playbackSnapshot.isEnded) return false
    if (!isCurioRatingAtBoundary()) return false
    if (!isCurioPromptNearEnd(playbackSnapshot.positionMs, playbackSnapshot.durationMs)) return false
    return CurioStateRepository.isRatingPromptDue(profileId, curioPromptKey(), curioReactionKey())
}

internal fun PlayerScreenRuntime.requestPlayerExit() {
    if (showCurioExitPrompt) {
        CurioStateRepository.markPrompted(profileId, curioPromptKey())
        finishCurioExitPrompt()
        return
    }
    if (isCurioExitPromptDue()) {
        flushWatchProgress()
        showCurioExitPrompt = true
        return
    }
    flushWatchProgress()
    args.onBack()
}

internal fun PlayerScreenRuntime.finishCurioExitPrompt() {
    showCurioExitPrompt = false
    flushWatchProgress()
    args.onBack()
}

private fun PlayerScreenRuntime.curioReactionKey(): String =
    curioKeyFor(parentMetaType, parentMetaId)

private fun PlayerScreenRuntime.curioPromptKey(): String {
    val reactionKey = curioReactionKey()
    return if (isSeries && activeSeasonNumber != null) {
        "$reactionKey:season:$activeSeasonNumber"
    } else {
        reactionKey
    }
}
