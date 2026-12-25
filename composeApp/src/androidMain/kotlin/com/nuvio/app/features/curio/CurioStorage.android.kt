package com.nuvio.app.features.curio

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.core.storage.ProfileScopedKey
import java.io.File

actual object CurioStorage {
    private const val preferencesName = "nuvio_curio"
    private const val stateKey = "state"
    private const val legacyDismissedKey = "dismissed"
    private var preferences: SharedPreferences? = null

    @Volatile
    private var folder: File? = null

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
        folder = File(context.filesDir, "curio")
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

    actual fun readFile(name: String): String? =
        folder?.resolve(name)?.takeIf { it.isFile }?.let { file -> runCatching { file.readText() }.getOrNull() }

    actual fun writeFile(name: String, text: String) {
        val target = folder?.resolve(name) ?: return
        target.parentFile?.mkdirs()
        val temporary = File(target.parentFile, "${target.name}.tmp")
        temporary.writeText(text)
        if (!temporary.renameTo(target)) {
            target.delete()
            temporary.renameTo(target)
        }
    }

    actual fun deleteFile(name: String) {
        folder?.resolve(name)?.delete()
    }
}
