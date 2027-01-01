package android.media

import com.nuvio.app.music.next.compat.HideFromSwift

@HideFromSwift
class AudioManager {
    fun getStreamMaxVolume(streamType: Int): Int = 15
    fun getStreamVolume(streamType: Int): Int = 10
    fun setStreamVolume(streamType: Int, index: Int, flags: Int) {}
    fun adjustStreamVolume(streamType: Int, direction: Int, flags: Int) {}
    companion object {
        const val STREAM_MUSIC = 3
        const val STREAM_VOICE_CALL = 0
        const val STREAM_RING = 2
        const val ADJUST_RAISE = 1
        const val ADJUST_LOWER = -1
        const val ADJUST_SAME = 0
        const val FLAG_SHOW_UI = 1
    }
}
