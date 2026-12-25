package com.nuvio.app.youtube

import android.util.Log
import com.nuvio.app.music.MusicPrefs

internal actual fun reportYouTubeProgress(videoId: String, positionMs: Long) {
    val app = MusicPrefs.applicationContext() ?: return
    runCatching {
        val sent = YouTubeAccountScopes.holding(app, AccountScope.ONETUBE) { service ->
            service.signInService.isSigned.also { signed ->
                if (signed) service.mediaItemService.updateHistoryPosition(videoId, positionMs / 1000f)
            }
        }
        if (!sent) return
        Log.i("YouTubeProgress", "reported $videoId at ${positionMs / 1000}s")
    }.onFailure { Log.w("YouTubeProgress", "couldn't report $videoId", it) }
}
