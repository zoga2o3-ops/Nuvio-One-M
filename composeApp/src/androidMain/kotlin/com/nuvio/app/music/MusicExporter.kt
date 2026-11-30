package com.nuvio.app.music

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/** Result of an export attempt, so the UI can show something specific. */
enum class MusicExportResult {
    Exported,
    /** The track only offers DASH/HLS, so there is no single file to save. */
    NotExportable,
    Failed,
}

/**
 * Writes a finished download out to shared storage as a normal audio file.
 *
 * The Media3 download cache holds DASH segments (byte ranges of one stream), which cannot be
 * reassembled into a playable file reliably, so an export resolves a fresh progressive audio
 * stream instead. That means export needs a network and is a second transfer; the cache is left
 * untouched so offline playback keeps working.
 *
 * On Android 10+ the file is published through MediaStore, which needs no permission and makes it
 * visible to file managers and other players. Older releases fall back to a plain file under
 * Music/Nuvio.
 */
internal object MusicExporter {
    private const val FOLDER = "Nuvio"

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val unsafeNameCharacters = Regex("""[\\/:*?"<>|\u0000-\u001F]""")

    suspend fun export(context: Context, song: Song): MusicExportResult = withContext(Dispatchers.IO) {
        val stream = runCatching { MusicStreamResolver.resolveFileStream(song.videoId) }.getOrNull()
            ?: return@withContext MusicExportResult.NotExportable
        runCatching { download(context, song, stream) }
            .fold(
                onSuccess = { MusicExportResult.Exported },
                onFailure = { MusicExportResult.Failed }
            )
    }

    private fun download(context: Context, song: Song, stream: ResolvedMusicStream) {
        val request = Request.Builder()
            .url(stream.url)
            .apply { stream.headers.forEach { (name, value) -> header(name, value) } }
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("Export request failed: ${response.code}")
            val body = response.body ?: error("Export returned no data")
            val mimeType = stream.mimeType?.takeIf { it.startsWith("audio/") } ?: "audio/mp4"
            val fileName = fileName(song, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                storeViaMediaStore(context, fileName, mimeType, body.byteStream())
            } else {
                storeAsPlainFile(context, fileName, body.byteStream())
            }
        }
    }

    private fun storeViaMediaStore(
        context: Context,
        fileName: String,
        mimeType: String,
        source: java.io.InputStream
    ) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
            put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/$FOLDER")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Could not create the exported file")
        try {
            resolver.openOutputStream(uri)?.use { output -> source.copyTo(output) }
                ?: error("Could not open the exported file")
            resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) },
                null,
                null
            )
        } catch (error: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
    }

    @Suppress("DEPRECATION")
    private fun storeAsPlainFile(context: Context, fileName: String, source: java.io.InputStream) {
        val root = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
            ?: context.filesDir
        val dir = File(root, FOLDER).apply { mkdirs() }
        File(dir, fileName).outputStream().use { output -> source.copyTo(output) }
    }

    internal fun fileName(song: Song, mimeType: String): String {
        val extension = when {
            mimeType.contains("webm", ignoreCase = true) -> "webm"
            mimeType.contains("mpeg", ignoreCase = true) -> "mp3"
            else -> "m4a"
        }
        val artist = song.artist.trim()
        val title = song.title.trim().ifBlank { song.videoId }
        val base = if (artist.isBlank()) title else "$artist - $title"
        return "${base.replace(unsafeNameCharacters, "_").trim()}.$extension"
    }
}
