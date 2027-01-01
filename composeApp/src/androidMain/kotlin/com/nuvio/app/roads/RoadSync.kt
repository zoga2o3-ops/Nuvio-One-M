package com.nuvio.app.roads

import org.json.JSONArray
import org.json.JSONObject

/** A road map as the account has it. Without [data] it was deleted. */
internal class RoadKept(val id: String, val at: Long, val data: JSONObject?)

/** A road map deleted on this phone that [account] still has. */
internal data class RoadGone(val id: String, val account: String, val at: Long)

/** What a road map looks like on the account. What only matters to this phone stays here. */
internal fun RoadMap.forAccount(): JSONObject = toJson().apply { remove("keptBy"); remove("castChecked"); remove("changed") }

/** Decides what goes where when road maps are made the same on every device. */
internal object RoadSync {
    /** [maps] and [gone] are what this phone keeps from now on; [send] are the maps the account hasn't got like this yet. */
    class Plan(val maps: List<RoadMap>, val send: List<RoadMap>, val gone: List<RoadGone>)

    /** When a change made now to [map] was made. Always later than its last one, even when the clock was set back. */
    fun after(map: RoadMap?): Long = maxOf(System.currentTimeMillis(), (map?.changed ?: 0) + 1)

    fun plan(maps: List<RoadMap>, gone: List<RoadGone>, there: List<RoadKept>, me: String): Plan {
        val by = there.associateBy { it.id }
        val send = ArrayList<RoadMap>()
        val kept = maps.mapNotNull { m ->
            // Another account's stay with that account.
            if (m.keptBy != null && m.keptBy != me) return@mapNotNull m
            val t = by[m.id]
            val at = m.changed
            when {
                t == null || t.at < at -> m.copy(changed = if (at == 0L) after(null) else at).also(send::add)
                t.at == at -> m.copy(keptBy = me)
                t.data == null -> null
                // One this version of the app can't read leaves the one that is here alone.
                else -> read(t, me)?.copy(castChecked = m.castChecked) ?: m
            }
        }
        val deleted = gone.filter { it.account == me }.associateBy { it.id }
        val new = there.filter { t -> t.data != null && maps.none { it.id == t.id } && (deleted[t.id]?.at ?: 0) < t.at }.sortedByDescending { it.at }.mapNotNull { read(it, me) }
        // Done once the account no longer has it, or has a newer one.
        val left = gone.filter { g -> g.account != me || by[g.id]?.let { it.data != null && it.at <= g.at } == true }
        return Plan(new + kept, send, left)
    }

    private fun read(t: RoadKept, me: String): RoadMap? = t.data?.let(RoadMap::fromJson)?.takeIf { it.id == t.id }?.copy(changed = t.at, keptBy = me)

    fun gone(json: String?): List<RoadGone> = runCatching {
        val a = JSONArray(json ?: return emptyList())
        (0 until a.length()).map(a::getJSONObject).map { RoadGone(it.getString("id"), it.getString("account"), it.getLong("at")) }
    }.getOrDefault(emptyList())

    fun gone(list: List<RoadGone>): String = JSONArray(list.distinctBy { it.id }.map { JSONObject().put("id", it.id).put("account", it.account).put("at", it.at) }).toString()
}
