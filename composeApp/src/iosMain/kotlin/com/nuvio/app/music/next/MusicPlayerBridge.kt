package com.nuvio.app.music.next

import android.content.Context
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

typealias RepeatMode = com.nuvio.app.music.RepeatMode
typealias QueueAddResult = com.nuvio.app.music.QueueAddResult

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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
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

    private fun syncSettings() {
        if (syncing) return
        syncing = true
        MusicSettings.init(context ?: musicAppContext())
        scope.launch { MusicSettings.audioQuality.collect { old.setAudioQuality(oldAudioQuality(it)) } }
        scope.launch { MusicSettings.autoplay.collect { old.setAutoplay(it) } }
        scope.launch { MusicSettings.skipSilence.collect { old.setSkipSilence(it) } }
        scope.launch { MusicSettings.playbackSpeed.collect { runCatching { old.setPlaybackSpeed(it) } } }
        scope.launch { MusicSettings.fadeSeconds.collect { old.setFadeSeconds(it) } }
        scope.launch { MusicSettings.equalizerPreset.collect { old.setEqualizerPreset(oldEqualizer(it)) } }
        scope.launch { MusicSettings.bitPerfectUsb.collect { old.setBitPerfectUsbEnabled(it) } }
        scope.launch { MusicSettings.preferAddonSources.collect { runCatching { com.nuvio.app.music.MusicSettings.setPreferAddonSources(it) } } }
        scope.launch { MusicSettings.downloadQuality.collect { runCatching { com.nuvio.app.music.MusicSettings.setDownloadQuality(oldAudioQuality(it)) } } }
        scope.launch { MusicSettings.wifiOnlyDownloads.collect { runCatching { com.nuvio.app.music.MusicSettings.setWifiOnlyDownloads(it) } } }
        scope.launch { MusicSettings.filterExplicit.collect { runCatching { com.nuvio.app.music.MusicSettings.setFilterExplicit(it) } } }
    }

    fun init(context: Context) {
        this.context = context.applicationContext
        if (!observing) {
            observing = true
            scope.launch { old.state.collect { _state.value = map(it) } }
        }
        syncSettings()
        old.init()
    }

    fun setFastProgress(enabled: Boolean) = old.setFastProgress(enabled)
    fun refreshSignalPath() = old.refreshSignalPath()
    fun forceStreamProvider(providerId: String) { forcedProvider = providerId }
    fun playQueue(songs: List<Song>, startIndex: Int = 0) = old.playQueue(songs, startIndex)
    fun toggle() = old.toggle()
    fun onBluetoothAudioConnected() = Unit
    fun pause() = old.pause()
    fun next(auto: Boolean = false) = old.next(auto)
    fun previous() = old.previous()
    fun backStartsOver(): Boolean = old.state.value.positionMs > 3_000L
    fun startOver() = old.seekTo(0L)
    fun previousSong() = old.previous()
    fun jumpTo(index: Int, startPositionMs: Long = 0L) = old.jumpTo(index, startPositionMs)
    fun selectPaused(index: Int) = old.selectPaused(index)
    fun enqueue(song: Song): QueueAddResult = old.enqueue(song)
    fun playNext(song: Song): QueueAddResult = old.enqueue(song)
    fun removeUpcoming(videoId: String): Boolean = old.removeUpcoming(videoId)
    fun moveUpcoming(from: Int, to: Int): Boolean = false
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
    fun persistNow() = old.persistNow()
    fun followAccount() = Unit
    fun markListened(videoId: String) = old.markListened(videoId)
    internal fun livePositionMs(): Long = old.state.value.positionMs
    internal fun mixItAnalysisFor(song: Song): MusicCrossmixTrackAnalysis? = null
}
