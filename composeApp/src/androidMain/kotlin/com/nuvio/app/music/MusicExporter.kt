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
import java.io.InputStream
import java.util.concurrent.TimeUnit

/** Result of an export attempt, so the UI can show something specific. */
enum class MusicExportResult {
    Exported,
    /** The track only offers DASH/HLS, so there is no single file to save. */
    NotExportable,
    Failed,
}

/** File format for an export. */
enum class MusicExportFormat(val label: String, val extension: String) {
    /** Straight copy of the stream: no re-encode, best quality, fastest. */
    M4a("M4A (original quality)", "m4a"),

    /** Re-encoded to MP3 for players that don't accept AAC/Opus. */
    Mp3("MP3 (compatible)", "mp3"),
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

    suspend fun export(
        context: Context,
        song: Song,
        format: MusicExportFormat = MusicExportFormat.M4a,
    ): MusicExportResult = withContext(Dispatchers.IO) {
        val stream = runCatching { MusicStreamResolver.resolveFileStream(song.videoId) }.getOrNull()
            ?: return@withContext MusicExportResult.NotExportable
        runCatching {
            when (format) {
                MusicExportFormat.M4a -> download(context, song, stream)
                MusicExportFormat.Mp3 -> exportMp3(context, song, stream)
            }
        }.fold(
            onSuccess = { MusicExportResult.Exported },
            onFailure = { MusicExportResult.Failed }
        )
    }

    /**
     * Re-encode to MP3: the source is AAC or Opus, so it is decoded to PCM with MediaCodec and
     * encoded with LAME. This is lossy-to-lossy and slower than the copy, which is why M4A stays
     * the default.
     */
    private fun exportMp3(context: Context, song: Song, stream: ResolvedMusicStream) {
        val temp = File.createTempFile("nuvio-export-", ".m4a", context.cacheDir)
        try {
            downloadToFile(song, stream, temp)
            Mp3Encoder.encode(
                input = temp,
                bitrateKbps = MP3_BITRATE_KBPS,
                title = song.title,
                artist = song.artist,
                album = song.albumName,
            ) { mp3 ->
                store(context, fileName(song, "mp3"), "audio/mpeg", mp3)
            }
        } finally {
            temp.delete()
        }
    }

    private fun downloadToFile(song: Song, stream: ResolvedMusicStream, target: File) {
        val request = Request.Builder()
            .url(stream.url)
            .apply { stream.headers.forEach { (name, value) -> header(name, value) } }
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("Export request failed: ${response.code}")
            val body = response.body ?: error("Export returned no data")
            target.outputStream().use { output -> body.byteStream().copyTo(output) }
        }
    }

    private fun download(context: Context, song: Song, stream: ResolvedMusicStream) {
        val mimeType = stream.mimeType?.takeIf { it.startsWith("audio/") } ?: "audio/mp4"
        val name = fileName(song, extensionFor(mimeType))
        val request = Request.Builder()
            .url(stream.url)
            .apply { stream.headers.forEach { (name2, value) -> header(name2, value) } }
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("Export request failed: ${response.code}")
            val body = response.body ?: error("Export returned no data")
            store(context, name, mimeType, body.byteStream())
        }
    }

    private fun store(context: Context, fileName: String, mimeType: String, source: InputStream) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            storeViaMediaStore(context, fileName, mimeType, source)
        } else {
            storeAsPlainFile(context, fileName, source)
        }
    }

    internal fun extensionFor(mimeType: String): String = when {
        mimeType.contains("webm", ignoreCase = true) -> "webm"
        mimeType.contains("mpeg", ignoreCase = true) -> "mp3"
        else -> "m4a"
    }

    internal fun fileName(song: Song, extension: String): String {
        val artist = song.artist.trim()
        val title = song.title.trim().ifBlank { song.videoId }
        val base = if (artist.isBlank()) title else "$artist - $title"
        return "${base.replace(unsafeNameCharacters, "_").trim()}.$extension"
    }

    private const val MP3_BITRATE_KBPS = 256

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
}
