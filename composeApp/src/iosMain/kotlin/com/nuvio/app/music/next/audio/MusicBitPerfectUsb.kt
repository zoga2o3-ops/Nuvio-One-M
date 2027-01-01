package com.nuvio.app.music.next.audio

import com.nuvio.app.music.next.compat.HideFromSwift

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** iOS has no Android USB Audio direct path; the state stays inactive and USB output is reported unavailable. */
@HideFromSwift
object MusicBitPerfectUsb {
    data class State(
        val enabled: Boolean = false,
        val active: Boolean = false,
        val bitPerfect: Boolean = false,
        val deviceName: String? = null,
        val message: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    fun init(context: Context) = Unit
    fun restoreEnabledState() = Unit
    fun setEnabled(enabled: Boolean, onResult: (Boolean, String?) -> Unit = { _, _ -> }) {
        onResult(false, "USB direct output is not available on iOS.")
    }
    fun setSourceLossless(lossless: Boolean) = Unit
    fun isSourceLossless(): Boolean = false
    fun refresh() = Unit
}
