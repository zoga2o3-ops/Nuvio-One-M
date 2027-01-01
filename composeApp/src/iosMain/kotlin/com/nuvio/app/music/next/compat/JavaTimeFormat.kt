@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package java.time.format

import com.nuvio.app.music.next.compat.HideFromSwift

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterMediumStyle
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSLocale
import platform.Foundation.dateWithTimeIntervalSince1970

@HideFromSwift
enum class FormatStyle { FULL, LONG, MEDIUM, SHORT }
@HideFromSwift
enum class TextStyle { FULL, FULL_STANDALONE, SHORT, SHORT_STANDALONE, NARROW, NARROW_STANDALONE }

@HideFromSwift
class DateTimeFormatter private constructor(
    private val pattern: String?,
    private val localizedDateStyle: FormatStyle?,
    private val locale: java.util.Locale?,
) {
    fun format(temporal: Any?): String = when (temporal) {
        is LocalTime -> formatTime(temporal)
        is LocalDate -> formatDate(temporal)
        is ZonedDateTime -> temporal.toLocalDate().toString()
        else -> temporal?.toString().orEmpty()
    }

    private fun formatTime(time: LocalTime): String {
        val p = pattern ?: "HH:mm"
        return when {
            p.contains("HH") || p.contains("H") -> time.hour.toString().padStart(2, '0') + ":" + time.minute.toString().padStart(2, '0')
            p.contains("hh") || p.contains("h") -> {
                val h12 = if (time.hour % 12 == 0) 12 else time.hour % 12
                "$h12:" + time.minute.toString().padStart(2, '0') + if (time.hour < 12) " AM" else " PM"
            }
            p.contains("mm") -> time.minute.toString().padStart(2, '0')
            else -> time.hour.toString()
        }
    }

    private fun formatDate(date: LocalDate): String {
        if (localizedDateStyle != null) {
            val fmt = NSDateFormatter().apply {
                dateStyle = when (localizedDateStyle) {
                    FormatStyle.FULL -> platform.Foundation.NSDateFormatterFullStyle
                    FormatStyle.LONG -> platform.Foundation.NSDateFormatterLongStyle
                    FormatStyle.MEDIUM -> NSDateFormatterMediumStyle
                    FormatStyle.SHORT -> platform.Foundation.NSDateFormatterShortStyle
                }
                timeStyle = NSDateFormatterNoStyle
            }
            val nsDate = NSDate.dateWithTimeIntervalSince1970(date.toEpochDay() * 86_400.0)
            return fmt.stringFromDate(nsDate)
        }
        return date.toString()
    }

    companion object {
        fun ofPattern(pattern: String, locale: java.util.Locale? = null): DateTimeFormatter =
            DateTimeFormatter(pattern, null, locale)
        fun ofLocalizedDate(style: FormatStyle): DateTimeFormatter =
            DateTimeFormatter(null, style, null)
        val RFC_1123_DATE_TIME: DateTimeFormatter = DateTimeFormatter("RFC1123", null, null)
    }
}
