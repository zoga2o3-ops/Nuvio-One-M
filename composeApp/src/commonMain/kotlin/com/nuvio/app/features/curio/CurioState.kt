package com.nuvio.app.features.curio

import com.nuvio.app.features.curio.engine.CurioWeights
import com.nuvio.app.features.curio.engine.RawRating
import com.nuvio.app.features.curio.engine.CurioRating
import com.nuvio.app.features.curio.engine.TasteProfile
import com.nuvio.app.features.curio.engine.curioNowMs
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock

@Serializable
internal data class CurioStoredState(
    val dismissed: List<String> = emptyList(),
    val loved: List<String> = emptyList(),
    val liked: List<String> = emptyList(),
    val mood: String? = null,
    /** Titles already asked about at the end of playback. */
    val prompted: List<String> = emptyList(),
    /** Whether Curio plays trailers on its page. Null means on, as on TV. */
    val trailers: Boolean? = null,
    /** Whether Curio's trailers play muted. Null means with sound, as on TV. */
    val trailersMuted: Boolean? = null,
    /** The Curio Home rows switched on, by key (see [curioRowHomeKey]). Null means Movies for you only, as on TV. */
    val homeRows: List<String>? = null,
    /** When each rating was given, by title key. Ratings from before this was kept have no entry. */
    val ratedAt: Map<String, Long>? = null,
    /** When this device first started keeping rating times: the age given to a rating that has none. */
    val ratingsEpoch: Long? = null,
    /** Whether to ask how a film or season was at the end. Null means on, as on TV. */
    val askAfterWatching: Boolean? = null,
    /** Whether ratings are read from Trakt, and sent to it. Null means off. */
    val traktImport: Boolean? = null,
    val traktExport: Boolean? = null,
    /** Ratings waiting to be sent to Trakt. */
    val traktQueue: List<CurioTraktQueueItem>? = null,
    /** Whether ratings are sent to the other connected trackers. Null means off. */
    val trackersExport: Boolean? = null,
) {
    /** The Home keys of every switched-on row, in the order Curio settings lists them. */
    fun homeRowKeys(): List<String> {
        val chosen = homeRows?.toSet() ?: setOf(curioRowHomeKey(CurioHomeType.Movie, CurioMood.ForYou))
        return curioAllRowKeys().filter { it in chosen }
    }

    fun dismissedKeys(): Set<String> = dismissed.toSet()

    fun reactions(): CurioReactions = CurioReactions(
        loved = loved.toSet(),
        liked = liked.toSet(),
        hidden = dismissed.toSet(),
    )

    fun mood(): CurioMood = CurioMood.fromStorageKey(mood)
}

/** One rating waiting to be sent to Trakt. A null [rating] removes it there. */
@Serializable
internal data class CurioTraktQueueItem(val key: String, val rating: String? = null, val attempts: Int = 0)

/** The ratings as the engine reads them. One with no saved time is as old as the day times were first kept. */
internal fun CurioStoredState.rawRatings(nowMs: Long): List<RawRating> {
    val times = ratedAt.orEmpty()
    val unknown = ratingsEpoch ?: (nowMs - CurioWeights.UNKNOWN_WATCH_AGE_DAYS * TasteProfile.DAY_MS)
    fun rows(keys: List<String>, rating: CurioRating) = keys.map { RawRating(it, rating, times[it] ?: unknown) }
    return rows(loved, CurioRating.Loved) + rows(liked, CurioRating.Liked) + rows(dismissed, CurioRating.NotForMe)
}

/** Keeps the rating times in step with the ratings: [key] gets [at] while it is rated, and loses its time when it is not. */
private fun CurioStoredState.stamped(key: String, at: Long): CurioStoredState {
    val rated = key in loved || key in liked || key in dismissed
    return copy(
        ratedAt = if (rated) ratedAt.orEmpty() + (key to at) else ratedAt.orEmpty() - key,
        ratingsEpoch = ratingsEpoch ?: at,
    )
}

/** Applies a rating from the page or its menu: Loved, Liked, Not for me (hidden) or Cleared, as on TV. */
internal fun CurioStoredState.withRating(key: String, reaction: CurioReaction, at: Long = curioNowMs()): CurioStoredState {
    val changed = reactions().withReaction(key, reaction)
    return copy(
        loved = changed.loved.toList(),
        liked = changed.liked.toList(),
        dismissed = changed.hidden.toList(),
    ).stamped(key, at)
}

internal fun CurioStoredState.isRatingPromptDue(
    promptKey: String,
    reactionKey: String = promptKey,
): Boolean = askAfterWatching != false &&
    promptKey !in prompted &&
    reactionKey !in loved &&
    reactionKey !in liked &&
    reactionKey !in dismissed

internal object CurioStateCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun decode(raw: String?): CurioStoredState {
        val payload = raw?.takeIf(String::isNotBlank) ?: return CurioStoredState()
        return runCatching { json.decodeFromString<CurioStoredState>(payload) }
            .getOrDefault(CurioStoredState())
    }

    fun encode(state: CurioStoredState): String = json.encodeToString(state)
}

internal fun curioDayRotationSeed(): Int =
    (Clock.System.now().toEpochMilliseconds() / 86_400_000L).toInt()

internal fun curioCurrentYear(): Int =
    Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).year

internal enum class CurioReactionAction {
    ToggleLove,
    ToggleLike,
    Hide,
}

internal fun CurioStoredState.withReaction(
    key: String,
    action: CurioReactionAction,
    at: Long = curioNowMs(),
): CurioStoredState = when (action) {
    CurioReactionAction.ToggleLove -> copy(
        loved = if (key in loved) loved - key else (loved + key).distinct(),
        liked = liked - key,
    )
    CurioReactionAction.ToggleLike -> copy(
        liked = if (key in liked) liked - key else (liked + key).distinct(),
        loved = loved - key,
    )
    CurioReactionAction.Hide -> copy(
        dismissed = (dismissed + key).distinct(),
        loved = loved - key,
        liked = liked - key,
    )
}.stamped(key, at)

/** Keeps Home and the Curio page reading the same profile state within a session. */
internal object CurioStateRepository {
    private val lock = SynchronizedObject()
    private val states = mutableMapOf<Int, CurioStoredState>()
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun current(profileId: Int): CurioStoredState = synchronized(lock) {
        states.getOrPut(profileId) { CurioStateCodec.decode(CurioStorage.load(profileId)) }
    }

    /**
     * Changes the saved state. The change is worked out from what is saved now, so a rating and a Trakt sync running
     * at the same time cannot undo one another.
     */
    fun update(profileId: Int, change: (CurioStoredState) -> CurioStoredState) {
        val changed = synchronized(lock) {
            val before = states.getOrPut(profileId) { CurioStateCodec.decode(CurioStorage.load(profileId)) }
            val after = change(before)
            if (after == before) {
                false
            } else {
                states[profileId] = after
                CurioStorage.save(profileId, CurioStateCodec.encode(after))
                true
            }
        }
        if (changed) _revision.update { it + 1 }
    }

    fun react(profileId: Int, key: String, reaction: CurioReaction, at: Long = curioNowMs()) =
        update(profileId) { it.withRating(key, reaction, at) }

    fun isRatingPromptDue(
        profileId: Int,
        promptKey: String,
        reactionKey: String = promptKey,
    ): Boolean = current(profileId).isRatingPromptDue(promptKey, reactionKey)

    fun markPrompted(profileId: Int, promptKey: String) =
        update(profileId) { it.copy(prompted = (it.prompted + promptKey).distinct()) }

    fun reactAndMarkPrompted(
        profileId: Int,
        reactionKey: String,
        promptKey: String,
        action: CurioReactionAction,
    ) = update(profileId) { state ->
        state.withReaction(reactionKey, action).copy(prompted = (state.prompted + promptKey).distinct())
    }
}
