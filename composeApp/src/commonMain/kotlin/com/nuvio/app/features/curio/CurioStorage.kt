package com.nuvio.app.features.curio

internal expect object CurioStorage {
    fun load(profileId: Int): String?
    fun save(profileId: Int, payload: String)
}
