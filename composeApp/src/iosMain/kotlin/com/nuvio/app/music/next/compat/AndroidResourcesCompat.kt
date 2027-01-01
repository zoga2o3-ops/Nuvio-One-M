@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package android.content.res

import kotlinx.cinterop.useContents
import platform.UIKit.UIScreen

class Configuration {
    val screenWidthDp: Int
        get() = UIScreen.mainScreen.bounds.useContents { size.width.toInt() }
    val screenHeightDp: Int
        get() = UIScreen.mainScreen.bounds.useContents { size.height.toInt() }
    val smallestScreenWidthDp: Int
        get() = minOf(screenWidthDp, screenHeightDp)
    val orientation: Int
        get() = if (screenWidthDp > screenHeightDp) ORIENTATION_LANDSCAPE else ORIENTATION_PORTRAIT

    companion object {
        const val ORIENTATION_PORTRAIT = 1
        const val ORIENTATION_LANDSCAPE = 2
        const val UI_MODE_TYPE_TELEVISION = 4
    }
}
