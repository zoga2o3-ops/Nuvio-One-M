@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.music.next

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.cinterop.useContents
import platform.CoreMotion.CMMotionManager
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSProcessInfo
import platform.Foundation.isLowPowerModeEnabled
import platform.UIKit.UIDevice
import platform.UIKit.UIUserInterfaceIdiomPhone

/** The artwork that follows a tilt of the phone, and who gets it without asking. */
internal object MusicTilt {
    /** The sensor reading of one axis (in g) at which the effect reaches its full movement. */
    const val FULL_TILT = 0.24f

    /**
     * Whether the effect is on for a listener who never chose: an iPhone (not an iPad, which usually
     * rests flat or in a dock) with a motion sensor and without Low Power Mode.
     */
    fun capableByDefault(context: Context): Boolean {
        val available = runCatching { CMMotionManager().accelerometerAvailable }.getOrDefault(false)
        val phone = UIDevice.currentDevice.userInterfaceIdiom == UIUserInterfaceIdiomPhone
        return available && phone && !powerSaving(context)
    }

    /** Low Power Mode is on: the effect rests, since it keeps the sensor awake. */
    fun powerSaving(context: Context): Boolean =
        runCatching { NSProcessInfo.processInfo.isLowPowerModeEnabled() }.getOrDefault(false)

    /** How a raw reading (in g) becomes -1..1 against how the phone has been held lately. */
    fun relative(fast: Float, slow: Float): Float = ((fast - slow) / FULL_TILT).coerceIn(-1f, 1f)
}

/**
 * How far the phone is tilted left-right (x) and forward-back (y), each from -1 to 1, measured against
 * how it has been held for the last second or two, so holding it at a new angle settles back to the
 * middle. It is (0, 0) while [enabled] is false. The sensor is read only while the screen is on show,
 * and let go as soon as it is not.
 */
@Composable
internal fun rememberTilt(enabled: Boolean): State<Offset> {
    val owner = LocalLifecycleOwner.current
    val tilt = remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(enabled, owner) {
        tilt.value = Offset.Zero
        val manager = CMMotionManager()
        if (!enabled || !manager.accelerometerAvailable) {
            return@DisposableEffect onDispose { }
        }
        var fastX = 0f
        var fastY = 0f
        var slowX = 0f
        var slowY = 0f
        var primed = false
        manager.accelerometerUpdateInterval = 1.0 / 60.0
        fun start() {
            manager.startAccelerometerUpdatesToQueue(NSOperationQueue.mainQueue) { data, _ ->
                val acceleration = data?.acceleration ?: return@startAccelerometerUpdatesToQueue
                acceleration.useContents {
                    // Core Motion reports acceleration with the opposite sign to Android's gravity sensor.
                    val gx = (-x).coerceIn(-1.0, 1.0).toFloat()
                    val gy = (-z).coerceIn(-1.0, 1.0).toFloat()
                    if (!primed) {
                        fastX = gx
                        fastY = gy
                        slowX = gx
                        slowY = gy
                        primed = true
                    }
                    fastX += (gx - fastX) * 0.18f
                    fastY += (gy - fastY) * 0.18f
                    slowX += (gx - slowX) * 0.006f
                    slowY += (gy - slowY) * 0.006f
                    tilt.value = Offset(MusicTilt.relative(fastX, slowX), MusicTilt.relative(fastY, slowY))
                }
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> start()
                Lifecycle.Event.ON_STOP -> {
                    manager.stopAccelerometerUpdates()
                    primed = false
                    tilt.value = Offset.Zero
                }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        start()
        onDispose {
            owner.lifecycle.removeObserver(observer)
            manager.stopAccelerometerUpdates()
        }
    }
    return tilt
}
