package com.nuvio.app.youtube

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import com.liskovsoft.mediaserviceinterfaces.oauth.Account
import com.nuvio.app.core.sync.ProfileSettingsSync
import com.nuvio.app.music.MusicAccountRepository
import io.reactivex.schedulers.Schedulers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Signs in to YouTube with the TV device-code flow, switches between accounts and profiles, and signs out, all for one
 * part of the app: OneTube and Music each have their own sign-in. The waiting sign-in lives in
 * [YouTubeSignInHost], so closing this screen (or the whole app) does not cancel it.
 */
class YouTubeAccountViewModel(
    context: Context,
    private val part: AccountScope = AccountScope.ONETUBE,
) : ViewModel() {
    private companion object {
        const val TAG = "YouTubeAccount"
        const val RECHECKS = 2
        const val RECHECK_DELAY_MS = 700L
    }

    private val appContext = context.applicationContext
    private val _state = MutableStateFlow(YouTubeAccountState())
    val state: StateFlow<YouTubeAccountState> = _state.asStateFlow()

    /** The list's ids are made from each account's key, since the engine's own account id is the same for every profile. */
    private var keyById: Map<Int, String> = emptyMap()
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val linkSyncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        YouTubeSignInHost.install(appContext)
        YouTubeSignInHost.screenOpened(part)
        val signIn = YouTubeSignInHost.status(part)
        uiScope.launch {
            var lastCompleted = signIn.value.completed
            signIn.collect { status ->
                _state.update { it.copy(code = status.code, error = status.error) }
                if (status.completed != lastCompleted) {
                    lastCompleted = status.completed
                    refresh()
                }
            }
        }
        uiScope.launch {
            YouTubeSignInHost.accountChanges.collect { changed ->
                if (changed == part) refresh()
            }
        }
    }

    private fun label(a: Account): String =
        a.name?.takeIf(String::isNotBlank) ?: a.email?.takeIf(String::isNotBlank) ?: "Account"

    fun refresh() = check(attempt = 0)

    /**
     * Right after the app starts, YouTube's sign-in data can still be loading and report "not signed in" for a
     * moment. So a "no" is looked at again before it is believed.
     */
    private fun check(attempt: Int) {
        // Reading accounts touches storage, so keep it off the main thread.
        Schedulers.io().scheduleDirect {
            var list = runCatching { YouTubeAccountScopes.accounts(appContext, part) }.getOrDefault(emptyList())
            var signed = list.any { it.isSelected }
            if (!signed && attempt < RECHECKS) {
                Schedulers.io().scheduleDirect({ check(attempt + 1) }, RECHECK_DELAY_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
                return@scheduleDirect
            }
            if (!signed && runCatching { YouTubeAccountScopes.recover(appContext, part) }.getOrDefault(false)) {
                list = runCatching { YouTubeAccountScopes.accounts(appContext, part) }.getOrDefault(emptyList())
                signed = list.any { it.isSelected }
            }
            // Keep the saved copy current after a token refresh or a change of name or picture.
            if (signed) runCatching { YouTubeAccountScopes.save(appContext, part) }
            keyById = list.associate { account -> YouTubeAccountScopes.keyOf(account).let { it.hashCode() to it } }
            val current = list.firstOrNull { it.isSelected }
            // What belongs to one account moves with it: watch progress in OneTube; songs and picks in Music.
            runCatching {
                if (part == AccountScope.MUSIC) {
                    MusicAccountRepository.init(appContext)
                    MusicAccountRepository.reconcile()
                } else {
                    OneTubeAccountData.follow(appContext, current)
                }
            }.onFailure { Log.w(TAG, "couldn't bring the account's data in line", it) }
            val items = list.map {
                YtAccount(
                    id = YouTubeAccountScopes.keyOf(it).hashCode(),
                    name = label(it),
                    // Only worth showing the email when the name is something else.
                    detail = it.email?.takeIf { e -> e.isNotBlank() && e != label(it) },
                    avatar = it.avatarImageUrl,
                    selected = it.isSelected
                )
            }
            val linked = if (part == AccountScope.ONETUBE) YouTubeAccountLink.load(appContext) else null
            _state.update {
                it.copy(
                    signedIn = signed,
                    checked = true,
                    accountName = current?.let(::label),
                    accounts = items,
                    linkedAccount = linked,
                )
            }
        }
    }

    /** Starts a sign-in, or reopens the one already waiting. */
    fun startSignIn() {
        YouTubeSignInHost.start(part)
    }

    /** Cancels a waiting sign-in, or dismisses the message from one that stopped. */
    fun cancelSignIn() {
        YouTubeSignInHost.cancel(part)
    }

    /** Links the account already signed in to this Nuvio One profile. */
    fun linkToNuvioOne() {
        if (!_state.value.signedIn) {
            _state.update { it.copy(error = "Sign in to YouTube first.") }
            return
        }
        linkCurrentAccount()
    }

    /** The link is OneTube's. Music's account stays with Music. */
    private fun linkCurrentAccount() {
        if (part != AccountScope.ONETUBE) return
        uiScope.launch {
            val linked = runCatching { linkCurrentYouTubeAccount(appContext, part) }.getOrNull() ?: return@launch
            _state.update { it.copy(linkedAccount = linked, error = null) }
        }
    }

    private fun pushLinkedAccount() {
        linkSyncScope.launch {
            runCatching { ProfileSettingsSync.pushCurrentProfileToRemote() }
                .onFailure { Log.w(TAG, "couldn't sync the linked YouTube account", it) }
        }
    }

    private fun selectedAccount(): Account? =
        runCatching { YouTubeAccountScopes.accounts(appContext, part) }.getOrDefault(emptyList()).firstOrNull { it.isSelected }

    /** Switches to another account or profile. [onDone] runs once it has taken effect. */
    fun selectAccount(id: Int, onDone: () -> Unit = {}) {
        Schedulers.io().scheduleDirect {
            val selected = runCatching { keyById[id]?.let { YouTubeAccountScopes.select(appContext, part, it) } }
                .onFailure { Log.e(TAG, "couldn't switch account", it) }
                .getOrNull() == true
            if (selected) linkCurrentAccount()
            refresh()
            onDone()
        }
    }

    fun signOut(onDone: () -> Unit = {}) {
        Schedulers.io().scheduleDirect {
            runCatching {
                selectedAccount()?.let {
                    // Music goes back to the account used last; its own list knows which that is.
                    YouTubeAccountScopes.remove(
                        appContext, part, YouTubeAccountScopes.keyOf(it), selectNext = part == AccountScope.ONETUBE,
                    )
                }
            }.onFailure { Log.e(TAG, "sign-out failed", it) }
            if (part == AccountScope.ONETUBE) {
                YouTubeAccountLink.clear(appContext)
                _state.update { it.copy(linkedAccount = null) }
                if (selectedAccount() != null) linkCurrentAccount() else pushLinkedAccount()
            }
            refresh()
            onDone()
        }
    }

    override fun onCleared() {
        // The sign-in belongs to the app now, so leaving this screen leaves it running.
        YouTubeSignInHost.screenClosed(part)
        uiScope.cancel()
        super.onCleared()
    }
}
