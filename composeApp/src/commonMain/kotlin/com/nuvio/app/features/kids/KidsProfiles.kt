package com.nuvio.app.features.kids

import com.nuvio.app.core.drive.createDriveKeyValueStore
import com.nuvio.app.features.profiles.MAX_PROFILES
import io.ktor.util.date.GMTDate
import kotlin.concurrent.Volatile
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The kids profiles on this phone, and the rules of the one in use. Every page, list and player asks here. */
object KidsProfiles {
    private const val TRIES = 5
    private const val WAIT_MS = 30_000L

    private val lock = SynchronizedObject()
    private val store by lazy { createDriveKeyValueStore("kids_profiles") }

    private val _all = MutableStateFlow<Map<Int, KidsRules>>(emptyMap())
    val all: StateFlow<Map<Int, KidsRules>> = _all.asStateFlow()

    private val _active = MutableStateFlow(KidsRules())
    /** The rules of the profile in use; off when it isn't a kids profile. */
    val active: StateFlow<KidsRules> = _active.asStateFlow()
    val now: KidsRules get() = _active.value
    val on: Boolean get() = _active.value.on

    private val _parentHere = MutableStateFlow(false)
    /** The PIN was entered to open Settings; ends when Settings is left. */
    val parentHere: StateFlow<Boolean> = _parentHere.asStateFlow()

    private val _once = MutableStateFlow<Set<String>>(emptySet())
    /** Titles allowed until the profile is left or the app closes. */
    val once: StateFlow<Set<String>> = _once.asStateFlow()

    private val _changes = MutableStateFlow(0)
    /** Counts the changes made on this phone, for the sync. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    @Volatile private var profile = 1
    /** The profile in use. */
    val id: Int get() = profile
    @Volatile private var loaded = false
    /** The kids profile whose PIN was just entered to leave it. */
    @Volatile private var leaving = 0

    fun load() = synchronized(lock) {
        if (loaded) return@synchronized
        loaded = true
        _all.value = (2..MAX_PROFILES).mapNotNull { id ->
            val text = store.getString("$id") ?: return@mapNotNull null
            // Rules that can't be read must never open everything up.
            id to runCatching { KidsRules.decode(text) }.getOrElse { KidsRules(on = true, ratings = emptySet()) }
        }.toMap()
    }

    fun setProfile(id: Int) {
        load()
        synchronized(lock) {
            if (id != profile) {
                _once.value = emptySet()
                _parentHere.value = false
                leaving = 0
            }
            profile = id
            _active.value = _all.value[id] ?: KidsRules()
        }
        KidsWatch.look()
    }

    fun rules(id: Int): KidsRules = _all.value[id] ?: KidsRules()

    private fun save(id: Int, next: KidsRules) {
        store.putString("$id", next.encode())
        _all.value = _all.value + (id to next)
        if (id == profile) _active.value = next
    }

    fun change(id: Int, how: (KidsRules) -> KidsRules) {
        load()
        if (id == 1) return
        synchronized(lock) {
            val before = rules(id)
            val next = how(before)
            if (next == before) return@synchronized
            // Past the last change even when that came from a device whose clock runs ahead.
            save(id, next.copy(changed = maxOf(GMTDate().timestamp, before.changed + 1)))
            _changes.value++
        }
        KidsWatch.look()
    }

    /** Takes over what another device has for kids profile [id], if that is [newer]. Text that can't be read changes nothing. */
    fun take(id: Int, text: String, newer: (mine: KidsRules, theirs: KidsRules) -> Boolean = { mine, theirs -> theirs.changed > mine.changed }): Boolean {
        load()
        val theirs = runCatching { KidsRules.decode(text) }.getOrNull() ?: return false
        // One that is on without a PIN could be left by anyone.
        if (id == 1 || (theirs.on && theirs.pin.isEmpty())) return false
        return synchronized(lock) {
            val mine = rules(id)
            if (theirs == mine || !newer(mine, theirs)) return@synchronized false
            save(id, theirs)
            true
        }.also { if (it) KidsWatch.look() }
    }

    /** The profile was deleted here: whoever gets its number next must not inherit its rules from another device. */
    fun deleted(id: Int) {
        if (rules(id).changed > 0) change(id) { KidsRules() }
    }

    fun remove(id: Int) {
        load()
        synchronized(lock) {
            store.remove("$id")
            _all.value = _all.value - id
            if (id == profile) _active.value = KidsRules()
        }
    }

    fun parent(here: Boolean) { _parentHere.value = here }

    fun allowOnce(ids: Collection<String>) { _once.value = _once.value + ids }

    /** Allowed by a parent, whatever its rating. */
    fun picked(ids: Collection<String>): Boolean = ids.any(_once.value::contains) || now.picked(ids)

    fun playsChannel(key: String?): Boolean = now.let { !it.on || it.live.contains(key) }

    fun tubeChannel(id: String?): Boolean = now.let { r -> !r.on || (id != null && r.tube.any { it.id == id }) }

    /** Whether the kids profile in use may be left for [to] without asking for its PIN. */
    fun mayLeave(to: Int?): Boolean = !on || to == profile || _parentHere.value || leaving == profile

    /** The PIN was right: the next profile may be opened. */
    fun leave() { leaving = profile }

    fun stayed() { leaving = 0 }

    // ------------------------------------------------------------------ PIN

    private val wrong = HashMap<Int, Pair<Int, Long>>()

    /** Seconds to wait after too many wrong PINs; 0 when one can be entered. */
    fun waitSeconds(id: Int, nowMs: Long = GMTDate().timestamp): Int = synchronized(lock) {
        val (n, at) = wrong[id] ?: return@synchronized 0
        val left = if (n >= TRIES) at + WAIT_MS - nowMs else 0
        if (left <= 0) 0 else ((left + 999) / 1000).toInt().coerceAtMost((WAIT_MS / 1000).toInt())
    }

    /** Whether [entered] is the PIN of kids profile [id], or its recovery code. */
    fun check(id: Int, entered: String, nowMs: Long = GMTDate().timestamp): Boolean {
        if (waitSeconds(id, nowMs) > 0) return false
        val r = rules(id)
        val right = KidsSeal.matches(entered, r.pin) || KidsSeal.codeMatches(entered, r.recovery)
        synchronized(lock) {
            if (right) wrong.remove(id)
            else wrong[id] = (wrong[id]?.takeIf { it.first < TRIES }?.first ?: 0) + 1 to nowMs
        }
        return right
    }

    internal fun forgetForTests() = synchronized(lock) {
        loaded = false
        profile = 1
        leaving = 0
        wrong.clear()
        _all.value = emptyMap()
        _active.value = KidsRules()
        _once.value = emptySet()
        _parentHere.value = false
    }
}
