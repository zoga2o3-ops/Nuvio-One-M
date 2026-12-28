package com.nuvio.app.music

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File

/**
 * Copies the audio track of a media file into a new MP4, dropping any video.
 *
 * YouTube's only directly fetchable stream is the combined muxed one (video and audio in a single
 * file), so an audio export has to keep the audio and discard the rest. Samples are copied, not
 * decoded, so this is fast and lossless.
 */
internal object AudioTrackStripper {
    fun stripToAudio(input: File, output: File): String {
        val extractor = MediaExtractor()
        val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            extractor.setDataSource(input.absolutePath)
            val audioTrack = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)
                    ?.startsWith("audio/") == true
            } ?: error("no audio track in the downloaded stream")
            val format = extractor.getTrackFormat(audioTrack)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: "audio/mp4"

            val outTrack = muxer.addTrack(format)
            muxer.start()
            extractor.selectTrack(audioTrack)

            val maxChunk = (format.takeIf { it.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE) }?.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)?.takeIf { it > 0 }
                ?: (256 * 1024)).coerceAtLeast(64 * 1024)
            val buffer = java.nio.ByteBuffer.allocateDirect(maxChunk)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.set(
                    0,
                    size,
                    extractor.sampleTime,
                    extractor.sampleFlags,
                )
                muxer.writeSampleData(outTrack, buffer, info)
                extractor.advance()
            }
            muxer.stop()
            return mime
        } finally {
            runCatching { extractor.release() }
            runCatching { muxer.release() }
        }
    }
}
