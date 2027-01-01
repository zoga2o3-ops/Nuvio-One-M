@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.music.next

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import platform.UIKit.UISelectionFeedbackGenerator

internal typealias MusicDownloadStatus = com.nuvio.app.music.MusicDownloadStatus
internal typealias MusicDownloadItem = com.nuvio.app.music.MusicDownloadItem
internal typealias MusicDownloadsState = com.nuvio.app.music.MusicDownloadsState
internal typealias MusicExportResult = com.nuvio.app.music.MusicExportResult
internal typealias MusicExportFormat = com.nuvio.app.music.MusicExportFormat
internal typealias MusicExportUpdate = com.nuvio.app.music.MusicExportUpdate

internal object LocalMusicRepository {
    private val delegate get() = com.nuvio.app.music.LocalMusicRepository
    val tracks: StateFlow<List<Song>> get() = delegate.tracks
    val scanning: StateFlow<Boolean> get() = delegate.scanning
    val error: StateFlow<String?> get() = delegate.error
    fun requiredPermission(): String = delegate.requiredPermission()
    fun hasPermission(): Boolean = delegate.hasPermission()
    fun hasPermission(context: Context): Boolean = delegate.hasPermission()
    fun scan() = delegate.scan()
    fun scan(context: Context) = delegate.scan()
}

internal object MusicDownloads {
    private val delegate get() = com.nuvio.app.music.MusicDownloads
    val state: StateFlow<MusicDownloadsState> get() = delegate.state
    fun init(context: Context) = delegate.init()
    fun download(song: Song) = delegate.download(song)
    fun downloadAll(songs: List<Song>) = delegate.downloadAll(songs)
    fun cancel(videoId: String) = delegate.cancel(videoId)
    fun remove(videoId: String) = delegate.remove(videoId)
    fun retry(item: MusicDownloadItem) = delegate.retry(item)
    fun pauseAll() = delegate.pauseAll()
    fun resumeAll() = delegate.resumeAll()
    fun clearCompleted() = delegate.clearCompleted()
    fun downloadedSong(videoId: String): Song? = delegate.downloadedSong(videoId)
    fun isDownloaded(videoId: String): Boolean = delegate.isDownloaded(videoId)
}

internal object MusicExporter {
    internal object ExportAttempt {
        val lastSavedLocation: String? get() = com.nuvio.app.music.ExportAttempt.lastSavedLocation
        val lastReason: String? get() = com.nuvio.app.music.ExportAttempt.lastReason
    }

    fun exportInBackground(
        context: Context,
        song: Song,
        format: MusicExportFormat,
        onUpdate: (MusicExportUpdate) -> Unit,
        onFinished: (MusicExportResult) -> Unit,
    ) {
        com.nuvio.app.music.MusicExporter.exportInBackground(song, format, onUpdate, onFinished)
    }

    suspend fun export(
        context: Context,
        song: Song,
        format: MusicExportFormat,
        onUpdate: (MusicExportUpdate) -> Unit = {},
    ): MusicExportResult = com.nuvio.app.music.MusicExporter.export(song, format, onUpdate)
}

internal object MusicEqualizer {
    private val _available = MutableStateFlow(false)
    val available: StateFlow<Boolean> = _available.asStateFlow()
    private val _boostAvailable = MutableStateFlow(false)
    val boostAvailable: StateFlow<Boolean> = _boostAvailable.asStateFlow()
    private val _bandRangeDb = MutableStateFlow(12_000)
    val bandRangeDb: StateFlow<Int> = _bandRangeDb.asStateFlow()

    private var autoEqCurve: MusicAutoEqProfile? = null

    fun attach(audioSessionId: Int) = Unit
    fun configure(enabled: Boolean, preampDb: Int) = Unit
    fun setEnabled(enabled: Boolean) = Unit
    fun setPreampDb(db: Int) = Unit
    fun apply(newPreset: MusicEqualizerPreset) = Unit
    fun setAutoEqCurve(profile: MusicAutoEqProfile?) { autoEqCurve = profile }
    fun release() = Unit
}

internal object MusicLosslessOutput {
    val state: StateFlow<com.nuvio.app.music.MusicLosslessOutput.State> get() = com.nuvio.app.music.MusicLosslessOutput.state
    val capable: Boolean get() = com.nuvio.app.music.MusicLosslessOutput.capable
    fun init(context: Context) = com.nuvio.app.music.MusicLosslessOutput.init()
    fun refresh() = com.nuvio.app.music.MusicLosslessOutput.refresh()
}

internal enum class MusicHapticCue { TAP, PLAY, PAUSE, SKIP, LIKE, UNLIKE, SHEET_OPEN, TOGGLE }

internal class MusicHaptics {
    private var lastAt = 0L
    private var lastCue: MusicHapticCue? = null

    fun play(cue: MusicHapticCue) {
        if (!MusicSettings.hapticsEnabled.value) return
        val now = System.currentTimeMillis()
        if (now - lastAt < 40L && lastCue == cue) return
        lastAt = now
        lastCue = cue
        runCatching {
            when (cue) {
                MusicHapticCue.TAP, MusicHapticCue.TOGGLE, MusicHapticCue.UNLIKE -> {
                    UISelectionFeedbackGenerator().selectionChanged()
                }
                MusicHapticCue.LIKE, MusicHapticCue.SKIP, MusicHapticCue.PLAY, MusicHapticCue.PAUSE, MusicHapticCue.SHEET_OPEN -> {
                    UISelectionFeedbackGenerator().selectionChanged()
                }
            }
        }
    }
}

@Composable
internal fun rememberMusicHaptics(): MusicHaptics = remember { MusicHaptics() }

internal object MusicTilt {
    const val FULL_TILT = 0.24f
    fun capableByDefault(context: Context): Boolean = false
    fun powerSaving(context: Context): Boolean = false
    fun relative(fast: Float, slow: Float): Float = ((fast - slow) / FULL_TILT).coerceIn(-1f, 1f)
}

@Composable
internal fun rememberTilt(enabled: Boolean): State<Offset> = remember { mutableStateOf(Offset.Zero) }

internal object MusicWebCheck {
    fun run(context: Context, pageUrl: String, tokenField: String, site: String = "Monochrome"): String? = null
    fun challengeFor(context: Context): MonochromeChallenge = object : MonochromeChallenge {
        override suspend fun token(pageUrl: String, tokenField: String): String? = null
    }
    fun screenShowing(showing: Boolean) = Unit
}

@Composable
internal fun MusicWebCheckCard() = Unit

internal object MusicRecognitionService {
    fun hasRecordPermission(context: Context): Boolean = true
    suspend fun recognize(context: Context): MusicRecognitionOutcome = MusicRecognitionOutcome.MicUnavailable
}

@Composable
internal fun MusicServiceSignInSheet(
    service: MusicService,
    onSignedIn: () -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.compose.runtime.LaunchedEffect(service) { onDismiss() }
}
