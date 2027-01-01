package com.nuvio.app.music.next

import com.nuvio.app.music.next.compat.HideFromSwift

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.music.engine.data.model.HomeShelf
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.durationMillis
import com.nuvio.app.youtube.YtAccount
import com.nuvio.app.youtube.account.YouTubeAccountFeeds
import com.nuvio.app.youtube.account.YouTubeAccountManager
import com.nuvio.app.youtube.account.YouTubeAuthStore
import com.nuvio.app.youtube.account.YouTubeTvMusicParser
import com.nuvio.app.youtube.account.toSong
import java.io.File
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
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
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

typealias MusicAccountPlaylist = com.nuvio.app.music.MusicAccountPlaylist

internal data class MusicAccountsState(
    val accounts: List<MusicAccountInfo> = emptyList(),
    val activeId: String? = null,
    val ready: Boolean = false,
) {
    val active: MusicAccountInfo? get() = accounts.firstOrNull { it.active }
}

/**
 * The signed-in half of the Music section on iOS.
 *
 * The shared TV device-code engine ([YouTubeAccountManager]) owns the YouTube sign-ins and which
 * one is selected. This repository gives each of them a stable Music id, remembers labels, keys
 * on-device likes/playlists/history by that id through [MusicAccountData], and exposes the account's
 * catalogue through the iOS TV InnerTube repository. Account writes use the signed-in TV InnerTube
 * session ([YouTubeAccountManager.tvPostAuthorized]).
 */
@HideFromSwift
object MusicAccountRepository {
    private const val SECURE_PREFS = "nuvio_music_accounts_secure"
    private const val PLAIN_PREFS = "nuvio_music_accounts"
    private const val KEY_REGISTRY = "registry"
    private const val LIKES_DIR = "music_accounts"

    private val old get() = com.nuvio.app.music.MusicAccountRepository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val likesJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Volatile
    private var appContext: Context? = null
    private var store: SharedPreferences? = null
    private var registry = MusicAccountRegistry()

    @Volatile
    private var registryLoaded = false
    private var started = false
    private var lastActive: String? = null
    private var hasSeenActive = false
    private var synced = false

    private val _accounts = MutableStateFlow(MusicAccountsState())
    internal val accounts: StateFlow<MusicAccountsState> = _accounts.asStateFlow()

    private val _activeChanges = MutableSharedFlow<String?>(
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    internal val activeAccountChanges: SharedFlow<String?> = _activeChanges.asSharedFlow()

    @Synchronized
    fun init(context: Context) {
        val app = context.applicationContext
        appContext = app
        runCatching { old.init() }
        runCatching { MusicLibrary.init(app) }
        runCatching { MusicAccountData.init(app) }
        ensureStore(app)
        if (started) return
        started = true
        runCatching { YouTubeAccountManager.ensureInitialized() }
        scope.launch {
            runCatching {
                YouTubeAccountManager.state.collect { runCatching { reconcile() } }
            }
        }
        runCatching { reconcile() }
    }

    @Synchronized
    private fun ensureStore(context: Context) {
        if (registryLoaded) return
        val prefs = MusicSecurePreferences.open(context.applicationContext, SECURE_PREFS, PLAIN_PREFS)
        store = prefs
        registry = MusicAccountsLogic.decode(prefs.getString(KEY_REGISTRY, null))
        registryLoaded = true
    }

    private fun persistRegistry() {
        store?.edit()?.putString(KEY_REGISTRY, MusicAccountsLogic.encode(registry))?.commit()
    }

    private fun enginePairs(): List<Pair<YtAccount, MusicEngineAccount>> {
        val saved = runCatching { YouTubeAuthStore.loadSession().accounts }.getOrDefault(emptyList())
            .associateBy { it.id }
        return YouTubeAccountManager.state.value.accounts.map { account ->
            val stored = saved[account.id]
            val email = stored?.email?.trim()?.takeIf { it.isNotEmpty() }
            val pageId = stored?.pageId?.trim()?.takeIf { it.isNotEmpty() }
            val channel = stored?.channelName?.trim()?.takeIf { it.isNotEmpty() }
            account to MusicEngineAccount(
                name = account.name.takeIf { it.isNotBlank() },
                email = email,
                pageId = pageId,
                channel = channel ?: account.detail?.takeIf { !it.isNullOrBlank() && email == null && pageId == null },
                avatarUrl = account.avatar,
                selected = account.selected,
            )
        }
    }

    private fun switchStores(slot: String) {
        MusicListeningStore.useSlot(slot)
        MusicTasteSignals.useSlot(slot)
        MusicSaved.useSlot(slot)
        MusicRecentSearchesStore.useSlot(slot)
        MusicSpotifyWebSync.accountChanged()
        MusicServiceSync.accountChanged()
        MusicPlayer.followAccount()
    }

    @Synchronized
    internal fun reconcile(): MusicAccountsState = syncLocked(selectId = null)

    @Synchronized
    internal fun switchTo(accountId: String): Boolean = syncLocked(selectId = accountId).activeId == accountId

    internal fun activeAccountId(): String? = reconcile().activeId

    private fun syncLocked(selectId: String?): MusicAccountsState {
        val context = appContext ?: return _accounts.value
        ensureStore(context)
        MusicLibrary.init(context)
        MusicAccountData.init(context)
        val now = System.currentTimeMillis()
        var pairs = enginePairs()
        var result = MusicAccountsLogic.reconcile(registry, pairs.map { it.second }, now)
        val target = selectId?.let { id -> result.matches.firstOrNull { it.record.id == id } }
        if (selectId != null && target == null) return _accounts.value
        if (target != null && !target.engine.selected) {
            val engineId = pairs[target.engineIndex].first.id
            applyEngineSelection(engineId)
            runCatching { YouTubeAccountManager.selectAccount(engineId) }
            pairs = pairs.mapIndexed { index, pair ->
                pair.first to pair.second.copy(selected = index == target.engineIndex)
            }
            result = MusicAccountsLogic.reconcile(result.registry, pairs.map { it.second }, now)
        } else if (target == null && result.activeId == null && result.matches.isNotEmpty()) {
            val successor = MusicAccountsLogic.pickSuccessor(result.matches)
            if (successor != null) {
                val engineId = pairs[successor.engineIndex].first.id
                applyEngineSelection(engineId)
                runCatching { YouTubeAccountManager.selectAccount(engineId) }
                pairs = pairs.mapIndexed { index, pair ->
                    pair.first to pair.second.copy(selected = index == successor.engineIndex)
                }
                result = MusicAccountsLogic.reconcile(result.registry, pairs.map { it.second }, now)
            }
        }

        val active = if (target != null) target.record.id else result.activeId
        val slot = active?.let { id -> MusicAccountData.slotOf(id, result.registry.records.map { it.id }) }
        val moving = slot != null && slot != MusicAccountData.slot.value
        if (moving) {
            MusicImportTracker.cancelAll()
            MusicLibrarySync.leaving(context, whoIn(MusicAccountData.slot.value, registry))
        }
        var moved = false
        val next = MusicLibrary.exclusively {
            val swapped = swapLikes(context, result.registry, active)
            if (moving && slot != null && swapped.likesOwner == active) {
                MusicAccountData.use(slot)
                MusicLibrary.useSlot(slot)
                moved = true
            }
            swapped
        }
        if (moved && slot != null) switchStores(slot)
        var nextRegistry = next
        if (active != null) {
            nextRegistry = nextRegistry.copy(
                records = nextRegistry.records.map { if (it.id == active) it.copy(lastActiveAt = now) else it },
                activeId = active,
            )
        }
        if (nextRegistry != registry) {
            registry = nextRegistry
            persistRegistry()
        }

        val infos = result.matches.mapIndexed { index, match ->
            val record = registry.records.firstOrNull { it.id == match.record.id } ?: match.record
            MusicAccountsLogic.info(
                record = record,
                engine = match.engine,
                position = index + 1,
                active = record.id == active,
                fallback = "Account ${index + 1}",
            )
        }
        val state = MusicAccountsState(accounts = infos, activeId = active, ready = true)
        _accounts.value = state
        if (hasSeenActive && lastActive != active) _activeChanges.tryEmit(active)
        hasSeenActive = true
        lastActive = active
        if (moving || !synced) {
            synced = true
            runCatching { MusicLibrarySync.arrived(context, whoIn(MusicAccountData.slot.value, registry)) }
        }
        return state
    }

    /** Makes the stored session point at [engineId] right away, so catalogue reads after a switch see the new account. */
    private fun applyEngineSelection(engineId: Int) {
        runCatching {
            YouTubeAuthStore.updateSession { s ->
                val keepToken = s.accessTokenAccountId == engineId
                s.copy(
                    accounts = s.accounts.map { it.copy(selected = it.id == engineId) },
                    accessToken = if (keepToken) s.accessToken else null,
                    accessExpiresAtMs = if (keepToken) s.accessExpiresAtMs else 0L,
                    accessTokenAccountId = if (keepToken) s.accessTokenAccountId else null,
                )
            }
        }
    }

    @Synchronized
    internal fun rename(accountId: String, label: String): Boolean {
        val context = appContext ?: return false
        ensureStore(context)
        val updated = MusicAccountsLogic.withLabel(registry, accountId, label) ?: return false
        if (updated !== registry) {
            registry = updated
            persistRegistry()
        }
        syncLocked(selectId = null)
        return true
    }

    @Synchronized
    internal fun remove(accountId: String): Boolean {
        val context = appContext ?: return false
        ensureStore(context)
        val pairs = enginePairs()
        val result = MusicAccountsLogic.reconcile(registry, pairs.map { it.second }, System.currentTimeMillis())
        val target = result.matches.firstOrNull { it.record.id == accountId } ?: return false
        val successor = MusicAccountsLogic.pickSuccessor(result.matches, excludeId = accountId)
        val engineId = pairs[target.engineIndex].first.id
        val nextRegistry = MusicAccountsLogic.afterRemoval(registry, accountId, successor?.record?.id)
        if (nextRegistry != registry) {
            registry = nextRegistry
            persistRegistry()
        }
        deleteLikes(context, accountId)
        runCatching { YouTubeAccountManager.removeAccount(engineId) }
        return true
    }

    internal fun syncWho(context: Context): MusicLibrarySync.Who? {
        ensureStore(context)
        MusicAccountData.init(context)
        return whoIn(MusicAccountData.slot.value, registry)
    }

    private fun whoIn(slot: String, reg: MusicAccountRegistry): MusicLibrarySync.Who? {
        val id = slot.ifEmpty { MusicAccountData.primaryId() }
        if (id == null) {
            val signedOut = _accounts.value.ready && _accounts.value.accounts.isEmpty() && reg.records.isEmpty()
            return if (signedOut) MusicLibrarySync.Who(slot, MusicSyncDoc.SIGNED_OUT) else null
        }
        if (reg.likesOwner != null && reg.likesOwner != id) return null
        if (id == MusicSyncDoc.SIGNED_OUT) return MusicLibrarySync.Who(slot, id)
        val record = reg.records.firstOrNull { it.id == id } ?: return null
        val key = MusicAccountsLogic.shareKey(record) ?: return null
        val page = !record.pageId.isNullOrBlank()
        val byName = MusicAccountsLogic.shareKey(record.copy(pageId = null, email = null))
        return MusicLibrarySync.Who(
            slot = slot,
            key = key,
            alt = if (page) emptySet() else setOfNotNull(byName) - key,
            weak = !page && record.email.isNullOrBlank(),
        )
    }

    internal fun accountSlots(): Map<String, String> {
        val pairs = enginePairs()
        val result = MusicAccountsLogic.reconcile(registry, pairs.map { it.second }, System.currentTimeMillis())
        val ids = result.registry.records.map { it.id }
        return result.matches.mapNotNull { match ->
            val key = MusicAccountsLogic.shareKey(match.record) ?: return@mapNotNull null
            key to MusicAccountData.slotOf(match.record.id, ids)
        }.toMap()
    }

    // ---------- liked songs per account ------------------------------------------------

    private fun swapLikes(context: Context, reg: MusicAccountRegistry, active: String?): MusicAccountRegistry {
        val owner = reg.likesOwner ?: MusicAccountData.primaryId()?.takeIf { it == MusicSyncDoc.SIGNED_OUT }
        val plan = MusicAccountsLogic.planLikesSwap(owner, active) ?: return reg
        val live = MusicLibrary.liked.value
        if (plan.saveLiveTo != null && !writeLikes(context, plan.saveLiveTo, live)) return reg
        val next = MusicAccountsLogic.likesAfterSwap(plan, live, readLikes(context, plan.loadFrom))
        MusicLibrary.replaceLiked(next)
        return reg.copy(likesOwner = plan.loadFrom)
    }

    private fun likesFile(context: Context, accountId: String): File =
        File(File(context.filesDir, LIKES_DIR), "liked_$accountId.json")

    private fun readLikes(context: Context, accountId: String): List<StoredSong>? {
        val file = likesFile(context, accountId)
        if (!file.exists()) return null
        return runCatching { likesJson.decodeFromString<List<StoredSong>>(file.readText(Charsets.UTF_8)) }.getOrNull()
    }

    private fun writeLikes(context: Context, accountId: String, songs: List<StoredSong>): Boolean = runCatching {
        val file = likesFile(context, accountId)
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(likesJson.encodeToString(songs), Charsets.UTF_8)
        if (!temp.renameTo(file)) {
            file.delete()
            check(temp.renameTo(file)) { "rename failed" }
        }
    }.isSuccess

    private fun deleteLikes(context: Context, accountId: String) {
        runCatching { likesFile(context, accountId).delete() }
    }

    // ---------- catalogue reads --------------------------------------------------------

    data class Library(
        val liked: List<Song>,
        val playlists: List<MusicAccountPlaylist>,
    )

    fun isSignedIn(): Boolean = runCatching { YouTubeAccountManager.isSignedIn() }.getOrDefault(false)

    fun home(): Result<List<HomeShelf>> = old.home()
    fun library(): Result<Library> = old.library().map { lib -> Library(lib.liked, lib.playlists) }
    fun playlistSongs(playlistId: String): Result<List<Song>> = old.playlistSongs(playlistId)
    fun groupSongs(key: String): Result<List<Song>> = old.groupSongs(key)

    fun syncLike(song: Song, liked: Boolean) {
        if (song.videoId.isBlank() || song.localUri != null || !isSignedIn()) return
        val app = appContext
        if (app != null) runCatching { MusicYtSyncSettings.init(app) }
        if (!MusicYtSyncSettings.likes.value) return
        old.syncLike(song, liked)
    }

    fun invalidate() = old.invalidate()

    fun playlists(): Result<List<MusicAccountPlaylist>> = library().map { it.playlists }

    // ---------- account writes through the signed-in TV InnerTube session -------------

    private fun tvPost(endpoint: String, data: JsonObjectBuilder.() -> Unit): JsonObject =
        runBlocking { YouTubeAccountManager.tvPostAuthorized(endpoint, data) }

    private fun checkTvWrite(response: JsonObject) {
        val status = response["status"]?.jsonPrimitive?.contentOrNull
        if (status != null && status != "STATUS_SUCCEEDED") {
            error("YouTube Music refused the change ($status).")
        }
        response["error"]?.let { error ->
            val message = (error as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull
            error("YouTube Music refused the change: ${message ?: error}")
        }
    }

    private fun findJsonString(element: JsonElement, key: String): String? = when (element) {
        is JsonObject -> {
            val direct = (element[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            direct ?: element.values.firstNotNullOfOrNull { findJsonString(it, key) }
        }
        is JsonArray -> element.firstNotNullOfOrNull { findJsonString(it, key) }
        else -> null
    }

    private fun requireSignedIn() {
        check(isSignedIn()) { "Not signed in to Music" }
    }

    fun createPlaylist(name: String, firstVideoId: String): Result<Unit> = runCatching {
        requireSignedIn()
        val title = name.trim().ifBlank { "My Playlist" }
        val response = tvPost("playlist/create") {
            put("title", title)
            put("privacyStatus", "PRIVATE")
            if (firstVideoId.isNotBlank()) {
                putJsonArray("videoIds") { add(firstVideoId) }
            }
        }
        checkTvWrite(response)
        if (findJsonString(response, "playlistId").isNullOrBlank() && response["status"] == null) {
            error("YouTube Music did not return the new playlist.")
        }
        invalidate()
    }

    fun addToPlaylist(playlistId: String, videoId: String): Result<Unit> = runCatching {
        requireSignedIn()
        val response = tvPost("browse/edit_playlist") {
            put("playlistId", playlistId.removePrefix("VL"))
            putJsonArray("actions") {
                addJsonObject {
                    put("action", "ACTION_ADD_VIDEO")
                    put("addedVideoId", videoId)
                }
            }
        }
        checkTvWrite(response)
        invalidate()
    }

    fun removeFromPlaylist(playlistId: String, videoId: String): Result<Unit> = runCatching {
        requireSignedIn()
        val entry = runCatching {
            old.playlistSongs(playlistId).getOrNull()?.firstOrNull { it.videoId == videoId }
        }.getOrNull()
        val setVideoId = entry?.setVideoId
        val response = tvPost("browse/edit_playlist") {
            put("playlistId", playlistId.removePrefix("VL"))
            putJsonArray("actions") {
                addJsonObject {
                    if (!setVideoId.isNullOrBlank()) {
                        put("action", "ACTION_REMOVE_VIDEO")
                        put("setVideoId", setVideoId)
                        put("removedVideoId", videoId)
                    } else {
                        put("action", "ACTION_REMOVE_VIDEO_BY_VIDEO_ID")
                        put("removedVideoId", videoId)
                    }
                }
            }
        }
        checkTvWrite(response)
        invalidate()
    }

    fun renamePlaylist(playlistId: String, name: String): Result<Unit> = runCatching {
        requireSignedIn()
        val title = name.trim()
        require(title.isNotEmpty()) { "Enter a playlist name." }
        val response = tvPost("browse/edit_playlist") {
            put("playlistId", playlistId.removePrefix("VL"))
            putJsonArray("actions") {
                addJsonObject {
                    put("action", "ACTION_SET_PLAYLIST_NAME")
                    put("playlistName", title)
                }
            }
        }
        checkTvWrite(response)
        invalidate()
    }

    fun deletePlaylist(playlistId: String): Result<Unit> = runCatching {
        requireSignedIn()
        val response = tvPost("playlist/delete") {
            put("playlistId", playlistId.removePrefix("VL"))
        }
        checkTvWrite(response)
        invalidate()
    }

    fun subscribedChannels(): Result<List<Pair<String, String>>> = runCatching {
        runBlocking {
            requireSignedIn()
            val out = LinkedHashMap<String, String>()
            var continuation: String? = null
            var pages = 0
            do {
                val feed = YouTubeAccountFeeds.subscriptions(continuation).getOrThrow()
                feed.shelves.flatMap { it.channels }.forEach { channel ->
                    if (channel.channelId.isNotBlank()) out.putIfAbsent(channel.channelId, channel.title)
                }
                continuation = feed.continuation
                pages++
            } while (!continuation.isNullOrBlank() && pages < 8)
            out.map { it.key to it.value }
        }
    }

    fun subscribe(channelId: String): Result<Unit> = runCatching {
        requireSignedIn()
        val response = tvPost("subscription/subscribe") {
            putJsonArray("channelIds") { add(channelId) }
        }
        checkTvWrite(response)
    }

    fun unsubscribe(channelId: String): Result<Unit> = runCatching {
        requireSignedIn()
        val response = tvPost("subscription/unsubscribe") {
            putJsonArray("channelIds") { add(channelId) }
        }
        checkTvWrite(response)
    }

    fun saveAlbum(playlistId: String): Result<Unit> = runCatching {
        requireSignedIn()
        val response = tvPost("like/like") {
            putJsonObject("target") { put("playlistId", playlistId) }
        }
        checkTvWrite(response)
        invalidate()
    }

    fun unsaveAlbum(playlistId: String): Result<Unit> = runCatching {
        requireSignedIn()
        val response = tvPost("like/removelike") {
            putJsonObject("target") { put("playlistId", playlistId) }
        }
        checkTvWrite(response)
        invalidate()
    }

    fun reportPlay(videoId: String): Result<Unit> = Result.success(Unit)

    fun history(): Result<List<Song>> = runCatching {
        runBlocking {
            requireSignedIn()
            val out = LinkedHashMap<String, Song>()
            var json = YouTubeAccountManager.tvBrowse(browseId = "FEhistory")
            var page = YouTubeTvMusicParser.parseRootItemsPage(json)
            var pages = 0
            while (true) {
                page.items.mapNotNull { it.toSong() }
                    .filter { it.durationMillis() in 45_000L..15 * 60_000L }
                    .forEach { song -> out.putIfAbsent(song.videoId, song) }
                val token = page.continuation?.takeIf { it.isNotBlank() } ?: break
                if (++pages >= 3) break
                json = runCatching { YouTubeAccountManager.tvBrowse(continuation = token) }.getOrNull() ?: break
                page = YouTubeTvMusicParser.parseContinuationPage(json)
            }
            out.values.toList()
        }
    }
}
