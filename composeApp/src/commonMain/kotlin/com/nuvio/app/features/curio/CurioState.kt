package com.nuvio.app.features.curio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
) {
    fun dismissedKeys(): Set<String> = dismissed.toSet()

    fun reactions(): CurioReactions = CurioReactions(
        loved = loved.toSet(),
        liked = liked.toSet(),
        hidden = dismissed.toSet(),
    )

    fun mood(): CurioMood = CurioMood.fromStorageKey(mood)
}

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
}

/** Keeps Home and the Curio page reading the same profile state within a session. */
internal object CurioStateRepository {
    private val states = mutableMapOf<Int, CurioStoredState>()
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun current(profileId: Int): CurioStoredState =
        states.getOrPut(profileId) { CurioStateCodec.decode(CurioStorage.load(profileId)) }

    fun save(profileId: Int, state: CurioStoredState) {
        states[profileId] = state
        CurioStorage.save(profileId, CurioStateCodec.encode(state))
        _revision.value += 1
    }
}
