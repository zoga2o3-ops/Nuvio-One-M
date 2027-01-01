package com.nuvio.app.music

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.core.youtube.YtPlayerClient
import com.nuvio.app.core.youtube.YtStreamFormat
import com.nuvio.app.features.player.PlaybackSpeedRange
import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.durationMillis
import com.nuvio.app.music.engine.data.musicIoDispatcher
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.setActive
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.rate
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.AVFoundation.volume
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.NSURL
import kotlin.math.min
import kotlin.time.TimeSource
import com.nuvio.app.music.next.resolvedMimeType

/**
 * The Music section's iOS player: one AVPlayer fed by the shared queue.
 *
 * Stream URLs come from the shared YouTube player client ([YtPlayerClient]) for YouTube rows,
 * from the track's own `localUri` for WebDAV/Navidrome/local files, and from the music addon
 * registry when the user prefers a matching addon recording. State, queue and persistence follow
 * the Android player so the shared Music screens behave the same on both platforms.
 */
@OptIn(ExperimentalForeignApi::class)
object MusicPlayer {
    private const val TAG = "MusicPlayerIos"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow(MusicPlaybackState())
    val state: StateFlow<MusicPlaybackState> = _state.asStateFlow()

    private var avPlayer: AVPlayer? = null
    private var currentItem: AVPlayerItem? = null
    private var currentStream: ResolvedIosStream? = null
    private var currentHeaders: Map<String, String> = emptyMap()
    private var currentReplayGain: com.nuvio.app.music.next.ReplayGainReading? = null
    private var silenceSkipSong: String? = null
    private var silenceSkipEnd = -1L
    private var silenceSkipAt = 0L
    /** Whether the listener wants audio playing (play() was requested, not paused). */
    private var wantsPlaying = false
    private var activeSourceBypassesQualityCeiling = false

    private var resolutionJob: Job? = null
    private var prefetchJob: Job? = null
    private var videoJob: Job? = null
    private var tickerJob: Job? = null
    private var fadeJob: Job? = null
    private var fadeOutStarted = false
    private var fastProgress = false
    private var sleepTimerEndsAt: Long? = null
    private var originalQueue: List<Song> = emptyList()
    private var resolvedVideoSong: Song? = null
    private var videoPreparedFor: String? = null
    private var resumeVideoId: String? = null
    private var resumePositionMs: Long = 0L
    private var startPaused = false
    private var reloadingCurrent = false
    private var endedSignaledFor: String? = null
    private var retriedFor: String? = null
    private var listenVideoId: String? = null
    private var listenPlayedMs = 0L
    private var listenRecorded = false
    private var lastListenTickMs = 0L
    private var lastPersistMs = 0L
    private val processStart = TimeSource.Monotonic.markNow()

    private fun monotonicNowMs(): Long = processStart.elapsedNow().inWholeMilliseconds

    val isPlayingNow: Boolean
        get() = (avPlayer?.rate ?: 0f) > 0f

    fun setFastProgress(enabled: Boolean) {
        fastProgress = enabled
    }

    fun refreshSignalPath() {
        val stream = currentStream ?: return
        _state.update {
            it.copy(
                audioCodec = stream.codec,
                audioSampleRateHz = stream.sampleRate,
                audioChannelCount = stream.channels,
                audioBitrate = stream.bitrate,
            )
        }
    }

    fun init() {
        if (avPlayer != null) return
        MusicLibrary.init()
        MusicListeningStore.init()
        MusicSettings.init()
        MusicDownloads.init()
        MusicScrobbler.init()
        MusicWebDav.init()
        MusicNavidrome.init()
        MusicNavidromeSync.init()
        avPlayer = AVPlayer()
        configureAudioSession()
        restoreQueue()
        ensureTicker()
        installNowPlaying()
    }

    private fun configureAudioSession() {
        runCatching {
            val session = AVAudioSession.sharedInstance()
            session.setCategory(AVAudioSessionCategoryPlayback, null)
            session.setActive(true, null)
        }.onFailure { InAppLogger.warn(TAG, "audio session setup failed: ${it.message}") }
    }

    /** Lock-screen / Control Center metadata and remote commands, installed once per process. */
    private fun installNowPlaying() {
        IosMusicNowPlaying.install(
            scope = scope,
            state = _state,
            onPlay = {
                val current = _state.value
                if (!current.isPlaying && !current.isBuffering && !isPlayingNow) toggle()
            },
            onPause = { pause() },
            onTogglePlayPause = { toggle() },
            onNext = { next() },
            onPrevious = { previous() },
            onSeekToMs = { positionMs -> seekTo(positionMs) },
            playbackRate = { MusicSettings.playbackSpeed.value },
        )
    }

    // ---- queue and transport ----

    fun playQueue(songs: List<Song>, startIndex: Int = 0) {
        ensureInitialized()
        MusicSettings.init()
        val withIds = songs.filter { it.videoId.isNotBlank() }
        val notDisliked = withIds.filterNot { it.isDisliked() }
        val playable = filterExplicit(notDisliked)
        if (playable.isEmpty()) {
            _state.update {
                it.copy(
                    error = when {
                        withIds.isEmpty() -> it.error
                        notDisliked.isNotEmpty() ->
                            "Nothing to play: every song here is marked explicit."
                        else -> "Nothing to play: every song here is disliked."
                    }
                )
            }
            return
        }
        val startSong = songs.getOrNull(startIndex)
        resumeVideoId = null
        resumePositionMs = 0L
        retriedFor = null
        endedSignaledFor = null
        originalQueue = playable
        val pickedAt = startSong?.let { s -> playable.indexOfFirst { it.videoId == s.videoId } } ?: -1
        val safeStart = if (pickedAt >= 0) pickedAt
            else if (startSong?.let { it.isDisliked() || it.isHiddenAsExplicit() } == true) 0
            else startIndex.coerceIn(0, playable.lastIndex)
        val shuffled = _state.value.shuffle
        val queue = if (shuffled) {
            val picked = playable[safeStart]
            listOf(picked) + playable.filterNot { it.videoId == picked.videoId }.shuffled()
        } else {
            playable
        }
        InAppLogger.info(
            "Music/Player",
            "queue start count=${queue.size} index=${if (shuffled) 0 else safeStart} shuffled=$shuffled",
        )
        _state.update {
            it.copy(
                queue = queue,
                index = if (shuffled) 0 else safeStart,
                error = null
            )
        }
        playCurrent()
    }

    private fun filterExplicit(songs: List<Song>): List<Song> =
        keepForExplicitFilter(songs, MusicSettings.filterExplicit.value)

    private fun Song.isHiddenAsExplicit(): Boolean =
        MusicSettings.filterExplicit.value && isExplicit == true

    private fun filterQueueSongs(songs: List<Song>): List<Song> =
        filterExplicit(songs.filterNot { it.isDisliked() })

    fun toggleDislike(song: Song): Boolean {
        MusicSettings.init()
        ensureInitialized()
        val key = MusicSettings.songKey(song)
        val nowDisliked = !MusicSettings.isDisliked(key)
        MusicSettings.setDisliked(key, nowDisliked)
        if (!nowDisliked) return false
        purgeDislikedQueue()
        return true
    }

    private fun purgeDislikedQueue() {
        val current = _state.value
        if (current.queue.isEmpty()) return
        val playing = current.queue.getOrNull(current.index)
        val playingIsDisliked = playing?.isDisliked() == true
        val kept = current.queue.filterNot { it.isDisliked() }
        originalQueue = originalQueue.filterNot { it.isDisliked() }
        if (kept.isEmpty()) {
            stopAfterDislike()
            return
        }
        if (!playingIsDisliked) {
            val newIndex = if (playing == null) 0 else kept.indexOfFirst { it === playing }.coerceAtLeast(0)
            if (kept.size != current.queue.size || newIndex != current.index) {
                _state.update { it.copy(queue = kept, index = newIndex) }
            }
            persistQueue()
            return
        }
        val next = current.queue.drop(current.index + 1).firstOrNull { !it.isDisliked() }
        val nextIndex = next?.let { song -> kept.indexOfFirst { it === song } }
            ?.takeIf { it >= 0 }
            ?: current.index.coerceIn(0, kept.lastIndex)
        _state.update { it.copy(queue = kept, index = nextIndex) }
        playCurrent()
    }

    private fun stopAfterDislike() {
        resolutionJob?.cancel()
        prefetchJob?.cancel()
        videoJob?.cancel()
        fadeJob?.cancel()
        fadeOutStarted = false
        wantsPlaying = false
        endedSignaledFor = null
        val p = avPlayer
        p?.volume = levelGain()
        p?.pause()
        p?.replaceCurrentItemWithPlayerItem(null)
        currentItem = null
        currentStream = null
        currentReplayGain = null
        val current = _state.value
        _state.value = MusicPlaybackState(
            repeatMode = current.repeatMode,
            shuffle = current.shuffle,
            sleepTimerMinutes = current.sleepTimerMinutes,
            sleepTimerRemainingMs = current.sleepTimerRemainingMs
        )
        originalQueue = emptyList()
        resumeVideoId = null
        resumePositionMs = 0L
        persistQueue()
    }

    private fun pruneDislikedQueue(): MusicPlaybackState? {
        val current = _state.value
        val playing = current.queue.getOrNull(current.index)
        if (playing?.isDisliked() == true) {
            purgeDislikedQueue()
            return null
        }
        val kept = current.queue.filterNot { it.isDisliked() }
        originalQueue = originalQueue.filterNot { it.isDisliked() }
        if (kept.size == current.queue.size) return current
        val newIndex = if (playing == null) 0 else kept.indexOfFirst { it === playing }.coerceAtLeast(0)
        _state.update { it.copy(queue = kept, index = newIndex) }
        persistQueue()
        return _state.value
    }

    fun toggle() {
        ensureInitialized()
        val p = avPlayer ?: return
        val current = _state.value
        if (current.isPlaying || p.rate > 0f) {
            videoJob?.cancel()
            fadeJob?.cancel()
            fadeOutStarted = false
            p.volume = levelGain()
            p.pause()
            wantsPlaying = false
            _state.update { it.copy(isPlaying = false, isBuffering = false) }
            persistQueue()
            return
        }
        if (current.song == null || currentItem == null) {
            playCurrent()
            return
        }
        if (current.error != null || currentItem?.error != null) {
            reloadCurrent(play = true)
            return
        }
        configureAudioSession()
        wantsPlaying = true
        p.play()
        applyPlaybackSpeed(p)
        _state.update { it.copy(isPlaying = true, isBuffering = false, error = null) }
    }

    fun pause() {
        resolutionJob?.cancel()
        prefetchJob?.cancel()
        fadeJob?.cancel()
        fadeOutStarted = false
        wantsPlaying = false
        val p = avPlayer
        p?.volume = levelGain()
        p?.pause()
        _state.update { it.copy(isBuffering = false, isPlaying = false) }
        persistQueue()
    }

    fun next(auto: Boolean = false) {
        val current = pruneDislikedQueue() ?: return
        if (current.queue.isEmpty()) return
        val p = avPlayer
        if (auto && current.repeatMode == RepeatMode.ONE) {
            p?.seekToTime(CMTimeMakeWithSeconds(0.0, 600))
            endedSignaledFor = null
            if (wantsPlaying) {
                p?.play()
                p?.let(::applyPlaybackSpeed)
            }
            _state.update { it.copy(positionMs = 0L) }
            persistQueue()
            return
        }
        when {
            current.index < current.queue.lastIndex -> {
                _state.update { it.copy(index = it.index + 1) }
                playCurrent()
            }
            current.repeatMode == RepeatMode.ALL -> {
                _state.update { it.copy(index = 0) }
                playCurrent()
            }
            auto -> {
                val seed = current.song
                if (MusicSettings.autoplay.value && seed != null &&
                    seed.localUri == null && seed.videoId.isNotBlank() &&
                    !com.nuvio.app.music.next.MusicAddonRegistry.isAddonTrack(seed.videoId) &&
                    !MusicDownloads.isDownloaded(seed.videoId)
                ) {
                    _state.update { it.copy(isBuffering = true) }
                    startRadio(seed)
                } else {
                    wantsPlaying = false
                    p?.pause()
                    _state.update { it.copy(isPlaying = false, positionMs = it.durationMs) }
                    persistQueue()
                }
            }
            else -> {
                _state.update { it.copy(index = 0) }
                playCurrent()
            }
        }
    }

    fun previous() {
        val p = avPlayer
        val positionMs = if (p != null) currentPositionMs(p) else 0L
        if (p != null && positionMs > 3_000L) {
            p.seekToTime(CMTimeMakeWithSeconds(0.0, 600))
            _state.update { it.copy(positionMs = 0L) }
            persistQueue()
            return
        }
        val current = _state.value
        if (current.queue.isEmpty()) return
        if (current.index > 0) {
            _state.update { it.copy(index = it.index - 1) }
            playCurrent()
        } else {
            p?.seekToTime(CMTimeMakeWithSeconds(0.0, 600))
            _state.update { it.copy(positionMs = 0L) }
        }
    }

    fun jumpTo(index: Int, startPositionMs: Long = 0L) {
        val current = _state.value
        if (index !in current.queue.indices) return
        val song = current.queue[index]
        if (song.isDisliked()) return
        resumeVideoId = song.videoId
        resumePositionMs = startPositionMs.coerceAtLeast(0L)
        retriedFor = null
        _state.update { it.copy(index = index) }
        playCurrent()
    }

    fun selectPaused(index: Int) {
        val current = _state.value
        if (index !in current.queue.indices) return
        val song = current.queue[index]
        if (song.isDisliked()) return
        resolutionJob?.cancel()
        prefetchJob?.cancel()
        videoJob?.cancel()
        fadeJob?.cancel()
        wantsPlaying = false
        avPlayer?.pause()
        avPlayer?.replaceCurrentItemWithPlayerItem(null)
        currentItem = null
        currentStream = null
        endedSignaledFor = null
        _state.update {
            it.copy(
                index = index,
                song = song,
                isBuffering = false,
                isPlaying = false,
                positionMs = 0L,
                durationMs = song.durationMillis(),
                error = null,
                videoAvailable = false,
                videoLoading = false,
                videoSong = null
            )
        }
        persistQueue()
    }

    fun enqueue(song: Song): QueueAddResult {
        if (song.videoId.isBlank()) return QueueAddResult.INVALID
        ensureInitialized()
        MusicSettings.init()
        if (song.isDisliked()) return QueueAddResult.INVALID
        val current = _state.value
        if (current.queue.any { it.videoId == song.videoId }) {
            return QueueAddResult.ALREADY_QUEUED
        }
        if (current.queue.isEmpty() || current.index !in current.queue.indices) {
            playQueue(listOf(song), 0)
            return QueueAddResult.STARTED
        }
        val queue = current.queue + song
        _state.update { it.copy(queue = queue) }
        originalQueue = if (originalQueue.isEmpty()) queue else originalQueue + song
        persistQueue()
        return QueueAddResult.ADDED
    }

    /**
     * Puts a song right after the one that is playing. A copy of it already further down the queue moves up, and
     * with nothing queued the song just starts.
     */
    fun playNext(song: Song): QueueAddResult {
        if (song.videoId.isBlank()) return QueueAddResult.INVALID
        ensureInitialized()
        MusicSettings.init()
        if (song.isDisliked()) return QueueAddResult.INVALID
        val current = _state.value
        if (current.queue.isEmpty() || current.index !in current.queue.indices) {
            playQueue(listOf(song), 0)
            return QueueAddResult.STARTED
        }
        val playing = current.queue[current.index]
        if (playing.videoId == song.videoId) return QueueAddResult.ALREADY_QUEUED
        val without = current.queue.filter { it.videoId != song.videoId }
        val at = without.indexOfFirst { it.videoId == playing.videoId }
        if (at < 0) return QueueAddResult.INVALID
        val queue = without.toMutableList().apply { add(at + 1, song) }
        _state.update { it.copy(queue = queue, index = at) }
        originalQueue = if (originalQueue.isEmpty()) queue else originalQueue.filter { it.videoId != song.videoId } + song
        persistQueue()
        prefetchNext()
        return QueueAddResult.ADDED
    }

    /**
     * Moves an upcoming track to another place in the queue. Both positions count from the first
     * upcoming track, the same order [MusicPlaybackState.upNext] lists them in. The playing track stays put.
     */
    fun moveUpcoming(from: Int, to: Int): Boolean {
        val current = _state.value
        val base = current.index + 1
        val a = base + from
        val b = base + to
        if (from < 0 || to < 0 || a == b || a !in current.queue.indices || b !in current.queue.indices) {
            return false
        }
        val queue = current.queue.toMutableList().apply { add(b, removeAt(a)) }
        _state.update { it.copy(queue = queue) }
        if (originalQueue == current.queue) originalQueue = queue
        persistQueue()
        prefetchNext()
        return true
    }

    fun removeUpcoming(videoId: String): Boolean {
        val current = _state.value
        val at = current.queue.indexOfFirst { it.videoId == videoId }
        if (at < 0 || at == current.index) return false
        val queue = current.queue.toMutableList().apply { removeAt(at) }
        val newIndex = if (at < current.index) current.index - 1 else current.index
        _state.update { it.copy(queue = queue, index = newIndex) }
        originalQueue = originalQueue.filterNot { it.videoId == videoId }
        persistQueue()
        return true
    }

    fun clearUpcoming() {
        val current = _state.value
        val song = current.queue.getOrNull(current.index) ?: return
        _state.update { it.copy(queue = listOf(song), index = 0) }
        originalQueue = listOf(song)
        persistQueue()
    }

    fun seekTo(positionMs: Long) {
        val target = positionMs.coerceAtLeast(0L)
        avPlayer?.seekToTime(CMTimeMakeWithSeconds(target / 1000.0, 600))
        endedSignaledFor = null
        _state.update { it.copy(positionMs = target) }
        persistQueue()
    }

    fun setRepeatMode(mode: RepeatMode) {
        _state.update { it.copy(repeatMode = mode) }
        persistQueue()
    }

    fun cycleRepeat() {
        val next = when (_state.value.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        _state.update { it.copy(repeatMode = next) }
        persistQueue()
    }

    fun setShuffle(enabled: Boolean) {
        val current = _state.value
        val song = current.song
        if (song == null) {
            _state.update { it.copy(shuffle = enabled) }
            return
        }
        if (enabled == current.shuffle) return
        if (enabled) {
            val source = filterQueueSongs(originalQueue.ifEmpty { current.queue })
            val rest = source.filterNot { it.videoId == song.videoId }.shuffled()
            _state.update {
                it.copy(shuffle = true, queue = listOf(song) + rest, index = 0)
            }
        } else {
            val restored = filterQueueSongs(originalQueue.ifEmpty { current.queue })
            if (restored.isEmpty()) {
                stopAfterDislike()
                return
            }
            val at = restored.indexOfFirst { it.videoId == song.videoId }.takeIf { it >= 0 } ?: 0
            _state.update {
                it.copy(shuffle = false, queue = restored, index = at)
            }
        }
        prefetchNext()
        persistQueue()
    }

    fun setAudioQuality(quality: MusicAudioQuality) {
        MusicSettings.setAudioQuality(quality)
        if (_state.value.song != null && currentStream != null) {
            reloadCurrent(play = wantsPlaying)
        }
    }

    fun setBitPerfectUsbEnabled(enabled: Boolean) {
        // Exclusive USB audio output is Android-only.
    }

    fun setAutoplay(enabled: Boolean) {
        MusicSettings.setAutoplay(enabled)
    }

    fun setSkipSilence(enabled: Boolean) {
        MusicSettings.setSkipSilence(enabled)
    }

    fun setPlaybackSpeed(speed: Float) {
        val safe = PlaybackSpeedRange.Music.clamp(speed)
        MusicSettings.setPlaybackSpeed(safe)
        val p = avPlayer ?: return
        if (p.rate > 0f) p.rate = safe
    }

    private fun applyPlaybackSpeed(p: AVPlayer) {
        val speed = PlaybackSpeedRange.Music.clamp(MusicSettings.playbackSpeed.value)
        if (speed != 1f) p.rate = speed
    }

    fun setFadeSeconds(seconds: Int) {
        MusicSettings.setFadeSeconds(seconds)
        fadeJob?.cancel()
        fadeOutStarted = false
        avPlayer?.volume = levelGain()
    }

    fun setEqualizerPreset(preset: MusicEqualizerPreset) {
        MusicSettings.setEqualizerPreset(preset)
    }

    fun setSleepTimer(minutes: Int?) {
        if (minutes == null || minutes <= 0) {
            sleepTimerEndsAt = null
            _state.update {
                it.copy(sleepTimerMinutes = null, sleepTimerRemainingMs = null)
            }
        } else {
            sleepTimerEndsAt = monotonicNowMs() + minutes * 60_000L
            _state.update {
                it.copy(
                    sleepTimerMinutes = minutes,
                    sleepTimerRemainingMs = minutes * 60_000L
                )
            }
        }
    }

    fun startRadio(seed: Song) {
        if (seed.videoId.isBlank() || com.nuvio.app.music.next.MusicAddonRegistry.isAddonTrack(seed.videoId)) return
        scope.launch {
            val result = withContext(musicIoDispatcher) {
                YtMusicRepository.radio(seed.videoId)
            }
            result.fold(
                onSuccess = { songs ->
                    val wanted = songs.filterIndexed { i, s -> i == 0 || !s.isDisliked() }
                    if (wanted.isEmpty()) {
                        _state.update { it.copy(error = "No radio tracks were found.", isBuffering = false) }
                    } else {
                        playQueue(wanted, 0)
                    }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(error = error.message ?: "Couldn't start the radio.", isBuffering = false)
                    }
                }
            )
        }
    }

    fun prepareVideoForCurrentTrack() {
        val song = _state.value.song ?: return
        if (videoPreparedFor == song.videoId) return
        videoJob?.cancel()
        videoPreparedFor = song.videoId
        resolvedVideoSong = null
        _state.update {
            it.copy(videoAvailable = false, videoLoading = false, videoSong = null)
        }
        if (song.localUri != null ||
            song.videoId.startsWith("local:") ||
            song.videoId.startsWith("webdav:") ||
            song.videoId.startsWith("navidrome:") ||
            com.nuvio.app.music.next.MusicAddonRegistry.isAddonTrack(song.videoId) ||
            MusicDownloads.isDownloaded(song.videoId)
        ) {
            return
        }
        if (song.isVideo) {
            resolvedVideoSong = song
            _state.update { it.copy(videoAvailable = true, videoSong = song) }
            return
        }
        _state.update { it.copy(videoLoading = true) }
        videoJob = scope.launch {
            val video = withContext(musicIoDispatcher) {
                runCatching { YtMusicRepository.resolveVideo(song) }.getOrNull()
            }
            if (_state.value.song?.videoId != song.videoId) return@launch
            resolvedVideoSong = video
            _state.update {
                it.copy(
                    videoAvailable = video != null,
                    videoLoading = false,
                    videoSong = video
                )
            }
        }
    }

    fun videoStartPositionMs(): Long {
        val current = _state.value
        val song = current.song ?: return 0L
        val video = resolvedVideoSong ?: return current.positionMs
        val map = YtMusicRepository.versionTimeMap(song.videoId, video.videoId)
        return map?.map(current.positionMs) ?: current.positionMs
    }

    fun audioPositionForVideo(videoId: String, videoPositionMs: Long): Long {
        val audio = _state.value.song ?: return videoPositionMs.coerceAtLeast(0L)
        val map = YtMusicRepository.versionTimeMap(videoId, audio.videoId)
            ?: return videoPositionMs.coerceAtLeast(0L)
        return map.map(videoPositionMs.coerceAtLeast(0L))
    }

    fun stop() {
        resolutionJob?.cancel()
        prefetchJob?.cancel()
        videoJob?.cancel()
        fadeJob?.cancel()
        fadeOutStarted = false
        sleepTimerEndsAt = null
        wantsPlaying = false
        endedSignaledFor = null
        val p = avPlayer
        p?.volume = levelGain()
        p?.pause()
        p?.replaceCurrentItemWithPlayerItem(null)
        currentItem = null
        currentStream = null
        currentReplayGain = null
        _state.value = MusicPlaybackState()
        persistQueue()
    }

    fun release() {
        persistQueue()
        resolutionJob?.cancel()
        prefetchJob?.cancel()
        videoJob?.cancel()
        tickerJob?.cancel()
        fadeJob?.cancel()
        tickerJob = null
        sleepTimerEndsAt = null
        wantsPlaying = false
        val p = avPlayer
        p?.pause()
        p?.replaceCurrentItemWithPlayerItem(null)
        avPlayer = null
        currentItem = null
        currentStream = null
        _state.value = MusicPlaybackState()
    }

    fun persistNow() {
        persistQueue()
    }

    /**
     * Loads a saved queue and playhead without starting playback, for switching to another account's
     * queue. The first press of Play resolves and plays the current track from the saved position.
     */
    fun loadQueuePaused(
        songs: List<Song>,
        index: Int,
        positionMs: Long,
        durationMs: Long,
        repeatMode: RepeatMode,
        shuffle: Boolean,
    ) {
        ensureInitialized()
        MusicSettings.init()
        if (songs.isEmpty() || index !in songs.indices) return
        val song = songs[index]
        val duration = song.durationMillis().takeIf { it > 0L } ?: durationMs
        val savedPosition = positionMs.coerceAtLeast(0L)
        val resumeAt = if (duration > 0L && savedPosition >= duration - 3_000L) 0L else savedPosition
        originalQueue = songs
        resumeVideoId = song.videoId
        resumePositionMs = resumeAt
        endedSignaledFor = null
        retriedFor = null
        _state.value = MusicPlaybackState(
            song = song,
            queue = songs,
            index = index,
            positionMs = resumeAt,
            durationMs = duration,
            repeatMode = repeatMode,
            shuffle = shuffle,
        )
    }

    fun markListened(videoId: String) {
        if (videoId.isBlank()) return
        listenVideoId = videoId
        listenPlayedMs = 0L
        listenRecorded = true
        lastListenTickMs = 0L
    }

    // ---- playback ----

    private fun ensureInitialized() {
        if (avPlayer == null) init()
    }

    private fun playCurrent() {
        val song = _state.value.queue.getOrNull(_state.value.index) ?: return
        if (song.isDisliked()) {
            purgeDislikedQueue()
            return
        }
        ensureInitialized()
        val p = avPlayer ?: return
        val paused = startPaused
        startPaused = false
        val reloading = reloadingCurrent
        reloadingCurrent = false
        activeSourceBypassesQualityCeiling = false
        resetListenTracking()
        endedSignaledFor = null
        currentStream = null
        videoJob?.cancel()
        resolvedVideoSong = null
        videoPreparedFor = null
        if (resumeVideoId != null && resumeVideoId != song.videoId) {
            resumeVideoId = null
            resumePositionMs = 0L
        }
        resolutionJob?.cancel()
        prefetchJob?.cancel()
        fadeJob?.cancel()
        p.pause()
        p.replaceCurrentItemWithPlayerItem(null)
        currentItem = null
        wantsPlaying = !paused
        InAppLogger.info(
            "Music/Player",
            "start videoId=${song.videoId} source=${sourceLabel(song).orEmpty()} paused=$paused reloading=$reloading",
        )
        resolutionJob = scope.launch {
            _state.update {
                it.copy(
                    song = song,
                    isBuffering = true,
                    isPlaying = false,
                    playbackSource = sourceLabel(song),
                    audioCodec = null,
                    audioSampleRateHz = null,
                    audioChannelCount = null,
                    audioBitrate = null,
                    positionMs = if (resumeVideoId == song.videoId) resumePositionMs else 0L,
                    durationMs = song.durationMillis(),
                    error = null,
                    videoAvailable = false,
                    videoLoading = false,
                    videoSong = null
                )
            }
            persistQueue()
            val result = resolveTrackStreamForSong(song)
            result.fold(
                onSuccess = { stream ->
                    if (_state.value.song?.videoId != song.videoId) return@fold
                    runCatching {
                        com.nuvio.app.music.next.MusicStreamResolver.noteResolved(
                            videoId = song.videoId,
                            url = stream.url,
                            headers = stream.headers,
                            mimeType = stream.mimeType,
                            sourceName = stream.sourceName,
                            audioOnly = stream.mimeType?.startsWith("video/") != true,
                        )
                    }
                    InAppLogger.info(
                        "Music/Player",
                        "resolved videoId=${song.videoId} source=${sourceLabel(song, stream).orEmpty()} " +
                            "codec=${stream.codec.orEmpty()} sampleRate=${stream.sampleRate ?: 0} " +
                            "channels=${stream.channels ?: 0} bitrate=${stream.bitrate ?: 0}",
                    )
                    startStream(p, song, stream, paused, reloading)
                },
                onFailure = { error ->
                    if (_state.value.song?.videoId != song.videoId) return@fold
                    val cached = cachedStreamFor(song)
                    if (cached != null) {
                        InAppLogger.info("Music/Player", "resolve failed, playing cached audio videoId=${song.videoId}")
                        startStream(p, song, cached, paused, reloading)
                        return@fold
                    }
                    InAppLogger.error(
                        "Music/Player",
                        "resolve failed videoId=${song.videoId}: ${InAppLogger.throwableLogSummary(error)}",
                    )
                    wantsPlaying = false
                    _state.update {
                        it.copy(
                            isBuffering = false,
                            isPlaying = false,
                            error = error.message ?: "This track couldn't be played."
                        )
                    }
                }
            )
        }
    }

    private fun startStream(
        p: AVPlayer,
        song: Song,
        stream: ResolvedIosStream,
        paused: Boolean,
        reloading: Boolean,
    ) {
        val nsUrl = NSURL.URLWithString(stream.url)
        if (nsUrl == null) {
            wantsPlaying = false
            _state.update {
                it.copy(isBuffering = false, isPlaying = false, error = "This track's stream address isn't valid.")
            }
            return
        }
        val item = buildPlayerItem(nsUrl, stream.headers)
        if (item == null) {
            wantsPlaying = false
            _state.update {
                it.copy(isBuffering = false, isPlaying = false, error = "This track couldn't be played.")
            }
            return
        }
        currentHeaders = stream.headers
        currentStream = stream
        currentItem = item
        currentReplayGain = runCatching { com.nuvio.app.music.next.readReplayGainForSong(song) }.getOrNull()
        p.replaceCurrentItemWithPlayerItem(item)
        p.volume = levelGain()
        applyQualitySignalPath(stream)
        runCatching {
            com.nuvio.app.music.next.MusicStreamCache.rememberStream(
                videoId = song.videoId,
                url = stream.url,
                headers = stream.headers,
                mimeType = stream.mimeType,
                local = song.localUri != null || song.localPath != null,
            )
        }
        if (runCatching { com.nuvio.app.music.next.MusicSettings.skipSilence.value }.getOrDefault(false)) {
            runCatching { com.nuvio.app.music.next.MusicSilenceSkip.start(song.videoId, stream.url, stream.headers) }
        }
        val resumeAt = if (resumeVideoId == song.videoId) resumePositionMs else 0L
        if (resumeVideoId == song.videoId) {
            resumeVideoId = null
            resumePositionMs = 0L
        }
        if (resumeAt > 0L) {
            p.seekToTime(CMTimeMakeWithSeconds(resumeAt / 1000.0, 600))
            _state.update { it.copy(positionMs = resumeAt) }
        }
        if (paused) {
            wantsPlaying = false
            p.pause()
            _state.update {
                it.copy(isBuffering = false, playbackSource = sourceLabel(song, stream))
            }
        } else {
            configureAudioSession()
            wantsPlaying = true
            p.play()
            applyPlaybackSpeed(p)
            if (reloading) p.volume = levelGain() else startFadeIn()
            _state.update {
                it.copy(
                    isBuffering = true,
                    playbackSource = sourceLabel(song, stream)
                )
            }
            if (!reloading) MusicLibrary.recordPlayed(song)
            persistQueue()
        }
        prefetchNext()
    }

    private fun buildPlayerItem(nsUrl: NSURL, headers: Map<String, String>): AVPlayerItem? = runCatching {
        if (headers.isEmpty()) {
            AVPlayerItem(uRL = nsUrl)
        } else {
            val asset = AVURLAsset(
                uRL = nsUrl,
                options = mapOf("AVURLAssetHTTPHeaderFieldsKey" to headers),
            )
            AVPlayerItem(asset = asset)
        }
    }.onFailure { InAppLogger.warn(TAG, "could not build player item: ${it.message}") }.getOrNull()

    private fun levelGain(): Float =
        runCatching { com.nuvio.app.music.next.musicCurrentLevelGain(currentReplayGain) }.getOrDefault(1f)

    private fun cachedStreamFor(song: Song): ResolvedIosStream? {
        val path = runCatching { com.nuvio.app.music.next.MusicStreamCache.cachedPath(song.videoId) }.getOrNull()
            ?: return null
        val url = runCatching { NSURL.fileURLWithPath(path).absoluteString }.getOrNull() ?: "file://$path"
        return ResolvedIosStream(url = url, sourceName = "Cached")
    }

    /** Re-applies ReplayGain and equalizer preamp gain after a setting changes. */
    internal fun refreshOutputGain() {
        val job = fadeJob
        if (job != null && job.isActive) return
        if (fadeOutStarted) return
        avPlayer?.volume = levelGain()
    }

    /** Starts silence analysis for the current stream when Skip silence is switched on. */
    internal fun onSkipSilenceSettingChanged(enabled: Boolean) {
        if (!enabled) return
        val song = _state.value.song ?: return
        val stream = currentStream ?: return
        runCatching { com.nuvio.app.music.next.MusicSilenceSkip.start(song.videoId, stream.url, stream.headers) }
    }

    private fun applyQualitySignalPath(stream: ResolvedIosStream) {
        _state.update {
            it.copy(
                audioCodec = stream.codec,
                audioSampleRateHz = stream.sampleRate,
                audioChannelCount = stream.channels,
                audioBitrate = stream.bitrate,
            )
        }
    }

    /** The real source of the current stream, for the Now Playing tagline; null means this device. */
    private fun sourceLabel(song: Song, stream: ResolvedIosStream? = null): String? {
        stream?.sourceName?.takeIf { it.isNotBlank() }?.let { return it }
        val id = song.videoId
        return when {
            id.startsWith("webdav:") -> "WebDAV"
            id.startsWith("navidrome:") -> "Navidrome"
            id.startsWith("local:") || song.localUri != null -> null
            com.nuvio.app.music.next.MusicAddonRegistry.isAddonTrack(id) -> com.nuvio.app.music.next.MusicAddonRegistry.sourceName(id) ?: "Addon"
            else -> "YouTube"
        }
    }

    private suspend fun resolveTrackStreamForSong(song: Song): Result<ResolvedIosStream> =
        withContext(musicIoDispatcher) {
            // Local files, WebDAV and Navidrome rows carry their own playable URL; completed
            // offline downloads resolve to their file under Documents/MusicDownloads.
            val localUri = song.localUri?.takeIf { it.isNotBlank() }
                ?: MusicDownloads.downloadedSong(song.videoId)?.localUri
            if (!localUri.isNullOrBlank()) {
                val url = runCatching {
                    when {
                        localUri.startsWith("http://") || localUri.startsWith("https://") ||
                            localUri.startsWith("file://") -> localUri
                        else -> NSURL.fileURLWithPath(localUri).absoluteString ?: localUri
                    }
                }.getOrDefault(localUri)
                val headers = if (song.videoId.startsWith("webdav:")) {
                    runCatching { com.nuvio.app.music.next.MusicWebDav.headersFor(url) }.getOrDefault(emptyMap())
                } else {
                    emptyMap()
                }
                activeSourceBypassesQualityCeiling = true
                return@withContext Result.success(
                    ResolvedIosStream(url = url, headers = headers, sourceName = null)
                )
            }
            if (com.nuvio.app.music.next.MusicAddonRegistry.isAddonTrack(song.videoId)) {
                return@withContext runCatching {
                    val stream = com.nuvio.app.music.next.MusicAddonRegistry.resolveStream(song.videoId).getOrThrow()
                    activeSourceBypassesQualityCeiling = true
                    ResolvedIosStream(
                        url = stream.url,
                        headers = emptyMap(),
                        mimeType = stream.resolvedMimeType(),
                        sourceName = stream.sourceName ?: com.nuvio.app.music.next.MusicAddonRegistry.sourceName(song.videoId)
                    )
                }
            }
            // A source the listener picked for this song (or sticks from an earlier pick) is asked first.
            val forced = runCatching { com.nuvio.app.music.next.MusicStreamResolver.resolveForced(song) }.getOrNull()
            if (forced != null) {
                activeSourceBypassesQualityCeiling = forced.sourceName != null
                return@withContext Result.success(
                    ResolvedIosStream(
                        url = forced.url,
                        headers = forced.headers,
                        mimeType = forced.mimeType,
                        sourceName = forced.sourceName,
                    )
                )
            }
            // Source modules that asked to go first play before the lossless source, add-ons and YouTube.
            val firstModule = runCatching {
                com.nuvio.app.music.next.MusicModuleSources.resolve(
                    song,
                    com.nuvio.app.music.next.MusicModuleSources.FIRST,
                )
            }.getOrNull()
            if (firstModule != null) {
                activeSourceBypassesQualityCeiling = true
                return@withContext Result.success(
                    ResolvedIosStream(
                        url = firstModule.url,
                        headers = firstModule.headers,
                        mimeType = firstModule.mimeType,
                        sourceName = firstModule.sourceName,
                    )
                )
            }
            val fromYouTube: suspend () -> Result<ResolvedIosStream> = {
                runCatching {
                    val formats = YtPlayerClient.audioStreams(song.videoId).getOrThrow()
                    val picked = pickAudioFormat(formats) ?: error("No playable audio stream for this track.")
                    activeSourceBypassesQualityCeiling = false
                    ResolvedIosStream(
                        url = picked.url ?: error("No playable audio stream for this track."),
                        headers = emptyMap(),
                        mimeType = picked.mimeBase,
                        sourceName = "YouTube",
                        bitrate = picked.bitrate,
                        codec = picked.codecs,
                        sampleRate = picked.audioSampleRate,
                        channels = picked.audioChannels
                    )
                }
            }
            val primary = if (MusicSettings.preferAddonSources.value && !song.isVideo) {
                coroutineScope {
                    val addon = async { runCatching { com.nuvio.app.music.next.MusicAddonRegistry.substitute(song) }.getOrNull() }
                    val youtube = async { fromYouTube() }
                    val substitute = withTimeoutOrNull(6_000L) { addon.await() }
                    if (substitute != null) {
                        youtube.cancel()
                        activeSourceBypassesQualityCeiling = true
                        Result.success(
                            ResolvedIosStream(
                                url = substitute.url,
                                headers = emptyMap(),
                                mimeType = substitute.resolvedMimeType(),
                                sourceName = substitute.sourceName
                            )
                        )
                    } else {
                        addon.cancel()
                        youtube.await()
                    }
                }
            } else {
                fromYouTube()
            }
            if (primary.isSuccess) return@withContext primary
            val fallbackModule = runCatching {
                com.nuvio.app.music.next.MusicModuleSources.resolve(
                    song,
                    com.nuvio.app.music.next.MusicModuleSources.WITH_ADDONS_OR_FALLBACK,
                )
            }.getOrNull()
            if (fallbackModule != null) {
                activeSourceBypassesQualityCeiling = true
                Result.success(
                    ResolvedIosStream(
                        url = fallbackModule.url,
                        headers = fallbackModule.headers,
                        mimeType = fallbackModule.mimeType,
                        sourceName = fallbackModule.sourceName,
                    )
                )
            } else {
                primary
            }
        }

    /** AVPlayer plays AAC in MP4 natively; pick the best one inside the chosen quality ceiling. */
    private fun pickAudioFormat(formats: List<YtStreamFormat>): YtStreamFormat? {
        val cap = MusicSettings.audioQuality.value.maxKbps * 1000
        val aac = formats.filter { it.mimeBase == "audio/mp4" && !it.url.isNullOrBlank() }
            .sortedByDescending { it.bitrate }
        aac.firstOrNull { it.bitrate <= cap }?.let { return it }
        aac.lastOrNull()?.let { return it }
        return formats.firstOrNull { !it.url.isNullOrBlank() }
    }

    /** Ramps the new track up when a fade transition is selected; otherwise leaves it at full. */
    private fun startFadeIn() {
        fadeJob?.cancel()
        fadeOutStarted = false
        val p = avPlayer ?: return
        val seconds = MusicSettings.fadeSeconds.value
        if (seconds <= 0) {
            p.volume = levelGain()
            return
        }
        p.volume = 0f
        fadeJob = scope.launch {
            val steps = seconds * 20
            for (step in 0..steps) {
                avPlayer?.volume = (step / steps.toFloat()) * levelGain()
                delay(50L)
            }
            avPlayer?.volume = levelGain()
        }
    }

    private fun maybeFadeOut(positionMs: Long, durationMs: Long, rate: Float) {
        val p = avPlayer ?: return
        val seconds = MusicSettings.fadeSeconds.value
        if (seconds <= 0 || rate <= 0f) return
        if (durationMs <= 0L) return
        val remaining = durationMs - positionMs
        val window = seconds * 1000L
        if (fadeOutStarted && remaining > window) {
            fadeOutStarted = false
            fadeJob?.cancel()
            p.volume = levelGain()
            return
        }
        if (!fadeOutStarted && remaining in 1..window) {
            fadeOutStarted = true
            fadeJob?.cancel()
            fadeJob = scope.launch {
                val steps = (remaining / 50L).toInt().coerceAtLeast(1)
                for (step in steps downTo 0) {
                    avPlayer?.volume = (step / steps.toFloat()) * levelGain()
                    delay(50L)
                }
            }
        }
    }

    /** Resolves the next track while this one is still playing, so skipping is immediate. */
    private fun prefetchNext() {
        val current = _state.value
        if (current.repeatMode == RepeatMode.ONE) return
        val next: Song = current.queue.getOrNull(current.index + 1)
            ?: (if (current.repeatMode == RepeatMode.ALL) current.queue.firstOrNull() else null)
            ?: return
        if (next.localUri != null || MusicDownloads.isDownloaded(next.videoId)) return
        if (com.nuvio.app.music.next.MusicAddonRegistry.isAddonTrack(next.videoId)) return
        prefetchJob?.cancel()
        prefetchJob = scope.launch(musicIoDispatcher) {
            runCatching { YtPlayerClient.audioStreams(next.videoId) }
        }
    }

    /**
     * Looks the current track up again with fresh links and carries on from where it stopped:
     * after YouTube refused its links, or when Play is pressed on a track an error stopped.
     */
    private fun reloadCurrent(play: Boolean) {
        val p = avPlayer ?: return
        val song = _state.value.queue.getOrNull(_state.value.index) ?: return
        val at = currentPositionMs(p).takeIf { it > 0L } ?: _state.value.positionMs
        resumeVideoId = song.videoId
        resumePositionMs = at.coerceAtLeast(0L)
        startPaused = !play
        reloadingCurrent = true
        playCurrent()
    }

    private fun handlePlaybackError(message: String) {
        val song = _state.value.song
        val play = wantsPlaying
        InAppLogger.error(
            "Music/Player",
            "playback error videoId=${song?.videoId.orEmpty()} source=${song?.let { sourceLabel(it) }.orEmpty()} " +
                "message=${InAppLogger.redactText(message)}",
        )
        if (song != null && retriedFor != song.videoId &&
            song.localUri == null && !MusicDownloads.isDownloaded(song.videoId) &&
            !com.nuvio.app.music.next.MusicAddonRegistry.isAddonTrack(song.videoId)
        ) {
            retriedFor = song.videoId
            InAppLogger.info("Music/Player", "retrying once videoId=${song.videoId} play=$play")
            reloadCurrent(play = play)
            return
        }
        wantsPlaying = false
        _state.update {
            it.copy(
                isPlaying = false,
                isBuffering = false,
                error = "Playback failed: $message"
            )
        }
    }

    private fun currentPositionMs(p: AVPlayer): Long {
        val seconds = CMTimeGetSeconds(p.currentTime())
        return if (seconds.isNaN() || seconds < 0.0) 0L else (seconds * 1000.0).toLong()
    }

    private fun itemDurationMs(item: AVPlayerItem?): Long? {
        val seconds = CMTimeGetSeconds(item?.duration ?: return null)
        return if (seconds.isNaN() || seconds.isInfinite() || seconds <= 0.0) null else (seconds * 1000.0).toLong()
    }

    private fun persistQueue() {
        if (avPlayer == null) return
        runCatching { MusicQueueStore.save(_state.value) }
    }

    /**
     * Restores only the queue and playhead, never playback. The first press of Play starts the
     * saved track at the saved position; opening the app does not make noise on its own.
     */
    private fun restoreQueue() {
        if (_state.value.queue.isNotEmpty()) return
        val restored = MusicQueueStore.restore() ?: return
        if (restored.songs.isEmpty()) return
        val originalIndex = restored.index.coerceIn(0, restored.songs.lastIndex)
        val keptWithIndex = restored.songs.mapIndexedNotNull { i, song ->
            if (song.isDisliked() || song.isHiddenAsExplicit()) null else i to song
        }
        if (keptWithIndex.isEmpty()) return
        // Keep the saved track, or move to the next one when it has since been hidden.
        val pickedPos = keptWithIndex.indexOfFirst { it.first >= originalIndex }
            .takeIf { it >= 0 } ?: 0
        val songs = keptWithIndex.map { it.second }
        val index = pickedPos
        val song = songs[index]
        val duration = song.durationMillis().takeIf { it > 0L } ?: restored.durationMs
        val savedPosition = restored.positionMs.coerceAtLeast(0L)
        val resumeAt = if (duration > 0L && savedPosition >= duration - 3_000L) 0L else savedPosition
        _state.value = MusicPlaybackState(
            song = song,
            queue = songs,
            index = index,
            positionMs = resumeAt,
            durationMs = duration,
            repeatMode = restored.repeatMode,
            shuffle = restored.shuffle
        )
        originalQueue = songs
        resumeVideoId = song.videoId
        resumePositionMs = resumeAt
    }

    private fun resetListenTracking() {
        listenVideoId = null
        listenPlayedMs = 0L
        listenRecorded = false
        lastListenTickMs = 0L
    }

    /** Count only time the track is actually playing; a pause cannot qualify it. */
    private fun trackListening(song: Song, playing: Boolean, durationMs: Long) {
        if (!playing) {
            lastListenTickMs = 0L
            return
        }
        val now = monotonicNowMs()
        if (listenVideoId != song.videoId) {
            listenVideoId = song.videoId
            listenPlayedMs = 0L
            listenRecorded = false
            lastListenTickMs = now
            return
        }
        if (lastListenTickMs > 0L) {
            listenPlayedMs += (now - lastListenTickMs).coerceIn(0L, 2_000L)
        }
        lastListenTickMs = now
        if (listenRecorded) return
        val duration = durationMs.takeIf { it > 0L } ?: song.durationMillis()
        val threshold = if (duration > 0L) min(30_000L, duration / 2) else 30_000L
        if (listenPlayedMs >= threshold) {
            listenRecorded = true
            MusicListeningStore.record(song)
        }
    }

    private fun ensureTicker() {
        if (tickerJob?.isActive == true) return
        tickerJob = scope.launch {
            while (isActive) {
                val p = avPlayer
                val item = currentItem
                val song = _state.value.song
                if (p != null && item != null && song != null && currentItem === item) {
                    val itemError = item.error
                    if (itemError != null) {
                        handlePlaybackError(itemError.localizedDescription)
                    } else {
                        val durationMs = itemDurationMs(item) ?: song.durationMillis().takeIf { it > 0L } ?: _state.value.durationMs
                        val positionMs = currentPositionMs(p)
                        val rate = p.rate
                        val playing = rate > 0f
                        val ended = wantsPlaying && !playing && durationMs > 0L && positionMs >= durationMs - 400L
                        _state.update {
                            it.copy(
                                positionMs = positionMs,
                                durationMs = durationMs,
                                isPlaying = playing,
                                isBuffering = wantsPlaying && !playing && !ended
                            )
                        }
                        trackListening(song, playing, durationMs)
                        if (playing) {
                            val now = monotonicNowMs()
                            if (now - lastPersistMs >= 5_000L) {
                                lastPersistMs = now
                                persistQueue()
                            }
                            maybeFadeOut(positionMs, durationMs, rate)
                            if (com.nuvio.app.music.next.MusicSettings.skipSilence.value) {
                                val jump = runCatching {
                                    com.nuvio.app.music.next.MusicSilenceSkip.endFor(song.videoId, positionMs)
                                }.getOrNull()
                                val recentlySkipped = jump != null && jump == silenceSkipEnd &&
                                    silenceSkipSong == song.videoId && now - silenceSkipAt < 2_500L
                                if (jump != null && !recentlySkipped && jump > positionMs + 150L) {
                                    silenceSkipSong = song.videoId
                                    silenceSkipEnd = jump
                                    silenceSkipAt = now
                                    runCatching {
                                        p.seekToTime(CMTimeMakeWithSeconds(jump / 1000.0, 600))
                                    }
                                    _state.update { it.copy(positionMs = jump) }
                                }
                            }
                        }
                        if (ended && endedSignaledFor != song.videoId) {
                            endedSignaledFor = song.videoId
                            next(auto = true)
                        }
                    }
                }
                val end = sleepTimerEndsAt
                if (end != null) {
                    val remaining = (end - monotonicNowMs()).coerceAtLeast(0L)
                    if (remaining == 0L) {
                        sleepTimerEndsAt = null
                        wantsPlaying = false
                        avPlayer?.pause()
                        _state.update {
                            it.copy(
                                isPlaying = false,
                                isBuffering = false,
                                sleepTimerMinutes = null,
                                sleepTimerRemainingMs = null
                            )
                        }
                        persistQueue()
                    } else {
                        _state.update { it.copy(sleepTimerRemainingMs = remaining) }
                    }
                }
                delay(if (fastProgress) 200L else 500L)
            }
        }
    }
}

private data class ResolvedIosStream(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val mimeType: String? = null,
    val sourceName: String? = null,
    val bitrate: Int? = null,
    val codec: String? = null,
    val sampleRate: Int? = null,
    val channels: Int? = null,
)
