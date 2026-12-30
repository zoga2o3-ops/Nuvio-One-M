package com.nuvio.app.youtube

/**
 * The bookkeeping behind [YouTubeAccountScopes]: which part's accounts the YouTube engine holds, and the saved copy of
 * every part's own set. The engine holds one set at a time, so before a part uses it, the set it was holding is saved
 * and the wanted one is loaded.
 */
internal class AccountSets(private val store: Store, private val engine: Engine) {
    interface Store {
        fun get(key: String): String?
        fun put(vararg values: Pair<String, String>)
    }

    /** The engine's own accounts. [export] is blank, not empty, when there are none. */
    interface Engine {
        fun export(): String
        fun import(blob: String)
        fun clear()
        fun selectFirstIfNone()
    }

    private val lock = Any()

    /** Whose set the engine holds; null until this process has switched, and while a switch is under way. */
    @Volatile
    private var holder: String? = null

    /** Goes up whenever the engine starts acting as someone else, so a reader can tell its answer is all one account's. */
    @Volatile
    private var switches = 0

    fun holds(part: String): Boolean = holder == part

    fun ensure(part: String) {
        if (holder == part) return
        synchronized(lock) { ensureLocked(part) }
    }

    /** Runs [block] while the engine holds [part]'s accounts and nothing can change that. For short work only. */
    fun <T> holding(part: String, block: () -> T): T = synchronized(lock) {
        ensureLocked(part)
        block()
    }

    /** [block] chose or removed one of [part]'s accounts. Saves the result, also when no account is left. */
    fun <T> changing(part: String, block: () -> T): T = holding(part) {
        val result = block()
        switches++
        saveLocked(allowEmpty = true)
        result
    }

    /** The engine now, for [stillHeld]. */
    fun mark(part: String): Int = holding(part) { switches }

    fun stillHeld(mark: Int): Boolean = switches == mark

    /**
     * Runs a slow read as [part]. If the engine acted as another account at any point meanwhile, the answer may be
     * partly theirs, so it is thrown away and read again.
     */
    fun <T> reading(part: String, block: () -> T): T {
        repeat(READ_TRIES) {
            val mark = mark(part)
            val result = runCatching(block)
            if (stillHeld(mark)) return result.getOrThrow()
        }
        error("YouTube was busy with another account. Try again.")
    }

    /** Keeps [part]'s saved copy up to date after a sign-in or a token refresh. */
    fun save(part: String) = holding(part) { saveLocked(allowEmpty = false) }

    /** Loads [part]'s saved copy over what the engine holds. False when there is nothing saved. */
    fun restore(part: String): Boolean = holding(part) {
        val saved = store.get(blobKey(part))
        if (saved.isNullOrBlank()) return@holding false
        switches++
        load(saved)
        true
    }

    private fun saveLocked(allowEmpty: Boolean) {
        val part = holder ?: return
        val exported = engine.export()
        // A failed token refresh makes the engine report no accounts for a moment; that must not sign anybody out.
        if (exported.isBlank() && !allowEmpty) return
        if (store.get(blobKey(part)) != exported) store.put(blobKey(part) to exported)
    }

    private fun ensureLocked(part: String) {
        if (holder == part) return
        holder = null
        switches++
        var active = store.get(ACTIVE)
        if (active == null) {
            // The first run with separate sign-ins: every part starts with the one they shared.
            val shared = engine.export()
            active = part
            store.put(*(AccountScope.entries.map { blobKey(it.tag) to shared } + (ACTIVE to part)).toTypedArray())
        }
        if (active != part) {
            // Early in a launch the engine may not have read its accounts yet; never overwrite a copy with that.
            engine.export().takeIf { it.isNotBlank() }?.let { store.put(blobKey(active) to it) }
            load(store.get(blobKey(part)))
            store.put(ACTIVE to part)
        } else {
            val saved = store.get(blobKey(part))
            if (!saved.isNullOrBlank() && engine.export().isBlank()) load(saved)
        }
        holder = part
    }

    private fun load(blob: String?) {
        if (blob.isNullOrBlank()) engine.clear() else engine.import(blob)
        engine.selectFirstIfNone()
    }

    companion object {
        private const val ACTIVE = "active"
        private const val READ_TRIES = 3

        fun blobKey(part: String) = "blob_$part"
    }
}
