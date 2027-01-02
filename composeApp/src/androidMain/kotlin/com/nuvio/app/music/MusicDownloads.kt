package com.nuvio.app.music

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadHelper
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.artworkAt
import com.nuvio.app.features.player.PlayerPlaybackNetworking
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Where one downloaded track is in the media3 download state machine. */
enum class MusicDownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETE,
    FAILED
}

data class MusicDownloadItem(
    val song: Song,
    val status: MusicDownloadStatus,
    val progress: Float,
    val bytes: Long,
    val totalBytes: Long,
    val failureReason: Int = 0,
    /** The formats it is a file in, and where. Empty while only this app can read it. */
    val savedAs: List<String> = emptyList(),
    val place: String? = null,
) {
    val videoId: String get() = song.videoId
}

data class MusicDownloadsState(
    val items: List<MusicDownloadItem> = emptyList(),
    val starting: Map<String, Song> = emptyMap(),
    val paused: Boolean = false,
    val waitingForWifi: Boolean = false,
    val error: String? = null
) {
    val completed: List<MusicDownloadItem>
        get() = items.filter { it.status == MusicDownloadStatus.COMPLETE }
    val active: List<MusicDownloadItem>
        get() = items.filter {
            it.status == MusicDownloadStatus.DOWNLOADING ||
                it.status == MusicDownloadStatus.QUEUED ||
                it.status == MusicDownloadStatus.PAUSED
        }
    val failed: List<MusicDownloadItem>
        get() = items.filter { it.status == MusicDownloadStatus.FAILED }
    val busy: Boolean get() = active.isNotEmpty() || starting.isNotEmpty()
    val totalBytes: Long get() = completed.sumOf { it.totalBytes }

    fun entry(videoId: String): MusicDownloadItem? =
        items.firstOrNull { it.videoId == videoId }
}

/**
 * Offline downloads for the Music section.
 *
 * Media3 owns the download protocol and the cache; this object owns the bit the UI needs:
 * resolving a Music track to a downloadable stream, keeping the download metadata keyed by
 * video id, and handing playback the downloaded copy when one exists.
 */
@UnstableApi
object MusicDownloads {
    private const val CHANNEL_ID = "music_downloads"
    private const val QUEUE_KEY = "queue"
    private const val READY_AHEAD = 10

    /** How long a deleted song can be brought back. */
    internal const val UNDO_MS = 5_000L
    private const val CACHE_FOLDER = "NuvioDownloads"
    private const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13; Android TV) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val preparingJobs = ConcurrentHashMap<String, Job>()
    private val prefetchedArtwork = ConcurrentHashMap.newKeySet<String>()

    private val _state = MutableStateFlow(MusicDownloadsState())
    val state: StateFlow<MusicDownloadsState> = _state.asStateFlow()

    private var appContext: Context? = null
    private var cache: SimpleCache? = null
    private var database: StandaloneDatabaseProvider? = null
    private var manager: DownloadManager? = null
    private var initialized = false

    /** What was asked for and isn't in the download manager yet. Saved, so it goes on after the app was closed. */
    private val queueLock = Any()
    private var queue = MusicDownloadQueue()
    private var queueSave: Job? = null

    /** Songs deleted a moment ago: really gone when the time to undo is over. */
    private val _leaving = MutableStateFlow<Set<String>>(emptySet())
    val leaving: StateFlow<Set<String>> = _leaving.asStateFlow()
    private var leaveJob: Job? = null

    /** One stream lookup and manifest preparation at a time; a playlist can queue 100. */
    private val prepareMutex = Mutex()

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        val app = context.applicationContext
        appContext = app
        MusicSettings.init(app)

        val root = app.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
            ?: File(app.filesDir, "Music")
        val dir = File(root, CACHE_FOLDER).apply { mkdirs() }
        // Downloads stay until they are removed; streamed songs have a store of their own with a size limit.
        val simpleCache = SimpleCache(dir, NoOpCacheEvictor())
        val db = StandaloneDatabaseProvider(app)
        MusicSongCache.open(app, db, MusicSettings.songCacheMb.value * 1024L * 1024L, downloadUpstreamFactory())
        val downloadManager = DownloadManager(
            app,
            db,
            simpleCache,
            downloadUpstreamFactory(),
            Executors.newFixedThreadPool(2)
        )
        downloadManager.maxParallelDownloads = 1
        downloadManager.minRetryCount = 3
        downloadManager.addListener(listener)

        cache = simpleCache
        database = db
        manager = downloadManager
        initialized = true
        updateRequirements()
        MusicSongFiles.init(app)
        scope.launch { MusicSongFiles.state.map { it.files }.distinctUntilChanged().collect { refresh() } }
        scope.launch {
            val saved = MusicDownloadQueue.read(queuePrefs(app).getString(QUEUE_KEY, null))
            // Songs asked for while this was read stay in.
            changeQueue { now -> MusicDownloadQueue(saved.waiting + now.waiting, saved.failed - now.waiting.keys + now.failed) }
            refresh()
            // Songs that were still waiting when the app was closed.
            start(saved.waiting.values.toList())
        }

        scope.launch {
            // once: streams from before they had their own store
            val marks = app.getSharedPreferences("music_song_cache", Context.MODE_PRIVATE)
            if (!marks.getBoolean("moved", false) &&
                MusicSongCache.clearOldStreams(simpleCache, downloads().map { it.request })
            ) {
                marks.edit().putBoolean("moved", true).apply()
            }
        }
        scope.launch {
            MusicSettings.wifiOnlyDownloads.collect {
                updateRequirements()
                refresh()
            }
        }
    }

    fun cacheDataSourceFactory(upstream: DataSource.Factory): DataSource.Factory {
        val store = cache ?: error("MusicDownloads.init() has not been called")
        return MusicSongCache.playerSource(store, upstream)
    }

    /** The store of downloads. Null until [init] has run. */
    internal fun cacheStore(): SimpleCache? = cache

    internal fun downloadManager(context: Context): DownloadManager {
        init(context)
        return manager ?: error("MusicDownloads.init() failed")
    }

    private fun queuePrefs(context: Context) = context.getSharedPreferences("music_download_queue", Context.MODE_PRIVATE)

    private fun changeQueue(change: (MusicDownloadQueue) -> MusicDownloadQueue) {
        synchronized(queueLock) {
            val next = change(queue)
            if (next == queue) return
            queue = next
            // Once for a whole album, not once per song.
            queueSave?.cancel()
            queueSave = scope.launch {
                delay(300)
                val text = synchronized(queueLock) { queue.write() }
                appContext?.let { queuePrefs(it).edit().putString(QUEUE_KEY, text).commit() }
            }
        }
    }

    fun download(song: Song) = downloadAll(listOf(song))

    /** Downloads [songs] one after the other. Songs that are here already, or on their way, are left as they are. */
    fun downloadAll(songs: List<Song>) {
        if (appContext == null) return
        val asked = songs.filter { it.videoId.isNotBlank() }.distinctBy { it.videoId }
        if (asked.isEmpty()) return
        keep(asked.map { it.videoId })
        scope.launch { start(asked) }
    }

    /** Reads the download list, so not on the main thread. */
    private fun start(songs: List<Song>) {
        val index = manager?.downloadIndex
        val fresh = songs.filter { song ->
            if (MusicSongFiles.fileOf(song.videoId) != null) {
                changeQueue { it.drop(listOf(song.videoId)) }
                return@filter false
            }
            val known = runCatching { index?.getDownload(song.videoId) }.getOrNull()
            // One that failed before is started over.
            if (known?.state == Download.STATE_FAILED) manager?.let { m -> onMain { m.removeDownload(song.videoId) } }
            val wanted = known == null || known.state == Download.STATE_FAILED || known.state == Download.STATE_REMOVING
            if (!wanted) changeQueue { it.drop(listOf(song.videoId)) }
            wanted && !preparingJobs.containsKey(song.videoId)
        }
        if (fresh.isEmpty()) { refresh(); return }
        changeQueue { it.wait(fresh) }
        _state.update { it.copy(starting = it.starting + fresh.associateBy { s -> s.videoId }, error = null) }
        fresh.forEach(::prepare)
        refresh()
    }

    @Volatile private var pausedByUser = false

    private fun online(): Boolean = runCatching {
        val network = appContext?.getSystemService(ConnectivityManager::class.java) ?: return true
        network.getNetworkCapabilities(network.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }.getOrDefault(true)

    /** The download manager belongs to the main thread. */
    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else Handler(Looper.getMainLooper()).post(block)
    }

    private fun prepare(song: Song) {
        val id = song.videoId

        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val request = prepareMutex.withLock {
                    // A stream's address runs out after some hours, so only the next few songs get theirs. Without a
                    // connection the rest waits instead of failing one by one.
                    while (_state.value.active.size >= READY_AHEAD || !online()) delay(1_500)
                    prefetchArtwork(song)
                    val stream = withContext(Dispatchers.IO) {
                        MusicStreamResolver.resolve(song.videoId)
                    }
                    withContext(Dispatchers.Main.immediate) {
                        val app = appContext ?: error("Downloads haven't been initialized")
                        val item = MediaItem.Builder()
                            .setUri(stream.url)
                            .setMediaId(song.videoId)
                            .setMimeType(stream.mimeType)
                            .setMediaMetadata(
                                MediaMetadata.Builder()
                                    .setTitle(song.title)
                                    .setArtist(song.artist)
                                    .setAlbumTitle(song.albumName)
                                    .setArtworkUri(song.thumbnailUrl?.let(Uri::parse))
                                    .build()
                            )
                            .build()
                        val params = TrackSelectionParameters.Builder()
                            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                            .setMaxAudioBitrate(
                                MusicSettings.downloadQuality.value.maxKbps * 1000
                            )
                            .apply {
                                // Other music apps read AAC and FLAC as they are; anything else would have to be converted.
                                // YouTube's AAC is 128 kbps, so below that a lower quality is better off without this.
                                if (MusicSettings.downloadQuality.value.maxKbps >= 130) {
                                    setPreferredAudioMimeTypes(MimeTypes.AUDIO_FLAC, MimeTypes.AUDIO_AAC)
                                }
                            }
                            .build()
                        val helper = DownloadHelper.forMediaItem(
                            item,
                            params,
                            DefaultRenderersFactory(app),
                            downloadUpstreamFactory()
                        )
                        try {
                            awaitPrepared(helper)
                            helper.getDownloadRequest(song.videoId, song.toDownloadData())
                        } finally {
                            helper.release()
                        }
                    }
                }
                appContext?.let {
                    try {
                        DownloadService.sendAddDownload(
                            it,
                            MusicDownloadService::class.java,
                            request,
                            true
                        )
                    } catch (background: IllegalStateException) {
                        // Android doesn't let an app start this from the background: it downloads without the notification.
                        onMain {
                            manager?.addDownload(request)
                            if (!pausedByUser) manager?.resumeDownloads()
                        }
                    }
                }
                changeQueue { it.drop(listOf(id)) }
                refresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // It stays on the list, to be tried again.
                changeQueue { it.fail(song) }
            } finally {
                preparingJobs.remove(id)
                _state.update { it.copy(starting = it.starting - id) }
                refresh()
            }
        }
        if (preparingJobs.putIfAbsent(id, job) != null) { job.cancel(); return }
        job.start()
    }

    fun cancel(videoId: String) {
        changeQueue { it.drop(listOf(videoId)) }
        preparingJobs.remove(videoId)?.cancel()
        manager?.removeDownload(videoId)
        _state.update { it.copy(starting = it.starting - videoId) }
        refresh()
    }

    /** Deletes a download: what this app stored and the files made of it. */
    fun remove(videoId: String) {
        cancel(videoId)
        MusicSongFiles.delete(videoId)
    }

    /** A finished download that is still in this app's own store. */
    internal fun storedSong(videoId: String): Song? =
        completedRequest(videoId)?.let { songFromDownloadData(it.data) ?: Song(videoId, videoId, "", null) }

    internal fun inPlayer(videoId: String): Boolean =
        MusicPlayer.state.value.let { now -> now.song?.videoId == videoId || now.queue.any { it.videoId == videoId } }

    /** The stored copy goes once the song is a file, but not under the player: then at the next start of the app. */
    internal fun dropStored(videoId: String) {
        if (completedRequest(videoId) != null) onMain { if (!inPlayer(videoId)) manager?.removeDownload(videoId) }
    }

    /** Deletes these songs in a few seconds, unless [undoRemove] is called first. */
    fun removeSoon(ids: Collection<String>) {
        finishRemoving()
        if (ids.isEmpty()) return
        _leaving.value = ids.toSet()
        leaveJob = scope.launch(Dispatchers.Main) {
            delay(UNDO_MS)
            finishRemoving()
        }
    }

    fun undoRemove() {
        leaveJob?.cancel()
        _leaving.value = emptySet()
    }

    private fun finishRemoving() {
        leaveJob?.cancel()
        val ids = _leaving.value
        ids.forEach(::remove)
        _leaving.value = emptySet()
    }

    /** A song that is asked for again isn't deleted after all. */
    private fun keep(ids: Collection<String>) {
        _leaving.update { it - ids.toSet() }
    }

    fun retry(item: MusicDownloadItem) = download(item.song)

    fun pauseAll() {
        pausedByUser = true
        manager?.pauseDownloads()
        refresh()
    }

    fun resumeAll() {
        pausedByUser = false
        manager?.resumeDownloads()
        refresh()
    }

    fun downloadedSong(videoId: String): Song? =
        _state.value.completed.firstOrNull { it.videoId == videoId }?.song

    /**
     * The player's copy of a downloaded track. The stored request keeps the original URI,
     * which is also the cache key, so both the manifest and every segment resolve from the
     * offline cache even after the process restarts.
     */
    fun downloadedMediaItem(song: Song): MediaItem? {
        MusicSongFiles.fileOf(song.videoId)?.let { file ->
            return MediaItem.Builder()
                .setUri(file.uri)
                .setMediaId(song.videoId)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(song.title)
                        .setArtist(song.artist)
                        .setAlbumTitle(song.albumName)
                        .setArtworkUri(song.thumbnailUrl?.let(Uri::parse))
                        .build()
                )
                .build()
        }
        val download = manager?.downloadIndex?.getDownload(song.videoId) ?: return null
        if (download.state != Download.STATE_COMPLETED) return null
        return download.request.toMediaItem(
            MediaItem.Builder()
                .setMediaId(song.videoId)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(song.title)
                        .setArtist(song.artist)
                        .setAlbumTitle(song.albumName)
                        .setArtworkUri(song.thumbnailUrl?.let(Uri::parse))
                        .build()
                )
        )
    }

    fun isDownloaded(videoId: String): Boolean =
        MusicSongFiles.fileOf(videoId) != null ||
            manager?.downloadIndex?.getDownload(videoId)?.state == Download.STATE_COMPLETED

    /**
     * A data source that answers from the download cache first and only reaches the network for
     * bytes the cache never stored. Export uses it so a completed download exports from what is
     * already on disk, without depending on a stream URL still being valid.
     */
    internal fun cacheBackedDataSource(): DataSource? {
        val store = cache ?: return null
        return CacheDataSource.Factory()
            .setCache(store)
            .setUpstreamDataSourceFactory(downloadUpstreamFactory())
            .setCacheWriteDataSinkFactory(null)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()
    }

    /** The headers the download used, so a cache miss still presents the same client. */
    internal fun exportHeaders(): Map<String, String> = emptyMap()

    private fun updateRequirements() {
        val m = manager ?: return
        m.setRequirements(
            if (MusicSettings.wifiOnlyDownloads.value) {
                Requirements(Requirements.NETWORK_UNMETERED)
            } else {
                Requirements(Requirements.NETWORK)
            }
        )
    }

    private fun refresh() {
        scope.launch {
            val m = manager ?: return@launch
            val stored = downloads().filter { it.state != Download.STATE_REMOVING }
            val files = MusicSongFiles.state.value.files.groupBy { it.videoId }
            val known = stored.mapTo(HashSet()) { it.request.id } + files.keys
            val notFound = synchronized(queueLock) { queue.failed.values.toList() }
                .filter { it.videoId !in known && !preparingJobs.containsKey(it.videoId) }
                .map { MusicDownloadItem(it, MusicDownloadStatus.FAILED, 0f, 0L, 0L) }
            val saved = files.values.map { copies ->
                val first = copies.first()
                MusicDownloadItem(
                    song = first.song,
                    status = MusicDownloadStatus.COMPLETE,
                    progress = 1f,
                    bytes = copies.sumOf { it.bytes },
                    totalBytes = copies.sumOf { it.bytes },
                    savedAs = copies.map { it.extension },
                    place = first.place,
                )
            }
            val items = stored.filter { it.request.id !in files }
                .mapNotNull { download ->
                    val song = songFromDownloadData(download.request.data)
                        ?: Song(
                            videoId = download.request.id,
                            title = download.request.id,
                            artist = "",
                            thumbnailUrl = null
                        )
                    MusicDownloadItem(
                        song = song,
                        status = download.status(),
                        progress = (download.percentDownloaded / 100f).coerceIn(0f, 1f),
                        bytes = download.bytesDownloaded,
                        totalBytes = download.contentLength.coerceAtLeast(0L),
                        failureReason = download.failureReason
                    )
                }
                .plus(saved)
                .plus(notFound)
                .sortedWith(
                    compareBy<MusicDownloadItem> {
                        when (it.status) {
                            MusicDownloadStatus.DOWNLOADING -> 0
                            MusicDownloadStatus.QUEUED -> 1
                            MusicDownloadStatus.PAUSED -> 2
                            MusicDownloadStatus.FAILED -> 3
                            MusicDownloadStatus.COMPLETE -> 4
                        }
                    }.thenBy { it.song.title.lowercase() }
                )
            _state.update {
                it.copy(
                    items = items,
                    paused = m.downloadsPaused,
                    waitingForWifi = m.isWaitingForRequirements
                )
            }
            // Coil's disk cache normally holds the thumbnails already; make sure the
            // high-resolution cover used by Now Playing is there too before the network goes.
            items.filter { it.status == MusicDownloadStatus.COMPLETE }.forEach { item ->
                if (prefetchedArtwork.add(item.videoId)) prefetchArtwork(item.song)
            }
        }
    }

    private fun downloads(): List<Download> {
        val index = manager?.downloadIndex ?: return emptyList()
        val result = mutableListOf<Download>()
        runCatching {
            index.getDownloads().use { cursor ->
                while (cursor.moveToNext()) result += cursor.download
            }
        }
        return result
    }

    private fun downloadUpstreamFactory(): DataSource.Factory =
        OkHttpDataSource.Factory(PlayerPlaybackNetworking.createHttpClient())
            .setUserAgent(DEFAULT_USER_AGENT)

    /**
     * The network stack export uses. It is the same client and user agent the download itself
     * went through: googlevideo ties a stream URL to the client that asked for it, so fetching
     * with anything else answers 403.
     */
    internal fun exportDataSource(): DataSource = downloadUpstreamFactory().createDataSource()

    /**
     * The request of a completed download, if there is one. It carries the URL the download used
     * and its cache key, which is the only way to read those bytes back: every stream lookup
     * returns a freshly signed URL, so the cache never matches a URL resolved at export time.
     */
    /** Bytes the download stored for [videoId]; 0 when it is unknown. */
    internal fun downloadedBytes(videoId: String): Long =
        manager?.downloadIndex?.getDownload(videoId)?.bytesDownloaded ?: 0L

    internal fun completedRequest(videoId: String): DownloadRequest? {
        val context = appContext ?: return null
        init(context)
        val download = manager?.downloadIndex?.getDownload(videoId) ?: return null
        return download.request.takeIf { download.state == Download.STATE_COMPLETED }
    }

    /**
     * A data source factory over the download cache. Export reads the track through this: the
     * bytes were stored by the download, so nothing has to be fetched again (a re-resolved URL is
     * answered with 403 even though the download itself succeeded).
     */
    internal fun exportCacheFactory(
        listener: CacheDataSource.EventListener? = null,
    ): DataSource.Factory? {
        val store = cache ?: return null
        val factory = CacheDataSource.Factory()
            .setCache(store)
            .setUpstreamDataSourceFactory(downloadUpstreamFactory())
        return if (listener != null) factory.setEventListener(listener) else factory
    }

    /** How many bytes the cache holds under [key]; 0 means the key does not match the download. */
    internal fun cachedBytes(key: String): Long =
        runCatching { cache?.getCachedBytes(key, 0, Long.MAX_VALUE) ?: 0L }.getOrDefault(0L)

    /** Fills Coil's disk cache with the covers the offline downloads screens ask for. */
    private fun prefetchArtwork(song: Song) {
        val app = appContext ?: return
        // Data saver on mobile data skips big artwork fetches.
        if (!MusicDataSaver.allowsArtworkPrefetch()) return
        val loader = SingletonImageLoader.get(app)
        listOf(480, 1200).forEach { px ->
            val url = song.thumbnailUrl?.artworkAt(px) ?: return@forEach
            runCatching {
                loader.enqueue(
                    ImageRequest.Builder(app)
                        .data(url)
                        .build()
                )
            }
        }
    }

    private suspend fun awaitPrepared(helper: DownloadHelper) {
        suspendCancellableCoroutine { continuation ->
            Handler(Looper.getMainLooper()).post {
                if (!continuation.isActive) return@post
                runCatching {
                    helper.prepare(
                        object : DownloadHelper.Callback {
                            override fun onPrepared(helper: DownloadHelper, periodCount: Boolean) {
                                if (continuation.isActive) continuation.resume(Unit)
                            }

                            override fun onPrepareError(
                                helper: DownloadHelper,
                                error: java.io.IOException
                            ) {
                                if (continuation.isActive) {
                                    continuation.resumeWithException(error)
                                }
                            }
                        }
                    )
                }.onFailure {
                    if (continuation.isActive) continuation.resumeWithException(it)
                }
            }
        }
    }

    private fun Download.status(): MusicDownloadStatus = when (state) {
        Download.STATE_COMPLETED -> MusicDownloadStatus.COMPLETE
        Download.STATE_FAILED -> MusicDownloadStatus.FAILED
        Download.STATE_STOPPED -> MusicDownloadStatus.PAUSED
        Download.STATE_DOWNLOADING, Download.STATE_RESTARTING -> MusicDownloadStatus.DOWNLOADING
        else -> MusicDownloadStatus.QUEUED
    }

    private val listener = object : DownloadManager.Listener {
        override fun onDownloadChanged(
            downloadManager: DownloadManager,
            download: Download,
            finalException: Exception?
        ) {
            if (download.state == Download.STATE_COMPLETED && MusicSongFiles.hasPlace()) {
                MusicSongFiles.want(listOf(download.request.id))
            }
            refresh()
        }

        override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
            refresh()
        }

        override fun onDownloadsPausedChanged(
            downloadManager: DownloadManager,
            downloadsPaused: Boolean
        ) {
            refresh()
        }

        override fun onWaitingForRequirementsChanged(
            downloadManager: DownloadManager,
            waitingForRequirements: Boolean
        ) {
            refresh()
        }

        override fun onIdle(downloadManager: DownloadManager) {
            refresh()
        }
    }

    private fun Song.toDownloadData(): ByteArray =
        MusicDownloadQueue.songToJson(this).toString().toByteArray(Charsets.UTF_8)

    private fun songFromDownloadData(data: ByteArray?): Song? = runCatching {
        MusicDownloadQueue.songFromJson(JSONObject(String(data ?: return null, Charsets.UTF_8)))
    }.getOrNull()
}
