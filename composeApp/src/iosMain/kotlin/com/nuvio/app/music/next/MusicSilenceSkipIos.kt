@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.music.next

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.sqrt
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
 * Finds silent stretches in a song's audio with AVAssetReader and caches them per video id. The
 * player's ticker skips those stretches when Skip silence is on, mirroring ExoPlayer's silence
 * skipping on Android.
 */
internal object MusicSilenceSkip {
    private const val SampleRate = 8_000
    private const val WindowSamples = 80 // 10 ms
    private const val Threshold = 0.01f
    private const val MinSilenceMs = 900L
    private const val MaxAnalysisUs = 15 * 60_000_000L
    private const val MaxCachedTracks = 24

    private data class Interval(val startMs: Long, val endMs: Long)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val maps = LinkedHashMap<String, List<Interval>>()
    private val active = HashSet<String>()

    /** Starts analysing the stream once per video id, unless its map is already known. */
    fun start(videoId: String, url: String, headers: Map<String, String>) {
        if (videoId.isBlank() || url.isBlank()) return
        synchronized(lock) {
            if (maps.containsKey(videoId) || !active.add(videoId)) return
        }
        scope.launch {
            try {
                val intervals = runCatching { analyze(url, headers) }.getOrNull()
                synchronized(lock) {
                    maps.remove(videoId)
                    maps[videoId] = intervals ?: emptyList()
                    while (maps.size > MaxCachedTracks) {
                        val oldest = maps.keys.firstOrNull() ?: break
                        maps.remove(oldest)
                    }
                }
            } finally {
                synchronized(lock) { active.remove(videoId) }
            }
        }
    }

    /** The end of the silent stretch containing [positionMs], or null when it is not silent. */
    fun endFor(videoId: String, positionMs: Long): Long? {
        val intervals = synchronized(lock) { maps[videoId] } ?: return null
        for (interval in intervals) {
            if (positionMs >= interval.startMs - 120L && positionMs < interval.endMs - 150L) {
                return interval.endMs
            }
        }
        return null
    }

    private fun analyze(url: String, headers: Map<String, String>): List<Interval> {
        val trimmed = url.trim()
        val nsUrl = when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") || trimmed.startsWith("file://") ->
                NSURL.URLWithString(trimmed)
            trimmed.startsWith("/") -> NSURL.fileURLWithPath(trimmed)
            else -> NSURL.URLWithString(trimmed)
        } ?: return emptyList()
        val remote = trimmed.startsWith("http://") || trimmed.startsWith("https://")
        val asset = if (headers.isNotEmpty() && remote) {
            AVURLAsset(uRL = nsUrl, options = mapOf("AVURLAssetHTTPHeaderFieldsKey" to headers))
        } else {
            AVURLAsset(uRL = nsUrl, options = null)
        }
        val track = asset.tracksWithMediaType(AVMediaTypeAudio).firstOrNull() as? AVAssetTrack ?: return emptyList()
        val reader = AVAssetReader(asset = asset, error = null)
        val output = AVAssetReaderTrackOutput(
            track = track,
            outputSettings = mapOf(
                "AVFormatIDKey" to kAudioFormatLinearPCM,
                "AVSampleRateKey" to SampleRate,
                "AVNumberOfChannelsKey" to 1,
                "AVLinearPCMBitDepthKey" to 16,
                "AVLinearPCMIsBigEndianKey" to false,
                "AVLinearPCMIsFloatKey" to false,
                "AVLinearPCMIsNonInterleaved" to false,
            ),
        )
        if (!reader.canAddOutput(output)) return emptyList()
        reader.addOutput(output)
        if (!reader.startReading()) return emptyList()

        val found = ArrayList<Interval>()
        var windowSum = 0.0
        var windowCount = 0
        var silentStartUs = -1L
        var cursorUs = 0L
        try {
            while (reader.status == AVAssetReaderStatusReading) {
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
                    } else cursorUs
                    val samples = length / 2
                    var i = 0
                    while (i < samples) {
                        val offset = i * 2
                        val low = bytes[offset].toInt() and 0xFF
                        val high = bytes[offset + 1].toInt()
                        val sample = ((high shl 8) or low).toShort() / 32_768f
                        windowSum += sample.toDouble() * sample.toDouble()
                        windowCount++
                        i++
                        if (windowCount == WindowSamples) {
                            val rms = sqrt(windowSum / windowCount).toFloat()
                            val atUs = presentationUs + i.toLong() * 1_000_000L / SampleRate
                            if (rms < Threshold) {
                                if (silentStartUs < 0L) silentStartUs = atUs - 10_000L
                            } else {
                                if (silentStartUs >= 0L) {
                                    val startMs = (silentStartUs / 1000L).coerceAtLeast(0L)
                                    val endMs = atUs / 1000L
                                    if (endMs - startMs >= MinSilenceMs) found += Interval(startMs, endMs)
                                }
                                silentStartUs = -1L
                            }
                            windowSum = 0.0
                            windowCount = 0
                        }
                    }
                    cursorUs = presentationUs + samples.toLong() * 1_000_000L / SampleRate
                    if (cursorUs >= MaxAnalysisUs) break
                } finally {
                    CFRelease(sampleBuffer)
                }
            }
        } finally {
            reader.cancelReading()
        }
        return found
    }
}
