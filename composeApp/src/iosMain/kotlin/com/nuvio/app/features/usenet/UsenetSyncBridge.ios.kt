package com.nuvio.app.features.usenet

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject

/**
 * iOS has no Usenet sync engine of its own yet. The setup still carries the Usenet entries
 * saved by other devices so syncing from iOS never drops them.
 */
internal actual object UsenetSyncBridge {
    private val syncOn = MutableStateFlow(false)
    private val changeCount = MutableStateFlow(0)

    actual val isOn: StateFlow<Boolean> = syncOn
    actual val changes: StateFlow<Int> = changeCount

    actual fun setOn(on: Boolean) {
        syncOn.value = on
    }

    actual fun export(setup: JsonObject): JsonObject = setup

    actual fun import(setup: JsonObject, known: JsonObject?) = Unit

    actual fun carry(setup: JsonObject, saved: JsonObject, removed: Set<String>): JsonObject {
        val extra = saved.filterKeys { it in USENET_SYNC_KEYS && it !in setup && it !in removed }
        return if (extra.isEmpty()) setup else JsonObject(setup + extra)
    }

    actual fun needsFirstRead(saved: JsonObject): Boolean = false

    actual fun removed(): Set<String> = emptySet()

    actual fun forgetRemoved(ids: Set<String>) = Unit

    actual fun hasAny(setup: JsonObject): Boolean = USENET_SYNC_KEYS.any { setup[it] != null }
}
