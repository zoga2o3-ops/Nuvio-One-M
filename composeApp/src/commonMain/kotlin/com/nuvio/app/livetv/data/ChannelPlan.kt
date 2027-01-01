package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.platform.jsonArray
import com.nuvio.app.livetv.platform.jsonBoolean
import com.nuvio.app.livetv.platform.jsonInt
import com.nuvio.app.livetv.platform.jsonString
import kotlin.random.Random
import kotlin.time.Instant
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * A set time on a custom 24/7 channel: [what] (a title key, or [MOVIES] for any of the channel's
 * films) starts at [atMinute] on [days] and runs for [episodes] items.
 */
data class ChannelSlot(
    val id: String,
    val what: String,
    /** Minutes after local midnight. */
    val atMinute: Int,
    /** Days it plays: 0 is Monday, 6 is Sunday. */
    val days: Set<Int>,
    val episodes: Int = 1,
    /** A random pick each time, instead of carrying on from the last one played. */
    val shuffled: Boolean = false,
    /** Waits for the show that is on to finish, instead of cutting it off. */
    val letFinish: Boolean = false,
    /** The video this slot carries on from, saved when the channel is edited. */
    val next: String = ""
) {
    companion object {
        const val MOVIES = "@movies"
        const val MAX_EPISODES = 12
    }
}

/** What a custom channel plays when: its set times, and the titles that play only in them. */
data class ChannelPlan(
    val slots: List<ChannelSlot> = emptyList(),
    /** Title keys left out of the mix that plays between the set times. */
    val slotOnly: Set<String> = emptySet(),
    /** How many items of that mix had played when the channel was last edited. */
    val played: Int = 0
) {
    /** False for a plain loop, which then plays exactly as it did before set times existed. */
    val active: Boolean get() = slots.isNotEmpty() || slotOnly.isNotEmpty()

    /** This plan without anything that points at a title the channel no longer has. */
    fun forTitles(titles: Set<String>): ChannelPlan = copy(
        slots = slots.filter { slot ->
            if (slot.what == ChannelSlot.MOVIES) titles.any { it.startsWith("movie:") } else slot.what in titles
        },
        slotOnly = slotOnly.filterTo(LinkedHashSet()) { it in titles }
    )

    fun toJson(): JsonObject = buildJsonObject {
        put("slots", buildJsonArray {
            slots.forEach { s ->
                add(buildJsonObject {
                    put("id", s.id)
                    put("what", s.what)
                    put("at", s.atMinute)
                    put("days", buildJsonArray { s.days.sorted().forEach { add(JsonPrimitive(it)) } })
                    put("eps", s.episodes)
                    put("shuffle", s.shuffled)
                    put("wait", s.letFinish)
                    put("next", s.next)
                })
            }
        })
        put("only", buildJsonArray { slotOnly.sorted().forEach { add(JsonPrimitive(it)) } })
        put("played", played)
    }

    companion object {
        val NONE = ChannelPlan()

        fun fromJson(o: JsonObject?): ChannelPlan {
            if (o == null) return NONE
            val slots = o.jsonArray("slots").orEmpty().mapIndexedNotNull { i, element ->
                val s = element as? JsonObject ?: return@mapIndexedNotNull null
                val what = s.jsonString("what").takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
                ChannelSlot(
                    id = s.jsonString("id").ifBlank { "slot$i" },
                    what = what,
                    atMinute = s.jsonInt("at").coerceIn(0, 1439),
                    days = s.jsonArray("days").orEmpty()
                        .mapNotNull { (it as? JsonPrimitive)?.intOrNull }.filter { it in 0..6 }.toSet(),
                    episodes = s.jsonInt("eps", 1).coerceIn(1, ChannelSlot.MAX_EPISODES),
                    shuffled = s.jsonBoolean("shuffle"),
                    letFinish = s.jsonBoolean("wait"),
                    next = s.jsonString("next")
                )
            }
            return ChannelPlan(
                slots = slots,
                slotOnly = o.jsonArray("only").orEmpty()
                    .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.filter { it.isNotBlank() }.toSet(),
                played = o.jsonInt("played").coerceAtLeast(0)
            )
        }
    }
}

/** "series:<id>" or "movie:<id>": the title an item belongs to. */
val SeriesEpisode.titleKey: String get() = "$parentType:$parentId"

/** One thing on a planned channel: item [index] from [startMs], ended early when [cut]. */
data class PlannedShow(
    val index: Int,
    val startMs: Long,
    val durationMs: Long,
    /** The set time it plays in, or null for the mix in between. */
    val slotId: String?,
    val cut: Boolean
) {
    val endMs: Long get() = startMs + durationMs
}

/**
 * Lays a planned channel out from local midnight on the day it was saved. Every step depends only
 * on the definition and the time zone, so each device gets the same schedule, and what is on at a
 * moment never changes as more of it is worked out.
 */
internal class ChannelTimeline(
    anchorMs: Long,
    private val episodes: List<SeriesEpisode>,
    private val shuffle: Boolean,
    private val seed: Long,
    private val plan: ChannelPlan,
    val zone: TimeZone
) {
    private class SlotState(val slot: ChannelSlot, val items: IntArray, var position: Int)
    private class Occurrence(val state: SlotState, val atMs: Long, val day: Long)

    private val startDate: LocalDate = Instant.fromEpochMilliseconds(anchorMs).toLocalDateTime(zone).date
    val startMs: Long = startDate.atStartOfDayIn(zone).toEpochMilliseconds()

    private val playable = episodes.indices.filter { episodes[it].durationMs > 0L }
    private val mix: IntArray = playable.filter { episodes[it].titleKey !in plan.slotOnly }
        .ifEmpty { playable }.toIntArray()
    private val slots: List<SlotState> = plan.slots.sortedBy { it.atMinute }.mapNotNull { slot ->
        val items = playable.filter {
            if (slot.what == ChannelSlot.MOVIES) episodes[it].parentType == "movie" else episodes[it].titleKey == slot.what
        }.toIntArray()
        if (items.isEmpty() || slot.days.isEmpty()) return@mapNotNull null
        SlotState(slot, items, items.indexOfFirst { episodes[it].videoId == slot.next }.coerceAtLeast(0))
    }

    private val lock = SynchronizedObject()
    private val shows = ArrayList<PlannedShow>()
    private var cursor = startMs
    private var nextDay = startDate
    private val coming = ArrayDeque<Occurrence>()
    private var played = plan.played
    private var bag = bagFor(if (mix.isEmpty()) 0 else played / mix.size)
    private var cuts = 0

    private fun bagFor(cycle: Int): IntArray =
        if (!shuffle || mix.size < 2) mix.copyOf()
        else mix.toList().shuffled(Random(seed * 31L + cycle)).toIntArray()

    private fun nextOccurrence(): Occurrence? {
        var looked = 0
        while (coming.isEmpty() && slots.isNotEmpty() && looked++ < 8) {
            val day = nextDay
            nextDay = day.plus(1, DateTimeUnit.DAY)
            for (state in slots) {
                if ((day.dayOfWeek.isoDayNumber - 1) !in state.slot.days) continue
                val at = LocalDateTime(day, LocalTime(state.slot.atMinute / 60, state.slot.atMinute % 60))
                coming += Occurrence(state, at.toInstant(zone).toEpochMilliseconds(), day.toEpochDays())
            }
        }
        return coming.firstOrNull()
    }

    private fun emit(index: Int, durationMs: Long, slotId: String?, cut: Boolean = false) {
        shows += PlannedShow(index, cursor, durationMs, slotId, cut)
        cursor += durationMs
    }

    private fun playSlot(occurrence: Occurrence) {
        val state = occurrence.state
        val slot = state.slot
        val count = slot.episodes.coerceIn(1, ChannelSlot.MAX_EPISODES)
        if (slot.shuffled) {
            val order = state.items.toList().shuffled(Random(seed * 31L + slot.id.hashCode() * 17L + occurrence.day))
            repeat(count) { i -> val index = order[i % order.size]; emit(index, episodes[index].durationMs, slot.id) }
        } else {
            repeat(count) {
                val index = state.items[state.position]
                emit(index, episodes[index].durationMs, slot.id)
                state.position = (state.position + 1) % state.items.size
            }
        }
    }

    private fun advanceMix() {
        cuts = 0
        played++
        if (played % mix.size == 0) bag = bagFor(played / mix.size)
    }

    /** Adds the next thing on. False when there is nothing to play at all. */
    private fun step(): Boolean {
        if (mix.isEmpty()) return false
        var next = nextOccurrence()
        while (next != null && cursor - next.atMs > MISSED_MS) { coming.removeFirst(); next = nextOccurrence() }
        // A gap this short isn't worth opening another video for: the set time starts a little early.
        if (next != null && next.atMs - cursor < SHORT_GAP_MS) {
            coming.removeFirst()
            playSlot(next)
            return true
        }
        val room = if (next == null || next.state.slot.letFinish) Long.MAX_VALUE else next.atMs - cursor
        val position = played % mix.size
        if (episodes[bag[position]].durationMs > room && shuffle) {
            // Something later in this pass that ends in time takes its turn now; this one plays then.
            val fits = (position + 1 until minOf(bag.size, position + 1 + LOOK_AHEAD))
                .firstOrNull { episodes[bag[it]].durationMs <= room }
            if (fits != null) { val swap = bag[position]; bag[position] = bag[fits]; bag[fits] = swap }
        }
        val index = bag[position]
        val duration = episodes[index].durationMs
        if (duration <= room) {
            emit(index, duration, null)
            advanceMix()
        } else {
            // Cut off by the set time: it gets one more try afterwards, from the start.
            emit(index, room, null, cut = true)
            if (++cuts >= 2) advanceMix()
        }
        return true
    }

    private fun position(timeMs: Long): Int {
        while (cursor <= timeMs) if (shows.size >= MAX_SHOWS || !step()) return -1
        var low = 0
        var high = shows.size - 1
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (shows[mid].startMs <= timeMs) low = mid else high = mid - 1
        }
        return low
    }

    /** What is on at [timeMs], or null before the schedule starts. */
    fun at(timeMs: Long): PlannedShow? = synchronized(lock) {
        if (timeMs < startMs) null else position(timeMs).takeIf { it >= 0 }?.let { shows[it] }
    }

    /** Everything on between [fromMs] and [toMs], including what is already running at the start. */
    fun between(fromMs: Long, toMs: Long): List<PlannedShow> = synchronized(lock) { showsIn(fromMs, toMs) }

    private fun showsIn(fromMs: Long, toMs: Long): List<PlannedShow> {
        val from = maxOf(fromMs, startMs)
        if (toMs <= from) return emptyList()
        val first = position(from)
        if (first < 0) return emptyList()
        position(toMs - 1)
        val out = ArrayList<PlannedShow>()
        var i = first
        while (i < shows.size && shows[i].startMs < toMs) out += shows[i++]
        return out
    }

    /** The plan as it stands at midnight before [nowMs], so an edit carries on instead of starting over. */
    fun carriedTo(nowMs: Long): ChannelPlan {
        val midnight = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(zone).date
            .atStartOfDayIn(zone).toEpochMilliseconds()
        check(shows.isEmpty()) { "Use a new timeline" }
        while (cursor < midnight) if (shows.size >= MAX_SHOWS || !step()) break
        val next = slots.associate { it.slot.id to episodes[it.items[it.position]].videoId }
        return plan.copy(played = played, slots = plan.slots.map { it.copy(next = next[it.id] ?: it.next) })
    }

    private companion object {
        const val SHORT_GAP_MS = 3 * 60_000L
        /** A set time held up this long by the ones before it is skipped. */
        const val MISSED_MS = 6 * 60 * 60_000L
        const val LOOK_AHEAD = 80
        const val MAX_SHOWS = 400_000
    }
}
