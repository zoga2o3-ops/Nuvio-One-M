package com.nuvio.app.youtube

import android.content.Context
import android.util.Log
import com.liskovsoft.googlecommon.service.oauth.YouTubeAccount
import com.liskovsoft.mediaserviceinterfaces.ServiceManager
import com.liskovsoft.mediaserviceinterfaces.oauth.Account
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager
import com.liskovsoft.youtubeapi.service.YouTubeSignInService
import com.liskovsoft.youtubeapi.service.internal.YouTubeAccountManager
import com.nuvio.app.music.MusicSecurePreferences
import io.reactivex.Observable
import java.security.MessageDigest
import java.util.function.BooleanSupplier

/** The parts of the app that sign in to YouTube. Each has its own accounts, profiles and sign-in. */
enum class AccountScope(internal val tag: String) {
    ONETUBE("onetube"),
    MUSIC("music")
}

/**
 * OneTube and Music keep fully separate YouTube sign-ins, even for the same Google account, as they do on the TV.
 * A sign-in, a choice of account or a sign-out in one never touches the other. Whoever was signed in before they were
 * separate stays signed in to both. See [AccountSets].
 *
 * Everything here can block; call it off the main thread.
 */
internal object YouTubeAccountScopes {
    private const val TAG = "AccountScopes"

    @Volatile
    private var sets: AccountSets? = null

    private object Engine : AccountSets.Engine {
        override fun export(): String = signIn().exportAccounts().orEmpty()

        override fun import(blob: String) = signIn().importAccounts(blob)

        override fun clear() = signIn().importAccounts(null)

        override fun selectFirstIfNone() {
            val accounts = accounts()
            if (accounts.isNotEmpty() && accounts.none { it.isSelected }) signIn().selectAccount(accounts.first())
        }
    }

    private class Store(context: Context) : AccountSets.Store {
        private val prefs =
            MusicSecurePreferences.open(context, "youtube_account_scopes_secure", "youtube_account_scopes")

        override fun get(key: String): String? = prefs.getString(key, null)

        // Written through: these are sign-ins, and the next step may replace what the engine holds.
        override fun put(vararg values: Pair<String, String>) {
            prefs.edit().apply { values.forEach { (key, value) -> putString(key, value) } }.commit()
        }
    }

    private fun signIn() = YouTubeServiceManager.instance().signInService as YouTubeSignInService

    private fun accounts(): List<Account> = signIn().accounts.orEmpty().filterNotNull()

    private fun sets(context: Context): AccountSets {
        GlobalPreferences.instance(context.applicationContext)
        return sets ?: synchronized(this) {
            sets ?: AccountSets(Store(context.applicationContext), Engine).also { sets = it }
        }
    }

    /** The engine as it is, for work that does not depend on who is signed in. */
    fun rawEngine(context: Context): ServiceManager {
        GlobalPreferences.instance(context.applicationContext)
        return YouTubeServiceManager.instance()
    }

    /** The engine, holding [scope]'s accounts. */
    fun engine(context: Context, scope: AccountScope): ServiceManager {
        sets(context).ensure(scope.tag)
        return YouTubeServiceManager.instance()
    }

    /** Whether the engine is acting as [scope] at this moment. */
    fun holds(scope: AccountScope): Boolean = sets?.holds(scope.tag) == true

    /** See [AccountSets.holding]: for a short request that must reach [scope]'s account and no other. */
    fun <T> holding(context: Context, scope: AccountScope, block: (ServiceManager) -> T): T =
        sets(context).holding(scope.tag) { block(YouTubeServiceManager.instance()) }

    /** See [AccountSets.reading]. */
    fun <T> reading(context: Context, scope: AccountScope, block: () -> T): T =
        sets(context).reading(scope.tag, block)

    fun mark(context: Context, scope: AccountScope): Int = sets(context).mark(scope.tag)

    fun stillHeld(context: Context, mark: Int): Boolean = sets(context).stillHeld(mark)

    /** The accounts and profiles of [scope], with the one in use marked as selected. */
    fun accounts(context: Context, scope: AccountScope): List<Account> =
        sets(context).holding(scope.tag) { accounts() }

    /** A stable id for an account in a list: a hash of its sign-in token and page, never the token itself. */
    fun keyOf(account: Account): String {
        val youTube = account as? YouTubeAccount
        val raw = if (youTube != null) "${youTube.refreshToken.orEmpty()}|${youTube.pageIdToken.orEmpty()}"
        else "${account.email.orEmpty()}|${account.name.orEmpty()}"
        return hash(raw)
    }

    internal fun hash(raw: String): String =
        MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).take(12)
            .joinToString("") { "%02x".format(it) }

    /** [scope] uses the account with this [key]. False when it is no longer signed in. */
    fun select(context: Context, scope: AccountScope, key: String): Boolean = sets(context).changing(scope.tag) {
        val account = accounts().firstOrNull { keyOf(it) == key } ?: return@changing false
        signIn().selectAccount(account)
        // The feeds and stream lookups belong to the account that was in use.
        runCatching { YouTubeServiceManager.instance().invalidateCache() }
        true
    }

    /** Signs the account with this [key] out of [scope]. [selectNext] puts another one in use if it was the one in use. */
    fun remove(context: Context, scope: AccountScope, key: String, selectNext: Boolean): Boolean =
        sets(context).changing(scope.tag) {
            val account = accounts().firstOrNull { keyOf(it) == key } ?: return@changing false
            signIn().removeAccount(account)
            if (selectNext) Engine.selectFirstIfNone()
            runCatching { YouTubeServiceManager.instance().invalidateCache() }
            true
        }

    /** The TV sign-in for [scope]. Emits the code to enter; completes once the account is in [scope]'s own set. */
    fun signIn(context: Context, scope: AccountScope): Observable<String> = Observable.defer {
        val sets = sets(context)
        signIn().signInObserve { finish ->
            // The code can wait for minutes and the other part may use the engine meanwhile.
            sets.changing(scope.tag) { finish.call() }
        }
    }

    /** Asks YouTube for a fresh sign-in code. Blocking; call it off the main thread. */
    fun requestSignInCode(context: Context): YouTubeSignInService.SignInCode {
        GlobalPreferences.instance(context.applicationContext)
        return signIn().requestSignInCode()
    }

    /**
     * Polls the sign-in once. When YouTube has approved it, the account is saved in [scope]'s own set before
     * this returns. Blocking; call it off the main thread. [cancelled] is checked before saving.
     */
    fun pollSignIn(
        context: Context,
        scope: AccountScope,
        deviceCode: String,
        cancelled: () -> Boolean,
    ): YouTubeSignInService.SignInPoll {
        val sets = sets(context)
        val guard = YouTubeAccountManager.SignInGuard { finish -> sets.changing(scope.tag) { finish.call() } }
        return signIn().pollSignIn(deviceCode, guard, BooleanSupplier { cancelled() })
    }

    /** Keeps the saved copy current after a token refresh or a change of name or picture. */
    fun save(context: Context, scope: AccountScope) = sets(context).save(scope.tag)

    /** Renews [scope]'s access, from its saved copy if the engine lost it. True when it is signed in afterwards. */
    fun recover(context: Context, scope: AccountScope): Boolean {
        val sets = sets(context)
        if (!sets.restore(scope.tag)) return false
        return sets.holding(scope.tag) { signIn().isSigned }.also { Log.i(TAG, "recover ${scope.tag}: $it") }
    }
}
