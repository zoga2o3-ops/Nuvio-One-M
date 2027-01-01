package android

import com.nuvio.app.music.next.compat.HideFromSwift

@HideFromSwift
object Manifest {
    object permission {
        const val READ_MEDIA_AUDIO = "android.permission.READ_MEDIA_AUDIO"
        const val READ_EXTERNAL_STORAGE = "android.permission.READ_EXTERNAL_STORAGE"
        const val RECORD_AUDIO = "android.permission.RECORD_AUDIO"
        const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
    }
}
