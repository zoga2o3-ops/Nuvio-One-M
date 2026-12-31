package com.nuvio.app.features.usenet

import com.nuvio.app.core.logging.InAppLogger
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Where a profile's sources are kept. */
internal class IosUsenetSync(
    private val state: IosUsenetSyncState,
    private val store: Store,
) {
    interface Store {
        fun read(profileId: Int): UsenetSourceConfiguration
        fun write(profileId: Int, value: UsenetSourceConfiguration)
    }

    val isOn: StateFlow<Boolean> get() = state.isOn
    val changes: StateFlow<Int> get() = state.changes

    fun setOn(on: Boolean) {
        InAppLogger.info("Usenet/Sync", "toggle on=$on")
        state.setOn(on)
    }

    fun export(setup: JsonObject, profiles: Collection<Int>): JsonObject {
        if (!isOn.value) return setup
        val out = LinkedHashMap<String, JsonElement>(setup)
        profiles.forEach { profile ->
            val here = runCatching { store.read(profile) }.getOrNull() ?: return@forEach
            put(out, key(SERVERS, profile), encodeServers(here.providers))
            put(out, key(INDEXERS, profile), encodeIndexers(here.indexers))
        }
        InAppLogger.info(
            "Usenet/Sync",
            "export profiles=${profiles.size} addedKeys=${out.size - setup.size}",
        )
        return JsonObject(out)
    }

    fun import(setup: JsonObject, profiles: Collection<Int>, known: JsonObject?): Boolean {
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
                        combine(
                            list,
                            here.providers,
                            ::serverIds,
                            ::encode,
                            known?.let { raw(it, serverKey) ?: "[]" },
                            removed,
                            ::decodeServer,
                        ).take(MAX_SERVERS)
                    } ?: here.providers,
                    indexers = indexers?.let { list ->
                        combine(
                            list,
                            here.indexers,
                            ::indexerIds,
                            ::encode,
                            known?.let { raw(it, indexerKey) ?: "[]" },
                            removed,
                            ::decodeIndexer,
                        ).take(MAX_INDEXERS)
                    } ?: here.indexers,
                ).normalized()
            }.getOrNull() ?: return@forEach
            if (next != here) {
                if (runCatching { store.write(profile, next) }.isFailure) return@forEach
                changed = true
            }
            state.took(
                listOfNotNull(
                    serverKey.takeIf { servers != null },
                    indexerKey.takeIf { indexers != null },
                ),
                servers?.let { list ->
                    items(list).mapValues { it.value.optInt("connections", 0) }.filterValues { it > 0 }
                }.orEmpty(),
            )
        }
        if (changed) InAppLogger.info("Usenet/Sync", "import applied profiles=${profiles.size}")
        return changed
    }

    fun carry(setup: JsonObject, saved: JsonObject, removed: Set<String>): JsonObject {
        val out = LinkedHashMap<String, JsonElement>(setup)
        saved.keys.filter(::isKey).forEach { name ->
            val profile = profileOf(name)
            val there = runCatching { items(raw(saved, name) ?: return@forEach) }.getOrNull() ?: return@forEach
            val here = runCatching { items(raw(out, name) ?: "[]") }.getOrNull() ?: return@forEach
            val missing = there.filterKeys { it !in here && "$profile|$it" !in removed }
            if (missing.isEmpty() && out.containsKey(name)) return@forEach
            put(out, name, JsonArray((here.values + missing.values).toList()), evenEmpty = true)
        }
        if (out.size != setup.size || out != setup) {
            InAppLogger.info("Usenet/Sync", "carry updated keys=${out.keys.filter(::isKey).size}")
        }
        return JsonObject(out)
    }

    fun needsFirstRead(saved: JsonObject, profiles: Collection<Int>): Boolean = isOn.value && profiles.any { profile ->
        listOf(key(SERVERS, profile), key(INDEXERS, profile)).any { name ->
            !state.hasTaken(name) &&
                raw(saved, name)?.let { list -> runCatching { items(list).isNotEmpty() }.getOrDefault(false) } == true
        }
    }

    fun removed(profiles: Collection<Int>): Set<String> = if (isOn.value) state.removed(profiles) else emptySet()

    fun forgetRemoved(ids: Set<String>) = state.forgetRemoved(ids)

    fun hasAny(setup: JsonObject): Boolean = setup.keys.filter(::isKey).any { name ->
        raw(setup, name)?.let { list -> runCatching { items(list).isNotEmpty() }.getOrDefault(false) } == true
    }

    private fun encodeServers(list: List<UsenetProvider>): JsonArray {
        val shared = state.connections()
        return JsonArray(serverIds(list).zip(list).map { (id, server) ->
            val base = encode(server, id)
            val withConnections = LinkedHashMap<String, JsonElement>(base)
            withConnections["connections"] = JsonPrimitive(shared[id] ?: server.connections)
            JsonObject(withConnections)
        })
    }

    private fun encodeIndexers(list: List<UsenetIndexer>): JsonArray =
        JsonArray(indexerIds(list).zip(list).map { (id, indexer) -> encode(indexer, id) })

    companion object {
        const val SERVERS = "usenet_servers"
        const val INDEXERS = "usenet_indexers"
        private const val MAX_SERVERS = 64
        private const val MAX_INDEXERS = 20
        private val PROFILE_SUFFIX = Regex("""_p\d+$""")
        private val json = Json

        fun key(base: String, profileId: Int): String = if (profileId <= 1) base else "${base}_p$profileId"

        fun isKey(name: String): Boolean =
            name.replace(PROFILE_SUFFIX, "").let { it == SERVERS || it == INDEXERS }

        private fun profileOf(name: String): Int =
            PROFILE_SUFFIX.find(name)?.value?.removePrefix("_p")?.toIntOrNull() ?: 1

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

        private fun hash(vararg parts: String): String {
            val input = parts.joinToString("\n")
            val digest = UsenetText.sha256Hex(input)
            return parts[0] + "-" + digest.take(24)
        }

        private fun encode(server: UsenetProvider, id: String): JsonObject = buildJsonObject {
            put("id", id)
            put("name", server.name)
            put("host", server.host)
            put("port", server.port)
            put("tls", server.tls)
            put("user", server.username)
            put("pass", server.password)
            put("on", server.enabled)
            put("priority", server.priority)
        }

        private fun encode(indexer: UsenetIndexer, id: String): JsonObject = buildJsonObject {
            put("id", id)
            put("name", indexer.name)
            put("url", indexer.apiUrl)
            put("path", indexer.apiPath)
            put("key", indexer.apiKey)
            put("on", indexer.enabled)
            put("priority", indexer.priority)
        }

        private fun decodeServer(item: JsonObject, here: UsenetProvider?): UsenetProvider? {
            val start = here ?: UsenetProvider(connections = item.optInt("connections", 20).coerceIn(1, 4096))
            return start.copy(
                name = item.optString("name"),
                host = item.optString("host"),
                port = item.optInt("port", 563),
                tls = item.optBoolean("tls", true),
                username = item.optString("user"),
                password = item.optString("pass"),
                enabled = item.optBoolean("on", true),
                priority = item.optInt("priority", 1),
            ).takeIf { runCatching { it.validate() }.isSuccess }
        }

        private fun decodeIndexer(item: JsonObject, here: UsenetIndexer?): UsenetIndexer? =
            (here ?: UsenetIndexer()).copy(
                name = item.optString("name"),
                apiUrl = item.optString("url"),
                apiPath = item.optString("path"),
                apiKey = item.optString("key"),
                enabled = item.optBoolean("on", true),
                priority = item.optInt("priority", 1),
            ).takeIf { runCatching { it.validate() }.isSuccess }

        private fun <T> combine(
            list: String,
            here: List<T>,
            ids: (List<T>) -> List<String>,
            encode: (T, String) -> JsonObject,
            known: String?,
            removed: Set<String>,
            decode: (JsonObject, T?) -> T?,
        ): List<T> {
            val synced = items(list)
            val mine = ids(here).zip(here).toMap()
            val before = known?.let(::items)
            val out = mutableListOf<T>()
            for ((id, item) in synced) {
                if (id in removed) continue
                val own = mine[id]
                val editedMeanwhile = own != null && before != null &&
                    before[id]?.let { was -> JsonObject(was - "connections").toString() } != encode(own, id).toString()
                if (own != null && editedMeanwhile) out += own else (decode(item, own) ?: own)?.let { out += it }
            }
            if (before != null) mine.forEach { (id, own) -> if (id !in synced && id !in before) out += own }
            return out
        }

        private fun raw(setup: Map<String, JsonElement>, name: String): String? {
            val entry = setup[name] as? JsonObject ?: return null
            val value = (entry["v"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: return null
            return value.takeIf { it.isNotBlank() }
        }

        private fun put(
            setup: MutableMap<String, JsonElement>,
            name: String,
            list: JsonArray,
            evenEmpty: Boolean = false,
        ) {
            if (list.isNotEmpty() || evenEmpty) {
                setup[name] = buildJsonObject {
                    put("t", "str")
                    put("v", list.toString())
                }
            }
        }

        private fun items(list: String): LinkedHashMap<String, JsonObject> {
            val out = LinkedHashMap<String, JsonObject>()
            val array = json.parseToJsonElement(list) as JsonArray
            for (element in array) {
                val item = element as? JsonObject ?: continue
                val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                out[id] = item
            }
            return out
        }

        private fun JsonObject.optString(name: String, fallback: String = ""): String {
            val primitive = this[name] as? JsonPrimitive ?: return fallback
            if (primitive is JsonNull) return fallback
            return primitive.content
        }

        private fun JsonObject.optInt(name: String, fallback: Int): Int =
            (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toIntOrNull() ?: fallback

        private fun JsonObject.optBoolean(name: String, fallback: Boolean): Boolean =
            (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toBooleanStrictOrNull() ?: fallback
    }
}

internal class IosUsenetSyncState {
    private val defaults = platform.Foundation.NSUserDefaults(suiteName = SUITE)
    private val lock = SynchronizedObject()
    private val _isOn = MutableStateFlow(defaults.boolForKey(KEY_ON))
    val isOn: StateFlow<Boolean> = _isOn.asStateFlow()
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes.asStateFlow()

    fun setOn(on: Boolean) {
        synchronized(lock) {
            if (_isOn.value == on) return@synchronized
            defaults.setBool(on, forKey = KEY_ON)
            defaults.removeObjectForKey(KEY_TAKEN)
            defaults.removeObjectForKey(KEY_REMOVED)
            _isOn.value = on
            _changes.value += 1
        }
    }

    fun edited(profileId: Int, before: UsenetSourceConfiguration?, after: UsenetSourceConfiguration) {
        synchronized(lock) {
            if (!_isOn.value) return@synchronized
            fun ids(value: UsenetSourceConfiguration) =
                (IosUsenetSync.serverIds(value.providers) + IosUsenetSync.indexerIds(value.indexers))
                    .mapTo(HashSet()) { "$profileId|$it" }
            val now = ids(after)
            val gone = before?.let(::ids).orEmpty() - now
            storeSet(KEY_REMOVED, storedSet(KEY_REMOVED) - now + gone)
            val was = before?.let {
                IosUsenetSync.serverIds(it.providers).zip(it.providers.map { server -> server.connections }).toMap()
            }.orEmpty()
            val picked = IosUsenetSync.serverIds(after.providers).zip(after.providers.map { it.connections })
                .filter { (id, connections) -> id in was && was[id] != connections }
                .map { it.first }
            if (picked.isNotEmpty()) saveConnections(connections() - picked.toSet())
            _changes.value += 1
        }
    }

    fun removed(profiles: Collection<Int>): Set<String> = synchronized(lock) {
        storedSet(KEY_REMOVED).filterTo(HashSet()) { it.substringBefore('|').toIntOrNull() in profiles }
    }

    fun forgetRemoved(ids: Set<String>) {
        synchronized(lock) {
            val all = storedSet(KEY_REMOVED)
            if (all.any { it in ids }) storeSet(KEY_REMOVED, all - ids)
        }
    }

    fun hasTaken(key: String): Boolean = synchronized(lock) { key in storedSet(KEY_TAKEN) }

    fun took(keys: List<String>, connections: Map<String, Int>) {
        synchronized(lock) {
            val taken = storedSet(KEY_TAKEN)
            if (!taken.containsAll(keys)) storeSet(KEY_TAKEN, taken + keys)
            val all = connections()
            if (connections.any { (id, value) -> all[id] != value }) saveConnections(all + connections)
        }
    }

    fun connections(): Map<String, Int> = runCatching {
        val all = defaults.stringForKey(KEY_CONNECTIONS) ?: return@runCatching emptyMap()
        val obj = Json.parseToJsonElement(all) as? JsonObject ?: return@runCatching emptyMap()
        obj.mapNotNull { (key, value) ->
            (value as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toIntOrNull()?.let { key to it }
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun saveConnections(all: Map<String, Int>) {
        val obj = buildJsonObject { all.forEach { (key, value) -> put(key, value) } }
        defaults.setObject(obj.toString(), forKey = KEY_CONNECTIONS)
    }

    fun forgetProfile(profileId: Int) {
        synchronized(lock) {
            val keys = setOf(
                IosUsenetSync.key(IosUsenetSync.SERVERS, profileId),
                IosUsenetSync.key(IosUsenetSync.INDEXERS, profileId),
            )
            storeSet(KEY_TAKEN, storedSet(KEY_TAKEN) - keys)
            storeSet(
                KEY_REMOVED,
                storedSet(KEY_REMOVED).filterTo(HashSet()) { it.substringBefore('|').toIntOrNull() != profileId },
            )
        }
    }

    fun clear() {
        synchronized(lock) {
            defaults.removePersistentDomainForName(SUITE)
            _isOn.value = false
        }
    }

    private fun storedSet(key: String): Set<String> {
        val raw = defaults.stringForKey(key) ?: return emptySet()
        return runCatching {
            (Json.parseToJsonElement(raw) as JsonArray).mapNotNull { element ->
                (element as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
            }.toSet()
        }.getOrDefault(emptySet())
    }

    private fun storeSet(key: String, values: Set<String>) {
        defaults.setObject(JsonArray(values.map { JsonPrimitive(it) }).toString(), forKey = key)
    }

    private companion object {
        const val SUITE = "usenet_sync"
        const val KEY_ON = "on"
        const val KEY_TAKEN = "taken"
        const val KEY_REMOVED = "removed"
        const val KEY_CONNECTIONS = "connections"
    }
}
