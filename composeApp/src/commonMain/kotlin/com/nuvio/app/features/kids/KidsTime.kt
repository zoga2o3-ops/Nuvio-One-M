package com.nuvio.app.features.kids

/** How long and when a kids profile may watch. In minutes; the hours are minutes after midnight. The TV app has the same. */
data class KidsTime(
    val limit: Boolean = false,
    /** Minutes a day; 0: no limit on those days. */
    val week: Int = 120,
    val weekend: Int = 180,
    val hours: Boolean = false,
    val weekFrom: Int = 7 * 60,
    val weekUntil: Int = 20 * 60,
    val weekendFrom: Int = 8 * 60,
    val weekendUntil: Int = 21 * 60,
) {
    val any: Boolean get() = limit || hours

    fun minutes(weekend: Boolean): Int = if (!limit) 0 else if (weekend) this.weekend else week
    fun from(weekend: Boolean): Int = if (weekend) weekendFrom else weekFrom
    fun until(weekend: Boolean): Int = if (weekend) weekendUntil else weekUntil

    /** With one of the hours moved by [by] minutes; there is always half an hour between the two. */
    fun moved(weekend: Boolean, start: Boolean, by: Int): KidsTime {
        val f = from(weekend)
        val u = until(weekend)
        val to = if (start) (f + by).coerceIn(0, u - STEP) else (u + by).coerceIn(f + STEP, DAY)
        return when {
            weekend && start -> copy(weekendFrom = to)
            weekend -> copy(weekendUntil = to)
            start -> copy(weekFrom = to)
            else -> copy(weekUntil = to)
        }
    }

    /** Whatever another device sent, in values that can be shown and changed. */
    fun sane(): KidsTime {
        fun ok(from: Int, until: Int) = from in 0..DAY - STEP && until in from + STEP..DAY
        val d = KidsTime()
        val w = ok(weekFrom, weekUntil)
        val e = ok(weekendFrom, weekendUntil)
        return copy(
            week = week.coerceIn(0, DAY), weekend = weekend.coerceIn(0, DAY),
            weekFrom = if (w) weekFrom else d.weekFrom, weekUntil = if (w) weekUntil else d.weekUntil,
            weekendFrom = if (e) weekendFrom else d.weekendFrom, weekendUntil = if (e) weekendUntil else d.weekendUntil,
        )
    }

    companion object {
        const val STEP = 30
        const val DAY = 24 * 60
        val CHOICES = listOf(30, 60, 90, 120, 180, 240, 0)
        /** Minutes a parent can add; [REST] is the rest of the day. */
        const val REST = -1
        val MORE = listOf(15, 30, 60, REST)
    }
}

/** Now, by this device's clock. [weekday]: Monday is 1. */
data class KidsMoment(val ms: Long, val day: String, val second: Int, val weekday: Int) {
    val weekend: Boolean get() = weekday >= 6
    val weekendTomorrow: Boolean get() = weekday == 5 || weekday == 6
}

/** Time a parent added: [extra] minutes on the day's limit, and open until [open] whatever the hours. [free]: no limits that day. */
data class KidsAdded(val id: String, val extra: Int = 0, val open: Long = 0, val free: Boolean = false)

/** One day of a kids profile: the seconds each device played, and what was added. */
data class KidsDay(val day: String = "", val used: Map<String, Int> = emptyMap(), val added: Map<String, KidsAdded> = emptyMap()) {
    val seconds: Int get() = used.values.sum()
    val extra: Int get() = added.values.sumOf { it.extra }
    val open: Long get() = added.values.maxOfOrNull { it.open } ?: 0
    val free: Boolean get() = added.values.any { it.free }

    /** This day, or the start of the one it is [now]. Time added late in the evening may run past midnight. */
    fun at(now: KidsMoment): KidsDay = if (day == now.day) this
        else KidsDay(now.day, added = added.filterValues { it.open > now.ms }.mapValues { it.value.copy(extra = 0, free = false) })

    /** Both together. Nothing is ever taken back, so the order doesn't matter. */
    fun join(other: KidsDay): KidsDay = if (other.day != day) this else copy(
        used = (used.keys + other.used.keys).associateWith { maxOf(used[it] ?: 0, other.used[it] ?: 0) },
        added = other.added + added,
    )
}

object KidsClock {
    const val NO_LIMIT = Int.MAX_VALUE
    /** Seconds before the end at which the child is told. */
    const val WARN = 5 * 60

    /** Seconds left of the day's limit. Below 0 when more was watched. */
    fun ofLimit(time: KidsTime, day: KidsDay, now: KidsMoment): Int {
        val minutes = time.minutes(now.weekend)
        return if (minutes == 0 || day.free) NO_LIMIT else (minutes + day.extra) * 60 - day.seconds
    }

    /** Seconds until the allowed hours end; 0 outside them. */
    fun ofHours(time: KidsTime, day: KidsDay, now: KidsMoment): Int {
        if (!time.hours || day.free) return NO_LIMIT
        val until = time.until(now.weekend) * 60
        val inside = if (now.second in time.from(now.weekend) * 60 until until) until - now.second else 0
        return maxOf(inside.toLong(), (day.open - now.ms + 999) / 1000, 0L).toInt()
    }

    /** Seconds left, whichever ends first; [NO_LIMIT] when neither does. */
    fun left(time: KidsTime, day: KidsDay, now: KidsMoment): Int = minOf(ofLimit(time, day, now), ofHours(time, day, now)).coerceAtLeast(0)

    fun closed(time: KidsTime, day: KidsDay, now: KidsMoment): Boolean = ofHours(time, day, now) == 0

    /** When the hours start again: minutes after midnight, and whether that is tomorrow. */
    fun opens(time: KidsTime, now: KidsMoment): Pair<Int, Boolean> =
        if (now.second < time.from(now.weekend) * 60) time.from(now.weekend) to false else time.from(now.weekendTomorrow) to true

    /** What to add so there are [minutes] more than now, whichever of the two would end first. */
    fun add(id: String, minutes: Int, time: KidsTime, day: KidsDay, now: KidsMoment): KidsAdded {
        if (minutes == KidsTime.REST) return KidsAdded(id, free = true)
        val left = left(time, day, now)
        if (left == NO_LIMIT) return KidsAdded(id)
        val want = left + minutes * 60
        val limit = ofLimit(time, day, now)
        return KidsAdded(
            id,
            extra = if (limit < want) (want - limit + 59) / 60 else 0,
            open = if (ofHours(time, day, now) < want) now.ms + want * 1000L else 0,
        )
    }

    /** Minutes to show for [seconds] left: the last one counts until it is over. */
    fun shown(seconds: Int): Int = (seconds + 59) / 60
}
