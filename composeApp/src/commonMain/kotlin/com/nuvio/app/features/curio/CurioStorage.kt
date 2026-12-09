package com.nuvio.app.features.curio

internal expect object CurioStorage {
    fun load(profileId: Int): String?
    fun save(profileId: Int, payload: String)

    /** The weekly mood lists, shared by every profile because they hold no watch data. */
    fun loadMoodLists(): String?
    fun saveMoodLists(payload: String)
}
