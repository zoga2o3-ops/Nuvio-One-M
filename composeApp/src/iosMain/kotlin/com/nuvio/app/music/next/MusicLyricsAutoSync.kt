@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.music.next

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.nuvio.app.music.engine.data.lyrics.LyricLine
import com.nuvio.app.music.engine.data.model.Song
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.AVFoundation.AVAssetReader
import platform.AVFoundation.AVAssetReaderStatusReading
import platform.AVFoundation.AVAssetReaderTrackOutput
import platform.AVFoundation.AVAssetTrack
import platform.AVFoundation.AVMediaTypeAudio
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.tracksWithMediaType
import platform.CoreAudioTypes.kAudioFormatLinearPCM
import platform.CoreFoundation.CFRelease
import platform.CoreMedia.CMBlockBufferCopyDataBytes
import platform.CoreMedia.CMBlockBufferGetDataLength
import platform.CoreMedia.CMSampleBufferGetDataBuffer
import platform.CoreMedia.CMSampleBufferGetPresentationTimeStamp
import platform.CoreMedia.CMTimeGetSeconds
import platform.Foundation.NSURL

/**
 * Lyric timing offset for one song, from listening to it. The pure alignment core lives in
 * [MusicLyricsAligner]; this class decodes the song's local audio through AVAssetReader, keeps
 * the vocal envelope of the last few songs and reports how the estimate went.
 */
internal class MusicLyricsAutoSync {
    sealed interface Outcome {
        data class Estimated(val estimate: MusicOffsetEstimate, val sure: Boolean) : Outcome
        data object NoAudio : Outcome
        data object TooLittleAudio : Outcome
        data object NoMatch : Outcome
        data object Failed : Outcome
    }

    /** What the last few songs sounded like, so trying again is instant. Guarded by [heardLock]. */
    private val heard = LinkedHashMap<String, MusicVocalEnvelope>()
    private val heardLock = Any()

    private fun rememberHeard(songId: String, envelope: MusicVocalEnvelope) {
        synchronized(heardLock) {
            heard.remove(songId)
            heard[songId] = envelope
            while (heard.size > 3) {
                val oldest = heard.keys.firstOrNull() ?: break
                heard.remove(oldest)
            }
        }
    }

    fun release() {
        synchronized(heardLock) { heard.clear() }
    }

    suspend fun estimate(
        songId: String,
        durationMs: Long,
        lines: List<LyricLine>,
        onProgress: (Float) -> Unit = {},
    ): Outcome {
        val sung = musicSungLinesOf(lines)
        if (sung.size < MinSungLines || sung.none { it.startMs > 0L }) return Outcome.NoMatch
        val path = localAudioPath(songId) ?: return Outcome.NoAudio
        return try {
            withContext(Dispatchers.Default) {
                withTimeoutOrNull(TimeoutMs) {
                    listenAndAlign(songId, path, durationMs, sung, onProgress)
                } ?: Outcome.Failed
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Outcome.Failed
        }
    }

    private fun localAudioPath(songId: String): String? {
        val downloaded = runCatching {
            com.nuvio.app.music.next.MusicDownloads.downloadedSong(songId)
        }.getOrNull()
        val local = com.nuvio.app.music.next.LocalMusicRepository.tracks.value.firstOrNull { it.videoId == songId }
        val candidates = listOf(local?.localPath, local?.localUri, downloaded?.localPath, downloaded?.localUri)
        for (candidate in candidates) {
            val raw = candidate?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val path = if (raw.startsWith("file://")) {
                runCatching { NSURL.URLWithString(raw)?.path }.getOrNull() ?: raw.removePrefix("file://")
            } else raw
            if (runCatching { File(path).exists() }.getOrDefault(false)) return path
        }
        return null
    }

    private suspend fun listenAndAlign(
        songId: String,
        path: String,
        durationMs: Long,
        sung: List<MusicSungLine>,
        onProgress: (Float) -> Unit,
    ): Outcome {
        val cached = synchronized(heardLock) { heard[songId] }
        val vocals = if (cached != null) {
            cached
        } else {
            val analyzer = MusicVocalAnalyzer()
            val decoded = decodePcm(path, analyzer, durationMs, onProgress)
            if (!decoded) return Outcome.NoAudio
            val listened = analyzer.finish() ?: return Outcome.TooLittleAudio
            rememberHeard(songId, listened)
            listened
        }
        val alignment = MusicLyricsAligner.align(sung, vocals, MaxOffsetMs) ?: return Outcome.NoMatch
        if (alignment.confidence < MinConfidence) return Outcome.NoMatch
        return Outcome.Estimated(alignment, sure = alignment.confidence >= SureConfidence)
    }

    private suspend fun decodePcm(
        path: String,
        analyzer: MusicVocalAnalyzer,
        durationMs: Long,
        onProgress: (Float) -> Unit,
    ): Boolean {
        val url = NSURL.fileURLWithPath(path)
        val asset = AVURLAsset(uRL = url, options = null)
        val track = asset.tracksWithMediaType(AVMediaTypeAudio).firstOrNull() as? AVAssetTrack ?: return false
        val reader = AVAssetReader(asset = asset, error = null)
        val output = AVAssetReaderTrackOutput(
            track = track,
            outputSettings = mapOf(
                "AVFormatIDKey" to kAudioFormatLinearPCM,
                "AVSampleRateKey" to DecodeSampleRate,
                "AVNumberOfChannelsKey" to 1,
                "AVLinearPCMBitDepthKey" to 16,
                "AVLinearPCMIsBigEndianKey" to false,
                "AVLinearPCMIsFloatKey" to false,
                "AVLinearPCMIsNonInterleaved" to false,
            ),
        )
        if (!reader.canAddOutput(output)) return false
        reader.addOutput(output)
        if (!reader.startReading()) return false
        var sampleCursorUs = 0L
        try {
            while (reader.status == AVAssetReaderStatusReading) {
                currentCoroutineContext().ensureActive()
                val sampleBuffer = output.copyNextSampleBuffer() ?: break
                try {
                    val block = CMSampleBufferGetDataBuffer(sampleBuffer) ?: continue
                    val length = CMBlockBufferGetDataLength(block).toInt()
                    if (length <= 0) continue
                    val bytes = ByteArray(length)
                    val status = bytes.usePinned { pinned ->
                        CMBlockBufferCopyDataBytes(block, 0uL, length.toULong(), pinned.addressOf(0))
                    }
                    if (status != 0) continue
                    val seconds = CMTimeGetSeconds(CMSampleBufferGetPresentationTimeStamp(sampleBuffer))
                    val presentationUs = if (seconds.isFinite() && seconds >= 0.0) {
                        (seconds * 1_000_000.0).toLong()
                    } else sampleCursorUs
                    sampleCursorUs = presentationUs + length * 1_000_000L / (DecodeSampleRate * 2L)
                    if (presentationUs > MaxSongUs) break
                    val pcm = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    analyzer.feed(pcm, channels = 1, inputRate = DecodeSampleRate, presentationUs = presentationUs)
                    if (durationMs > 0L) {
                        onProgress((presentationUs / 1000f / durationMs).coerceIn(0f, 1f))
                    }
                } finally {
                    CFRelease(sampleBuffer)
                }
            }
        } finally {
            reader.cancelReading()
        }
        return true
    }

    private companion object {
        const val DecodeSampleRate = 44_100
        const val MaxOffsetMs = 10_000
        const val MaxSongUs = 15 * 60_000_000L
        const val TimeoutMs = 120_000L
        const val MinSungLines = 4
        const val MinConfidence = 0.3f
        const val SureConfidence = 0.55f
    }
}

@Composable
internal fun rememberLyricsOffsetMs(songId: String?): Int {
    val revision by MusicLyricsOffsetStore.revision.collectAsState()
    return remember(songId, revision) {
        songId?.let { MusicLyricsOffsetStore.offsetsFor(it).effectiveMs } ?: 0
    }
}
