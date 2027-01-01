@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.music.next

import android.content.Context
import android.net.Uri
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.AVFoundation.AVAssetReader
import platform.AVFoundation.AVAssetReaderStatusCompleted
import platform.AVFoundation.AVAssetReaderStatusReading
import platform.AVFoundation.AVAssetReaderTrackOutput
import platform.AVFoundation.AVAssetTrack
import platform.AVFoundation.AVMediaTypeAudio
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.duration
import platform.AVFoundation.tracksWithMediaType
import platform.CoreAudioTypes.kAudioFormatLinearPCM
import platform.CoreFoundation.CFRelease
import platform.CoreMedia.CMBlockBufferCopyDataBytes
import platform.CoreMedia.CMBlockBufferGetDataLength
import platform.CoreMedia.CMSampleBufferGetDataBuffer
import platform.CoreMedia.CMSampleBufferGetPresentationTimeStamp
import platform.CoreMedia.CMTimeGetSeconds
import platform.Foundation.NSURL

/** Decodes a song's audio to mono samples at [MusicCrossmixSampleRate] and feeds them to an analyzer. */
internal object MusicCrossmixDecoder {
    /** the longest song that is read whole, in microseconds */
    const val MaxTrackUs = 15 * 60_000_000L

    class Outcome(val reachedEnd: Boolean, val lastPresentationUs: Long, val durationUs: Long)

    /**
     * Reads the first audio track of [uri]. Throws when the source cannot be opened or decoded
     * (for example a stream that needs headers the platform does not accept), or when [deadlineMs]
     * passes first. Nothing is cached here; the caller decides what to keep.
     */
    fun decodeInto(
        context: Context,
        uri: Uri,
        headers: Map<String, String>,
        analyzer: MusicCrossmixAnalyzer,
        deadlineMs: Long,
    ): Outcome {
        val raw = uri.toString()
        val scheme = uri.scheme?.lowercase()
        val url = when (scheme) {
            "http", "https" -> NSURL.URLWithString(raw) ?: error("bad stream address")
            "file", null -> {
                val path = uri.path?.takeIf { it.isNotBlank() } ?: raw.removePrefix("file://")
                NSURL.fileURLWithPath(path)
            }
            else -> NSURL.URLWithString(raw) ?: error("unsupported audio location")
        }
        val asset = if (headers.isNotEmpty() && (scheme == "http" || scheme == "https")) {
            AVURLAsset(uRL = url, options = mapOf("AVURLAssetHTTPHeaderFieldsKey" to headers))
        } else {
            AVURLAsset(uRL = url, options = null)
        }
        val track = asset.tracksWithMediaType(AVMediaTypeAudio).firstOrNull() as? AVAssetTrack
            ?: error("no audio track")
        val durationUs = runCatching {
            val seconds = CMTimeGetSeconds(asset.duration)
            if (seconds.isFinite() && seconds > 0.0) (seconds * 1_000_000.0).toLong() else 0L
        }.getOrDefault(0L)
        val reader = AVAssetReader(asset = asset, error = null)
        val output = AVAssetReaderTrackOutput(
            track = track,
            outputSettings = mapOf(
                "AVFormatIDKey" to kAudioFormatLinearPCM,
                "AVSampleRateKey" to MusicCrossmixSampleRate,
                "AVNumberOfChannelsKey" to 1,
                "AVLinearPCMBitDepthKey" to 16,
                "AVLinearPCMIsBigEndianKey" to false,
                "AVLinearPCMIsFloatKey" to false,
                "AVLinearPCMIsNonInterleaved" to false,
            ),
        )
        if (!reader.canAddOutput(output)) error("cannot read audio track")
        reader.addOutput(output)
        if (!reader.startReading()) error("cannot start decoding")

        var stoppedEarly = false
        var lastUs = 0L
        var sampleCursorUs = 0L
        val chunk = FloatArray(8_192)
        try {
            while (reader.status == AVAssetReaderStatusReading) {
                if (System.currentTimeMillis() > deadlineMs) error("timed out while decoding")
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
                    val endUs = presentationUs + length.toLong() * 1_000_000L / (MusicCrossmixSampleRate * 2L)
                    sampleCursorUs = endUs
                    lastUs = endUs
                    if (lastUs >= MaxTrackUs) {
                        stoppedEarly = true
                        break
                    }
                    val samples = length / 2
                    var at = 0
                    while (at < samples) {
                        val count = minOf(chunk.size, samples - at)
                        for (i in 0 until count) {
                            val offset = (at + i) * 2
                            val low = bytes[offset].toInt() and 0xFF
                            val high = bytes[offset + 1].toInt()
                            chunk[i] = ((high shl 8) or low).toShort() / 32_768f
                        }
                        analyzer.feed(chunk, count)
                        at += count
                    }
                } finally {
                    CFRelease(sampleBuffer)
                }
            }
            val reachedEnd = !stoppedEarly && reader.status == AVAssetReaderStatusCompleted
            return Outcome(reachedEnd = reachedEnd, lastPresentationUs = lastUs, durationUs = durationUs)
        } finally {
            runCatching { reader.cancelReading() }
        }
    }
}
