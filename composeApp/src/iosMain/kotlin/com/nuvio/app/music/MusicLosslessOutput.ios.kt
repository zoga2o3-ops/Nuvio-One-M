@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.music

import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionPortDescription
import platform.AVFAudio.currentRoute
import platform.Foundation.NSNotificationCenter

/**
 * iOS output probe for the lossless add-on checks.
 *
 * The route's wired, USB, HDMI, display and AirPlay outputs are treated as lossless-capable;
 * Bluetooth (A2DP/HFP/LE) and the built-in speaker/receiver are not. This is deliberately
 * conservative, like the Android probe: it does not promise bit-perfect output, only that the
 * attached route can carry a lossless stream.
 */
private var losslessObserver: Any? = null

internal fun ensureLosslessOutputWatcher() {
    if (losslessObserver != null) return
    val session = AVAudioSession.sharedInstance()
    runCatching {
        losslessObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            name = "AVAudioSessionRouteChangeNotification",
            `object` = session,
            queue = null,
        ) { _ ->
            MusicLosslessOutput.refresh()
        }
    }
}

internal fun currentLosslessOutputState(): MusicLosslessOutput.State {
    val session = AVAudioSession.sharedInstance()
    val outputs = runCatching { session.currentRoute.outputs }.getOrNull()
    if (outputs != null) {
        for (raw in outputs) {
            val port = (raw as? AVAudioSessionPortDescription)?.portType ?: continue
            when (port) {
                "USBAudio" -> return MusicLosslessOutput.State(capable = true, via = MusicLosslessOutput.Kind.USB)
                "HDMI", "DisplayPort" -> return MusicLosslessOutput.State(capable = true, via = MusicLosslessOutput.Kind.HDMI)
                "Headphones", "LineOut", "AVB", "FireWire" ->
                    return MusicLosslessOutput.State(capable = true, via = MusicLosslessOutput.Kind.WIRED)
                "AirPlay", "CarAudio" ->
                    return MusicLosslessOutput.State(capable = true, via = MusicLosslessOutput.Kind.DOCK)
            }
        }
    }
    return MusicLosslessOutput.State(capable = false, via = null)
}
