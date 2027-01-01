package org.json

import com.nuvio.app.music.next.compat.HideFromSwift

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

@HideFromSwift
class JSONException(message: String? = null) : Exception(message)

private object JsonNullSentinel {
    override fun toString(): String = "null"
}

private fun toElement(value: Any?): JsonElement = when (value) {
    null, JSONObject.NULL -> JsonNull
    is JSONObject -> value.toJsonElement()
    is JSONArray -> value.toJsonElement()
    is Boolean -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    is String -> JsonPrimitive(value)
    is Enum<*> -> JsonPrimitive(value.name)
    else -> JsonPrimitive(value.toString())
}

private fun fromElement(element: JsonElement): Any? = when (element) {
    JsonNull -> JSONObject.NULL
    is JsonObject -> JSONObject(element)
    is JsonArray -> JSONArray(element)
    is JsonPrimitive -> when {
        element.isString -> element.content
        element.booleanOrNull != null -> element.booleanOrNull
        element.longOrNull != null -> element.longOrNull
        element.doubleOrNull != null -> element.doubleOrNull
        else -> element.content
    }
}

@HideFromSwift
class JSONObject() {
    internal val map: LinkedHashMap<String, Any?> = LinkedHashMap()

    constructor(json: String) : this() {
        val element = runCatching { Json.parseToJsonElement(json) }.getOrNull()
            ?: throw JSONException("Invalid JSON")
        val obj = element as? JsonObject ?: throw JSONException("Not a JSON object")
        for ((key, value) in obj) map[key] = fromElement(value)
    }

    constructor(map: Map<*, *>) : this() {
        for ((key, value) in map) this.map[key.toString()] = wrap(value)
    }

    internal constructor(element: JsonObject) : this() {
        for ((key, value) in element) map[key] = fromElement(value)
    }

    private fun wrap(value: Any?): Any? = when (value) {
        null -> NULL
        is JSONObject, is JSONArray, is String, is Boolean, is Number -> value
        is Map<*, *> -> JSONObject(value)
        is Collection<*> -> JSONArray(value)
        is Array<*> -> JSONArray(value.toList())
        else -> value.toString()
    }

    private fun normalize(value: Any?): Any? = when (value) {
        null -> NULL
        is JSONObject, is JSONArray, is String, is Boolean, is Int, is Long, is Double, is Float -> value
        is Number -> value
        is Map<*, *> -> JSONObject(value)
        is Collection<*> -> JSONArray(value)
        is Array<*> -> JSONArray(value.toList())
        else -> value.toString()
    }

    fun put(key: String, value: Any?): JSONObject {
        map[key] = normalize(value)
        return this
    }
    fun put(key: String, value: Boolean): JSONObject = put(key, value as Any?)
    fun put(key: String, value: Int): JSONObject = put(key, value as Any?)
    fun put(key: String, value: Long): JSONObject = put(key, value as Any?)
    fun put(key: String, value: Double): JSONObject = put(key, value as Any?)

    fun get(key: String): Any {
        if (!map.containsKey(key)) throw JSONException("No value for $key")
        return map[key] ?: NULL
    }

    fun opt(key: String): Any? = map[key]

    fun has(key: String): Boolean = map.containsKey(key)

    fun isNull(key: String): Boolean = !map.containsKey(key) || map[key] == null || map[key] == NULL

    fun remove(key: String): Any? = map.remove(key)

    fun length(): Int = map.size

    fun keys(): Iterator<String> = map.keys.iterator()

    fun keySet(): MutableSet<String> = map.keys

    fun names(): JSONArray? = JSONArray(map.keys.toList())

    fun getString(key: String): String {
        val value = get(key)
        if (value == NULL) throw JSONException("No value for $key")
        return value.toString()
    }

    fun optString(key: String): String = optString(key, "")

    fun optString(key: String, fallback: String): String {
        val value = map[key] ?: return fallback
        return if (value == NULL) fallback else value.toString()
    }

    fun getInt(key: String): Int = toInt(get(key), key)
    fun optInt(key: String): Int = optInt(key, 0)
    fun optInt(key: String, fallback: Int): Int = toIntOrNull(map[key]) ?: fallback
    fun getLong(key: String): Long = toLong(get(key), key)
    fun optLong(key: String): Long = optLong(key, 0L)
    fun optLong(key: String, fallback: Long): Long = toLongOrNull(map[key]) ?: fallback
    fun getDouble(key: String): Double = toDouble(get(key), key)
    fun optDouble(key: String): Double = optDouble(key, Double.NaN)
    fun optDouble(key: String, fallback: Double): Double = toDoubleOrNull(map[key]) ?: fallback
    fun getBoolean(key: String): Boolean = toBoolean(get(key), key)
    fun optBoolean(key: String): Boolean = optBoolean(key, false)
    fun optBoolean(key: String, fallback: Boolean): Boolean = toBooleanOrNull(map[key]) ?: fallback

    fun getJSONObject(key: String): JSONObject = get(key) as? JSONObject ?: throw JSONException("Not a JSONObject: $key")
    fun optJSONObject(key: String): JSONObject? = map[key] as? JSONObject
    fun getJSONArray(key: String): JSONArray = get(key) as? JSONArray ?: throw JSONException("Not a JSONArray: $key")
    fun optJSONArray(key: String): JSONArray? = map[key] as? JSONArray

    internal fun toJsonElement(): JsonObject = JsonObject(map.mapValues { toElement(it.value) })

    override fun toString(): String = toJsonElement().toString()

    fun toString(indent: Int): String = toString()

    fun toMap(): Map<String, Any?> = map.toMap()

    companion object {
        internal val NULL: Any = JsonNullSentinel
        fun numberToString(number: Number): String = number.toString()
        internal fun toInt(value: Any?, key: String): Int = toIntOrNull(value) ?: throw JSONException("Not an int: $key = $value")
        internal fun toLong(value: Any?, key: String): Long = toLongOrNull(value) ?: throw JSONException("Not a long: $key = $value")
        internal fun toDouble(value: Any?, key: String): Double = toDoubleOrNull(value) ?: throw JSONException("Not a double: $key = $value")
        internal fun toBoolean(value: Any?, key: String): Boolean = toBooleanOrNull(value) ?: throw JSONException("Not a boolean: $key = $value")
        internal fun toIntOrNull(value: Any?): Int? = when (value) {
            is Number -> value.toInt()
            is String -> value.trim().toIntOrNull() ?: value.trim().toDoubleOrNull()?.toInt()
            else -> null
        }
        internal fun toLongOrNull(value: Any?): Long? = when (value) {
            is Number -> value.toLong()
            is String -> value.trim().toLongOrNull() ?: value.trim().toDoubleOrNull()?.toLong()
            else -> null
        }
        internal fun toDoubleOrNull(value: Any?): Double? = when (value) {
            is Number -> value.toDouble()
            is String -> value.trim().toDoubleOrNull()
            else -> null
        }
        internal fun toBooleanOrNull(value: Any?): Boolean? = when (value) {
            is Boolean -> value
            is String -> when (value.lowercase()) {
                "true" -> true
                "false" -> false
                else -> null
            }
            else -> null
        }
    }
}

@HideFromSwift
class JSONArray() {
    internal val list: MutableList<Any?> = ArrayList()

    constructor(json: String) : this() {
        val element = runCatching { Json.parseToJsonElement(json) }.getOrNull()
            ?: throw JSONException("Invalid JSON")
        val arr = element as? JsonArray ?: throw JSONException("Not a JSON array")
        for (value in arr) list.add(fromElement(value))
    }

    constructor(collection: Collection<*>) : this() {
        for (value in collection) list.add(wrap(value))
    }

    internal constructor(element: JsonArray) : this() {
        for (value in element) list.add(fromElement(value))
    }

    private fun wrap(value: Any?): Any? = when (value) {
        null -> JSONObject.NULL
        is JSONObject, is JSONArray, is String, is Boolean, is Number -> value
        is Map<*, *> -> JSONObject(value)
        is Collection<*> -> JSONArray(value)
        is Array<*> -> JSONArray(value.toList())
        else -> value.toString()
    }

    fun put(value: Any?): JSONArray {
        list.add(wrap(value))
        return this
    }
    fun put(index: Int, value: Any?): JSONArray {
        val wrapped = wrap(value)
        if (index < list.size) list[index] = wrapped else {
            while (list.size < index) list.add(JSONObject.NULL)
            list.add(wrapped)
        }
        return this
    }
    fun put(value: Boolean): JSONArray = put(value as Any?)
    fun put(value: Int): JSONArray = put(value as Any?)
    fun put(value: Long): JSONArray = put(value as Any?)
    fun put(value: Double): JSONArray = put(value as Any?)

    fun length(): Int = list.size

    fun get(index: Int): Any {
        if (index !in list.indices) throw JSONException("Index $index out of range")
        return list[index] ?: JSONObject.NULL
    }

    fun opt(index: Int): Any? = if (index in list.indices) list[index] else null

    fun isNull(index: Int): Boolean = index !in list.indices || list[index] == null || list[index] == JSONObject.NULL

    fun remove(index: Int): Any? = if (index in list.indices) list.removeAt(index) else null

    fun getString(index: Int): String {
        val value = get(index)
        if (value == JSONObject.NULL) throw JSONException("No value at $index")
        return value.toString()
    }

    fun optString(index: Int): String = optString(index, "")

    fun optString(index: Int, fallback: String): String {
        val value = list.getOrNull(index) ?: return fallback
        return if (value == JSONObject.NULL) fallback else value.toString()
    }

    fun getInt(index: Int): Int = JSONObject.toInt(get(index), "index $index")
    fun optInt(index: Int): Int = optInt(index, 0)
    fun optInt(index: Int, fallback: Int): Int = JSONObject.toIntOrNull(opt(index)) ?: fallback
    fun getLong(index: Int): Long = JSONObject.toLong(get(index), "index $index")
    fun optLong(index: Int): Long = optLong(index, 0L)
    fun optLong(index: Int, fallback: Long): Long = JSONObject.toLongOrNull(opt(index)) ?: fallback
    fun getDouble(index: Int): Double = JSONObject.toDouble(get(index), "index $index")
    fun optDouble(index: Int): Double = optDouble(index, Double.NaN)
    fun optDouble(index: Int, fallback: Double): Double = JSONObject.toDoubleOrNull(opt(index)) ?: fallback
    fun getBoolean(index: Int): Boolean = JSONObject.toBoolean(get(index), "index $index")
    fun optBoolean(index: Int): Boolean = optBoolean(index, false)
    fun optBoolean(index: Int, fallback: Boolean): Boolean = JSONObject.toBooleanOrNull(opt(index)) ?: fallback

    fun getJSONObject(index: Int): JSONObject = get(index) as? JSONObject ?: throw JSONException("Not a JSONObject at $index")
    fun optJSONObject(index: Int): JSONObject? = opt(index) as? JSONObject
    fun getJSONArray(index: Int): JSONArray = get(index) as? JSONArray ?: throw JSONException("Not a JSONArray at $index")
    fun optJSONArray(index: Int): JSONArray? = opt(index) as? JSONArray

    internal fun toJsonElement(): JsonArray = JsonArray(list.map { toElement(it) })

    override fun toString(): String = toJsonElement().toString()

    fun toString(indent: Int): String = toString()

    fun toList(): List<Any?> = list.toList()
}
