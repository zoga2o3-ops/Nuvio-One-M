package com.nuvio.app.features.kids

import com.nuvio.app.core.drive.createDriveKeyValueStore
import com.nuvio.app.core.drive.driveDeviceName
import com.nuvio.app.features.profiles.ProfilePinCrypto
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.TimeSource
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** What a child is watching on one of the other devices. */
data class KidsOn(val title: String, val where: String)

/**
 * Counts what the kids profile in use plays, and says when its time is up. What the account's devices counted, and
 * the time a parent added, go through our own sync service; without it this device counts by itself.
 */
object KidsWatch {
    private const val ME = "device"
    private const val SAVE_MS = 15_000L
    private const val PLAYING_MS = 60_000L
    private const val IDLE_MS = 300_000L
    /** A device that hasn't reported for this long isn't playing any more. */
    private const val FRESH_MS = 150_000L

    private val lock = SynchronizedObject()
    private val store by lazy { createDriveKeyValueStore("kids_time") }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    internal var clock: () -> KidsMoment = {
        val now = Clock.System.now().toEpochMilliseconds()
        Instant.fromEpochMilliseconds(now).toLocalDateTime(TimeZone.currentSystemDefault()).let { t ->
            KidsMoment(now, t.date.toString(), t.hour * 3600 + t.minute * 60 + t.second, t.dayOfWeek.isoDayNumber)
        }
    }

    /** Sends one request to the sync service. Null: it couldn't be reached, or Setup Sync is off. */
    @Volatile var cloud: (suspend (body: String) -> String?)? = null

    private val _moment = MutableStateFlow(clock())
    val moment: StateFlow<KidsMoment> = _moment.asStateFlow()

    private val _days = MutableStateFlow<Map<Int, KidsDay>>(emptyMap())
    val days: StateFlow<Map<Int, KidsDay>> = _days.asStateFlow()

    private val _elsewhere = MutableStateFlow<Map<Int, KidsOn>>(emptyMap())
    /** By profile. */
    val elsewhere: StateFlow<Map<Int, KidsOn>> = _elsewhere.asStateFlow()

    private val _shared = MutableStateFlow(true)
    /** Whether the last exchange with the other devices worked. */
    val shared: StateFlow<Boolean> = _shared.asStateFlow()

    private val _over = MutableStateFlow(false)
    /** The profile in use may not watch any more right now. */
    val over: StateFlow<Boolean> = _over.asStateFlow()

    private val _note = MutableStateFlow<Int?>(null)
    /** The child is told that this many minutes are left. */
    val note: StateFlow<Int?> = _note.asStateFlow()

    /** Whether something was stopped when the time was up. */
    @Volatile var stopped = false
        private set

    /** The players that are playing now, and what. */
    private val playing = LinkedHashMap<Any, String>()
    private var warned = false
    private var partMs = 0L
    private var sinceSave = 0L
    private var sinceSent = IDLE_MS
    private var overFor = 0L
    /** The saved setup changed when this does; the limits are in there. */
    private var setup: Int? = null

    val device: String by lazy {
        store.getString(ME) ?: ProfilePinCrypto.secureRandomBytes(12).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
            .also { store.putString(ME, it) }
    }

    private val running by lazy {
        scope.launch {
            var last = TimeSource.Monotonic.markNow()
            while (true) {
                delay(1_000)
                val passed = last.elapsedNow().inWholeMilliseconds
                last = TimeSource.Monotonic.markNow()
                // Longer than that: the phone slept.
                if (KidsProfiles.on && step(passed.coerceAtMost(5_000))) {
                    val id = KidsProfiles.id
                    launch { exchange(id) }
                }
            }
        }
    }

    fun start() { running }

    /** A player says what it plays; null when it doesn't. */
    fun playing(player: Any, title: String?) = synchronized(lock) {
        val before = playing.isNotEmpty()
        if (title == null) playing.remove(player) else playing[player] = title
        // The parent's page shows it: not a minute later.
        if (before != playing.isNotEmpty()) sinceSent = maxOf(sinceSent, PLAYING_MS - 5_000)
    }

    fun day(profile: Int): KidsDay = synchronized(lock) { today(profile) }

    fun left(profile: Int): Int = KidsClock.left(KidsProfiles.rules(profile).time, day(profile), _moment.value)

    private fun today(profile: Int): KidsDay {
        val kept = _days.value[profile] ?: store.getString("$profile")?.let { runCatching { decode(it) }.getOrNull() } ?: KidsDay()
        val day = kept.at(_moment.value)
        if (_days.value[profile] != day) _days.value += profile to day
        return day
    }

    private fun keep(profile: Int, day: KidsDay, write: Boolean) {
        _days.value += profile to day
        if (write) store.putString("$profile", encode(day).toString())
    }

    /** Looks again whether the profile in use may watch: its rules, its time or the profile changed. */
    fun look() = synchronized(lock) {
        _moment.value = clock()
        judge()
    }

    private fun judge() {
        val rules = KidsProfiles.now
        val left = if (rules.on && rules.time.any) KidsClock.left(rules.time, today(KidsProfiles.id), _moment.value) else KidsClock.NO_LIMIT
        if (left == 0 && !_over.value) stopped = playing.isNotEmpty()
        if (left > 0) overFor = 0
        _over.value = left == 0
        if (left > KidsClock.WARN || left == 0) {
            warned = false
            _note.value = null
        } else if (playing.isNotEmpty() && !warned) {
            warned = true
            _note.value = KidsClock.shown(left)
        }
    }

    fun noted() { _note.value = null }

    /** [passed] ms went by in the kids profile in use. True: it is time to talk to the sync service. */
    internal fun step(passed: Long): Boolean = synchronized(lock) {
        _moment.value = clock()
        val id = KidsProfiles.id
        val count = playing.isNotEmpty() && !_over.value
        if (count) {
            partMs += passed
            val whole = (partMs / 1000).toInt()
            partMs %= 1000
            sinceSave += passed
            if (whole > 0) {
                val day = today(id)
                val save = sinceSave >= SAVE_MS
                if (save) sinceSave = 0
                keep(id, day.copy(used = day.used + (device to (day.used[device] ?: 0) + whole)), save)
            }
        }
        judge()
        sinceSent += passed
        if (_over.value) overFor += passed
        // A parent may be adding time right now; later on that is less likely.
        val wait = when {
            count -> PLAYING_MS
            _over.value -> if (overFor < 600_000) 15_000L else if (overFor < 3_600_000) PLAYING_MS else IDLE_MS
            else -> IDLE_MS
        }
        (sinceSent >= wait).also { if (it) sinceSent = 0 }
    }

    /** A parent gives kids profile [profile] more time today: minutes, or [KidsTime.REST]. The PIN was asked for before this. */
    fun add(profile: Int, minutes: Int) {
        look()
        synchronized(lock) {
            val day = today(profile)
            val id = ProfilePinCrypto.secureRandomBytes(8).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
            val more = KidsClock.add(id, minutes, KidsProfiles.rules(profile).time, day, _moment.value)
            keep(profile, day.copy(added = day.added + (id to more)), true)
            warned = false
            judge()
        }
        scope.launch { exchange(profile) }
    }

    // ------------------------------------------------------------------ the other devices

    /** Sends what this device knows about [profile]'s day and takes over what the others sent. */
    suspend fun exchange(profile: Int) {
        look()
        val day = day(profile).day
        val reply = try {
            cloud?.invoke(request(profile))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        _shared.value = reply != null && runCatching { take(profile, reply, day) }.isSuccess
    }

    internal fun request(profile: Int): String = synchronized(lock) {
        val day = today(profile)
        buildJsonObject {
            put("profile", profile)
            put("day", day.day)
            put("added", encode(day).getValue("added"))
            // A device that played nothing has nothing to count.
            val mine = day.used[device]
            if (mine != null || playing.isNotEmpty()) {
                put("device", device)
                put("seconds", mine ?: 0)
                if (profile == KidsProfiles.id && !_over.value) playing.values.lastOrNull()?.let { title ->
                    put("playing", buildJsonObject { put("title", title); put("where", driveDeviceName()) })
                }
            }
        }.toString()
    }

    internal fun take(profile: Int, reply: String, asked: String = day(profile).day) {
        val o = Json.parseToJsonElement(reply).jsonObject
        val devices = (o["devices"] as? JsonArray).orEmpty().map { it.jsonObject }
        val revision = o["setup"].int()
        val news = synchronized(lock) {
            val day = today(profile)
            val theirs = KidsDay(asked, devices.associate { it["id"].text() to (it["seconds"].int() ?: 0) }, added(o["added"]))
            val next = day.join(theirs)
            if (next != day) keep(profile, next, true)
            val on = devices.firstOrNull { it["id"].text() != device && it["playing"] is JsonObject && (it["age"].int() ?: 0) < FRESH_MS }?.get("playing")?.jsonObject
            _elsewhere.value = if (on == null) _elsewhere.value - profile else _elsewhere.value + (profile to KidsOn(on["title"].text(), on["where"].text()))
            judge()
            (revision != null && setup != null && setup != revision).also { if (revision != null) setup = revision }
        }
        if (news) KidsSync.request()
    }

    private fun JsonElement?.text() = (this as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonElement?.int() = (this as? JsonPrimitive)?.intOrNull

    private fun added(list: JsonElement?): Map<String, KidsAdded> = (list as? JsonArray).orEmpty().map { it.jsonObject }.map {
        KidsAdded(it["id"].text(), it["extra"].int() ?: 0, (it["open"] as? JsonPrimitive)?.longOrNull ?: 0, (it["free"] as? JsonPrimitive)?.booleanOrNull == true)
    }.associateBy { it.id }

    internal fun encode(day: KidsDay): JsonObject = buildJsonObject {
        put("day", day.day)
        put("used", JsonObject(day.used.mapValues { JsonPrimitive(it.value) }))
        put("added", JsonArray(day.added.values.map { a ->
            buildJsonObject { put("id", a.id); put("extra", a.extra); put("open", a.open); put("free", a.free) }
        }))
    }

    internal fun decode(text: String): KidsDay = Json.parseToJsonElement(text).jsonObject.let { o ->
        KidsDay(o["day"].text(), (o["used"] as? JsonObject).orEmpty().mapValues { it.value.int() ?: 0 }, added(o["added"]))
    }

    internal fun forgetForTests() = synchronized(lock) {
        (1..20).forEach { store.remove("$it") }
        playing.clear()
        warned = false
        partMs = 0
        sinceSave = 0
        sinceSent = IDLE_MS
        overFor = 0
        setup = null
        cloud = null
        _days.value = emptyMap()
        _elsewhere.value = emptyMap()
        _shared.value = true
        _over.value = false
        _note.value = null
    }
}
