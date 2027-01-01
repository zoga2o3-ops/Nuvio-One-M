package com.nuvio.app.hub

import java.util.UUID

/** What a builder is working on, kept while other pages cover it. Nothing here outlives the app. */
internal object HubDrafts {
    private val kept = HashMap<String, Any>()

    fun put(draft: Any): String = UUID.randomUUID().toString().also { kept[it] = draft }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> get(id: String): T? = kept[id] as? T

    fun remove(id: String) { kept.remove(id) }
}
