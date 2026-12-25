package com.nuvio.app.features.curio

internal expect object CurioStorage {
    fun load(profileId: Int): String?
    fun save(profileId: Int, payload: String)

    /** The recommendation engine's own files: title facts, saved picks and the impressions log. */
    fun readFile(name: String): String?
    fun writeFile(name: String, text: String)
    fun deleteFile(name: String)
}
