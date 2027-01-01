package com.nuvio.app.core.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.nuvio.app.features.settings.ThemeSettingsStorage

/**
 * Where the Orb was dragged to, as a share (0 to 1) of the room it can move in, counted from the top left. A share
 * keeps it in the same part of the screen when the phone is turned or folded.
 */
internal data class OrbPlace(val x: Float, val y: Float) {
    /** The Orb's top left corner. [room] is where that corner may be. */
    fun topLeft(room: Rect): Offset = Offset(
        room.left + x * (room.right - room.left).coerceAtLeast(0f),
        room.top + y * (room.bottom - room.top).coerceAtLeast(0f),
    )

    fun encode(): String = "$x,$y"

    companion object {
        fun of(topLeft: Offset, room: Rect): OrbPlace = OrbPlace(
            share(topLeft.x - room.left, room.right - room.left),
            share(topLeft.y - room.top, room.bottom - room.top),
        )

        private fun share(at: Float, length: Float): Float = if (length <= 0f) 1f else (at / length).coerceIn(0f, 1f)

        fun decode(value: String?): OrbPlace? {
            val parts = value?.split(',')?.mapNotNull { it.toFloatOrNull() } ?: return null
            if (parts.size != 2 || parts.any { it.isNaN() || it !in 0f..1f }) return null
            return OrbPlace(parts[0], parts[1])
        }
    }
}

/** The saved place, shared by the bar on the tabs and the one on the Settings pages. Null is the usual corner. */
internal object OrbPlaces {
    private var read = false
    private var held by mutableStateOf<OrbPlace?>(null)

    var place: OrbPlace?
        get() {
            if (!read) {
                read = true
                OrbPlace.decode(ThemeSettingsStorage.loadNavOrbPlace())?.let { held = it }
            }
            return held
        }
        set(value) {
            read = true
            held = value
            ThemeSettingsStorage.saveNavOrbPlace(value?.encode())
        }
}
