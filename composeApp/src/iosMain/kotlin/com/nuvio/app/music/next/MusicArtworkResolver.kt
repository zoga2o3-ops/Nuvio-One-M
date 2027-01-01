package com.nuvio.app.music.next

import kotlin.concurrent.Volatile
import android.content.Context
import android.util.Log
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.IO

/** Looks for a larger catalogue cover when the YouTube Music thumbnail is visibly soft. */
internal object MusicArtworkResolver {
    private const val TAG = "MusicArtworkResolver"
    private const val PREFS = "nuvio_music_artwork_cache"
    private const val CACHE_MAX = 256

    @Volatile private var preferences: android.content.SharedPreferences? = null

    fun init(context: Context) {
        if (preferences == null) synchronized(this) {
            if (preferences == null) {
                preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            }
        }
    }

    suspend fun resolve(context: Context, song: Song): String? = withContext(Dispatchers.IO) {
        init(context)
        val title = song.title.trim()
        val artist = song.artist.trim()
        if (title.isBlank() || artist.isBlank()) return@withContext song.thumbnailUrl

        val cacheKey = "art_${(normalize(title) + "|" + normalize(artist)).hashCode().toUInt().toString(16)}"
        val prefs = preferences ?: return@withContext song.thumbnailUrl
        val cached = prefs.getString(cacheKey, null)
        if (cached != null) {
            val parts = cached.split('|', limit = 2)
            if (parts.size == 2 && System.currentTimeMillis() - parts[0].toLongOrNull().orZero() < CACHE_TTL_MS) {
                return@withContext parts[1].takeIf(String::isNotBlank) ?: song.thumbnailUrl
            }
        }

        val resolved = runCatching { findOnItunes(title, artist) }
            .getOrNull()
            ?: runCatching { findOnDeezer(title, artist) }.getOrNull()
        if (!resolved.isNullOrBlank() && resolved != song.thumbnailUrl) {
            val now = System.currentTimeMillis()
            val all = prefs.all.filterKeys { it.startsWith("art_") }
            val edit = prefs.edit().putString(cacheKey, "$now|$resolved")
            if (all.size >= CACHE_MAX) {
                all.minByOrNull { (_, value) -> value?.toString()?.substringBefore('|')?.toLongOrNull() ?: 0L }
                    ?.key?.let(edit::remove)
            }
            edit.apply()
            Log.d(TAG, "Resolved higher-resolution artwork for ${song.title}")
        }
        resolved ?: song.thumbnailUrl
    }

    private fun findOnItunes(title: String, artist: String): String? {
        val term = URLEncoder.encode("$artist $title", Charsets.UTF_8.name())
        val json = getJson("https://itunes.apple.com/search?term=$term&entity=song&limit=8")
        val expectedTitle = normalize(title)
        val artistTokens = artist.split(',', '&', '•').map(::normalize).filter { it.length >= 2 }
        val results = json.optJSONArray("results") ?: return null
        for (index in 0 until results.length()) {
            val item = results.optJSONObject(index) ?: continue
            if (normalize(item.optString("trackName")) != expectedTitle) continue
            val resultArtist = normalize(item.optString("artistName"))
            if (artistTokens.isNotEmpty() && artistTokens.none { token -> resultArtist.contains(token) }) continue
            val artwork = item.optString("artworkUrl100").takeIf(String::isNotBlank) ?: continue
            return artwork.replace(Regex("\\d+x\\d+bb"), "1000x1000bb")
        }
        return null
    }

    private fun findOnDeezer(title: String, artist: String): String? {
        val query = URLEncoder.encode("\"$title\" \"$artist\"", Charsets.UTF_8.name())
        val json = getJson("https://api.deezer.com/search?q=$query&limit=8")
        val expectedTitle = normalize(title)
        val artistTokens = artist.split(',', '&', '•').map(::normalize).filter { it.length >= 2 }
        val results = json.optJSONArray("data") ?: return null
        for (index in 0 until results.length()) {
            val item = results.optJSONObject(index) ?: continue
            if (normalize(item.optString("title")) != expectedTitle) continue
            val resultArtist = normalize(item.optJSONObject("artist")?.optString("name").orEmpty())
            if (artistTokens.isNotEmpty() && artistTokens.none { token -> resultArtist.contains(token) }) continue
            item.optJSONObject("album")?.optString("cover_xl")
                ?.takeIf(String::isNotBlank)?.let { return it }
        }
        return null
    }

    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .build()
    }

    private fun getJson(url: String): JSONObject {
        val request = Request.Builder().url(url).header("User-Agent", "NuvioOne/1.0 (iOS)").build()
        return http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("Artwork lookup returned ${response.code}")
            val body = response.body?.string().orEmpty()
            require(body.length <= 1_000_000) { "Artwork response too large" }
            JSONObject(body)
        }
    }

    private fun normalize(value: String): String = value
        .lowercase(Locale.ROOT)
        .filter(Char::isLetterOrDigit)

    private fun Long?.orZero(): Long = this ?: 0L

    private const val CACHE_TTL_MS = 30L * 24 * 60 * 60 * 1000
}
