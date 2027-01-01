package android.content.res

class Configuration {
    var orientation: Int = ORIENTATION_PORTRAIT
    companion object {
        const val ORIENTATION_PORTRAIT = 1
        const val ORIENTATION_LANDSCAPE = 2
        const val UI_MODE_TYPE_TELEVISION = 4
    }
}
