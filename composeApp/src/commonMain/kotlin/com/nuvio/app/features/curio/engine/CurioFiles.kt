package com.nuvio.app.features.curio.engine

import com.nuvio.app.features.curio.CurioStorage
import kotlin.math.floor
import kotlin.time.Clock
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.serialization.json.Json

/** One of the engine's saved files. */
interface CurioFile {
    /** The whole text, or null when nothing is saved. */
    fun read(): String?
    fun write(text: String)
    fun delete()
}

/** The folder the engine keeps its files in. */
interface CurioFolder {
    fun file(name: String): CurioFile
}

/** The engine's folder on this device. It is not a cache folder, so what Curio learned is not cleared by the system. */
object CurioDeviceFolder : CurioFolder {
    override fun file(name: String): CurioFile = object : CurioFile {
        override fun read(): String? = CurioStorage.readFile(name)
        override fun write(text: String) = CurioStorage.writeFile(name, text)
        override fun delete() = CurioStorage.deleteFile(name)
    }
}

/** How the engine's files are written: every value is stored, so a version number is always there to check. */
internal val curioJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    coerceInputValues = true
}

internal fun curioNowMs(): Long = Clock.System.now().toEpochMilliseconds()

/** A rating with one decimal, such as 7.9. */
internal fun curioOneDecimal(value: Float): String {
    val tenths = floor(value.toDouble() * 10.0 + 0.5).toLong()
    return "${tenths / 10}.${tenths % 10}"
}

/** Most of TMDB's answers were missing, so the build stops and the last good picks stay. */
class CurioTmdbUnavailable(message: String) : Exception(message)

/** A small map that several coroutines can use at once. Reading [keys], [values] or [entries] takes a copy. */
class CurioSyncMap<K : Any, V : Any> {
    private val lock = SynchronizedObject()
    private val map = HashMap<K, V>()

    val keys: Set<K> get() = synchronized(lock) { map.keys.toSet() }
    val values: List<V> get() = synchronized(lock) { map.values.toList() }
    val entries: List<Map.Entry<K, V>> get() = toMap().entries.toList()
    val size: Int get() = synchronized(lock) { map.size }

    operator fun get(key: K): V? = synchronized(lock) { map[key] }
    operator fun set(key: K, value: V) { synchronized(lock) { map[key] = value } }
    operator fun contains(key: K): Boolean = synchronized(lock) { key in map }

    /** Stores [value] and returns what was there before. */
    fun put(key: K, value: V): V? = synchronized(lock) { map.put(key, value) }
    fun remove(key: K): V? = synchronized(lock) { map.remove(key) }
    fun clear() = synchronized(lock) { map.clear() }
    fun toMap(): Map<K, V> = synchronized(lock) { HashMap(map) }

    fun getOrPut(key: K, create: () -> V): V = get(key) ?: create().let { made ->
        synchronized(lock) { map.getOrPut(key) { made } }
    }
}
