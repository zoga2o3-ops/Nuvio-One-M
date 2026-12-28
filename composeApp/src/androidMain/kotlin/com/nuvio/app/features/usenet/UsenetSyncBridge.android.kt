package com.nuvio.app.features.usenet

import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.json.JSONObject

internal actual object UsenetSyncBridge {
    private val sync: UsenetSync? get() = if (UsenetRepository.isSupported) UsenetPlatform.sync else null

    actual val isOn: StateFlow<Boolean> get() = sync?.isOn ?: MutableStateFlow(false)
    actual val changes: StateFlow<Int> get() = sync?.changes ?: MutableStateFlow(0)

    actual fun setOn(on: Boolean) { sync?.setOn(on) }

    actual fun export(setup: JsonObject): JsonObject {
        val added = JSONObject()
        sync?.export(added, profiles())
        return if (added.length() == 0) setup else JsonObject(setup + kotlinx(added))
    }

    actual fun import(setup: JsonObject, known: JsonObject?) {
        if (sync?.import(usenetOf(setup), profiles(), known?.let(::usenetOf)) == true) UsenetRepository.reloadAfterSync()
    }

    actual fun carry(setup: JsonObject, saved: JsonObject, removed: Set<String>): JsonObject {
        val there = usenetOf(saved)
        if (there.length() == 0) return setup
        // Also in a build without Usenet: what other devices saved must not be dropped by this one.
        return JsonObject(setup + kotlinx(UsenetPlatform.sync.carry(usenetOf(setup), there, removed)))
    }

    actual fun needsFirstRead(saved: JsonObject): Boolean = sync?.needsFirstRead(usenetOf(saved), profiles()) == true

    actual fun removed(): Set<String> = sync?.removed(profiles()).orEmpty()

    actual fun forgetRemoved(ids: Set<String>) { sync?.forgetRemoved(ids) }

    actual fun hasAny(setup: JsonObject): Boolean = UsenetPlatform.sync.hasAny(usenetOf(setup))

    private fun profiles(): Set<Int> =
        ProfileRepository.state.value.profiles.mapTo(mutableSetOf(1, ProfileRepository.activeProfileId)) { it.profileIndex }

    /** Only the Usenet entries, for the Android code that reads `org.json`. */
    private fun usenetOf(setup: JsonObject): JSONObject =
        JSONObject(JsonObject(setup.filterKeys(UsenetSync::isKey)).toString())

    private fun kotlinx(setup: JSONObject): JsonObject = Json.parseToJsonElement(setup.toString()) as JsonObject
}
