package com.nuvio.app.music.next

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.music.engine.data.model.HomeShelf
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.youtube.account.YouTubeAccountManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.IO

typealias MusicAccountPlaylist = com.nuvio.app.music.MusicAccountPlaylist

internal data class MusicAccountsState(
    val accounts: List<MusicAccountInfo> = emptyList(),
    val activeId: String? = null,
    val ready: Boolean = false,
) {
    val active: MusicAccountInfo? get() = accounts.firstOrNull { it.active }
}

/**
 * iOS Music account facade. The shared TV device-code engine owns the sign-in session; this facade maps its
 * accounts into the beta11 Music account model and delegates catalogue reads to the iOS TV InnerTube repository.
 */
object MusicAccountRepository {
    private const val PREFS = "nuvio_music_accounts"
    private const val KEY_LABELS = "labels"

    private val old get() = com.nuvio.app.music.MusicAccountRepository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var appContext: Context? = null
    private var prefs: SharedPreferences? = null
    private var started = false
    private var labels: MutableMap<String, String> = HashMap()
    private var lastActive: String? = null
    private var hasSeen = false

    private val _accounts = MutableStateFlow(MusicAccountsState())
    internal val accounts: StateFlow<MusicAccountsState> = _accounts.asStateFlow()

    private val _activeChanges = MutableSharedFlow<String?>(
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    internal val activeAccountChanges: SharedFlow<String?> = _activeChanges.asSharedFlow()

    @Synchronized
    fun init(context: Context) {
        appContext = context.applicationContext
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        loadLabels()
        runCatching { old.init() }
        if (started) return
        started = true
        runCatching { YouTubeAccountManager.ensureInitialized() }
        scope.launch {
            runCatching {
                YouTubeAccountManager.state.collect { updateAccounts() }
            }
        }
        updateAccounts()
    }

    private fun loadLabels() {
        val raw = prefs?.getString(KEY_LABELS, null) ?: return
        runCatching {
            val json = org.json.JSONObject(raw)
            val map = HashMap<String, String>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = json.optString(key, "").trim()
                if (value.isNotEmpty()) map[key] = value
            }
            labels = map
        }
    }

    private fun persistLabels() {
        val json = org.json.JSONObject()
        labels.forEach { (key, value) -> json.put(key, value) }
        prefs?.edit()?.putString(KEY_LABELS, json.toString())?.apply()
    }

    @Synchronized
    private fun updateAccounts(): MusicAccountsState {
        val state = YouTubeAccountManager.state.value
        val infos = state.accounts.map { account ->
            val stableId = "yt:${account.id}"
            val custom = labels[stableId]
            MusicAccountInfo(
                id = stableId,
                label = custom?.takeIf { it.isNotBlank() } ?: account.name.ifBlank { "Account" },
                detail = account.detail,
                avatarUrl = account.avatar,
                active = account.selected,
                customLabel = !custom.isNullOrBlank(),
            )
        }
        val activeId = infos.firstOrNull { it.active }?.id
        val next = MusicAccountsState(accounts = infos, activeId = activeId, ready = state.checked || infos.isNotEmpty())
        _accounts.value = next
        if (hasSeen && lastActive != activeId) _activeChanges.tryEmit(activeId)
        hasSeen = true
        lastActive = activeId
        return next
    }

    @Synchronized
    internal fun reconcile(): MusicAccountsState = updateAccounts()

    fun isSignedIn(): Boolean = runCatching { YouTubeAccountManager.isSignedIn() }.getOrDefault(false)

    internal fun activeAccountId(): String? = updateAccounts().activeId

    @Synchronized
    internal fun switchTo(accountId: String): Boolean {
        val id = accountId.removePrefix("yt:").toIntOrNull() ?: return false
        val exists = _accounts.value.accounts.any { it.id == accountId }
        if (!exists) return false
        runCatching { YouTubeAccountManager.selectAccount(id) }
        return true
    }

    @Synchronized
    internal fun rename(accountId: String, label: String): Boolean {
        if (_accounts.value.accounts.none { it.id == accountId }) return false
        val clean = label.trim().take(MusicAccountsLogic.MAX_LABEL_LENGTH)
        if (clean.isEmpty()) labels.remove(accountId) else labels[accountId] = clean
        persistLabels()
        updateAccounts()
        return true
    }

    @Synchronized
    internal fun remove(accountId: String): Boolean {
        val target = _accounts.value.accounts.firstOrNull { it.id == accountId } ?: return false
        if (!target.active) return false
        runCatching { YouTubeAccountManager.signOut() }
        return true
    }

    internal fun syncWho(context: Context): MusicLibrarySync.Who? = null

    internal fun accountSlots(): Map<String, String> = emptyMap()

    data class Library(
        val liked: List<Song>,
        val playlists: List<MusicAccountPlaylist>,
    )

    fun home(): Result<List<HomeShelf>> = old.home()
    fun library(): Result<Library> = old.library().map { lib -> Library(lib.liked, lib.playlists) }
    fun playlistSongs(playlistId: String): Result<List<Song>> = old.playlistSongs(playlistId)
    fun groupSongs(key: String): Result<List<Song>> = old.groupSongs(key)
    fun syncLike(song: Song, liked: Boolean) = old.syncLike(song, liked)
    fun invalidate() = old.invalidate()

    fun playlists(): Result<List<MusicAccountPlaylist>> = library().map { it.playlists }

    fun createPlaylist(name: String, firstVideoId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("YouTube Music playlist writes are not available on iOS yet."))

    fun addToPlaylist(playlistId: String, videoId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("YouTube Music playlist writes are not available on iOS yet."))

    fun removeFromPlaylist(playlistId: String, videoId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("YouTube Music playlist writes are not available on iOS yet."))

    fun renamePlaylist(playlistId: String, name: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("YouTube Music playlist writes are not available on iOS yet."))

    fun deletePlaylist(playlistId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("YouTube Music playlist writes are not available on iOS yet."))

    fun subscribedChannels(): Result<List<Pair<String, String>>> = Result.success(emptyList())
    fun subscribe(channelId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("YouTube Music subscriptions are not available on iOS yet."))
    fun unsubscribe(channelId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("YouTube Music subscriptions are not available on iOS yet."))
    fun saveAlbum(playlistId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Saving albums is not available on iOS yet."))
    fun unsaveAlbum(playlistId: String): Result<Unit> = deletePlaylist(playlistId)
    fun reportPlay(videoId: String): Result<Unit> = Result.success(Unit)
    fun history(): Result<List<Song>> = Result.success(emptyList())
}
