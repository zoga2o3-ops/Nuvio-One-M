package android.app

open class Activity {
    companion object {
        const val RESULT_OK = -1
        const val RESULT_CANCELED = 0
    }
}

class MainActivity : Activity()
class SpotifyLoginActivity : Activity()

open class Service

class UiModeManager {
    val currentModeType: Int get() = 0
    companion object {
        const val MODE_NIGHT_NO = 1
    }
}
