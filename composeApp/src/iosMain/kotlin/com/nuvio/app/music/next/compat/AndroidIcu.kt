package android.icu.text

class Transliterator private constructor(private val id: String) {
    fun transliterate(text: String): String = text
    companion object {
        fun getInstance(id: String): Transliterator = Transliterator(id)
    }
}
