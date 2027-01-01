@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package androidx.compose.ui.platform

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import kotlinx.cinterop.useContents
import platform.UIKit.UIScreen

object LocalConfiguration {
    val current: Configuration
        @Composable get() {
            val width = UIScreen.mainScreen.bounds.useContents { size.width.toInt() }
            return Configuration()
        }
}

