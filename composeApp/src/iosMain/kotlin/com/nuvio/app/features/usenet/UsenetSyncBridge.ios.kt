package com.nuvio.app.features.usenet

import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject

/** iOS [UsenetSyncBridge]: Google Drive sync of the Usenet servers and indexers. */
internal actual object UsenetSyncBridge {
    private val sync: IosUsenetSync get() = UsenetPlatform.sync

    actual val isOn: StateFlow<Boolean> get() = sync.isOn
    actual val changes: StateFlow<Int> get() = sync.changes

    actual fun setOn(on: Boolean) {
        sync.setOn(on)
    }

    actual fun export(setup: JsonObject): JsonObject = sync.export(setup, profiles())

    actual fun import(setup: JsonObject, known: JsonObject?) {
        if (sync.import(setup, profiles(), known)) UsenetRepository.reloadAfterSync()
    }

    actual fun carry(setup: JsonObject, saved: JsonObject, removed: Set<String>): JsonObject =
        sync.carry(setup, saved, removed)

    actual fun needsFirstRead(saved: JsonObject): Boolean = sync.needsFirstRead(saved, profiles())

    actual fun removed(): Set<String> = sync.removed(profiles())

    actual fun forgetRemoved(ids: Set<String>) {
        sync.forgetRemoved(ids)
    }

    actual fun hasAny(setup: JsonObject): Boolean = sync.hasAny(setup)

    private fun profiles(): Set<Int> =
        ProfileRepository.state.value.profiles.mapTo(mutableSetOf(1, ProfileRepository.activeProfileId)) {
            it.profileIndex
        }
}
