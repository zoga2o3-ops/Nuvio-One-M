package com.nuvio.app.youtube

import android.content.Context
import android.util.Log
import com.liskovsoft.mediaserviceinterfaces.oauth.Account
import com.liskovsoft.youtubeapi.service.YouTubeSignInService
import com.nuvio.app.core.sync.AppForegroundMonitor
import com.nuvio.app.core.sync.AppVisibility
import com.nuvio.app.core.sync.ProfileSettingsSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * App-level home for YouTube sign-ins. It is installed once when the app starts, brings back any
 * waiting sign-in saved before the process closed, and checks again whenever the app comes to the
 * front (for example, on returning from the browser).
 */
internal object YouTubeSignInHost {
    private const val TAG = "YouTubeSignIn"
    private const val PREFS_FOLDER = "youtube_sign_in"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _accountChanges = MutableSharedFlow<AccountScope>(
        extraBufferCapacity = 4,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )

    /** Fires after a finished sign-in, and again after its OneTube account link has been saved. */
    val accountChanges: SharedFlow<AccountScope> = _accountChanges.asSharedFlow()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var coordinator: YouTubeSignInCoordinator? = null

    @Synchronized
    fun install(context: Context) {
        if (coordinator != null) return
        val app = context.applicationContext
        appContext = app
        val stores = AccountScope.entries.associateWith { scope ->
            FileYouTubeSignInStore(File(app.noBackupFilesDir, PREFS_FOLDER), scope)
        }
        val engines = AccountScope.entries.associateWith { scope -> Engine(app, scope) }
        val holder = YouTubeSignInCoordinator(
            coroutineScope = scope,
            engines = engines,
            stores = stores,
            logger = { line -> Log.i(TAG, line) },
            onPendingChanged = { updateKeepAlive() },
            onCodeReady = { _, code -> YouTubeSignInReturn.openActivatePage(app, activateLink(code.userCode)) },
            onSucceeded = { completed -> onSucceeded(completed) },
            onStopped = { onStopped() },
        )
        coordinator = holder
        scope.launch {
            holder.restore()
            if (holder.hasPending()) holder.checkNowAll()
        }
        mainScope.launch {
            AppForegroundMonitor.events().collect { visibility ->
                if (visibility == AppVisibility.Foreground) holder.checkNowAll()
            }
        }
    }

    fun status(scope: AccountScope) = requireCoordinator().status(scope)

    fun start(scope: AccountScope) = coordinator?.start(scope)

    fun cancel(scope: AccountScope) = coordinator?.cancel(scope)

    fun screenOpened(scope: AccountScope) = coordinator?.screenOpened(scope)

    fun screenClosed(scope: AccountScope) = coordinator?.screenClosed(scope)

    private fun requireCoordinator(): YouTubeSignInCoordinator =
        coordinator ?: error("YouTubeSignInHost.install was not called")

    private fun activateLink(userCode: String): String =
        "https://www.youtube.com/activate?user_code=${userCode.replace(" ", "-")}"

    private fun updateKeepAlive() {
        val app = appContext ?: return
        val holder = coordinator ?: return
        if (holder.hasPending()) {
            YouTubeSignInKeepAliveService.start(app)
        } else {
            YouTubeSignInKeepAliveService.stop(app)
        }
    }

    private fun onSucceeded(completed: AccountScope) {
        val app = appContext ?: return
        val holder = coordinator ?: return
        scope.launch {
            if (completed == AccountScope.ONETUBE) {
                runCatching { linkCurrentYouTubeAccount(app, completed) }
            }
            _accountChanges.tryEmit(completed)
        }
        // If the other sign-in is still waiting, leave the browser on its page.
        if (!holder.hasPending()) YouTubeSignInReturn.backToApp(app)
    }

    private fun onStopped() {
        if (!(coordinator?.hasPending() ?: false)) YouTubeSignInReturn.cancelled()
    }

    private class Engine(private val app: Context, private val scope: AccountScope) : YouTubeSignInEngine {
        override fun requestCode(): YouTubeSignInCode {
            val code = YouTubeAccountScopes.requestSignInCode(app)
            return YouTubeSignInCode(code.userCode, code.deviceCode, code.expiresInSeconds, code.intervalSeconds)
        }

        override fun poll(deviceCode: String, cancelled: () -> Boolean): YouTubeSignInPoll {
            val result = YouTubeAccountScopes.pollSignIn(app, scope, deviceCode, cancelled)
            return when (result.state) {
                YouTubeSignInService.SignInPollState.WAITING -> YouTubeSignInPoll.Waiting
                YouTubeSignInService.SignInPollState.SLOW_DOWN -> YouTubeSignInPoll.SlowDown
                YouTubeSignInService.SignInPollState.APPROVED -> YouTubeSignInPoll.Approved
                YouTubeSignInService.SignInPollState.DENIED -> YouTubeSignInPoll.Denied
                YouTubeSignInService.SignInPollState.EXPIRED -> YouTubeSignInPoll.Expired
                YouTubeSignInService.SignInPollState.CANCELLED -> YouTubeSignInPoll.Cancelled
                YouTubeSignInService.SignInPollState.NETWORK -> YouTubeSignInPoll.NetworkError(result.detail.ifBlank { "network" })
                YouTubeSignInService.SignInPollState.FAILED -> YouTubeSignInPoll.Failed(result.detail)
                null -> YouTubeSignInPoll.Failed("")
            }
        }
    }

    /** Saved in the app's no-backup folder, so it is never part of backups or account sync. */
    private class FileYouTubeSignInStore(folder: File, scope: AccountScope) : YouTubeSignInStore {
        private val file = File(folder, "${scope.tag}.json")

        override fun load(): PendingYouTubeSignIn? {
            if (!file.isFile) return null
            return runCatching {
                val json = JSONObject(file.readText())
                val pending = PendingYouTubeSignIn(
                    userCode = json.getString("userCode"),
                    deviceCode = json.getString("deviceCode"),
                    expiresAtMs = json.getLong("expiresAtMs"),
                    intervalMs = json.getLong("intervalMs"),
                    nextPollAtMs = json.getLong("nextPollAtMs"),
                    failures = json.optInt("failures", 0),
                )
                if (pending.userCode.isBlank() || pending.deviceCode.isBlank() || pending.intervalMs <= 0) {
                    error("Incomplete saved sign-in")
                } else {
                    pending
                }
            }.getOrElse {
                runCatching { file.delete() }
                null
            }
        }

        override fun save(pending: PendingYouTubeSignIn) {
            val json = JSONObject()
                .put("userCode", pending.userCode)
                .put("deviceCode", pending.deviceCode)
                .put("expiresAtMs", pending.expiresAtMs)
                .put("intervalMs", pending.intervalMs)
                .put("nextPollAtMs", pending.nextPollAtMs)
                .put("failures", pending.failures)
            runCatching {
                file.parentFile?.mkdirs()
                file.writeText(json.toString())
            }
        }

        override fun clear() {
            runCatching { if (file.exists()) file.delete() }
        }
    }
}

/** Finds the signed-in account for this OneTube profile and saves the link, retrying briefly. */
internal suspend fun linkCurrentYouTubeAccount(
    context: Context,
    scope: AccountScope = AccountScope.ONETUBE,
): LinkedYouTubeAccount? = withContext(Dispatchers.IO) {
    if (scope != AccountScope.ONETUBE) return@withContext null
    val app = context.applicationContext
    repeat(3) { attempt ->
        val account: Account? = runCatching {
            YouTubeAccountScopes.accounts(app, scope).firstOrNull { it.isSelected }
        }.getOrNull()
        if (account != null) {
            val linked = runCatching { YouTubeAccountLink.save(app, account) }.getOrNull()
                ?: return@withContext null
            runCatching { ProfileSettingsSync.pushCurrentProfileToRemote() }
                .onFailure { Log.w("YouTubeSignIn", "couldn't sync the linked YouTube account", it) }
            return@withContext linked
        }
        if (attempt < 2) delay(700)
    }
    null
}
