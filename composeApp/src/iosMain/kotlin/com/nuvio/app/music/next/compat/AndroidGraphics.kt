package android.graphics

import com.nuvio.app.music.next.compat.HideFromSwift

import java.io.File

@HideFromSwift
class Typeface private constructor() {
    companion object {
        val DEFAULT: Typeface = Typeface()
        fun createFromFile(path: String): Typeface? = null
        fun createFromFile(file: File): Typeface? = null
        fun create(typeface: Typeface?, style: Int): Typeface = typeface ?: DEFAULT
        fun create(family: String?, style: Int): Typeface = DEFAULT
        const val NORMAL = 0
        const val BOLD = 1
        const val ITALIC = 2
    }
}
