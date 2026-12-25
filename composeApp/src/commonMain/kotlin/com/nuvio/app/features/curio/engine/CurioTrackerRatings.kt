package com.nuvio.app.features.curio.engine

import com.nuvio.app.features.curio.CurioStateRepository
import com.nuvio.app.features.tracking.TrackingExternalIds
import com.nuvio.app.features.tracking.TrackingMediaKind
import com.nuvio.app.features.tracking.TrackingProviderId
import com.nuvio.app.features.tracking.TrackingProviderRegistry
import com.nuvio.app.features.tracking.TrackingRatingScope
import com.nuvio.app.features.tracking.TrackingRatingTarget
import com.nuvio.app.features.tracking.UserRatingProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Sends Curio's ratings to the other trackers the profile has connected, such as Simkl, AniList and MDBList.
 *
 * Trakt is not here. It has its own two-way sync with a queue ([CurioTraktSync]). These trackers take a rating only.
 * It is off until the user turns on "Send ratings to other trackers", and it sends what is rated from now on, not
 * what was rated before. A send that fails is tried once more shortly after; it is not queued across restarts.
 */
internal object CurioTrackerRatings {
    /** The connected trackers other than Trakt that take a rating, in a steady order. */
    private fun targets(): List<UserRatingProvider> = TrackingProviderRegistry.connectedUserRatingProviders()
        .filter { it.providerId != TrackingProviderId.TRAKT }
        .sortedBy { it.providerId.ordinal }

    /** The display names of [targets], following sign-in and sign-out. Empty when none is connected. */
    val connectedNames: Flow<List<String>> = TrackingProviderRegistry.connectedProviderIds
        .map { targets().mapNotNull { TrackingProviderRegistry.authProvider(it.providerId)?.descriptor?.displayName } }
        .distinctUntilChanged()

    /** Sends [rating] for [key] to every target that can take it. A cleared rating removes it. */
    suspend fun send(profileId: Int, key: String, rating: CurioRating) {
        if (CurioStateRepository.current(profileId).trackersExport != true) return
        val target = curioRatingTarget(key) ?: return
        val stars = if (rating == CurioRating.Cleared) null else TraktRatingMap.toTrakt(rating)
        for (provider in targets()) {
            if (target.scope !in provider.supportedScopes || !provider.canRate(target)) continue
            if (!trySend(provider, profileId, target, stars)) {
                delay(RETRY_DELAY_MS)
                trySend(provider, profileId, target, stars)
            }
        }
    }

    private suspend fun trySend(provider: UserRatingProvider, profileId: Int, target: TrackingRatingTarget, stars: Int?): Boolean =
        try {
            val normalized = provider.normalize(target)
            if (stars == null) provider.removeRating(profileId, normalized) else provider.setRating(profileId, normalized, stars)
            true
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            false
        }

    private const val RETRY_DELAY_MS = 20_000L
}

/**
 * The tracking target for a Curio key such as "movie:tt0133093" or "series:tmdb:1396", or null when the
 * key has no id a tracker could use. Curio keys carry no title, so the id alone identifies it.
 */
internal fun curioRatingTarget(key: String): TrackingRatingTarget? {
    val movie = (TitleKeys.kindOf(key) ?: return null) == TitleKind.Movie
    val id = TitleKeys.idOf(key)
    val ids = when {
        TitleKeys.isImdb(id) -> TrackingExternalIds(imdb = id)
        id.startsWith("tmdb:") -> TrackingExternalIds(tmdb = id.removePrefix("tmdb:").toLongOrNull() ?: return null)
        else -> return null
    }
    return TrackingRatingTarget(
        scope = if (movie) TrackingRatingScope.MOVIE else TrackingRatingScope.SHOW,
        kind = if (movie) TrackingMediaKind.MOVIE else TrackingMediaKind.SHOW,
        ids = ids,
    )
}
