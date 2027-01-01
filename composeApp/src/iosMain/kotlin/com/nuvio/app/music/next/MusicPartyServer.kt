package com.nuvio.app.music.next

import com.nuvio.app.music.next.compat.HideFromSwift

import android.content.Context
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.flow.StateFlow

typealias PartyPendingRequest = com.nuvio.app.music.PartyPendingRequest
typealias MusicPartyState = com.nuvio.app.music.MusicPartyState

/** iOS Party Mode facade over the native LAN guest server implementation. */
@HideFromSwift
object MusicPartyManager {
    private val delegate get() = com.nuvio.app.music.MusicPartyManager
    val state: StateFlow<MusicPartyState> get() = delegate.state
    val isLocked: Boolean get() = delegate.isLocked
    val needsApproval: Boolean get() = delegate.needsApproval

    fun start(context: Context) = delegate.start()
    fun stop() = delegate.stop()
    fun setLocked(locked: Boolean) = delegate.setLocked(locked)
    fun setRequireApproval(required: Boolean) = delegate.setRequireApproval(required)
    fun approvePending(id: String) = delegate.approvePending(id)
    fun rejectPending(id: String) = delegate.rejectPending(id)
    fun clearAdditions() = delegate.clearAdditions()
    fun addedBy(videoId: String): String? = delegate.addedBy(videoId)
    fun forgetAddition(videoId: String) = delegate.forgetAddition(videoId)
    internal fun recordAddition(videoId: String, name: String, guestId: String) = delegate.recordAddition(videoId, name, guestId)
    internal fun submitPending(song: Song, guestId: String, guestName: String): PartyPendingRequest? =
        delegate.submitPending(song, guestId, guestName)
    internal fun ownerOf(videoId: String): String? = delegate.ownerOf(videoId)
}
