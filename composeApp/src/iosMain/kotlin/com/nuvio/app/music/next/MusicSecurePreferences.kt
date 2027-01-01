package com.nuvio.app.music.next

import android.content.Context
import android.content.SharedPreferences

/** iOS stores Music credentials in the app's protected NSUserDefaults store; no Keystore wrapper is needed. */
internal object MusicSecurePreferences {
    private val opened = HashMap<String, SharedPreferences>()

    @Synchronized
    fun open(
        context: Context,
        encryptedName: String,
        plainName: String,
        legacyName: String? = null,
    ): SharedPreferences {
        opened[encryptedName]?.let { return it }
        val app = context.applicationContext
        val store = app.getSharedPreferences(plainName, Context.MODE_PRIVATE)
        if (legacyName != null) {
            val legacy = app.getSharedPreferences(legacyName, Context.MODE_PRIVATE)
            val editor = store.edit()
            for ((key, value) in legacy.all) {
                when (value) {
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Float -> editor.putFloat(key, value)
                    is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }
            editor.apply()
            app.deleteSharedPreferences(legacyName)
        }
        opened[encryptedName] = store
        return store
    }
}
