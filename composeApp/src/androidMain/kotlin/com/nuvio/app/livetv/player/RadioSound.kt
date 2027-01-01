package com.nuvio.app.livetv.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.id3.UrlLinkFrame
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.WeakHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** What a radio station says it is playing. */
data class RadioSong(val title: String, val artist: String = "", /** The station's own picture with it. */ val picture: String? = null)

/** A channel with sound and no picture, and its song if the station sends one. */
data class RadioNow(val soundOnly: Boolean = false, val song: RadioSong? = null)

/** Follows what each player is playing, for channels that are radio stations. Call on the main thread. */
@OptIn(UnstableApi::class)
object RadioSound {
    private val followed = WeakHashMap<Player, MutableStateFlow<RadioNow>>()

    fun of(player: Player): StateFlow<RadioNow> = followed.getOrPut(player) {
        MutableStateFlow(RadioNow(soundOnly(player.currentTracks))).also { player.addListener(Follow(it)) }
    }.asStateFlow()

    private class Follow(private val now: MutableStateFlow<RadioNow>) : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = now.update { it.copy(song = null) }
        override fun onTracksChanged(tracks: Tracks) = now.update { it.copy(soundOnly = soundOnly(tracks)) }
        override fun onMetadata(metadata: Metadata) { if (tells(metadata)) now.update { it.copy(song = song(metadata)) } }
    }

    fun soundOnly(tracks: Tracks): Boolean =
        tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO } && tracks.groups.none { it.type == C.TRACK_TYPE_VIDEO }

    private fun entries(m: Metadata) = (0 until m.length()).map(m::get)
    private fun tells(m: Metadata) = entries(m).any { it is IcyInfo || it is TextInformationFrame && it.id in FRAMES }

    private fun song(m: Metadata): RadioSong? {
        val all = entries(m)
        all.filterIsInstance<IcyInfo>().firstOrNull()?.let { return parse(it.title)?.copy(picture = pictureIn(it.title) ?: pictureIn(it.url)) }
        fun frame(id: String) = all.filterIsInstance<TextInformationFrame>().firstOrNull { it.id == id }?.values?.firstOrNull()?.trim().orEmpty()
        val title = frame("TIT2")
        val artist = frame("TPE1")
        val picture = all.filterIsInstance<UrlLinkFrame>().firstNotNullOfOrNull { pictureIn(it.url) }
            ?: all.filterIsInstance<TextInformationFrame>().filter { it.id == "TXXX" }.firstNotNullOfOrNull { f -> f.values.firstNotNullOfOrNull(::pictureIn) }
        return (if (artist.isEmpty()) parse(title) else clean(title)?.let { RadioSong(it, artist) })?.copy(picture = picture)
    }

    /** A link to a picture in what a station sends. */
    fun pictureIn(text: String?): String? = PICTURE.find(text.orEmpty())?.value

    /** Stations send "Artist - Title" in one line, some with more around it. Null when it names no song. */
    fun parse(line: String?): RadioSong? {
        val raw = line?.trim().orEmpty()
        val split = raw.split(DASH, limit = 2)
        TEXT.find(raw)?.let { return clean(it.groupValues[1])?.let { t -> RadioSong(t, if (split.size == 2) split[0].trim() else "") } }
        if (split.size < 2) return clean(raw)?.let { RadioSong(it) }
        return clean(split[1])?.let { RadioSong(it, split[0].trim()) }
    }

    private fun clean(t: String): String? =
        t.trim().trim('-', '|', '~').trim().takeIf { it.length > 1 && it.any(Char::isLetterOrDigit) && "://" !in it && it.lowercase(Locale.ROOT) !in NOTHING }

    private val PICTURE = Regex("https?://[^\\s\"'<>]+?\\.(?:jpe?g|png|webp)(?:\\?[^\\s\"'<>]*)?", RegexOption.IGNORE_CASE)
    private val DASH = Regex("\\s+[-\u2013\u2014]\\s+")
    private val TEXT = Regex("text=\"([^\"]*)\"")
    private val FRAMES = setOf("TIT2", "TPE1")
    private val NOTHING = setOf("unknown", "n/a", "null", "advertisement", "advert", "commercial", "commercial break", "spot block")
}

/** Finds a song's cover by its artist and title, which is all that is sent. */
object RadioCovers {
    private val known = object : LinkedHashMap<RadioSong, String>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<RadioSong, String>?) = size > 80
    }

    suspend fun find(song: RadioSong): String? {
        if (song.artist.isBlank()) return song.picture
        synchronized(known) { known[song] }?.let { return it.ifEmpty { song.picture } }
        return withContext(Dispatchers.IO) {
            // Only an answer is remembered; no connection is tried again with the next song.
            runCatching { ask(song).let { a -> match(a, song) ?: match(a, song.copy(title = song.artist, artist = song.title)) }.orEmpty().also { synchronized(known) { known[song] = it } } }.getOrNull().orEmpty().ifEmpty { song.picture }
        }
    }

    private fun ask(song: RadioSong): String {
        val words = URLEncoder.encode(bare(song.artist) + " " + bare(song.title), "UTF-8")
        val c = URL("https://itunes.apple.com/search?media=music&entity=song&limit=10&term=$words").openConnection() as HttpURLConnection
        c.connectTimeout = 5_000
        c.readTimeout = 5_000
        return try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
    }

    fun match(answer: String, song: RadioSong): String? {
        val results = JSONObject(answer).optJSONArray("results") ?: return null
        val title = plain(bare(song.title))
        val artists = song.artist.split(',', '&', '/', ';').flatMap { it.split(FEAT) }.map(::plain).filter { it.length > 1 }
        if (title.isEmpty() || artists.isEmpty()) return null
        for (i in 0 until results.length()) {
            val r = results.optJSONObject(i) ?: continue
            if (plain(bare(r.optString("trackName"))) != title) continue
            val by = plain(r.optString("artistName"))
            if (artists.none { it in by || by.length > 2 && by in it }) continue
            return r.optString("artworkUrl100").takeIf { it.startsWith("https://") }?.replace("100x100bb", "600x600bb") ?: continue
        }
        return null
    }

    /** Without "(Radio Edit)", "[Live]" and "feat. somebody". */
    private fun bare(t: String) = t.replace(BRACKETS, " ").split(FEAT)[0].trim().ifEmpty { t }
    private fun plain(t: String) = t.lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)
    private val BRACKETS = Regex("\\([^)]*\\)|\\[[^]]*]")
    private val FEAT = Regex("(?i)\\s+(?:feat\\.?|ft\\.?|featuring)\\s+")
}
