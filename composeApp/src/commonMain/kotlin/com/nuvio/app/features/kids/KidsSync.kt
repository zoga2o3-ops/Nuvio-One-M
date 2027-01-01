package com.nuvio.app.features.kids

import co.touchlab.kermit.Logger
import com.nuvio.app.core.drive.createDriveKeyValueStore
import com.nuvio.app.features.profiles.ProfileRepository
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/** The kids rules inside the saved setup (Setup Sync and Google Drive): {"2": rules, ...} as text, joined profile by profile. The TV does the same. */
object KidsDrive {
    const val KEY = "kids_profiles"

    internal fun ids(): Set<Int> = ProfileRepository.state.value.profiles.mapTo(HashSet()) { it.profileIndex }

    fun export(setup: JsonObject, ids: Collection<Int> = ids()): JsonObject {
        KidsProfiles.load()
        return with(setup, KidsProfiles.all.value.filter { (id, r) -> id != 1 && r.changed > 0 && (id in ids || !r.on) }.mapValues { it.value.encode() })
    }

    /** [setup] with the newest rules of both. */
    fun join(setup: JsonObject, mine: JsonObject, saved: JsonObject): JsonObject {
        val a = read(mine)
        val b = read(saved)
        val all = (a.keys + b.keys).associateWith { id -> listOfNotNull(b[id], a[id]).maxByOrNull(::changed)!! }
        // Nothing newer: the saved text itself, as the phone and the TV don't write it letter for letter the same.
        return if (all.isNotEmpty() && all == b) JsonObject(setup + (KEY to saved.getValue(KEY))) else with(setup, all)
    }

    fun import(
        setup: JsonObject, ids: Collection<Int> = ids(),
        newer: (mine: KidsRules, theirs: KidsRules) -> Boolean = { mine, theirs -> theirs.changed > mine.changed },
    ): List<Int> = read(setup).filter { (id, text) -> id in ids && KidsProfiles.take(id, text, newer) }.keys.toList()

    fun idsIn(setup: JsonObject): Set<Int> = read(setup).keys

    private fun with(setup: JsonObject, rules: Map<Int, String>): JsonObject = if (rules.isEmpty()) setup else {
        val text = JsonObject(rules.entries.sortedBy { it.key }.associate { (id, r) -> "$id" to JsonPrimitive(r) }).toString()
        JsonObject(setup + (KEY to JsonPrimitive(text)))
    }

    private fun read(setup: JsonObject): Map<Int, String> = runCatching {
        Json.parseToJsonElement((setup[KEY] as JsonPrimitive).content).jsonObject.entries
            .mapNotNull { (k, v) -> k.toIntOrNull()?.let { it to (v as JsonPrimitive).content } }.toMap()
    }.getOrDefault(emptyMap())

    private fun changed(text: String): Long =
        runCatching { (Json.parseToJsonElement(text).jsonObject["changed"] as? JsonPrimitive)?.longOrNull ?: 1 }.getOrDefault(0)
}

/**
 * Keeps the kids rules the same on every device: they travel in the setup that Setup Sync saves in
 * our own service (LiveTvCloudSync asks here what to take and what to send) and in the Google Drive copy.
 */
object KidsSync {
    private const val OWNER = "owner"

    private val log = Logger.withTag("KidsSync")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val prefs by lazy { createDriveKeyValueStore("kids_sync") }

    /** One round of Setup Sync for the rules; true: ask the service again, false: use what it said last. */
    @Volatile var cloud: (suspend (look: Boolean) -> Unit)? = null

    /** A profile without rules was opened: some may have been made on another device. */
    @Volatile var lookNow: (suspend () -> Unit)? = null

    fun opened(profile: Int) {
        if (profile != 1 && KidsProfiles.rules(profile).changed == 0L) scope.launch { lookNow?.invoke() }
    }

    @OptIn(FlowPreview::class)
    private val running by lazy {
        scope.launch { KidsProfiles.changes.drop(1).debounce(1_500).collect { cloud?.invoke(true) } }
    }

    fun start() {
        running
        KidsWatch.start()
    }

    fun request(look: Boolean = true) {
        start()
        scope.launch { cloud?.invoke(look) }
    }

    /** Rules made while another account was signed in say nothing about this one. */
    private fun ours(user: String): Boolean = prefs.getString(OWNER).let { it == null || it == user }

    /** What to save for [user], given what is [saved] there: the newest of both, for each profile. */
    fun outgoing(user: String, saved: String, ids: Collection<Int> = KidsDrive.ids()): String {
        KidsProfiles.load()
        val none = JsonObject(emptyMap())
        val mine = if (ours(user)) KidsDrive.export(none, ids) else none
        return (KidsDrive.join(none, mine, there(saved))[KidsDrive.KEY] as? JsonPrimitive)?.content.orEmpty()
    }

    /** Takes over what is newer in [saved]. */
    fun take(user: String, saved: String, ids: Collection<Int> = KidsDrive.ids()) {
        // The profiles aren't known yet: asked again when they are.
        if (ids.isEmpty()) return
        KidsProfiles.load()
        if (!ours(user)) {
            val has = KidsDrive.idsIn(there(saved))
            ids.filter { it != 1 && it !in has }.forEach(KidsProfiles::remove)
            arrived(KidsDrive.import(there(saved), ids) { _, _ -> true })
        } else arrived(KidsDrive.import(there(saved), ids))
        prefs.putString(OWNER, user)
    }

    private fun there(saved: String) = JsonObject(mapOf(KidsDrive.KEY to JsonPrimitive(saved)))

    /** Rules that came from another device: the child needs the road maps they are about. */
    fun arrived(ids: List<Int>) = ids.forEach { id -> scope.launch { give(id) } }

    private suspend fun give(id: Int) {
        val rules = KidsProfiles.rules(id)
        val what = "${rules.from}|${rules.roads.keys.sorted()}"
        if (!rules.on || rules.roads.isEmpty() || rules.from == id || prefs.getString("given_$id") == what) return
        try {
            (KidsHost.giveRoads ?: return)(rules.roads.keys, rules.from, id)
            prefs.putString("given_$id", what)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.w { "Road maps not given to kids profile $id: ${e::class.simpleName}" }
        }
    }
}
