package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import org.json.JSONArray
import org.json.JSONObject

/**
 * The songs that were asked for and aren't in the download manager yet: still waiting for their turn, or given up on
 * because no copy of them was found. Kept as text so that closing the app halfway through an album loses nothing.
 */
internal data class MusicDownloadQueue(
    val waiting: Map<String, Song> = emptyMap(),
    val failed: Map<String, Song> = emptyMap(),
) {
    fun wait(songs: List<Song>) = MusicDownloadQueue(waiting + songs.associateBy { it.videoId }, failed - songs.map { it.videoId }.toSet())
    fun fail(song: Song) = MusicDownloadQueue(waiting - song.videoId, failed + (song.videoId to song))
    fun drop(ids: Collection<String>) = MusicDownloadQueue(waiting - ids.toSet(), failed - ids.toSet())

    fun write(): String = JSONObject()
        .put("waiting", JSONArray(waiting.values.map(::songToJson)))
        .put("failed", JSONArray(failed.values.map(::songToJson)))
        .toString()

    companion object {
        fun read(text: String?): MusicDownloadQueue = runCatching {
            val json = JSONObject(text ?: return MusicDownloadQueue())
            fun songs(name: String): Map<String, Song> {
                val list = json.optJSONArray(name) ?: return emptyMap()
                return (0 until list.length()).mapNotNull { songFromJson(list.getJSONObject(it)) }.associateBy { it.videoId }
            }
            MusicDownloadQueue(songs("waiting"), songs("failed"))
        }.getOrDefault(MusicDownloadQueue())

        fun songToJson(song: Song): JSONObject = JSONObject().apply {
            put("videoId", song.videoId)
            put("title", song.title)
            put("artist", song.artist)
            put("thumbnailUrl", song.thumbnailUrl ?: JSONObject.NULL)
            put("durationText", song.durationText ?: JSONObject.NULL)
            put("artistId", song.artistId ?: JSONObject.NULL)
            put("albumId", song.albumId ?: JSONObject.NULL)
            put("albumName", song.albumName ?: JSONObject.NULL)
            put("isVideo", song.isVideo)
        }

        fun songFromJson(json: JSONObject): Song? {
            val videoId = json.optString("videoId").takeIf { it.isNotBlank() } ?: return null
            fun text(name: String) = if (json.isNull(name)) null else json.optString(name).takeIf { it.isNotBlank() }
            return Song(
                videoId = videoId,
                title = json.optString("title", videoId),
                artist = json.optString("artist"),
                thumbnailUrl = text("thumbnailUrl"),
                durationText = text("durationText"),
                artistId = text("artistId"),
                albumId = text("albumId"),
                albumName = text("albumName"),
                isVideo = json.optBoolean("isVideo", false),
            )
        }
    }
}
