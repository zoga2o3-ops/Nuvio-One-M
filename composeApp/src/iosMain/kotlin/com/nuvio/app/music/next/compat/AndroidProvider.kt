package android.provider

import com.nuvio.app.music.next.compat.HideFromSwift

import android.content.Context

@HideFromSwift
interface OpenableColumns {
    companion object {
        const val DISPLAY_NAME = "_display_name"
        const val SIZE = "_size"
    }
}

@HideFromSwift
object Settings {
    const val ACTION_MANAGE_OVERLAY_PERMISSION = "android.settings.action.MANAGE_OVERLAY_PERMISSION"
    const val ACTION_APPLICATION_DETAILS_SETTINGS = "android.settings.APPLICATION_DETAILS_SETTINGS"
    const val ACTION_APP_NOTIFICATION_SETTINGS = "android.settings.APP_NOTIFICATION_SETTINGS"
    const val ACTION_APPLICATION_SETTINGS = "android.settings.APPLICATION_SETTINGS"
    const val EXTRA_PACKAGE_NAME = "android.provider.extra.APP_PACKAGE"

    object Global {
        const val ANIMATOR_DURATION_SCALE = "animator_duration_scale"
        const val WINDOW_ANIMATION_SCALE = "window_animation_scale"
        const val TRANSITION_ANIMATION_SCALE = "transition_animation_scale"
        fun getFloat(resolver: android.content.ContentResolver?, name: String, def: Float): Float = def
        fun getInt(resolver: android.content.ContentResolver?, name: String, def: Int): Int = def
    }

    object System {
        fun getInt(resolver: android.content.ContentResolver?, name: String, def: Int): Int = def
    }

    object Secure {
        fun getString(resolver: android.content.ContentResolver?, name: String): String? = null
    }

    object Panel {
        const val ACTION_VOLUME = "android.settings.panel.action.VOLUME"
    }

    fun canDrawOverlays(context: Context): Boolean = false
}
