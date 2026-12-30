package com.nuvio.app.youtube

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import com.liskovsoft.mediaserviceinterfaces.oauth.Account
import com.nuvio.app.core.sync.ProfileSettingsSync
import com.nuvio.app.music.MusicAccountRepository
import io.reactivex.disposables.Disposable
import io.reactivex.schedulers.Schedulers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Signs in to YouTube with the TV device-code flow, switches between accounts and profiles, and signs out, all for one
 * part of the app: OneTube and Music each have their own sign-in.
 */
class YouTubeAccountViewModel(
    private val context: Context,
    private val part: AccountScope = AccountScope.ONETUBE,
) : ViewModel() {
    private companion object {
        const val TAG = "YouTubeAccount"
        const val RECHECKS = 2
        const val RECHECK_DELAY_MS = 700L
    }

    private val _state = MutableStateFlow(YouTubeAccountState())
    val state: StateFlow<YouTubeAccountState> = _state.asStateFlow()

    private var signIn: Disposable? = null
    /** The list's ids are made from each account's key, since the engine's own account id is the same for every profile. */
    private var keyById: Map<Int, String> = emptyMap()
    private var autoOpenedCode: String? = null
    private val linkSyncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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
            var list = runCatching { YouTubeAccountScopes.accounts(context, part) }.getOrDefault(emptyList())
            var signed = list.any { it.isSelected }
            if (!signed && attempt < RECHECKS) {
                Schedulers.io().scheduleDirect({ check(attempt + 1) }, RECHECK_DELAY_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
                return@scheduleDirect
            }
            if (!signed && runCatching { YouTubeAccountScopes.recover(context, part) }.getOrDefault(false)) {
                list = runCatching { YouTubeAccountScopes.accounts(context, part) }.getOrDefault(emptyList())
                signed = list.any { it.isSelected }
            }
            // Keep the saved copy current after a token refresh or a change of name or picture.
            if (signed) runCatching { YouTubeAccountScopes.save(context, part) }
            keyById = list.associate { account -> YouTubeAccountScopes.keyOf(account).let { it.hashCode() to it } }
            val current = list.firstOrNull { it.isSelected }
            // What belongs to one account moves with it: watch progress in OneTube; songs and picks in Music.
            runCatching {
                if (part == AccountScope.MUSIC) {
                    MusicAccountRepository.init(context)
                    MusicAccountRepository.reconcile()
                } else {
                    OneTubeAccountData.follow(context, current)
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
            val linked = if (part == AccountScope.ONETUBE) YouTubeAccountLink.load(context) else null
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

    fun startSignIn() {
        signIn?.dispose()
        autoOpenedCode = null
        _state.update { it.copy(error = null, code = null) }
        signIn = YouTubeAccountScopes.signIn(context, part)
            .subscribeOn(Schedulers.io())
            .subscribe(
                { code ->
                    _state.update { it.copy(code = code) }
                    // Open YouTube once for each code, even if the screen is recreated while
                    // the browser is in front.
                    if (code != autoOpenedCode) {
                        autoOpenedCode = code
                        _state.value.activateLink?.let { link ->
                            YouTubeSignInReturn.openActivatePage(context, link)
                        }
                    }
                },
                { e ->
                    Log.e(TAG, "sign-in failed", e)
                    YouTubeSignInReturn.cancelled()
                    _state.update { it.copy(code = null, error = e.message ?: "Couldn't start sign-in") }
                },
                {
                    // Approved on the other device. Remember which account this Nuvio One profile
                    // now uses, then come back to the app.
                    autoOpenedCode = null
                    _state.update { it.copy(code = null) }
                    linkCurrentAccount()
                    refresh()
                    YouTubeSignInReturn.backToApp(context)
                }
            )
    }

    fun cancelSignIn() {
        YouTubeSignInReturn.cancelled()
        signIn?.dispose()
        autoOpenedCode = null
        _state.update { it.copy(code = null) }
    }

    /** Links the account already signed in to this Nuvio One profile. */
    fun linkToNuvioOne() {
        if (!_state.value.signedIn) {
            _state.update { it.copy(error = "Sign in to YouTube first.") }
            return
        }
        Schedulers.io().scheduleDirect { linkCurrentAccount() }
    }

    /**
     * A sign-in can finish before YouTube's account list has the name and picture. Ask a few
     * times for the account that is now in use, then remember it.
     */
    private fun linkCurrentAccount(attempt: Int = 0) {
        // The link is OneTube's. Music's account stays with Music.
        if (part != AccountScope.ONETUBE) return
        val account = selectedAccount()
        if (account == null) {
            if (attempt < RECHECKS) {
                Schedulers.io().scheduleDirect(
                    { linkCurrentAccount(attempt + 1) },
                    RECHECK_DELAY_MS,
                    java.util.concurrent.TimeUnit.MILLISECONDS,
                )
            }
            return
        }
        val linked = YouTubeAccountLink.save(context, account)
        _state.update { it.copy(linkedAccount = linked, error = null) }
        pushLinkedAccount()
    }

    private fun selectedAccount(): Account? =
        runCatching { YouTubeAccountScopes.accounts(context, part) }.getOrDefault(emptyList()).firstOrNull { it.isSelected }

    private fun pushLinkedAccount() {
        linkSyncScope.launch {
            runCatching { ProfileSettingsSync.pushCurrentProfileToRemote() }
                .onFailure { Log.w(TAG, "couldn't sync the linked YouTube account", it) }
        }
    }

    /** Switches to another account or profile. [onDone] runs once it has taken effect. */
    fun selectAccount(id: Int, onDone: () -> Unit = {}) {
        Schedulers.io().scheduleDirect {
            val selected = runCatching { keyById[id]?.let { YouTubeAccountScopes.select(context, part, it) } }
                .onFailure { Log.e(TAG, "couldn't switch account", it) }
                .getOrNull() == true
            if (selected) linkCurrentAccount(RECHECKS)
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
                        context, part, YouTubeAccountScopes.keyOf(it), selectNext = part == AccountScope.ONETUBE,
                    )
                }
            }.onFailure { Log.e(TAG, "sign-out failed", it) }
            if (part == AccountScope.ONETUBE) {
                YouTubeAccountLink.clear(context)
                _state.update { it.copy(linkedAccount = null) }
                if (selectedAccount() != null) linkCurrentAccount(RECHECKS) else pushLinkedAccount()
            }
            refresh()
            onDone()
        }
    }

    override fun onCleared() {
        signIn?.dispose()
    }
}
