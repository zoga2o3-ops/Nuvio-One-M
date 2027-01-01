package com.nuvio.app.livetv.studio

import com.nuvio.app.livetv.data.ChannelSlot
import com.nuvio.app.livetv.data.CustomChannelDef
import com.nuvio.app.livetv.data.CustomChannelEntry
import com.nuvio.app.livetv.data.PlannedShow
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** A show or movie with everything it could put on a channel. */
data class StudioTitle(
    val key: String,
    val name: String,
    val poster: String?,
    val entries: List<CustomChannelEntry>
) {
    val isMovie: Boolean get() = key.startsWith("movie:")
}

internal val CustomChannelEntry.titleKey: String get() = "$parentType:$parentId"

internal const val DAY_MINUTES = 24 * 60
private const val WEEK_MINUTES = 7 * DAY_MINUTES

internal val DAY_SHORT = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
internal val DAY_LONG = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

internal fun daysText(days: Set<Int>): String = when (days) {
    emptySet<Int>() -> "No days"
    (0..6).toSet() -> "Every day"
    (0..4).toSet() -> "Weekdays"
    setOf(5, 6) -> "Weekends"
    else -> days.sorted().joinToString(", ") { DAY_SHORT[it] }
}

internal fun lengthText(ms: Long): String {
    val minutes = ms / 60_000L
    val hours = minutes / 60
    return when {
        hours == 0L -> "${minutes}m"
        minutes % 60 == 0L -> "${hours}h"
        else -> "${hours}h ${minutes % 60}m"
    }
}

internal fun CustomChannelDef.entriesOf(what: String): List<CustomChannelEntry> =
    if (what == ChannelSlot.MOVIES) entries.filter { it.parentType == "movie" } else entries.filter { it.titleKey == what }

/** About how long a slot runs: its items at their average length. */
internal fun CustomChannelDef.slotLengthMs(slot: ChannelSlot): Long {
    val items = entriesOf(slot.what)
    return if (items.isEmpty()) 0L else items.sumOf { it.durationMs } / items.size * slot.episodes
}

/** The first pair that overlaps [slot]: the one still running, and the one it holds up. */
internal fun CustomChannelDef.clashOf(slot: ChannelSlot): Pair<ChannelSlot, ChannelSlot>? {
    fun runsInto(first: ChannelSlot, second: ChannelSlot): Boolean {
        val length = slotLengthMs(first) / 60_000L
        return first.days.any { a ->
            second.days.any { b ->
                val gap = Math.floorMod((b - a) * DAY_MINUTES + second.atMinute - first.atMinute, WEEK_MINUTES)
                gap < length
            }
        }
    }
    for (other in plan.slots) {
        if (other.id == slot.id) continue
        if (runsInto(slot, other)) return slot to other
        if (runsInto(other, slot)) return other to slot
    }
    return null
}

/** A start time on [day] with nothing on yet, evenings first. */
internal fun CustomChannelDef.freeStart(day: Int): Int =
    listOf(20, 18, 16, 10, 7).map { it * 60 }.firstOrNull { at ->
        plan.slots.none { day in it.days && at >= it.atMinute - 60 && at < it.atMinute + slotLengthMs(it) / 60_000L }
    } ?: (15 * 60)

internal fun CustomChannelDef.withSlot(slot: ChannelSlot): CustomChannelDef = copy(
    plan = plan.copy(
        slots = if (plan.slots.any { it.id == slot.id }) plan.slots.map { if (it.id == slot.id) slot else it }
        else plan.slots + slot
    )
)

internal fun CustomChannelDef.withoutSlot(id: String): CustomChannelDef =
    copy(plan = plan.copy(slots = plan.slots.filter { it.id != id }))

/** Adds a title with all its videos, unless the channel has it already. */
internal fun CustomChannelDef.withTitle(title: StudioTitle, slotOnly: Boolean): CustomChannelDef {
    if (title.key in titleKeys) return this
    return copy(
        entries = entries + title.entries,
        plan = if (slotOnly) plan.copy(slotOnly = plan.slotOnly + title.key) else plan
    )
}

internal fun CustomChannelDef.withoutTitle(key: String): CustomChannelDef =
    copy(entries = entries.filter { it.titleKey != key }).tidied()

internal fun CustomChannelDef.playsAnyTime(key: String): Boolean = key in titleKeys && key !in plan.slotOnly

internal fun CustomChannelDef.withAnyTime(key: String, on: Boolean): CustomChannelDef =
    copy(plan = plan.copy(slotOnly = if (on) plan.slotOnly - key else plan.slotOnly + key))

/** The same video, also when a show's list was fetched from another add-on with other video ids. */
internal fun sameVideo(a: CustomChannelEntry, b: CustomChannelEntry): Boolean =
    a.videoId == b.videoId || (a.titleKey == b.titleKey && a.season != null && a.season == b.season && a.episode == b.episode)

/**
 * Picks or drops [changed] videos of [title], keeping the title's place on the channel and its
 * episodes in order.
 */
internal fun CustomChannelDef.withVideos(title: StudioTitle, changed: List<CustomChannelEntry>, on: Boolean): CustomChannelDef {
    val mine = entries.filter { it.titleKey == title.key }
    val known = title.entries.mapNotNull { video ->
        val existing = mine.firstOrNull { sameVideo(it, video) }
        val picked = if (changed.any { sameVideo(it, video) }) on else existing != null
        if (picked) existing ?: video else null
    }
    val unlisted = mine.filter { e -> title.entries.none { sameVideo(it, e) } }
    val at = entries.indexOfFirst { it.titleKey == title.key }.takeIf { it >= 0 } ?: entries.size
    val others = entries.filter { it.titleKey != title.key }
    val place = entries.take(at).count { it.titleKey != title.key }
    return copy(entries = others.take(place) + known + unlisted + others.drop(place))
}

/** One day of a channel's schedule, for the day bar and the preview. */
data class StudioDay(val startMs: Long, val endMs: Long, val shows: List<PlannedShow>) {
    /** Neighbors that belong together: one set time, or the mix between two. */
    data class Block(val slotId: String?, val startMs: Long, val endMs: Long, val shows: List<PlannedShow>)

    val blocks: List<Block> = buildList {
        var i = 0
        while (i < shows.size) {
            val first = shows[i]
            var end = i + 1
            while (end < shows.size && shows[end].slotId == first.slotId &&
                (first.slotId == null || (shows[end].startMs >= startMs) == (first.startMs >= startMs))
            ) end++
            val group = shows.subList(i, end)
            add(Block(first.slotId, maxOf(first.startMs, startMs), minOf(group.last().endMs, endMs), group))
            i = end
        }
    }
}

/** The next [day] of the week (0 is Monday), today included. */
internal fun nextDate(day: Int, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
    Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().with(TemporalAdjusters.nextOrSame(DayOfWeek.of(day + 1)))

internal fun LocalDate.startMs(zone: ZoneId = ZoneId.systemDefault()): Long =
    atStartOfDay(zone).toInstant().toEpochMilli()
