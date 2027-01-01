@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.music.next

import com.nuvio.app.music.next.compat.HideFromSwift

import android.content.Context
import com.nuvio.app.music.engine.data.model.Song
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionPortDescription
import platform.AVFAudio.currentRoute
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import com.nuvio.app.music.engine.data.model.durationMillis
import com.nuvio.app.music.engine.data.model.isSameTrackAs
import java.io.File
import com.nuvio.app.core.logging.InAppLogger
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

typealias RepeatMode = com.nuvio.app.music.RepeatMode
typealias QueueAddResult = com.nuvio.app.music.QueueAddResult

@HideFromSwift
enum class MusicTransitionPreview {
    STARTED,
    NOTHING_PLAYING,
    NO_NEXT,
    NOT_READY,
    NEEDS_PRELOAD,
    UNAVAILABLE,
    TOO_SHORT,
}

/**
 * iOS Music player facade for the new beta11 Music UI. Audio playback, stream resolution and the AVPlayer
 * pipeline stay in the existing AVPlayer engine; this facade maps its state to the new UI model and
 * forwards the new controls (transitions, equalizer and ReplayGain settings) into the shared settings.
 */
@HideFromSwift
object MusicPlayer {
    data class State(
        val song: Song? = null,
        val queue: List<Song> = emptyList(),
        val index: Int = -1,
        val isPlaying: Boolean = false,
        val isBuffering: Boolean = false,
        val playbackSource: String? = null,
        val audioCodec: String? = null,
        val audioSampleRateHz: Int? = null,
        val audioChannelCount: Int? = null,
        val audioBitrate: Int? = null,
        val audioBitDepth: Int? = null,
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val repeatMode: RepeatMode = RepeatMode.OFF,
        val shuffle: Boolean = false,
        val error: String? = null,
        val sleepTimerMinutes: Int? = null,
        val sleepTimerRemainingMs: Long? = null,
        val videoAvailable: Boolean = false,
        val videoLoading: Boolean = false,
        val videoSong: Song? = null,
    ) {
        val upNext: List<Song>
            get() = if (queue.isEmpty() || index < 0) emptyList() else queue.drop(index + 1).take(40)
    }

    private val old get() = com.nuvio.app.music.MusicPlayer
    private val handler = CoroutineExceptionHandler { _, failure ->
        InAppLogger.error("Music/PlayerBridge", "coroutine failed: ${failure.stackTraceToString().take(1200)}")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + handler)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private val _mixing = MutableStateFlow(false)
    val mixing: StateFlow<Boolean> = _mixing.asStateFlow()

    private var context: Context? = null
    private var observing = false
    private var syncing = false
    private var forcedProvider: String? = null
    private var transitionPreviewJob: Job? = null
    val isPlayingNow: Boolean get() = old.isPlayingNow

    // Listening/recents tracking runs here because the new screens read the next Music stores while audio is still
    // played by the existing AVPlayer engine.
    private var notedSongId: String? = null
    private var listenSong: Song? = null
    private var listenVideoId: String? = null
    private var listenPlayedMs = 0L
    private var listenRecorded = false
    private var lastListenTickMs = 0L
    private var queueSlot: String? = null
    private var lastQueueSaveAt = 0L
    private var lastPlayingAtMs: Long? = null
    private var bluetoothObserver: Any? = null
    private var lastRouteBluetooth = false

    private fun map(source: com.nuvio.app.music.MusicPlaybackState): State = State(
        song = source.song,
        queue = source.queue,
        index = source.index,
        isPlaying = source.isPlaying,
        isBuffering = source.isBuffering,
        playbackSource = source.playbackSource,
        audioCodec = source.audioCodec,
        audioSampleRateHz = source.audioSampleRateHz,
        audioChannelCount = source.audioChannelCount,
        audioBitrate = source.audioBitrate,
        audioBitDepth = null,
        positionMs = source.positionMs,
        durationMs = source.durationMs,
        repeatMode = source.repeatMode,
        shuffle = source.shuffle,
        error = source.error,
        sleepTimerMinutes = source.sleepTimerMinutes,
        sleepTimerRemainingMs = source.sleepTimerRemainingMs,
        videoAvailable = source.videoAvailable,
        videoLoading = source.videoLoading,
        videoSong = source.videoSong,
    )

    private fun oldAudioQuality(value: MusicAudioQuality): com.nuvio.app.music.MusicAudioQuality =
        runCatching { com.nuvio.app.music.MusicAudioQuality.valueOf(value.name) }
            .getOrDefault(com.nuvio.app.music.MusicAudioQuality.HIGH)

    private fun oldEqualizer(value: MusicEqualizerPreset): com.nuvio.app.music.MusicEqualizerPreset =
        runCatching { com.nuvio.app.music.MusicEqualizerPreset.valueOf(value.name) }
            .getOrDefault(com.nuvio.app.music.MusicEqualizerPreset.OFF)

    private fun applyOldFade() {
        val seconds = when (MusicSettings.transitionMode.value) {
            MusicTransitionMode.FADE -> MusicSettings.crossfadeSeconds.value
            MusicTransitionMode.CROSSMIX -> MusicSettings.crossmixLengthSeconds.value.takeIf { it > 0 } ?: 6
            else -> 0
        }
        runCatching { old.setFadeSeconds(seconds.coerceIn(0, 15)) }
    }

    private fun syncSettings() {
        if (syncing) return
        syncing = true
        MusicSettings.init(context ?: musicAppContext())
        scope.launch { MusicSettings.audioQuality.collect { old.setAudioQuality(oldAudioQuality(it)) } }
        scope.launch { MusicSettings.autoplay.collect { old.setAutoplay(it) } }
        scope.launch {
            MusicSettings.skipSilence.collect {
                old.setSkipSilence(it)
                runCatching { old.onSkipSilenceSettingChanged(it) }
            }
        }
        scope.launch { MusicSettings.playbackSpeed.collect { runCatching { old.setPlaybackSpeed(it) } } }
        scope.launch { MusicSettings.transitionMode.collect { applyOldFade() } }
        scope.launch { MusicSettings.crossfadeSeconds.collect { applyOldFade() } }
        scope.launch { MusicSettings.crossmixLengthSeconds.collect { applyOldFade() } }
        scope.launch { MusicSettings.equalizerPreset.collect { old.setEqualizerPreset(oldEqualizer(it)) } }
        scope.launch { MusicSettings.replayGainMode.collect { runCatching { old.refreshOutputGain() } } }
        scope.launch { MusicSettings.replayGainPreampDb.collect { runCatching { old.refreshOutputGain() } } }
        scope.launch { MusicSettings.equalizerEnabled.collect { runCatching { old.refreshOutputGain() } } }
        scope.launch { MusicSettings.equalizerPreampDb.collect { runCatching { old.refreshOutputGain() } } }
        scope.launch { MusicSettings.bitPerfectUsb.collect { old.setBitPerfectUsbEnabled(it) } }
        scope.launch { MusicSettings.preferAddonSources.collect { runCatching { com.nuvio.app.music.MusicSettings.setPreferAddonSources(it) } } }
        scope.launch { MusicSettings.downloadQuality.collect { runCatching { com.nuvio.app.music.MusicSettings.setDownloadQuality(oldAudioQuality(it)) } } }
        scope.launch { MusicSettings.wifiOnlyDownloads.collect { runCatching { com.nuvio.app.music.MusicSettings.setWifiOnlyDownloads(it) } } }
        scope.launch { MusicSettings.filterExplicit.collect { runCatching { com.nuvio.app.music.MusicSettings.setFilterExplicit(it) } } }
    }

    fun init(context: Context) {
        val app = context.applicationContext
        this.context = app
        runCatching {
            MusicSettings.init(app)
            // iOS exports into the Files-visible Documents/MusicExports folder; seed the folder gate so the
            // shared Downloads screen does not wait for an Android SAF folder picker that iOS does not have.
            if (MusicSettings.exportTreeUri.value == null) {
                MusicSettings.setExportTreeUri("Documents/MusicExports")
            }
        }
        runCatching { MusicLibrary.init(app) }
        runCatching { MusicListeningStore.init(app) }
        runCatching { MusicTasteSignals.init(app) }
        runCatching { MusicAddonRegistry.init(app) }
        runCatching { MusicModuleHost.init(app) }
        runCatching { MusicStreamResolver.init(app) }
        runCatching { MusicScrobbler.init(app) }
        runCatching { MusicDiscordPresence.start() }
        if (!observing) {
            observing = true
            scope.launch {
                old.state.collect { source ->
                    val wasPlaying = _state.value.isPlaying
                    _state.value = map(source)
                    if (source.isPlaying != wasPlaying) lastPlayingAtMs = musicCurrentTimeMillis()
                    runCatching { trackSideEffects(source) }
                    maybePersistNextQueue()
                }
            }
        }
        runCatching { installBluetoothRouteObserver() }
        runCatching { syncSettings() }
            .onFailure { InAppLogger.error("Music/PlayerBridge", "settings sync failed: ${it.message}") }
        runCatching { old.init() }
            .onFailure { InAppLogger.error("Music/PlayerBridge", "player init failed: ${it.stackTraceToString().take(1200)}") }
        runCatching {
            val slot = MusicAccountData.slot.value
            queueSlot = slot
            val restored = MusicQueueStore.restore(app)
            if (restored != null) {
                old.loadQueuePaused(
                    songs = restored.songs,
                    index = restored.index,
                    positionMs = restored.positionMs,
                    durationMs = restored.durationMs,
                    repeatMode = restored.repeatMode,
                    shuffle = restored.shuffle,
                )
            } else {
                // First run after the update: keep the queue the old build restored under this account.
                val legacy = map(old.state.value)
                if (legacy.queue.isNotEmpty() && legacy.index in legacy.queue.indices) {
                    MusicQueueStore.save(app, legacy, slot)
                }
            }
        }
    }

    private fun maybePersistNextQueue(force: Boolean = false) {
        val app = context ?: return
        val state = _state.value
        if (state.queue.isEmpty() || state.index !in state.queue.indices) return
        val now = musicElapsedRealtimeMs()
        if (!force && now - lastQueueSaveAt < 5_000L) return
        lastQueueSaveAt = now
        val slot = queueSlot ?: MusicAccountData.slot.value.also { queueSlot = it }
        runCatching { MusicQueueStore.save(app, state, slot) }
    }

    private fun trackSideEffects(source: com.nuvio.app.music.MusicPlaybackState) {
        val song = source.song
        if (song == null) {
            notedSongId = null
            listenSong = null
            listenVideoId = null
            listenPlayedMs = 0L
            listenRecorded = false
            lastListenTickMs = 0L
            return
        }
        val now = musicElapsedRealtimeMs()
        val left = listenSong
        if (left != null && listenVideoId == left.videoId && left.videoId != song.videoId && !left.isSameTrackAs(song)) {
            runCatching { MusicTasteSignals.onTrackLeft(left, listenPlayedMs, left.durationMillis()) }
        }
        if (listenVideoId != song.videoId) {
            listenSong = song
            listenVideoId = song.videoId
            listenPlayedMs = 0L
            listenRecorded = false
            lastListenTickMs = 0L
        }
        if (!source.isPlaying) {
            lastListenTickMs = 0L
            return
        }
        if (notedSongId != song.videoId) {
            notedSongId = song.videoId
            runCatching { MusicLibrary.recordPlayed(song) }
        }
        if (lastListenTickMs > 0L) {
            val heard = (now - lastListenTickMs).coerceIn(0L, 2_000L)
            if (heard > 0L) {
                listenPlayedMs += heard
                runCatching { MusicListeningStore.recordListenedTime(heard, song.videoId) }
            }
        }
        lastListenTickMs = now
        if (!listenRecorded) {
            val duration = source.durationMs.takeIf { it > 0L } ?: song.durationMillis()
            val threshold = if (duration > 0L) minOf(30_000L, duration / 2) else 30_000L
            if (listenPlayedMs >= threshold) {
                listenRecorded = true
                runCatching { MusicListeningStore.record(song) }
            }
        }
    }

    fun setFastProgress(enabled: Boolean) = old.setFastProgress(enabled)
    fun refreshSignalPath() = old.refreshSignalPath()
    fun forceStreamProvider(providerId: String) {
        forcedProvider = providerId
        val current = _state.value
        val song = current.song ?: return
        if (current.index !in current.queue.indices) return
        MusicStreamResolver.forceProvider(song.videoId, providerId)
        val positionMs = old.state.value.positionMs.coerceAtLeast(0L)
        // Reload the current queue item from the same spot through the picked source.
        old.jumpTo(current.index, positionMs)
    }
    fun playQueue(songs: List<Song>, startIndex: Int = 0) = old.playQueue(songs, startIndex)
    fun toggle() = old.toggle()
    private fun isBluetoothRoute(session: AVAudioSession): Boolean {
        for (raw in session.currentRoute.outputs) {
            val port = (raw as? AVAudioSessionPortDescription)?.portType ?: continue
            if (port == "BluetoothA2DP" || port == "BluetoothHFP" || port == "BluetoothLE" || port == "BluetoothA2DPOutput") {
                return true
            }
        }
        return false
    }

    private fun installBluetoothRouteObserver() {
        if (bluetoothObserver != null) return
        val session = AVAudioSession.sharedInstance()
        lastRouteBluetooth = isBluetoothRoute(session)
        bluetoothObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            name = "AVAudioSessionRouteChangeNotification",
            `object` = session,
            queue = NSOperationQueue.mainQueue,
        ) { _ ->
            runCatching {
                val nowBluetooth = isBluetoothRoute(session)
                val connected = nowBluetooth && !lastRouteBluetooth
                lastRouteBluetooth = nowBluetooth
                if (connected) onBluetoothAudioConnected()
            }
        }
    }

    fun onBluetoothAudioConnected() {
        val state = _state.value
        val wanted = shouldResumeOnBluetooth(
            enabled = MusicSettings.resumeOnBluetooth.value,
            lastPlayingAtMs = lastPlayingAtMs,
            nowMs = musicCurrentTimeMillis(),
            currentlyPlaying = old.isPlayingNow,
            hasQueue = state.queue.isNotEmpty(),
        )
        if (wanted) toggle()
    }
    fun pause() = old.pause()
    fun next(auto: Boolean = false) = old.next(auto)
    fun previous() = old.previous()
    fun backStartsOver(): Boolean = old.state.value.positionMs > 3_000L
    fun startOver() = old.seekTo(0L)
    fun previousSong() = old.previous()
    fun jumpTo(index: Int, startPositionMs: Long = 0L) = old.jumpTo(index, startPositionMs)
    fun selectPaused(index: Int) = old.selectPaused(index)
    fun enqueue(song: Song): QueueAddResult = old.enqueue(song)
    fun playNext(song: Song): QueueAddResult = old.playNext(song)
    fun removeUpcoming(videoId: String): Boolean = old.removeUpcoming(videoId)
    fun moveUpcoming(from: Int, to: Int): Boolean = old.moveUpcoming(from, to)
    fun clearUpcoming() = old.clearUpcoming()
    fun seekTo(positionMs: Long) = old.seekTo(positionMs)
    fun setRepeatMode(mode: RepeatMode) = old.setRepeatMode(mode)
    fun cycleRepeat() = old.cycleRepeat()
    fun setShuffle(enabled: Boolean) = old.setShuffle(enabled)
    fun setAudioQuality(quality: MusicAudioQuality) {
        MusicSettings.setAudioQuality(quality)
        old.setAudioQuality(oldAudioQuality(quality))
    }
    fun setBitPerfectUsbEnabled(enabled: Boolean) {
        MusicSettings.setBitPerfectUsb(enabled)
        old.setBitPerfectUsbEnabled(enabled)
    }
    fun setAutoplay(enabled: Boolean) {
        MusicSettings.setAutoplay(enabled)
        old.setAutoplay(enabled)
    }
    fun setSkipSilence(enabled: Boolean) {
        MusicSettings.setSkipSilence(enabled)
        old.setSkipSilence(enabled)
    }
    internal fun setSpeedSound(sound: MusicSpeedSound) {
        MusicSettings.setSpeedSound(sound)
        runCatching { old.setPlaybackSpeed(sound.speed) }
    }
    fun setFadeSeconds(seconds: Int) {
        MusicSettings.setFadeSeconds(seconds)
        old.setFadeSeconds(seconds)
    }
    fun setCrossfadeSeconds(seconds: Int) {
        MusicSettings.setCrossfadeSeconds(seconds)
        old.setFadeSeconds(seconds)
    }
    fun setTransitionMode(mode: MusicTransitionMode) {
        MusicSettings.setTransitionMode(mode)
        old.setFadeSeconds(if (mode == MusicTransitionMode.FADE) MusicSettings.crossfadeSeconds.value else 0)
    }
    fun setCrossmixLengthSeconds(seconds: Int) = MusicSettings.setCrossmixLengthSeconds(seconds)
    fun setCrossmixMatchBeat(enabled: Boolean) = MusicSettings.setCrossmixMatchBeat(enabled)
    fun setCrossmixCloseOnly(enabled: Boolean) = MusicSettings.setCrossmixCloseOnly(enabled)
    fun setFadeOnTransport(enabled: Boolean) = MusicSettings.setFadeOnTransport(enabled)
    fun setEqualizerEnabled(enabled: Boolean) = MusicSettings.setEqualizerEnabled(enabled)
    fun setEqualizerPreampDb(db: Int) = MusicSettings.setEqualizerPreampDb(db)
    fun previewTransition(): MusicTransitionPreview {
        val current = _state.value
        if (current.song == null) return MusicTransitionPreview.NOTHING_PLAYING
        if (current.index !in current.queue.indices || current.index >= current.queue.lastIndex) return MusicTransitionPreview.NO_NEXT
        if (!MusicSettings.preloadNext.value) return MusicTransitionPreview.NEEDS_PRELOAD
        return MusicTransitionPreview.NOT_READY
    }
    fun setReplayGainMode(mode: MusicReplayGainMode) = MusicSettings.setReplayGainMode(mode)
    fun setReplayGainPreampDb(db: Int) = MusicSettings.setReplayGainPreampDb(db)
    fun setPreloadNext(enabled: Boolean) = MusicSettings.setPreloadNext(enabled)
    fun setCrossmixEnabled(enabled: Boolean) = MusicSettings.setCrossmixEnabled(enabled)
    fun setCrossmixStyle(style: MusicCrossmixStyle) = MusicSettings.setCrossmixStyle(style)
    fun setEqualizerPreset(preset: MusicEqualizerPreset) {
        MusicSettings.setEqualizerPreset(preset)
        old.setEqualizerPreset(oldEqualizer(preset))
    }
    fun setSleepTimer(minutes: Int?) = old.setSleepTimer(minutes)
    fun startRadio(seed: Song, fallbackToLibrary: Boolean = false) = old.startRadio(seed)
    fun prepareVideoForCurrentTrack() = old.prepareVideoForCurrentTrack()
    fun videoStartPositionMs(): Long = old.videoStartPositionMs()
    fun videoPositionNowMs(videoId: String): Long = old.audioPositionForVideo(videoId, old.videoStartPositionMs())
    fun audioPositionForVideo(videoId: String, videoPositionMs: Long): Long = old.audioPositionForVideo(videoId, videoPositionMs)
    fun stop() = old.stop()
    fun release() = old.release()
    fun persistNow() {
        old.persistNow()
        maybePersistNextQueue(force = true)
    }
    fun followAccount() {
        val app = context ?: musicAppContext()
        val slot = MusicAccountData.slot.value
        val previous = queueSlot ?: slot
        if (previous == slot) {
            queueSlot = slot
            return
        }
        maybePersistNextQueue(force = true)
        old.stop()
        queueSlot = slot
        lastQueueSaveAt = 0L
        val restored = runCatching { MusicQueueStore.restore(app) }.getOrNull() ?: return
        old.loadQueuePaused(
            songs = restored.songs,
            index = restored.index,
            positionMs = restored.positionMs,
            durationMs = restored.durationMs,
            repeatMode = restored.repeatMode,
            shuffle = restored.shuffle,
        )
    }
    fun markListened(videoId: String) {
        old.markListened(videoId)
        listenVideoId = videoId
        listenPlayedMs = 0L
        listenRecorded = true
        lastListenTickMs = 0L
        notedSongId = videoId
    }
    internal fun livePositionMs(): Long = old.state.value.positionMs

    private var crossmixStore: MusicCrossmixStore? = null
    private val crossmixJobs = HashMap<String, Job>()

    internal fun mixItAnalysisFor(song: Song): MusicCrossmixTrackAnalysis? {
        val app = context ?: musicAppContext()
        val store = crossmixStore ?: MusicCrossmixStore(File(app.cacheDir, "crossmix-analysis")).also { crossmixStore = it }
        store.inMemory(song.videoId)?.let { return it }
        if (song.localUri == null && song.localPath == null && !MusicSettings.crossmixEnabled.value && !MusicMixItStore.involves(song.videoId)) {
            return null
        }
        synchronized(crossmixJobs) {
            crossmixJobs.values.removeAll { !it.isActive }
            if (crossmixJobs[song.videoId]?.isActive == true) return null
            crossmixJobs[song.videoId] = scope.launch(Dispatchers.IO) {
                val local = song.localUri?.takeIf { it.isNotBlank() }
                    ?: song.localPath?.takeIf { it.isNotBlank() }?.let { "file://$it" }
                val uri: android.net.Uri
                val headers: Map<String, String>
                if (local != null) {
                    uri = android.net.Uri.parse(local)
                    headers = emptyMap()
                } else {
                    val stream = runCatching { MusicStreamResolver.resolve(song.videoId, withVideo = false) }.getOrNull()
                        ?: return@launch
                    uri = android.net.Uri.parse(stream.url)
                    headers = stream.headers
                }
                runCatching { store.analyze(song.videoId, app, uri, headers) }
            }
        }
        return null
    }
}
