package com.nuvio.app.youtube

import android.content.Context
import androidx.lifecycle.ViewModel
import com.nuvio.app.music.MusicYouTubeAccount
import kotlinx.coroutines.flow.StateFlow

enum class AccountScope(val tag: String) {
    ONETUBE("onetube"),
    MUSIC("music"),
}

/** iOS compatibility facade matching the Android YouTubeAccountViewModel surface used by the new Music screens. */
class YouTubeAccountViewModel(
    @Suppress("UNUSED_PARAMETER") context: Context,
    @Suppress("UNUSED_PARAMETER") part: AccountScope = AccountScope.ONETUBE,
) : ViewModel() {
    val state: StateFlow<YouTubeAccountState> get() = MusicYouTubeAccount.state
    fun refresh() = MusicYouTubeAccount.refresh()
    fun startSignIn() = MusicYouTubeAccount.startSignIn()
    fun cancelSignIn() = MusicYouTubeAccount.cancelSignIn()
    fun linkToNuvioOne() = MusicYouTubeAccount.linkToNuvioOne()
    fun selectAccount(id: Int, onDone: () -> Unit = {}) = MusicYouTubeAccount.selectAccount(id, onDone)
    fun signOut(onDone: () -> Unit = {}) = MusicYouTubeAccount.signOut(onDone)
}
