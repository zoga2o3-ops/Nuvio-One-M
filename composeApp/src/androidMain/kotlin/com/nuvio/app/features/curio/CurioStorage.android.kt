package com.nuvio.app.features.curio

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.core.storage.ProfileScopedKey

actual object CurioStorage {
    private const val preferencesName = "nuvio_curio"
    private const val stateKey = "state"
    private const val legacyDismissedKey = "dismissed"
    private const val moodListsKey = "mood_lists"
    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    }

    actual fun load(profileId: Int): String? {
        val prefs = preferences ?: return null
        prefs.getString(ProfileScopedKey.of(stateKey, profileId), null)?.let { return it }
        val legacy = prefs.getString(ProfileScopedKey.of(legacyDismissedKey, profileId), null) ?: return null
        return """{"dismissed":$legacy}"""
    }

    actual fun save(profileId: Int, payload: String) {
        preferences?.edit()
            ?.putString(ProfileScopedKey.of(stateKey, profileId), payload)
            ?.apply()
    }

    actual fun loadMoodLists(): String? = preferences?.getString(moodListsKey, null)

    actual fun saveMoodLists(payload: String) {
        preferences?.edit()?.putString(moodListsKey, payload)?.apply()
    }
}
