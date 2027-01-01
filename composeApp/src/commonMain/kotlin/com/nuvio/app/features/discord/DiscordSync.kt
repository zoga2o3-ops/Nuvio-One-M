package com.nuvio.app.features.discord

import com.nuvio.app.core.drive.createDriveKeyValueStore
import com.nuvio.app.features.profiles.ProfileRepository
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * The choices inside the setup that Setup Sync saves: {"1": choices, ...}, the newest for each profile. The TV does the same.
 * Only the choices: every device has its own sign-in to Discord.
 */
object DiscordSync {
    const val KEY = "discord_choices"
    private const val OWNER = "owner"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val prefs by lazy { createDriveKeyValueStore("discord_sync") }
    private var soon: Job? = null
    @Volatile private var read: ((Int) -> DiscordChoices)? = null
    @Volatile private var write: ((Int, DiscordChoices) -> Unit)? = null

    /** One round of Setup Sync. */
    @Volatile var cloud: (suspend () -> Unit)? = null

    fun start(read: (Int) -> DiscordChoices, write: (Int, DiscordChoices) -> Unit) { this.read = read; this.write = write }

    fun changed() {
        soon?.cancel()
        soon = scope.launch { delay(2_000); cloud?.invoke() }
    }

    private fun ids() = ProfileRepository.state.value.profiles.map { it.profileIndex }

    internal fun decode(text: String): Map<Int, String> = runCatching {
        Json.parseToJsonElement(text).jsonObject.entries.mapNotNull { (k, v) -> k.toIntOrNull()?.let { it to (v as JsonPrimitive).content } }.toMap()
    }.getOrDefault(emptyMap())

    private fun at(text: String): Long = DiscordChoices.decode(text)?.changed ?: 0L

    /** What to save, given what is [saved]: the saved text itself when nothing here is newer. */
    internal fun join(saved: String, mine: Map<Int, DiscordChoices>): String {
        val there = decode(saved)
        val newer = mine.filter { (id, c) -> c.same && c.changed > 0 && c.changed > (there[id]?.let(::at) ?: 0L) }
        if (newer.isEmpty()) return saved
        return JsonObject((there + newer.mapValues { it.value.encode() }).entries.sortedBy { it.key }.associate { (id, t) -> "$id" to JsonPrimitive(t) }).toString()
    }

    internal fun newer(saved: String, mine: Map<Int, DiscordChoices>): Map<Int, DiscordChoices> = decode(saved).mapNotNull { (id, text) ->
        val here = mine[id]?.takeIf { it.same } ?: return@mapNotNull null
        DiscordChoices.decode(text)?.takeIf { it.changed > here.changed }?.let { id to it.copy(same = true) }
    }.toMap()

    private fun mine(): Map<Int, DiscordChoices> = read?.let { r -> ids().associateWith(r) }.orEmpty()

    /** Choices made while another account was signed in say nothing about this one. */
    private fun ours(user: String): Boolean = prefs.getString(OWNER).let { it == null || it == user }

    fun outgoing(user: String, saved: String): String = if (ours(user)) join(saved, mine()) else saved

    fun take(user: String, saved: String) {
        val put = write ?: return
        val all = mine()
        if (all.isEmpty()) return
        val here = if (ours(user)) all else all.mapValues { (id, c) -> c.copy(changed = 0).also { put(id, it) } }
        newer(saved, here).forEach { (id, c) -> put(id, c) }
        prefs.putString(OWNER, user)
    }
}
