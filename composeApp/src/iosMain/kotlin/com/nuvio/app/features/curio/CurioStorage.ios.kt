package com.nuvio.app.features.curio

import com.nuvio.app.core.storage.ProfileScopedKey
import platform.Foundation.NSUserDefaults

actual object CurioStorage {
    private const val stateKey = "state"
    private const val legacyDismissedKey = "dismissed"
    private const val moodListsKey = "curio_mood_lists"

    actual fun load(profileId: Int): String? {
        val defaults = NSUserDefaults.standardUserDefaults
        defaults.stringForKey(ProfileScopedKey.of(stateKey, profileId))?.let { return it }
        val legacy = defaults.stringForKey(ProfileScopedKey.of(legacyDismissedKey, profileId)) ?: return null
        return """{"dismissed":$legacy}"""
    }

    actual fun save(profileId: Int, payload: String) {
        NSUserDefaults.standardUserDefaults.setObject(
            payload,
            forKey = ProfileScopedKey.of(stateKey, profileId),
        )
    }

    actual fun loadMoodLists(): String? = NSUserDefaults.standardUserDefaults.stringForKey(moodListsKey)

    actual fun saveMoodLists(payload: String) {
        NSUserDefaults.standardUserDefaults.setObject(payload, forKey = moodListsKey)
    }
}
