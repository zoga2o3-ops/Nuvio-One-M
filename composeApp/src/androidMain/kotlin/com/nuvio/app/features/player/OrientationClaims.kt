package com.nuvio.app.features.player

import android.app.Activity
import java.util.WeakHashMap

/**
 * Which screen decides how the phone is held.
 *
 * The full-screen player, the OneTube watch page and Music each want their own orientation, and one is often still
 * leaving while the next arrives. Each saving "what it was before" and putting it back let the watch page save the
 * player's landscape and restore it later, so the app stayed on its side. Here a screen only makes a claim and lets go
 * of it: the newest claim wins, and with none left the app's own setting returns.
 */
internal class OrientationClaims {
    private val claims = LinkedHashMap<Any, Int>()
    private var own: Int? = null

    /** [owner] wants [orientation]. Asking again keeps its place. Returns what the app should use now. */
    fun claim(owner: Any, orientation: Int, current: Int): Int {
        if (claims.isEmpty()) own = current
        claims[owner] = orientation
        return claims.values.last()
    }

    /** [owner] has left. Returns what the app should use now, or null when it held nothing. */
    fun release(owner: Any): Int? {
        if (claims.remove(owner) == null) return null
        return claims.values.lastOrNull() ?: own
    }

    companion object {
        private val byActivity = WeakHashMap<Activity, OrientationClaims>()

        /** Main thread only, like the setting it changes. */
        fun claim(activity: Activity, owner: Any, orientation: Int) {
            val claims = byActivity.getOrPut(activity) { OrientationClaims() }
            apply(activity, claims.claim(owner, orientation, activity.requestedOrientation))
        }

        fun release(activity: Activity, owner: Any) {
            byActivity[activity]?.release(owner)?.let { apply(activity, it) }
        }

        private fun apply(activity: Activity, orientation: Int) {
            if (activity.requestedOrientation != orientation) activity.requestedOrientation = orientation
        }
    }
}
