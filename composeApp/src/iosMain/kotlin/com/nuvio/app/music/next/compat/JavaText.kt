@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package java.text

import com.nuvio.app.music.next.compat.HideFromSwift

import platform.Foundation.NSDate
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterFullStyle
import platform.Foundation.NSDateFormatterLongStyle
import platform.Foundation.NSDateFormatterMediumStyle
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.NSString
import platform.Foundation.decomposedStringWithCanonicalMapping
import platform.Foundation.precomposedStringWithCompatibilityMapping
import platform.Foundation.create
import platform.Foundation.timeIntervalSince1970

@HideFromSwift
object Normalizer {
    enum class Form { NFC, NFD, NFKC, NFKD }
    fun normalize(text: String, form: Form): String = when (form) {
        Form.NFD, Form.NFKD -> NSString.create(string = text).decomposedStringWithCanonicalMapping
        Form.NFC, Form.NFKC -> NSString.create(string = text).precomposedStringWithCompatibilityMapping
    }
}

@HideFromSwift
open class SimpleDateFormat(
    private val pattern: String,
    private val locale: java.util.Locale? = null,
) {
    private fun formatter(): NSDateFormatter = NSDateFormatter().apply {
        dateFormat = pattern
    }
    open fun format(date: java.util.Date): String {
        val nsDate = NSDate.dateWithTimeIntervalSince1970(date.getTime() / 1000.0)
        return formatter().stringFromDate(nsDate)
    }
}

@HideFromSwift
open class DateFormat {
    private val formatter: NSDateFormatter

    private constructor(formatter: NSDateFormatter) {
        this.formatter = formatter
    }

    open fun format(date: java.util.Date): String =
        formatter.stringFromDate(NSDate.dateWithTimeIntervalSince1970(date.getTime() / 1000.0))

    companion object {
        const val SHORT = 3
        const val MEDIUM = 2
        const val LONG = 1
        const val FULL = 0

        private fun style(value: Int): ULong = when (value) {
            SHORT -> NSDateFormatterShortStyle
            MEDIUM -> NSDateFormatterMediumStyle
            LONG -> NSDateFormatterLongStyle
            else -> NSDateFormatterFullStyle
        }

        fun getTimeInstance(style: Int): DateFormat = DateFormat(NSDateFormatter().apply {
            timeStyle = style(style)
            dateStyle = NSDateFormatterNoStyle
        })

        fun getDateInstance(style: Int): DateFormat = DateFormat(NSDateFormatter().apply {
            dateStyle = style(style)
            timeStyle = NSDateFormatterNoStyle
        })

        fun getDateTimeInstance(dateStyle: Int, timeStyle: Int): DateFormat = DateFormat(NSDateFormatter().apply {
            this.dateStyle = style(dateStyle)
            this.timeStyle = style(timeStyle)
        })
    }
}
