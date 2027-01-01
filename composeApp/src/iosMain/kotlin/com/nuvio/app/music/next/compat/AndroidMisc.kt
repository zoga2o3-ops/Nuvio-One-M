package android.text.format

import com.nuvio.app.music.next.compat.HideFromSwift

@HideFromSwift
object DateUtils {
    const val SECOND_IN_MILLIS = 1_000L
    const val MINUTE_IN_MILLIS = 60_000L
    const val HOUR_IN_MILLIS = 3_600_000L
    const val DAY_IN_MILLIS = 86_400_000L
    const val WEEK_IN_MILLIS = 7 * DAY_IN_MILLIS

    fun getRelativeTimeSpanString(
        time: Long,
        now: Long,
        minResolution: Long,
        flags: Int = 0,
    ): CharSequence {
        val delta = (now - time).coerceAtLeast(0L)
        return when {
            delta < MINUTE_IN_MILLIS -> "just now"
            delta < HOUR_IN_MILLIS -> "${delta / MINUTE_IN_MILLIS}m ago"
            delta < DAY_IN_MILLIS -> "${delta / HOUR_IN_MILLIS}h ago"
            delta < WEEK_IN_MILLIS -> "${delta / DAY_IN_MILLIS}d ago"
            else -> {
                val fmt = java.text.SimpleDateFormat("MMM d", java.util.Locale.getDefault())
                fmt.format(java.util.Date(time))
            }
        }
    }
}

@HideFromSwift
object DateFormat {
    fun getBestDateTimePattern(locale: java.util.Locale?, skeleton: String): String =
        if (skeleton.contains('j', ignoreCase = true)) "HH:mm" else skeleton
    fun is24HourFormat(context: android.content.Context): Boolean = true
    fun getDateFormat(context: android.content.Context): java.text.DateFormat =
        java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
    fun getTimeFormat(context: android.content.Context): java.text.DateFormat =
        java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
}
