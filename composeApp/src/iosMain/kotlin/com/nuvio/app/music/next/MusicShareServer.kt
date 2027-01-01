package com.nuvio.app.music.next

import com.nuvio.app.music.next.compat.HideFromSwift

import android.content.Context
import kotlinx.coroutines.flow.StateFlow

typealias MusicShareState = com.nuvio.app.music.MusicShareState

/** iOS Music LAN share facade over the native HTTP server implementation. */
@HideFromSwift
object MusicShareServerManager {
    private val delegate get() = com.nuvio.app.music.MusicShareServerManager
    val state: StateFlow<MusicShareState> get() = delegate.state
    fun start(context: Context) = delegate.start()
    fun stop() = delegate.stop()
}
