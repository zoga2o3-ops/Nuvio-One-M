package android.app

import com.nuvio.app.music.next.compat.HideFromSwift

@HideFromSwift
open class Activity {
    companion object {
        const val RESULT_OK = -1
        const val RESULT_CANCELED = 0
    }
}

@HideFromSwift
class MainActivity : Activity()
@HideFromSwift
class SpotifyLoginActivity : Activity()

@HideFromSwift
open class Service

@HideFromSwift
class UiModeManager {
    val currentModeType: Int get() = 0
    companion object {
        const val MODE_NIGHT_NO = 1
    }
}
