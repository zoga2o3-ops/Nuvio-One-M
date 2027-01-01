package com.nuvio.app.music.next

import android.content.Context

/** iOS uses the shared YouTube client for stream extraction; InnertubeX is Android-only. */
internal object MusicInnertubeXStreams {
    var enabled: Boolean = false
    fun init(context: Context) = Unit
}
