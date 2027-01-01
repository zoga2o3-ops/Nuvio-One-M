package com.nuvio.app.remote

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.Wearable
import com.nuvio.app.livetv.data.StalkerLinks
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.player.LiveTvDrm
import com.nuvio.app.livetv.player.StalkerPlayback
import com.nuvio.app.livetv.player.liveTvHttpFactory
import com.nuvio.one.link.LISTEN_PATH
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Plays a game's channel without a picture or a sound here, and sends what is heard to the watch. A channel is far too
 * much for a watch to fetch by itself, and its address stays on the phone. Runs on the main thread.
 */
@OptIn(UnstableApi::class)
internal class WatchEar(private val app: Context, private val say: (String, String) -> Unit, private val keep: (Boolean) -> Unit) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val channels = Wearable.getChannelClient(app)
    private var id = ""
    private var heard = 0L
    private var job: Job? = null
    private var player: ExoPlayer? = null
    private var pipe: AacPipe? = null
    private var line: ChannelClient.Channel? = null

    /** The watch says this every few seconds. When it goes quiet, the provider's connection is let go. */
    fun play(node: String, game: String, sources: () -> List<LiveChannel>) {
        heard = android.os.SystemClock.elapsedRealtime()
        if (game == id && job?.isActive == true) return
        if (id.isNotEmpty()) stop(id)
        id = game
        keep(true)
        job = scope.launch {
            try { run(node, game, sources) } finally { close(); if (id == game) { id = ""; keep(false) } }
        }
    }
    fun stop(game: String) {
        if (game != id) return
        job?.cancel()
        job = null
        close()
        id = ""
        keep(false)
    }
    private fun close() {
        player?.release()
        player = null
        pipe?.close()
        pipe = null
        line?.let { runCatching { channels.close(it) } }
        line = null
    }

    private suspend fun run(node: String, game: String, sources: () -> List<LiveChannel>) {
        // An add-on's channel has no address of its own until it is asked for one.
        val all = sources().filter { it.url.isNotBlank() }.take(4)
        if (all.isEmpty()) return say(game, "none")
        for (c in all) {
            val opened = runCatching { channels.openChannel(node, LISTEN_PATH).await() }.getOrNull() ?: return say(game, "failed")
            line = opened
            val out = runCatching { channels.getOutputStream(opened).await() }.getOrNull() ?: return say(game, "failed")
            var broken = false
            val sender = AacPipe(out) { broken = true }
            pipe = sender
            val p = make(c, sender)
            player = p
            p.addListener(object : Player.Listener { override fun onPlayerError(error: PlaybackException) { broken = true } })
            p.prepare()
            p.play()
            var waited = 0
            while (!broken && android.os.SystemClock.elapsedRealtime() - heard < QUIET_MS) {
                delay(1_000)
                if (!sender.sent && ++waited > START_S) broken = true
            }
            val worked = sender.sent
            close()
            if (!broken) return
            // It played and then broke: the watch asks again by itself.
            if (worked) return
        }
        say(game, "failed")
    }

    private fun make(c: LiveChannel, to: AacPipe): ExoPlayer {
        val renderers = object : DefaultRenderersFactory(app) {
            // Always as plain samples: a sound passed on untouched can't be sent.
            @Suppress("DEPRECATION")
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder().setAudioProcessors(arrayOf(TeeAudioProcessor(to))).build()
        }.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON).setEnableDecoderFallback(true)
        val http = StalkerPlayback.wrap(liveTvHttpFactory(c.headers, connectTimeoutMs = 15_000, readTimeoutMs = 20_000))
        val item = MediaItem.Builder().setUri(c.url).apply { if (StalkerLinks.isStalker(c.url)) StalkerLinks.mimeHint(c.url)?.let { setMimeType(it) } }.build()
        LiveTvDrm.remember(c)
        return ExoPlayer.Builder(app, renderers).setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(4_000, 15_000, 1_000, 2_000).build()).setWakeMode(C.WAKE_MODE_NETWORK).build().apply {
                trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                volume = 0f
                val protected = LiveTvDrm.mediaSourceFor(c.url, item, http, androidx.media3.extractor.DefaultExtractorsFactory())
                if (protected != null) setMediaSource(protected) else setMediaItem(item)
            }
    }

    private companion object { const val QUIET_MS = 22_000L; const val START_S = 25 }
}

private suspend fun <T> com.google.android.gms.tasks.Task<T>.await(): T = suspendCancellableCoroutine { c ->
    addOnCompleteListener { t -> if (!c.isActive) return@addOnCompleteListener; if (t.isSuccessful) c.resume(t.result) else c.resumeWithException(t.exception ?: java.io.IOException("cancelled")) }
}

/** Turns the samples a player hands over into AAC and writes it, each piece with a header so it can be joined anywhere. */
@OptIn(UnstableApi::class)
internal class AacPipe(private val out: OutputStream, private val broke: () -> Unit) : TeeAudioProcessor.AudioBufferSink {
    private class Piece(val rate: Int, val stereo: ByteArray)
    private val waiting = LinkedBlockingDeque<Piece>()
    @Volatile private var held = 0
    @Volatile private var over = false
    @Volatile var sent = false; private set
    private var rate = 0
    private var count = 0
    private val worker = thread(name = "watch-sound") { runCatching { work() }.onFailure { if (!over) broke() } }

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) { rate = sampleRateHz; count = if (encoding == C.ENCODING_PCM_16BIT) channelCount else 0 }
    override fun handleBuffer(buffer: ByteBuffer) {
        if (over || rate == 0 || count == 0) return
        val s = twoChannels(buffer, count)
        if (s.isEmpty()) return
        // The way to the watch is too slow right now: what is late is dropped, so it never falls behind the game.
        if (held > rate * 4 * HOLD_S) { waiting.clear(); held = 0 }
        waiting.add(Piece(rate, s))
        held += s.size
    }
    fun close() { over = true; worker.interrupt() }

    private fun work() {
        var codec: MediaCodec? = null
        var at = 0
        var time = 0L
        val info = MediaCodec.BufferInfo()
        try {
            while (!over) {
                val p = waiting.poll(500, TimeUnit.MILLISECONDS) ?: continue
                held = (held - p.stereo.size).coerceAtLeast(0)
                if (codec == null || at != p.rate) {
                    codec?.let { it.stop(); it.release() }
                    at = p.rate
                    codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                        configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, at, 2).apply {
                            setInteger(MediaFormat.KEY_BIT_RATE, 96_000)
                            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                        }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                        start()
                    }
                }
                var from = 0
                while (from < p.stereo.size && !over) {
                    val n = codec.dequeueInputBuffer(20_000)
                    if (n >= 0) {
                        val b = codec.getInputBuffer(n)!!
                        val part = minOf(b.remaining(), p.stereo.size - from)
                        b.put(p.stereo, from, part)
                        codec.queueInputBuffer(n, 0, part, time, 0)
                        time += part * 1_000_000L / 4 / at
                        from += part
                    }
                    while (true) {
                        val o = codec.dequeueOutputBuffer(info, 0)
                        if (o < 0) { if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue else break }
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            val frame = ByteArray(info.size)
                            codec.getOutputBuffer(o)!!.apply { position(info.offset); get(frame) }
                            out.write(adtsHeader(frame.size, at))
                            out.write(frame)
                            sent = true
                        }
                        codec.releaseOutputBuffer(o, false)
                    }
                }
            }
        } finally {
            runCatching { codec?.release() }
            runCatching { out.close() }
        }
    }

    companion object {
        private const val HOLD_S = 6
        private val RATES = intArrayOf(96_000, 88_200, 64_000, 48_000, 44_100, 32_000, 24_000, 22_050, 16_000, 12_000, 11_025, 8_000)

        /** AAC-LC, two channels. */
        fun adtsHeader(frame: Int, rate: Int): ByteArray {
            val n = frame + 7
            val r = RATES.indexOf(rate).let { if (it < 0) 3 else it }
            return byteArrayOf(0xFF.toByte(), 0xF1.toByte(), ((1 shl 6) or (r shl 2)).toByte(), ((2 shl 6) or (n shr 11)).toByte(), (n shr 3).toByte(), ((n and 7 shl 5) or 0x1F).toByte(), 0xFC.toByte())
        }

        /** 16-bit samples of any number of channels as two. In surround the commentary is in the middle one (third), so it goes to both. */
        fun twoChannels(from: ByteBuffer, count: Int): ByteArray {
            val b = from.asReadOnlyBuffer().order(ByteOrder.nativeOrder())
            val frames = b.remaining() / 2 / count
            val out = ByteArray(frames * 4)
            val o = ByteBuffer.wrap(out).order(ByteOrder.nativeOrder())
            val start = b.position()
            for (i in 0 until frames) {
                fun s(c: Int) = b.getShort(start + (i * count + c) * 2).toInt()
                val l: Int
                val r: Int
                if (count == 1) { l = s(0); r = l }
                else if (count < 3) { l = s(0); r = s(1) }
                else { val mid = s(2) * 7 / 10; l = s(0) * 6 / 10 + mid; r = s(1) * 6 / 10 + mid }
                o.putShort(l.coerceIn(-32768, 32767).toShort())
                o.putShort(r.coerceIn(-32768, 32767).toShort())
            }
            return out
        }
    }
}
