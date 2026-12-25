package com.nuvio.app.features.curio.engine

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.features.addons.RawHttpResponse
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.curio.CurioReaction
import com.nuvio.app.features.curio.CurioStateRepository
import com.nuvio.app.features.curio.CurioTraktQueueItem
import com.nuvio.app.features.trakt.TraktAuthRepository
import com.nuvio.app.features.trakt.parseTraktIsoDateTimeToEpochMs
import com.nuvio.app.features.tracking.TrackingProviderId
import com.nuvio.app.features.tracking.TrackingProviderRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** How Curio's three ratings map to Trakt's 1 to 10 stars, and back. Pure, so it is tested on its own. */
object TraktRatingMap {
    /** Loved is 9, Liked is 7 and Not for me is 3. Cleared removes the rating, so it has no stars. */
    fun toTrakt(rating: CurioRating): Int? = when (rating) {
        CurioRating.Loved -> 9
        CurioRating.Liked -> 7
        CurioRating.NotForMe -> 3
        CurioRating.Cleared -> null
    }

    /** 8 to 10 is Loved, 6 to 7 Liked and 1 to 4 Not for me. A 5 says nothing either way. */
    fun fromTrakt(stars: Int): CurioRating? = when (stars) {
        in 8..10 -> CurioRating.Loved
        in 6..7 -> CurioRating.Liked
        in 1..4 -> CurioRating.NotForMe
        else -> null
    }

    /** Whether a rating from Trakt should replace the local one: only when it is newer, or there is no local one. */
    fun remoteWins(localAt: Long?, remoteAt: Long): Boolean = localAt == null || remoteAt > localAt

    /** A permanent refusal is not retried: the title is unknown to Trakt, or the request itself is wrong. */
    fun isPermanentRefusal(httpCode: Int): Boolean = httpCode in 400..499 && httpCode != 408 && httpCode != 429
}

@Serializable
internal data class CurioTraktIds(val imdb: String? = null, val tmdb: Int? = null)

@Serializable
private class CurioTraktTitle(val title: String? = null, val year: Int? = null, val ids: CurioTraktIds? = null)

@Serializable
private class CurioTraktRatingRow(
    @SerialName("rated_at") val ratedAt: String? = null,
    val rating: Int? = null,
    val movie: CurioTraktTitle? = null,
    val show: CurioTraktTitle? = null,
)

@Serializable
internal data class CurioTraktMedia(val ids: CurioTraktIds, val rating: Int? = null)

@Serializable
internal data class CurioTraktBody(val movies: List<CurioTraktMedia>? = null, val shows: List<CurioTraktMedia>? = null)

/** One call to Trakt as [profileId]. Null when nobody is signed in or the call did not go through. */
private suspend fun traktCall(profileId: Int, method: String, path: String, body: String = ""): RawHttpResponse? = try {
    TraktAuthRepository.authorizedHeaders(profileId)?.let { headers ->
        httpRequestRaw(
            method = method,
            url = "https://api.trakt.tv/$path",
            headers = headers + ("Content-Type" to "application/json"),
            body = body,
            maxResponseBodyBytes = 8 * 1024 * 1024,
        )
    }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    InAppLogger.warn("CurioTrakt", "Trakt call failed: ${error::class.simpleName}")
    null
}

private inline fun <reified T> RawHttpResponse?.rows(): List<T> =
    this?.takeIf { it.status in 200..299 }?.let { runCatching { curioJson.decodeFromString<List<T>>(it.body) }.getOrNull() }.orEmpty()

private fun traktConnected(): Boolean = TrackingProviderRegistry.isAuthenticated(TrackingProviderId.TRAKT)

/** Trakt's recommendations for the signed-in account, empty when nobody is signed in. */
internal class CurioTraktRecommendations(private val profileId: () -> Int) : TraktRecommendations {
    override suspend fun recommended(): List<TraktPick> {
        if (!traktConnected()) return emptyList()
        val query = "limit=50&ignore_collected=true"
        return listOf("movies" to TitleKind.Movie, "shows" to TitleKind.Series).flatMap { (type, kind) ->
            traktCall(profileId(), "GET", "recommendations/$type?$query").rows<CurioTraktTitle>().mapNotNull { row ->
                val ids = row.ids ?: return@mapNotNull null
                TraktPick(kind, ids.imdb, ids.tmdb, row.title ?: return@mapNotNull null, row.year)
            }
        }
    }
}

/**
 * Ratings both ways, each direction off until the user turns it on.
 *
 * Import reads the account's film and show ratings and keeps the newer of each pair. Export sends Curio's
 * ratings through a queue: a rating that cannot be sent now (offline, signed out, a server error) stays
 * queued and is tried again, and one Trakt permanently refuses is dropped.
 */
internal object CurioTraktSync {
    /** Ratings that just came from Trakt, with the time Trakt gave them, so they are not sent straight back. */
    private val imported = CurioSyncMap<String, Long>()
    private val flushMutex = Mutex()

    /** Queues [key]'s rating to be sent, when sending is on and Trakt is connected. */
    suspend fun enqueue(profileId: Int, key: String, rating: CurioRating, ratedAt: Long? = null) {
        // A rating that has just come from Trakt is not sent straight back. It is recognised by its exact time, so a
        // later change made here to the same title is still sent.
        val importedKey = "$profileId|$key"
        if (ratedAt != null && imported[importedKey] == ratedAt) { imported.remove(importedKey); return }
        if (CurioStateRepository.current(profileId).traktExport != true || !traktConnected()) return
        CurioStateRepository.update(profileId) { state ->
            val rest = state.traktQueue.orEmpty().filter { it.key != key }
            state.copy(traktQueue = rest + CurioTraktQueueItem(key = key, rating = if (rating == CurioRating.Cleared) null else rating.name))
        }
        flushQueue(profileId)
    }

    /** Sends what is queued. Safe to call often; does nothing when sending is off or Trakt is not connected. */
    suspend fun flushQueue(profileId: Int) = flushMutex.withLock {
        val state = CurioStateRepository.current(profileId)
        if (state.traktExport != true || !traktConnected()) return@withLock
        for (item in state.traktQueue.orEmpty().filter { it.attempts < MAX_ATTEMPTS }) {
            val body = traktBodyFor(item)
            if (body == null) {
                drop(profileId, item)
                continue
            }
            val path = if (starsOf(item) == null) "sync/ratings/remove" else "sync/ratings"
            val response = traktCall(profileId, "POST", path, curioJson.encodeToString(body))
            when {
                response == null -> bump(profileId, item)
                response.status in 200..299 || TraktRatingMap.isPermanentRefusal(response.status) -> drop(profileId, item)
                else -> bump(profileId, item)
            }
        }
        // Anything that kept failing is given up on, so the queue cannot grow forever.
        CurioStateRepository.update(profileId) { s ->
            if (s.traktQueue.orEmpty().none { it.attempts >= MAX_ATTEMPTS }) s
            else s.copy(traktQueue = s.traktQueue.orEmpty().filter { it.attempts < MAX_ATTEMPTS })
        }
    }

    /** Pulls ratings from Trakt. Returns how many changed here. A newer local rating is kept. */
    suspend fun importRatings(profileId: Int): Int {
        val current = CurioStateRepository.current(profileId)
        if (current.traktImport != true || !traktConnected()) return 0
        var changed = 0
        val times = current.ratedAt.orEmpty()
        // Ratings still waiting to be sent are newer than anything Trakt holds for them.
        val queued = current.traktQueue.orEmpty().mapTo(HashSet()) { it.key }
        for ((type, kind) in listOf("movies" to TitleKind.Movie, "shows" to TitleKind.Series)) {
            val rows = traktCall(profileId, "GET", "sync/ratings/$type?page=1&limit=1000").rows<CurioTraktRatingRow>()
            for (row in rows) {
                val rating = TraktRatingMap.fromTrakt(row.rating ?: continue) ?: continue
                val key = keyOf(kind, (row.movie?.ids ?: row.show?.ids) ?: continue) ?: continue
                if (key in queued) continue
                val remoteAt = row.ratedAt?.let(::parseTraktIsoDateTimeToEpochMs) ?: continue
                val localHas = key in current.loved || key in current.liked || key in current.dismissed
                if (!TraktRatingMap.remoteWins(if (localHas) times[key] ?: 0L else null, remoteAt)) continue
                val (already, reaction) = when (rating) {
                    CurioRating.Loved -> (key in current.loved) to CurioReaction.Loved
                    CurioRating.Liked -> (key in current.liked) to CurioReaction.Liked
                    else -> (key in current.dismissed) to CurioReaction.Hidden
                }
                if (already) continue
                imported["$profileId|$key"] = remoteAt
                CurioStateRepository.react(profileId, key, reaction, at = remoteAt)
                changed++
            }
        }
        return changed
    }

    /** Only this exact entry goes: the title may have been rated again while it was being sent. */
    private fun drop(profileId: Int, item: CurioTraktQueueItem) = CurioStateRepository.update(profileId) { s ->
        s.copy(traktQueue = s.traktQueue.orEmpty().filterNot { it.key == item.key && it.rating == item.rating })
    }

    private fun bump(profileId: Int, item: CurioTraktQueueItem) = CurioStateRepository.update(profileId) { s ->
        s.copy(traktQueue = s.traktQueue.orEmpty().map { if (it.key == item.key) it.copy(attempts = it.attempts + 1) else it })
    }

    private fun keyOf(kind: TitleKind, ids: CurioTraktIds): String? = when {
        !ids.imdb.isNullOrBlank() -> TitleKeys.imdbKey(kind, ids.imdb)
        ids.tmdb != null -> TitleKeys.tmdbKey(kind, ids.tmdb)
        else -> null
    }

    private const val MAX_ATTEMPTS = 6
}

private fun starsOf(item: CurioTraktQueueItem): Int? =
    item.rating?.let { name -> CurioRating.entries.firstOrNull { it.name == name } }?.let(TraktRatingMap::toTrakt)

/** What Trakt is sent for one queued rating, or null when the title has no id Trakt knows. */
internal fun traktBodyFor(item: CurioTraktQueueItem): CurioTraktBody? {
    val kind = TitleKeys.kindOf(item.key) ?: return null
    val id = TitleKeys.idOf(item.key)
    val ids = when {
        TitleKeys.isImdb(id) -> CurioTraktIds(imdb = id)
        id.startsWith("tmdb:") -> CurioTraktIds(tmdb = id.removePrefix("tmdb:").toIntOrNull() ?: return null)
        else -> return null
    }
    val media = CurioTraktMedia(ids = ids, rating = starsOf(item))
    return if (kind == TitleKind.Movie) CurioTraktBody(movies = listOf(media)) else CurioTraktBody(shows = listOf(media))
}
