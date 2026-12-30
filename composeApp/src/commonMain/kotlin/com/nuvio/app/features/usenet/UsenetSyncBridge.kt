package com.nuvio.app.features.usenet

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject

/** The names the Usenet lists have in the Google Drive setup, also for a profile's own copy ("usenet_servers_p2"). */
internal val USENET_SYNC_KEYS = setOf("usenet_servers", "usenet_indexers")

/** What the shared Google Drive sync needs from the Usenet sources' sync (UsenetSync on Android). */
internal expect object UsenetSyncBridge {
    val isOn: StateFlow<Boolean>
    /** Counts the changes made on this device. */
    val changes: StateFlow<Int>
    fun setOn(on: Boolean)
    fun export(setup: JsonObject): JsonObject
    /** [known] is what this device had exported when [setup] was made; null for a restore. */
    fun import(setup: JsonObject, known: JsonObject?)
    /** [setup] with the saved copy's sources that this device doesn't sync or know. */
    fun carry(setup: JsonObject, saved: JsonObject, removed: Set<String>): JsonObject
    fun needsFirstRead(saved: JsonObject): Boolean
    fun removed(): Set<String>
    fun forgetRemoved(ids: Set<String>)
    fun hasAny(setup: JsonObject): Boolean
}
