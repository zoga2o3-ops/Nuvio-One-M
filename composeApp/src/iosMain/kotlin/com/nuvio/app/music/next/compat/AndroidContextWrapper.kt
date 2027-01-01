package android.content

open class ContextWrapper(base: Context?) : Context() {
    val baseContext: Context? = base
}
