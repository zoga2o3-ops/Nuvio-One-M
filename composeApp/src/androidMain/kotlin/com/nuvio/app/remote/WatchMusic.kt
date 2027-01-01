package com.nuvio.app.remote

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import androidx.wear.remote.interactions.RemoteActivityHelper
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.google.android.gms.wearable.Wearable
import com.nuvio.app.music.MusicPlayer
import com.nuvio.app.music.engine.data.model.artworkAt
import com.nuvio.one.link.Art
import com.nuvio.one.link.Close
import com.nuvio.one.link.Do
import com.nuvio.one.link.Key
import com.nuvio.one.link.Msg
import com.nuvio.one.link.Open
import com.nuvio.one.link.Picture
import com.nuvio.one.link.Ping
import com.nuvio.one.link.Playing
import com.nuvio.one.link.Song
import com.nuvio.one.link.Sound
import com.nuvio.one.link.State
import com.nuvio.one.link.Volume
import com.nuvio.one.link.Wire
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the watch is told about the music here. The picture is an id: its address stays on the phone. */
internal fun musicForWatch(s: MusicPlayer.State, name: String, sound: Sound): State {
    val song = s.song ?: return State(name)
    return State(name, Playing(
        id = song.videoId, kind = "music", title = song.title, sub = song.artist, art = if (song.thumbnailUrl.isNullOrBlank()) "" else WatchMusic.ART + song.videoId,
        pos = s.positionMs.coerceAtLeast(0), length = s.durationMs.coerceAtLeast(0), paused = !s.isPlaying && !s.isBuffering, loading = s.isBuffering, shuffle = s.shuffle
    ), sound)
}

/** Whether [new] says more than what the watch works out by itself from [old], sent [ago] milliseconds earlier. */
internal fun worthTelling(old: State?, new: State, ago: Long): Boolean {
    val a = old?.play; val b = new.play
    if (old == null || a == null || b == null) return old?.play != b || old?.sound != new.sound
    if (a.copy(pos = 0) != b.copy(pos = 0) || old.sound != new.sound) return true
    val there = a.pos + if (a.paused || a.loading) 0 else ago
    return abs(b.pos - there) > 2_500
}

/** What the watch is told without asking: which song, and whether it plays. */
internal data class MusicBeat(val song: String?, val playing: Boolean)
internal fun beatOf(s: MusicPlayer.State) = MusicBeat(s.song?.videoId, s.song != null && (s.isPlaying || s.isBuffering))
/** Looking through songs with the music off is nothing to tell. */
internal fun worthAnnouncing(old: MusicBeat?, new: MusicBeat): Boolean = new != old && (new.playing || old?.playing == true)

/** The music of this phone, on the watch: what plays, its cover, and the buttons. */
internal class WatchMusic private constructor(private val app: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val audio by lazy { app.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private var node = ""
    private var told: State? = null
    private var toldAt = 0L
    private var job: Job? = null
    private var heard = 0L
    private var beat: MusicBeat? = null
    private var following = false

    /** Tells the watch when music starts, changes or stops, also with its app closed: for the watch face, and to open there. */
    fun follow() {
        if (following) return
        following = true
        scope.launch {
            MusicPlayer.state.map(::beatOf).distinctUntilChanged().collectLatest { b ->
                // A skip passes through a few states.
                delay(600)
                if (worthAnnouncing(beat, b)) { beat = b; announce() }
            }
        }
    }

    private fun announce() {
        val s = musicForWatch(MusicPlayer.state.value, android.os.Build.MODEL, loudness())
        val data = Wire.write(s).encodeToByteArray()
        runCatching {
            Wearable.getNodeClient(app).connectedNodes.addOnSuccessListener { all -> all.forEach { Wearable.getMessageClient(app).sendMessage(it.id, PATH, data) } }
        }
    }

    /** The watch asked to be opened on the music. Its app can't do that by itself while it is closed. */
    private fun openOn(node: String) {
        if (!beatOf(MusicPlayer.state.value).playing) return
        runCatching {
            RemoteActivityHelper(app).startRemoteActivity(Intent(Intent.ACTION_VIEW, Uri.parse("nuvioone://music")).addCategory(Intent.CATEGORY_BROWSABLE), node)
        }
    }

    private fun loudness() = Sound("tv", audio.getStreamVolume(AudioManager.STREAM_MUSIC), audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))

    fun from(source: String, m: Msg) {
        if (m is Do && m.act == "open") { openOn(source); return }
        if (source != node) { node = source; told = null }
        heard = SystemClock.elapsedRealtime()
        when (m) {
            is Close -> { job?.cancel(); job = null; return }
            is Open, is Ping -> told = null
            is Key -> if (m.k == "pp" && MusicPlayer.state.value.song != null) MusicPlayer.toggle()
            is Song -> if (MusicPlayer.state.value.song != null) { if (m.step > 0) MusicPlayer.next() else MusicPlayer.previous() }
            is Do -> if (m.act == "shuffle") MusicPlayer.setShuffle(!MusicPlayer.state.value.shuffle)
            is Volume -> {
                val at = audio.getStreamVolume(AudioManager.STREAM_MUSIC) + m.step.coerceIn(-5, 5)
                runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, at.coerceIn(0, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), 0) }
            }
            is Art -> { scope.launch { send(Picture(m.id, m.px, cover(m.id, m.px.coerceIn(64, 480)))) }; return }
            else -> return
        }
        look()
        // Looked at for as long as the watch keeps asking.
        if (job?.isActive != true) job = scope.launch {
            while (SystemClock.elapsedRealtime() - heard < LEASE_MS) { delay(400); look() }
        }
    }

    private fun look() {
        val s = musicForWatch(MusicPlayer.state.value, android.os.Build.MODEL, loudness())
        val now = SystemClock.elapsedRealtime()
        if (told != null && !worthTelling(told, s, now - toldAt)) return
        told = s; toldAt = now
        send(s)
    }

    private fun send(m: Msg) { if (node.isNotEmpty()) Wearable.getMessageClient(app).sendMessage(node, PATH, Wire.write(m).encodeToByteArray()) }

    private suspend fun cover(id: String, px: Int): String = withContext(Dispatchers.IO) {
        val s = MusicPlayer.state.value
        val song = (listOfNotNull(s.song) + s.queue).firstOrNull { ART + it.videoId == id } ?: return@withContext ""
        val from = song.thumbnailUrl ?: return@withContext ""
        suspend fun get(url: String) = (SingletonImageLoader.get(app).execute(ImageRequest.Builder(app).data(url).size(px).allowHardware(false).build()) as? SuccessResult)?.image?.toBitmap()
        val full = from.artworkAt(px)?.let { get(it) } ?: get(from) ?: return@withContext ""
        android.util.Base64.encodeToString(coverJpeg(full, px), android.util.Base64.NO_WRAP)
    }

    companion object {
        const val PATH = "/nuvio/music"
        const val ART = "phone:"
        /** Longer than the watch takes between two questions. */
        private const val LEASE_MS = 40_000L
        private var one: WatchMusic? = null
        fun get(context: Context): WatchMusic = one ?: WatchMusic(context.applicationContext).also { one = it }
    }
}

/**
 * The largest square in the middle of a [width] by [height] picture without the bars around it. A 4:3 picture from
 * YouTube is a wide one with black above and below. [same] tells whether a whole row or column is one plain color.
 */
internal fun coverSide(width: Int, height: Int, same: (at: Int, row: Boolean) -> Boolean): Int {
    val least = minOf(width, height) / 2
    fun bar(length: Int, row: Boolean): Int {
        var n = 0
        while (n < length / 4 && same(n, row) && same(length - 1 - n, row)) n++
        return n
    }
    val wide = kotlin.math.abs(width * 3 - height * 4) <= 8
    val inside = if (wide) width * 9 / 16 else height
    return minOf(inside, height - 2 * bar(height, true), width - 2 * bar(width, false)).coerceAtLeast(least)
}

private fun Bitmap.plain(at: Int, row: Boolean): Boolean {
    val length = if (row) width else height
    fun pixel(i: Int) = if (row) getPixel(i, at) else getPixel(at, i)
    val first = pixel(0)
    return (0 until length step (length / 48).coerceAtLeast(1)).all { i ->
        val p = pixel(i)
        listOf(16, 8, 0).all { kotlin.math.abs((p shr it and 255) - (first shr it and 255)) <= 12 }
    }
}

/** The middle square of a cover without its bars, small enough for one message to the watch. */
internal fun coverJpeg(full: Bitmap, px: Int): ByteArray {
    val side = coverSide(full.width, full.height, full::plain)
    val square = Bitmap.createBitmap(full, (full.width - side) / 2, (full.height - side) / 2, side, side)
    val small = if (side <= px) square else Bitmap.createScaledBitmap(square, px, px, true)
    var quality = 85
    while (true) {
        val out = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
        if (out.size <= 60 * 1024 || quality <= 25) return out
        quality -= 15
    }
}
