package com.nuvio.app.features.usenet

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * The Usenet servers and indexers inside the Google Drive setup sync, one pair of lists per profile
 * ("usenet_servers", "usenet_indexers_p2"), combined item by item like playlists. The phone and the TV write
 * exactly the same form. Off until switched on, on each device.
 *
 * They hold logins and API keys. They are added in the Google Drive sync only, so they are never in the Nuvio
 * account's copy or in a backup file, and nothing here may be logged.
 *
 * What stays on each device: whether Usenet is on, the search, sorting and speed options, and how many
 * connections a server may use (a new server starts with the number it came with).
 */
internal class UsenetSync(private val state: UsenetSyncState, private val store: Store) {
    /** Where a profile's sources are kept. Reading throws when they can't be read, and then nothing is changed. */
    interface Store {
        fun read(profileId: Int): UsenetSourceConfiguration
        fun write(profileId: Int, value: UsenetSourceConfiguration)
    }

    val isOn: StateFlow<Boolean> get() = state.isOn
    /** Counts the changes made on this device. */
    val changes: StateFlow<Int> get() = state.changes

    fun setOn(on: Boolean) = state.setOn(on)

    /** Adds the lists of [profiles] to [setup]. An empty list is left out: [carry] keeps the saved one. */
    fun export(setup: JSONObject, profiles: Collection<Int>) {
        if (!isOn.value) return
        profiles.forEach { profile ->
            val here = runCatching { store.read(profile) }.getOrNull() ?: return@forEach
            put(setup, key(SERVERS, profile), encodeServers(here.providers))
            put(setup, key(INDEXERS, profile), encodeIndexers(here.indexers))
        }
    }

    /**
     * Writes the lists in [setup] to this device. [known] is what this device had exported when [setup] was made:
     * whatever was added, edited or removed here since then is kept that way. Null (a restore) takes the lists as
     * they are.
     */
    fun import(setup: JSONObject, profiles: Collection<Int>, known: JSONObject?): Boolean {
        if (!isOn.value) return false
        var changed = false
        profiles.forEach { profile ->
            val serverKey = key(SERVERS, profile)
            val indexerKey = key(INDEXERS, profile)
            val servers = raw(setup, serverKey)
            val indexers = raw(setup, indexerKey)
            if (servers == null && indexers == null) return@forEach
            val here = runCatching { store.read(profile) }.getOrNull() ?: return@forEach
            if (known == null) state.forgetRemoved(state.removed(listOf(profile)))
            val removed = state.removed(listOf(profile)).mapTo(HashSet()) { it.substringAfter('|') }
            val next = runCatching {
                here.copy(
                    providers = servers?.let { list ->
                        combine(list, here.providers, ::serverIds, ::encode, known?.let { raw(it, serverKey) ?: "[]" }, removed, ::decodeServer)
                            .take(MAX_SERVERS)
                    } ?: here.providers,
                    indexers = indexers?.let { list ->
                        combine(list, here.indexers, ::indexerIds, ::encode, known?.let { raw(it, indexerKey) ?: "[]" }, removed, ::decodeIndexer)
                            .take(MAX_INDEXERS)
                    } ?: here.indexers
                ).normalized()
            }.getOrNull() ?: return@forEach
            if (next != here) {
                if (runCatching { store.write(profile, next) }.isFailure) return@forEach
                changed = true
            }
            state.took(
                listOfNotNull(serverKey.takeIf { servers != null }, indexerKey.takeIf { indexers != null }),
                servers?.let { list -> items(list).mapValues { it.value.optInt("connections") }.filterValues { it > 0 } }.orEmpty()
            )
        }
        return changed
    }

    /**
     * Puts the servers and indexers of the [saved] copy that [setup] doesn't have into it, except the ones removed
     * here: this device may have the switch off, not know the profile, or not have read them yet, and none of
     * that may take them out of the saved copy.
     */
    fun carry(setup: JSONObject, saved: JSONObject, removed: Set<String>): JSONObject {
        val out = JSONObject(setup.toString())
        saved.keys().asSequence().filter(::isKey).toList().forEach { name ->
            val profile = profileOf(name)
            val there = runCatching { items(raw(saved, name) ?: return@forEach) }.getOrNull() ?: return@forEach
            val here = runCatching { items(raw(out, name) ?: "[]") }.getOrNull() ?: return@forEach
            val missing = there.filterKeys { it !in here && "$profile|$it" !in removed }
            if (missing.isEmpty() && out.has(name)) return@forEach
            put(out, name, JSONArray((here.values + missing.values).toList()), evenEmpty = true)
        }
        return out
    }

    /** True when [saved] has lists this device has not taken in since the switch was turned on. */
    fun needsFirstRead(saved: JSONObject, profiles: Collection<Int>): Boolean = isOn.value && profiles.any { profile ->
        listOf(key(SERVERS, profile), key(INDEXERS, profile)).any { name ->
            !state.hasTaken(name) && raw(saved, name)?.let { list -> runCatching { items(list).isNotEmpty() }.getOrDefault(false) } == true
        }
    }

    /** What was removed on this device and is not out of the saved copy yet, as "profile|id". */
    fun removed(profiles: Collection<Int>): Set<String> = if (isOn.value) state.removed(profiles) else emptySet()

    fun forgetRemoved(ids: Set<String>) = state.forgetRemoved(ids)

    /** Whether [setup] has any server or indexer in it. */
    fun hasAny(setup: JSONObject): Boolean = setup.keys().asSequence().filter(::isKey).any { name ->
        raw(setup, name)?.let { list -> runCatching { items(list).isNotEmpty() }.getOrDefault(false) } == true
    }

    private fun encodeServers(list: List<UsenetProvider>): JSONArray {
        val shared = state.connections()
        return JSONArray(serverIds(list).zip(list).map { (id, server) ->
            encode(server, id).put("connections", shared[id] ?: server.connections)
        })
    }

    private fun encodeIndexers(list: List<UsenetIndexer>): JSONArray =
        JSONArray(indexerIds(list).zip(list).map { (id, indexer) -> encode(indexer, id) })

    companion object {
        const val SERVERS = "usenet_servers"
        const val INDEXERS = "usenet_indexers"
        private const val MAX_SERVERS = 64
        private const val MAX_INDEXERS = 20
        private val PROFILE_SUFFIX = Regex("""_p\d+$""")

        fun key(base: String, profileId: Int): String = if (profileId <= 1) base else "${base}_p$profileId"

        fun isKey(name: String): Boolean = name.replace(PROFILE_SUFFIX, "").let { it == SERVERS || it == INDEXERS }

        private fun profileOf(name: String): Int =
            PROFILE_SUFFIX.find(name)?.value?.removePrefix("_p")?.toIntOrNull() ?: 1

        /**
         * The same account entered by hand on two devices is one entry: the id comes from the server's address
         * and username, or the indexer's address and key. A second entry for the same account gets "-2".
         */
        internal fun serverIds(list: List<UsenetProvider>): List<String> = numbered(list.map {
            hash("server", it.host.trim().removeSurrounding("[", "]").trimEnd('.').lowercase(), it.username.trim())
        })

        internal fun indexerIds(list: List<UsenetIndexer>): List<String> = numbered(list.map {
            val url = it.apiUrl.trim()
            val path = it.apiPath.trim().trim('/')
            val address = url.substringBefore('?').trimEnd('/')
            val whole = if (path.isEmpty() || address.endsWith("/$path")) address else "$address/$path"
            hash("indexer", whole.lowercase() + "?" + url.substringAfter('?', ""), it.apiKey.trim())
        })

        private fun numbered(ids: List<String>): List<String> {
            val seen = HashMap<String, Int>()
            return ids.map { id ->
                val count = (seen[id] ?: 0) + 1
                seen[id] = count
                if (count == 1) id else "$id-$count"
            }
        }

        private fun hash(vararg parts: String): String = parts[0] + "-" +
            MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\n").toByteArray(Charsets.UTF_8))
                .take(12).joinToString("") { "%02x".format(it) }

        // Every field is always written, in one order, so a list that did not change reads as unchanged everywhere.
        private fun encode(server: UsenetProvider, id: String): JSONObject = JSONObject()
            .put("id", id)
            .put("name", server.name)
            .put("host", server.host)
            .put("port", server.port)
            .put("tls", server.tls)
            .put("user", server.username)
            .put("pass", server.password)
            .put("on", server.enabled)
            .put("priority", server.priority)

        private fun encode(indexer: UsenetIndexer, id: String): JSONObject = JSONObject()
            .put("id", id)
            .put("name", indexer.name)
            .put("url", indexer.apiUrl)
            .put("path", indexer.apiPath)
            .put("key", indexer.apiKey)
            .put("on", indexer.enabled)
            .put("priority", indexer.priority)

        private fun decodeServer(item: JSONObject, here: UsenetProvider?): UsenetProvider? {
            val start = here ?: UsenetProvider(connections = item.optInt("connections", 20).coerceIn(1, 4096))
            return start.copy(
                name = item.optString("name"),
                host = item.optString("host"),
                port = item.optInt("port", 563),
                tls = item.optBoolean("tls", true),
                username = item.optString("user"),
                password = item.optString("pass"),
                enabled = item.optBoolean("on", true),
                priority = item.optInt("priority", 1)
            ).takeIf { runCatching { it.validate() }.isSuccess }
        }

        private fun decodeIndexer(item: JSONObject, here: UsenetIndexer?): UsenetIndexer? =
            (here ?: UsenetIndexer()).copy(
                name = item.optString("name"),
                apiUrl = item.optString("url"),
                apiPath = item.optString("path"),
                apiKey = item.optString("key"),
                enabled = item.optBoolean("on", true),
                priority = item.optInt("priority", 1)
            ).takeIf { runCatching { it.validate() }.isSuccess }

        private fun <T> combine(
            list: String,
            here: List<T>,
            ids: (List<T>) -> List<String>,
            encode: (T, String) -> JSONObject,
            known: String?,
            removed: Set<String>,
            decode: (JSONObject, T?) -> T?
        ): List<T> {
            val synced = items(list)
            val mine = ids(here).zip(here).toMap()
            val before = known?.let(::items)
            val out = mutableListOf<T>()
            for ((id, item) in synced) {
                if (id in removed) continue
                val own = mine[id]
                val editedMeanwhile = own != null && before != null &&
                    before[id]?.let { was -> was.apply { remove("connections") }.toString() } != encode(own, id).toString()
                if (own != null && editedMeanwhile) out += own else (decode(item, own) ?: own)?.let { out += it }
            }
            if (before != null) mine.forEach { (id, own) -> if (id !in synced && id !in before) out += own }
            return out
        }

        private fun raw(setup: JSONObject, name: String): String? =
            setup.optJSONObject(name)?.optString("v")?.takeIf { it.isNotBlank() }

        private fun put(setup: JSONObject, name: String, list: JSONArray, evenEmpty: Boolean = false) {
            if (list.length() > 0 || evenEmpty) setup.put(name, JSONObject().put("t", "str").put("v", list.toString()))
        }

        private fun items(list: String): LinkedHashMap<String, JSONObject> {
            val out = LinkedHashMap<String, JSONObject>()
            val array = JSONArray(list)
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                item.optString("id").takeIf { it.isNotBlank() }?.let { out[it] = item }
            }
            return out
        }
    }
}

/** What this device remembers about syncing its Usenet sources. Holds no login or key. */
internal class UsenetSyncState internal constructor(private val preferences: SharedPreferences) {
    private val _isOn = MutableStateFlow(preferences.getBoolean(KEY_ON, false))
    val isOn: StateFlow<Boolean> = _isOn.asStateFlow()
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes.asStateFlow()

    @Synchronized
    fun setOn(on: Boolean) {
        if (_isOn.value == on) return
        // Switched on again, the saved copy is read first: it may have changed meanwhile.
        preferences.edit().putBoolean(KEY_ON, on).remove(KEY_TAKEN).remove(KEY_REMOVED).apply()
        _isOn.value = on
        _changes.value += 1
    }

    /** Called for every change the person makes to a profile's sources, not for one that came from the sync. */
    @Synchronized
    fun edited(profileId: Int, before: UsenetSourceConfiguration?, after: UsenetSourceConfiguration) {
        fun ids(value: UsenetSourceConfiguration) =
            (UsenetSync.serverIds(value.providers) + UsenetSync.indexerIds(value.indexers)).mapTo(HashSet()) { "$profileId|$it" }
        if (!_isOn.value) return
        val now = ids(after)
        val gone = before?.let(::ids).orEmpty() - now
        preferences.edit().putStringSet(KEY_REMOVED, stored(KEY_REMOVED) - now + gone).apply()
        // A number of connections picked here is the one new devices start with.
        val was = before?.let { UsenetSync.serverIds(it.providers).zip(it.providers.map { server -> server.connections }).toMap() }.orEmpty()
        val picked = UsenetSync.serverIds(after.providers).zip(after.providers.map { it.connections })
            .filter { (id, connections) -> id in was && was[id] != connections }.map { it.first }
        if (picked.isNotEmpty()) saveConnections(connections() - picked.toSet())
        _changes.value += 1
    }

    fun removed(profiles: Collection<Int>): Set<String> =
        stored(KEY_REMOVED).filterTo(HashSet()) { it.substringBefore('|').toIntOrNull() in profiles }

    @Synchronized
    fun forgetRemoved(ids: Set<String>) {
        val all = stored(KEY_REMOVED)
        if (all.any { it in ids }) preferences.edit().putStringSet(KEY_REMOVED, all - ids).apply()
    }

    fun hasTaken(key: String): Boolean = key in stored(KEY_TAKEN)

    @Synchronized
    fun took(keys: List<String>, connections: Map<String, Int>) {
        if (!stored(KEY_TAKEN).containsAll(keys)) preferences.edit().putStringSet(KEY_TAKEN, stored(KEY_TAKEN) + keys).apply()
        val all = connections()
        if (connections.any { (id, value) -> all[id] != value }) saveConnections(all + connections)
    }

    /** The number of connections each synced server came with, by its synced id. */
    fun connections(): Map<String, Int> = runCatching {
        val all = JSONObject(preferences.getString(KEY_CONNECTIONS, null) ?: return emptyMap())
        all.keys().asSequence().associateWith { all.getInt(it) }
    }.getOrDefault(emptyMap())

    private fun saveConnections(all: Map<String, Int>) =
        preferences.edit().putString(KEY_CONNECTIONS, JSONObject(all).toString()).apply()

    /** The profile's sources were deleted on this device only: the saved copy keeps them. */
    @Synchronized
    fun forgetProfile(profileId: Int) {
        val keys = setOf(UsenetSync.key(UsenetSync.SERVERS, profileId), UsenetSync.key(UsenetSync.INDEXERS, profileId))
        preferences.edit()
            .putStringSet(KEY_TAKEN, stored(KEY_TAKEN) - keys)
            .putStringSet(KEY_REMOVED, stored(KEY_REMOVED) - removed(listOf(profileId)))
            .apply()
    }

    /** Signed out: off again, with nothing remembered. */
    @Synchronized
    fun clear() {
        preferences.edit().clear().apply()
        _isOn.value = false
    }

    private fun stored(key: String): Set<String> = preferences.getStringSet(key, null)?.toSet().orEmpty()

    companion object {
        private const val KEY_ON = "on"
        private const val KEY_TAKEN = "taken"
        private const val KEY_REMOVED = "removed"
        private const val KEY_CONNECTIONS = "connections"

        @Volatile private var instance: UsenetSyncState? = null

        fun get(context: Context): UsenetSyncState = instance ?: synchronized(this) {
            instance ?: UsenetSyncState(context.applicationContext.getSharedPreferences("usenet_sync", Context.MODE_PRIVATE))
                .also { instance = it }
        }
    }
}
