package com.nuvio.app.livetv.data

/**
 * Your own 24/7 channels share one group. Each used to be the only channel of a group named after itself; this carries
 * what was set on those old groups over to the new one.
 */
object OwnChannelGroup {
    data class Moved(val hide: Set<String>, val lock: Boolean, val order: List<String>?)

    /**
     * [names] are the channels already in the saved list, [groupId] the shared group as the channel list calls it.
     * A channel whose old group was hidden stays hidden by itself. When one of the old groups needed the PIN, the
     * shared group does too: nothing that was locked may open without it.
     */
    fun move(
        names: List<String>,
        sourceId: String,
        groupId: String,
        hiddenGroups: Set<String>,
        lockedGroups: Set<String>,
        order: List<String>,
    ): Moved {
        fun old(name: String): List<String> = name.replace('"', '\'').let { listOf("$sourceId::$it", it) }
        val at = order.indexOfFirst { id -> names.any { id in old(it) } }
        return Moved(
            hide = names.filter { name -> old(name).any { it in hiddenGroups } }.mapTo(LinkedHashSet()) { "$sourceId||$it" },
            lock = names.any { name -> old(name).any { it in lockedGroups } },
            order = if (at < 0 || groupId in order) null
            else order.toMutableList().apply { add(at, groupId) }.filterNot { id -> id != groupId && names.any { id == old(it)[0] } },
        )
    }
}
