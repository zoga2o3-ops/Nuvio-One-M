package com.nuvio.app.features.watched

/**
 * What the check behind the watched marks already found, for as long as the app runs. Leaving Home stops
 * that check; with this it goes on from there next time, and only shows that changed are looked up again.
 */
internal class WatchedBadgeMemory {
    /** [key] is null for a show that couldn't be found. */
    class Found(val metaId: String, val key: String?, val watched: Boolean, val hasEpisodes: Boolean, val day: String, val state: Int, val until: Long)

    private val found = HashMap<String, Found>()

    /** [stateOf]: a number for what is watched under these ids, which changes when that does. */
    fun recall(id: String, day: String, now: Long, stateOf: (Set<String>) -> Int): Found? =
        found[id]?.takeIf { it.day == day && now < it.until && it.state == stateOf(setOf(id, it.metaId)) }

    fun keep(id: String, metaId: String, key: String, watched: Boolean, hasEpisodes: Boolean, day: String, stateOf: (Set<String>) -> Int) {
        found[id] = Found(metaId, key, watched, hasEpisodes, day, stateOf(setOf(id, metaId)), Long.MAX_VALUE)
    }

    fun missed(id: String, day: String, now: Long, stateOf: (Set<String>) -> Int) {
        found[id] = Found(id, null, false, false, day, stateOf(setOf(id)), now + TRY_AGAIN_MS)
    }

    companion object { const val TRY_AGAIN_MS = 10 * 60_000L }
}
