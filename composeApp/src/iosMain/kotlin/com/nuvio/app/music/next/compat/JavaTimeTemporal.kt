package java.time.temporal

import com.nuvio.app.music.next.compat.HideFromSwift

import java.time.LocalDate
import java.time.musicDaysFromCivil

@HideFromSwift
interface TemporalField {
    fun getFrom(date: LocalDate): Long
}

@HideFromSwift
object IsoFields {
    val WEEK_BASED_YEAR: TemporalField = object : TemporalField {
        override fun getFrom(date: LocalDate): Long = isoWeek(date).first.toLong()
    }
    val WEEK_OF_WEEK_BASED_YEAR: TemporalField = object : TemporalField {
        override fun getFrom(date: LocalDate): Long = isoWeek(date).second.toLong()
    }
    private fun isoWeek(date: LocalDate): Pair<Int, Int> {
        val epochDay = date.toEpochDay()
        val dow = ((epochDay + 3).mod(7L)).toInt() + 1
        val thursday = epochDay + (4 - dow)
        val weekYear = LocalDate.ofEpochDay(thursday).year
        val jan1 = musicDaysFromCivil(weekYear, 1, 1)
        val week = ((thursday - jan1) / 7L).toInt() + 1
        return weekYear to week
    }
}
