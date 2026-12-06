package com.nuvio.app.music

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.naman14.androidlame.AndroidLame
import com.naman14.androidlame.LameBuilder
import java.io.File

/**
 * Decodes an audio file to PCM and encodes it to MP3 with LAME.
 *
 * The bundled FFmpeg is a decoder build with no MP3 encoder, so the app ships LAME for this one
 * job. Decoding streams frame by frame straight into the encoder: holding a whole track's PCM in
 * memory needs hundreds of MB and fails with OutOfMemoryError on long songs.
 */
internal object Mp3Encoder {
    /** LAME wants 1152 samples per frame. */
    private const val SAMPLES_PER_FRAME = 1152

    /**
     * LAME quality 0 is the slowest and 9 the fastest. 7 is still far past transparent at a
     * 256 kbps CBR target, and it encodes noticeably faster than the default of 5.
     */
    private const val LAME_QUALITY = 7

    fun encode(
        input: File,
        output: File,
        bitrateKbps: Int,
        title: String?,
        artist: String?,
        album: String?,
        onProgress: (Float) -> Unit = {},
    ) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var lame: AndroidLame? = null
        try {
            extractor.setDataSource(input.absolutePath)
            val trackIndex = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)
                    ?.startsWith("audio/") == true
            } ?: error("No audio track found")
            extractor.selectTrack(trackIndex)
            val format = extractor.getTrackFormat(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: error("No audio mime type")
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val durationUs = format.getLongOrDefault(MediaFormat.KEY_DURATION, 0L)

            val mp3 = AndroidLame(
                LameBuilder()
                    .setInSampleRate(sampleRate)
                    .setOutSampleRate(sampleRate)
                    .setOutChannels(channels)
                    .setOutBitrate(bitrateKbps)
                    .setQuality(LAME_QUALITY)
                    .setId3tagTitle(title.orEmpty())
                    .setId3tagArtist(artist.orEmpty())
                    .setId3tagAlbum(album.orEmpty()),
            )
            lame = mp3

            val encoder = MediaCodec.createDecoderByType(mime)
            codec = encoder
            encoder.configure(format, null, null, 0)
            encoder.start()

            val outBuffer = ByteArray((SAMPLES_PER_FRAME * 2 * 1.25).toInt() + 7200)
            val frameSamples = SAMPLES_PER_FRAME * channels
            // One reusable frame buffer: LAME takes a whole array per call, so the frame is copied
            // out of the pending PCM rather than allocated again for every frame.
            val frame = ShortArray(frameSamples)
            // Decoded PCM waiting for a full LAME frame. It grows only when a decoder buffer is
            // larger than the spare room, and the leftover tail is moved back to the front.
            var pending = ShortArray(frameSamples * 4)
            var pendingCount = 0
            val info = MediaCodec.BufferInfo()
            var sawInputEnd = false
            var sawOutputEnd = false

            output.outputStream().buffered().use { file ->
                while (!sawOutputEnd) {
                    var queuedInput = false
                    if (!sawInputEnd) {
                        val inIndex = encoder.dequeueInputBuffer(10_000)
                        if (inIndex >= 0) {
                            val buffer = encoder.getInputBuffer(inIndex) ?: error("No input buffer")
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                encoder.queueInputBuffer(
                                    inIndex,
                                    0,
                                    0,
                                    0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                sawInputEnd = true
                            } else {
                                encoder.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                            queuedInput = true
                        }
                    }
                    // Right after queuing input, don't sit out a timeout: take whatever is ready.
                    // Waiting only happens in dequeueInputBuffer, which paces the loop.
                    val outIndex = encoder.dequeueOutputBuffer(info, if (queuedInput) 0 else 10_000)
                    if (outIndex >= 0) {
                        encoder.getOutputBuffer(outIndex)?.let { buffer ->
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val shorts = buffer.asShortBuffer()
                            val incoming = shorts.remaining()
                            if (pending.size - pendingCount < incoming) {
                                pending = pending.copyOf(maxOf(pending.size * 2, pendingCount + incoming))
                            }
                            shorts.get(pending, pendingCount, incoming)
                            pendingCount += incoming
                            // Encode every whole LAME frame now, keeping only the remainder.
                            var offset = 0
                            while (pendingCount - offset >= frameSamples) {
                                System.arraycopy(pending, offset, frame, 0, frameSamples)
                                val encoded = mp3.encodeBufferInterLeaved(
                                    frame,
                                    SAMPLES_PER_FRAME,
                                    outBuffer,
                                )
                                if (encoded > 0) file.write(outBuffer, 0, encoded)
                                offset += frameSamples
                            }
                            if (offset > 0) {
                                val left = pendingCount - offset
                                System.arraycopy(pending, offset, pending, 0, left)
                                pendingCount = left
                            }
                        }
                        encoder.releaseOutputBuffer(outIndex, false)
                        if (durationUs > 0) {
                            onProgress((info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f))
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            sawOutputEnd = true
                        }
                    }
                }

                // Flush the partial frame left over, then LAME's own tail.
                if (pendingCount > 0) {
                    val frames = (pendingCount / channels).coerceAtMost(SAMPLES_PER_FRAME)
                    if (frames > 0) {
                        val padded = pending.copyOf(frames * channels)
                        val encoded = mp3.encodeBufferInterLeaved(padded, frames, outBuffer)
                        if (encoded > 0) file.write(outBuffer, 0, encoded)
                    }
                }
                val tail = ByteArray(7200)
                val flushed = mp3.flush(tail)
                if (flushed > 0) file.write(tail, 0, flushed)
            }
            onProgress(1f)
        } finally {
            lame?.let { runCatching { it.close() } }
            codec?.let { runCatching { it.stop() }; runCatching { it.release() } }
            runCatching { extractor.release() }
        }
    }

    private fun MediaFormat.getLongOrDefault(key: String, fallback: Long): Long =
        if (containsKey(key)) getLong(key) else fallback
}
