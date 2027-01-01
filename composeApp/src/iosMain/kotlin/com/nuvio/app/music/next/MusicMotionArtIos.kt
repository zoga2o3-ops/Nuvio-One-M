package com.nuvio.app.music.next

import android.content.Context
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.youtube.iosapp.OneTubePlayerController
import com.nuvio.app.youtube.iosapp.OneTubePlayerState
import com.nuvio.app.youtube.iosapp.OneTubeVideoSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** The looping animated cover of an album: a tall one (3:4), which suits the player, and a square one. */
internal data class MotionArt(val tall: String?, val square: String?) {
    val best: String? get() = tall ?: square
}

/**
 * Finds an album's animated cover. The album is matched through the public iTunes search, and its
 * web page on Apple Music is read for the looping video links it carries. It needs no account or
 * key. What was found, or not found, is kept on the device so a song seen before asks nothing again.
 */
internal object MusicMotionArtLookup {
    private const val PREFS_NAME = "nuvio_music_motion_art"
    private const val FOUND_FOR_MS = 30L * 24 * 60 * 60 * 1000
    private const val MISSING_FOR_MS = 12L * 60 * 60 * 1000
    private const val MAX_ENTRIES = 3000
    private const val MAX_PAGE_BYTES = 3_000_000
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

    private val memory = LinkedHashMap<String, Pair<MotionArt?, Long>>()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private fun normal(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

    /** The title without "(feat. ...)", "- Remix" and the like, which is how the catalogue names the plain track. */
    private fun baseTitle(title: String): String =
        title.substringBefore(" (").substringBefore(" [").substringBefore(" - ").trim()

    private fun keyOf(song: Song): String =
        listOf(baseTitle(song.title), song.artist, song.albumName.orEmpty()).joinToString("|") { normal(it) }

    suspend fun find(context: Context, song: Song): MotionArt? = withContext(Dispatchers.IO) {
        if (song.title.isBlank() || song.artist.isBlank()) return@withContext null
        val key = keyOf(song)
        val now = System.currentTimeMillis()
        synchronized(memory) {
            memory[key]?.let { (art, at) ->
                if (now - at < (if (art != null) FOUND_FOR_MS else MISSING_FOR_MS)) return@withContext art
            }
        }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString(key, null)?.let { saved ->
            val parts = saved.split('\t')
            val at = parts.getOrNull(0)?.toLongOrNull() ?: 0L
            val tall = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
            val square = parts.getOrNull(2)?.takeIf { it.isNotBlank() }
            val art = if (tall != null || square != null) MotionArt(tall, square) else null
            if (now - at < (if (art != null) FOUND_FOR_MS else MISSING_FOR_MS)) {
                synchronized(memory) { memory[key] = art to at }
                return@withContext art
            }
        }
        val art = runCatching { lookup(song) }.getOrNull()
        synchronized(memory) {
            if (memory.size > MAX_ENTRIES) memory.clear()
            memory[key] = art to now
        }
        runCatching {
            if (prefs.all.size > MAX_ENTRIES) prefs.edit().clear().apply()
            prefs.edit().putString(key, "$now\t${art?.tall.orEmpty()}\t${art?.square.orEmpty()}").apply()
        }
        art
    }

    private fun lookup(song: Song): MotionArt? {
        val albumUrl = albumPageFor(song) ?: return null
        val html = get(albumUrl) ?: return null
        val marker = html.indexOf("serialized-server-data")
        if (marker < 0) return null
        val open = html.indexOf('>', marker)
        val close = html.indexOf("</script>", open)
        if (open < 0 || close < 0) return null
        val json = html.substring(open + 1, close)
        val root: Any = runCatching { JSONObject(json) }.getOrNull()
            ?: runCatching { JSONArray(json) }.getOrNull()
            ?: return null
        val tall = findVideo(root, "motionDetailTall")
        val square = findVideo(root, "motionDetailSquare")
        return if (tall == null && square == null) null else MotionArt(tall, square)
    }

    /** The first "video" link under a key of this name, anywhere in the page's data. */
    private fun findVideo(node: Any?, key: String, depth: Int = 0): String? {
        if (depth > 24) return null
        when (node) {
            is JSONObject -> {
                val hit = node.optJSONObject(key)
                val video = hit?.optString("video")?.takeIf { it.startsWith("https://") && it.contains(".m3u8") }
                if (video != null) return video
                val names = node.keys()
                while (names.hasNext()) {
                    findVideo(node.opt(names.next()), key, depth + 1)?.let { return it }
                }
            }
            is JSONArray -> for (i in 0 until node.length()) {
                findVideo(node.opt(i), key, depth + 1)?.let { return it }
            }
        }
        return null
    }

    /** The album's page address, from the best match of the song in the public search. */
    private fun albumPageFor(song: Song): String? {
        val artistWanted = normal(song.artist.substringBefore(',').substringBefore('&').substringBefore(" feat"))
        val titleWanted = normal(baseTitle(song.title))
        val albumWanted = song.albumName?.let { normal(it) }.orEmpty()
        val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("term", "${baseTitle(song.title)} ${song.artist.substringBefore(',')}")
            .addQueryParameter("media", "music")
            .addQueryParameter("entity", "song")
            .addQueryParameter("limit", "8")
            .addQueryParameter("country", "us")
            .build()
            .toString()
        val results = JSONObject(get(url) ?: return null).optJSONArray("results") ?: return null
        var best: String? = null
        var bestScore = 0
        for (i in 0 until results.length()) {
            val r = results.optJSONObject(i) ?: continue
            val name = normal(r.optString("trackName"))
            val artist = normal(r.optString("artistName"))
            val album = normal(r.optString("collectionName"))
            val link = r.optString("collectionViewUrl").takeIf { it.startsWith("https://music.apple.com/") } ?: continue
            var score = 0
            if (name == titleWanted) score += 4 else if (name.contains(titleWanted) || titleWanted.contains(name)) score += 1
            if (artistWanted.isNotEmpty() && (artist.contains(artistWanted) || artistWanted.contains(artist))) score += 3
            if (albumWanted.isNotEmpty() && album == albumWanted) score += 3
            if (score > bestScore) {
                bestScore = score
                best = link
            }
        }
        // a title and an artist that both agree; anything less would put someone else's cover on the song
        return if (bestScore >= 7 || (bestScore >= 6 && albumWanted.isEmpty())) best?.substringBefore('?') else null
    }

    private fun get(url: String): String? {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val bytes = response.body?.bytes() ?: return null
            val length = minOf(bytes.size, MAX_PAGE_BYTES)
            return bytes.decodeToString(0, length)
        }
    }
}

/**
 * The song's animated album cover drawn over its still cover in the player, muted and looping, and
 * faded in once its first picture is up. It waits a moment after a song starts so skipping through
 * songs asks for nothing. Nothing is drawn when the album has no animated cover.
 */
@Composable
internal fun MusicMotionArtBackdrop(song: Song?, enabled: Boolean, modifier: Modifier = Modifier) {
    if (song == null || !enabled) return
    val dataSaver by MusicSettings.dataSaverActive.collectAsState()
    if (dataSaver) return
    val context = musicAppContext()

    var art by remember(song.videoId) { mutableStateOf<MotionArt?>(null) }
    LaunchedEffect(song.videoId) {
        art = null
        delay(900L)
        art = MusicMotionArtLookup.find(context, song)
    }
    val url = art?.best ?: return

    var hasFrame by remember(url) { mutableStateOf(false) }
    val controller = remember(url) { OneTubePlayerController().apply { feedPreview = true } }
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumed by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> resumed = false
                Lifecycle.Event.ON_START -> resumed = true
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val fade by animateFloatAsState(
        targetValue = if (hasFrame) 1f else 0f,
        animationSpec = tween(1100, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)),
        label = "motionArtFade",
    )
    Box(modifier) {
        OneTubeVideoSurface(
            videoUrl = url,
            audioUrl = null,
            headers = emptyMap(),
            startPositionMs = 0L,
            playWhenReady = resumed,
            controller = controller,
            onState = { state ->
                if (state.positionMs > 0L || state.isPlaying) hasFrame = true
            },
            onEnded = {
                controller.seek(0L)
                controller.togglePlay()
            },
            modifier = Modifier.fillMaxSize().alpha(fade),
        )
    }
}
