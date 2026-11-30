package com.nuvio.app.music

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.naman14.androidlame.AndroidLame
import com.naman14.androidlame.LameBuilder
import java.io.File
import java.io.InputStream

/**
 * Decodes an audio file to PCM and encodes it to MP3 with LAME.
 *
 * The bundled FFmpeg is a decoder build with no MP3 encoder, so the app ships LAME for this one
 * job. Everything here runs on the caller's IO thread and writes into memory: export already has
 * the whole file on disk, and a track's PCM is a few tens of MB at most.
 */
internal object Mp3Encoder {
    /** LAME wants 1152 samples per frame. */
    private const val SAMPLES_PER_FRAME = 1152

    fun encode(
        input: File,
        bitrateKbps: Int,
        title: String?,
        artist: String?,
        album: String?,
        onEncoded: (InputStream) -> Unit,
    ) {
        val pcm = decodeToPcm(input)
        val lame = AndroidLame(
            LameBuilder()
                .setInSampleRate(pcm.sampleRate)
                .setOutSampleRate(pcm.sampleRate)
                .setOutChannels(pcm.channels)
                .setOutBitrate(bitrateKbps)
                .setQuality(2)
                .setId3tagTitle(title.orEmpty())
                .setId3tagArtist(artist.orEmpty())
                .setId3tagAlbum(album.orEmpty()),
        )
        try {
            onEncoded(encodePcm(lame, pcm))
        } finally {
            lame.close()
        }
    }

    private data class Pcm(
        val samples: ShortArray,
        val channels: Int,
        val sampleRate: Int,
    )

    private fun decodeToPcm(input: File): Pcm {
        val extractor = MediaExtractor()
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

            val codec = MediaCodec.createDecoderByType(mime)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val out = ArrayList<Short>()
                val info = MediaCodec.BufferInfo()
                var sawInputEnd = false
                var sawOutputEnd = false
                while (!sawOutputEnd) {
                    if (!sawInputEnd) {
                        val inIndex = codec.dequeueInputBuffer(10_000)
                        if (inIndex >= 0) {
                            val buffer = codec.getInputBuffer(inIndex) ?: error("No input buffer")
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(
                                    inIndex,
                                    0,
                                    0,
                                    0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                sawInputEnd = true
                            } else {
                                codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                    if (outIndex >= 0) {
                        codec.getOutputBuffer(outIndex)?.let { buffer ->
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            val shorts = buffer.asShortBuffer()
                            val chunk = ShortArray(shorts.remaining())
                            shorts.get(chunk)
                            chunk.forEach(out::add)
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            sawOutputEnd = true
                        }
                    } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        // The format can be restated after the first frame; the rate is unchanged.
                    }
                }
                val samples = out.toShortArray()
                return Pcm(stripToFrames(samples, channels), channels, sampleRate)
            } finally {
                runCatching { codec.stop() }
                codec.release()
            }
        } finally {
            extractor.release()
        }
    }

    /** Trim the tail so the PCM length is a whole number of LAME frames. */
    private fun stripToFrames(samples: ShortArray, channels: Int): ShortArray {
        val frameSamples = SAMPLES_PER_FRAME * channels
        if (frameSamples <= 0) return samples
        val usable = samples.size - (samples.size % frameSamples)
        return if (usable == samples.size) samples else samples.copyOf(usable)
    }

    private fun encodePcm(lame: AndroidLame, pcm: Pcm): InputStream {
        val mp3 = java.io.ByteArrayOutputStream()
        val outBuffer = ByteArray((SAMPLES_PER_FRAME * pcm.channels * 1.25).toInt() + 7200)
        val totalFrames = pcm.samples.size / pcm.channels
        var offset = 0
        while (offset < totalFrames) {
            val frames = minOf(SAMPLES_PER_FRAME, totalFrames - offset)
            val start = offset * pcm.channels
            val frame = pcm.samples.copyOfRange(start, start + frames * pcm.channels)
            val encoded = lame.encodeBufferInterLeaved(frame, frames, outBuffer)
            if (encoded > 0) mp3.write(outBuffer, 0, encoded)
            offset += frames
        }
        val tail = ByteArray(7200)
        val flushed = lame.flush(tail)
        if (flushed > 0) mp3.write(tail, 0, flushed)
        return mp3.toByteArray().inputStream()
    }
}
