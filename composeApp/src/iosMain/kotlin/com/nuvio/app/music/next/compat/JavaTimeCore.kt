@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package java.time

import com.nuvio.app.music.next.compat.HideFromSwift

import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.TemporalField
import com.nuvio.app.music.next.System
import platform.Foundation.NSDate
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterMediumStyle
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSLocale
import platform.Foundation.NSTimeZone
import platform.Foundation.localTimeZone
import platform.Foundation.timeIntervalSince1970

internal fun musicDaysFromCivil(y: Int, m: Int, d: Int): Long {
    var year = y
    if (m <= 2) year -= 1
    val era = (if (year >= 0) year else year - 399) / 400
    val yoe = year - era * 400
    val doy = (153 * (m + (if (m > 2) -3 else 9)) + 2) / 5 + d - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146097L + doe - 719468L
}

private data class CivilDate(val year: Int, val month: Int, val day: Int)

private fun civilFromDays(epochDay: Long): CivilDate {
    val z = epochDay + 719468L
    val era = (if (z >= 0) z else z - 146096L) / 146097L
    val doe = z - era * 146097L
    val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
    var y = (yoe + era * 400).toInt()
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val d = (doy - (153 * mp + 2) / 5 + 1).toInt()
    val m = (mp + if (mp < 10) 3 else -9).toInt()
    if (m <= 2) y += 1
    return CivilDate(y, m, d)
}

@HideFromSwift
class Instant private constructor(val epochMillis: Long) {
    fun toEpochMilli(): Long = epochMillis
    fun toEpochSecond(): Long = musicFloorDiv(epochMillis, 1000L)
    fun atZone(zone: ZoneId): ZonedDateTime = ZonedDateTime(epochMillis, zone)
    override fun toString(): String = "Instant($epochMillis)"
    companion object {
        fun ofEpochMilli(epochMilli: Long): Instant = Instant(epochMilli)
        fun ofEpochSecond(epochSecond: Long): Instant = Instant(epochSecond * 1000L)
        fun now(): Instant = Instant(System.currentTimeMillis())
    }
}

@HideFromSwift
class ZoneOffset(val totalSeconds: Int) {
    val totalSecondsValue: Int get() = totalSeconds
}

@HideFromSwift
class ZoneRules(private val zone: ZoneId) {
    fun getOffset(instant: Instant): ZoneOffset {
        val seconds = NSTimeZone.localTimeZone.secondsFromGMTForDate(
            NSDate.dateWithTimeIntervalSince1970(instant.toEpochMilli() / 1000.0)
        ).toInt()
        return ZoneOffset(seconds)
    }
    fun getOffset(instant: Instant, unused: ZoneId): ZoneOffset = getOffset(instant)
}

@HideFromSwift
class ZoneId private constructor(val id: String) {
    val rules: ZoneRules get() = ZoneRules(this)
    override fun toString(): String = id
    companion object {
        private val system = ZoneId(runCatching { NSTimeZone.localTimeZone.name }.getOrNull() ?: "local")
        fun systemDefault(): ZoneId = system
        fun of(id: String): ZoneId = ZoneId(id)
    }
}

@HideFromSwift
class LocalDate private constructor(val epochDay: Long) {
    val year: Int get() = civilFromDays(epochDay).year
    val monthValue: Int get() = civilFromDays(epochDay).month
    val dayOfMonth: Int get() = civilFromDays(epochDay).day
    val dayOfWeek: DayOfWeek
        get() {
            val index = ((epochDay + 3).mod(7L)).toInt()
            return DayOfWeek.values()[index]
        }
    val month: Int get() = monthValue
    val dayOfYear: Int
        get() = (epochDay - musicDaysFromCivil(year, 1, 1)).toInt() + 1

    fun toEpochDay(): Long = epochDay

    fun get(field: TemporalField): Long = field.getFrom(this)

    fun format(formatter: DateTimeFormatter?): String = formatter?.format(this) ?: toString()

    fun plusDays(days: Long): LocalDate = LocalDate(epochDay + days)
    fun minusDays(days: Long): LocalDate = LocalDate(epochDay - days)
    fun atStartOfDay(zone: ZoneId = ZoneId.systemDefault()): ZonedDateTime =
        ZonedDateTime(epochDay * 86_400_000L, zone)

    override fun toString(): String {
        val c = civilFromDays(epochDay)
        return c.year.toString().padStart(4, '0') + "-" + c.month.toString().padStart(2, '0') + "-" + c.day.toString().padStart(2, '0')
    }
    override fun equals(other: Any?): Boolean = other is LocalDate && other.epochDay == epochDay
    override fun hashCode(): Int = epochDay.hashCode()

    companion object {
        fun ofEpochDay(epochDay: Long): LocalDate = LocalDate(epochDay)
        fun of(year: Int, month: Int, day: Int): LocalDate = LocalDate(musicDaysFromCivil(year, month, day))
        fun now(): LocalDate = now(ZoneId.systemDefault())
        fun now(zone: ZoneId): LocalDate {
            val date = NSDate()
            val fmt = NSDateFormatter().apply { dateFormat = "yyyy-MM-dd" }
            val parts = fmt.stringFromDate(date).split('-')
            if (parts.size == 3) {
                val y = parts[0].toIntOrNull()
                val m = parts[1].toIntOrNull()
                val d = parts[2].toIntOrNull()
                if (y != null && m != null && d != null) return LocalDate(musicDaysFromCivil(y, m, d))
            }
            return LocalDate(musicFloorDiv(System.currentTimeMillis(), 86_400_000L))
        }
    }
}

@HideFromSwift
class LocalTime private constructor(val hour: Int, val minute: Int, val second: Int = 0) {
    fun format(formatter: DateTimeFormatter?): String = formatter?.format(this)
        ?: (hour.toString().padStart(2, '0') + ":" + minute.toString().padStart(2, '0'))
    override fun toString(): String = format(null)
    companion object {
        fun of(hour: Int, minute: Int, second: Int = 0): LocalTime = LocalTime(hour, minute, second)
        fun now(): LocalTime {
            val fmt = NSDateFormatter().apply { dateFormat = "HH:mm" }
            val parts = fmt.stringFromDate(NSDate()).split(':')
            return of(parts.getOrNull(0)?.toIntOrNull() ?: 0, parts.getOrNull(1)?.toIntOrNull() ?: 0)
        }
    }
}

@HideFromSwift
class ZonedDateTime private constructor(val instant: Instant, val zone: ZoneId) {
    constructor(epochMillis: Long, zone: ZoneId) : this(Instant.ofEpochMilli(epochMillis), zone)

    fun toInstant(): Instant = instant
    fun toLocalDate(): LocalDate {
        val offset = zone.rules.getOffset(instant).totalSeconds
        return LocalDate.ofEpochDay(musicFloorDiv(instant.toEpochMilli() + offset * 1000L, 86_400_000L))
    }
    val year: Int get() = toLocalDate().year
    override fun toString(): String = toLocalDate().toString()

    companion object {
        fun parse(text: String, formatter: DateTimeFormatter): ZonedDateTime {
            val formatterObj = NSDateFormatter().apply {
                locale = NSLocale(localeIdentifier = "en_US_POSIX")
                dateFormat = "EEE, dd MMM yyyy HH:mm:ss zzz"
            }
            val date = formatterObj.dateFromString(text) ?: error("Invalid date: $text")
            return ZonedDateTime((date.timeIntervalSince1970 * 1000.0).toLong(), ZoneId.systemDefault())
        }
    }
}

@HideFromSwift
enum class DayOfWeek {
    MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY, SATURDAY, SUNDAY;

    fun getDisplayName(style: TextStyle, locale: java.util.Locale? = java.util.Locale.getDefault()): String {
        val fmt = NSDateFormatter().apply {
            if (locale != null && locale.toLanguageTag().isNotEmpty()) {
                this.locale = NSLocale(localeIdentifier = locale.toLanguageTag().replace('-', '_'))
            }
            dateFormat = if (style == TextStyle.FULL) "EEEE" else "EEE"
        }
        val daysFromMonday = ordinal.toLong()
        val date = NSDate.dateWithTimeIntervalSince1970(((musicDaysFromCivil(1970, 1, 5) + daysFromMonday) * 86_400L).toDouble())
        return fmt.stringFromDate(date)
    }
}

internal fun musicFloorDiv(x: Long, y: Long): Long {
    val q = x / y
    return if ((x xor y) < 0 && q * y != x) q - 1 else q
}
