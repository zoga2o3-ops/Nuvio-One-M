package com.nuvio.app.music

import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.documentfile.provider.DocumentFile
import androidx.media3.exoplayer.offline.DownloadRequest
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/** Result of an export attempt, so the UI can show something specific. */
enum class MusicExportResult {
    Exported,
    /** The track only offers DASH/HLS, so there is no single file to save. */
    NotExportable,
    Failed,
}

/** File format for an export. */
enum class MusicExportFormat(val label: String, val extension: String) {
    /** A copy where the sound is AAC already, otherwise converted to AAC, which every player reads. */
    M4a("M4A (best quality)", "m4a"),

    /** Re-encoded to MP3 for players that don't accept AAC/Opus. */
    Mp3("MP3 (compatible)", "mp3"),
}

/** What an export is doing now. [fraction] is null while the work cannot be measured yet. */
internal data class MusicExportUpdate(val phase: String, val fraction: Float?)

/**
 * Writes a finished download out to shared storage as a normal audio file.
 *
 * A finished YouTube download holds the DASH manifest plus the audio as cache spans, not one media
 * file, so an export fetches the track's muxed stream and keeps only its audio track. The fetch
 * goes through the same data source the download used: googlevideo ties a URL to the client that
 * asked for it, and any other client is answered with 403 even while the URL keeps playing.
 *
 * The file goes to the folder the user picked, with the song's details and cover inside, and the phone is
 * then asked to read it, which is what makes it show up in other players and file managers.
 */
internal object MusicExporter {

    private val unsafeNameCharacters = Regex("""[\\/:*?"<>|\u0000-\u001F]""")

    /** Survives leaving the screen: an export takes a while and must finish once started. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Starts an export that keeps running if the screen goes away. */
    fun exportInBackground(
        context: Context,
        song: Song,
        format: MusicExportFormat,
        onUpdate: (MusicExportUpdate) -> Unit = {},
        onFinished: (MusicExportResult) -> Unit,
    ) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        scope.launch {
            val result = export(context, song, format) { update ->
                // Updates arrive on the main thread from the remuxer and on this IO thread from
                // the encoder, so always hop back before touching UI state.
                main.post { onUpdate(update) }
            }
            if (result == MusicExportResult.Exported) {
                MusicSettings.markExported(song.videoId, format.extension)
            }
            withContext(Dispatchers.Main.immediate) { onFinished(result) }
        }
    }

    suspend fun export(
        context: Context,
        song: Song,
        format: MusicExportFormat = MusicExportFormat.M4a,
        onUpdate: (MusicExportUpdate) -> Unit = {},
    ): MusicExportResult = withContext(Dispatchers.IO) {
        ExportAttempt.run(context, format, song.videoId) {
            onUpdate(MusicExportUpdate("Reading the download", null))
            val download = MusicDownloads.completedRequest(song.videoId)
            // A YouTube download stores the DASH manifest, so its audio only exists as cache
            // spans. Remuxing through the player reads those spans; re-resolving a URL instead
            // gets a 403 even though the download itself succeeded.
            if (download != null && !download.isMediaFile()) {
                ExportAttempt.note("remuxing cached download ${download.mimeType}")
                remuxFromCache(context, song, format, download, onUpdate)
                return@run
            }
            val stream = if (download != null) {
                val key = download.customCacheKey ?: download.uri.toString()
                ExportAttempt.note("download key=$key mime=${download.mimeType}")
                ResolvedMusicStream(
                    videoId = song.videoId,
                    url = download.uri.toString(),
                    mimeType = download.mimeType,
                    carriesVideo = download.mimeType?.startsWith("video/") == true,
                    cacheKey = key,
                )
            } else {
                ExportAttempt.note("resolving a fetchable file stream")
                MusicStreamResolver.resolveFileStream(song.videoId)
            } ?: throw NoStream
            ExportAttempt.note("stream=${stream.mimeType} url=${stream.url.take(120)}")
            when (format) {
                MusicExportFormat.M4a -> download(context, song, stream)
                MusicExportFormat.Mp3 -> exportMp3(context, song, stream, onUpdate)
            }
        }
    }

    /** Writes the cached download to shared storage as M4A, or as MP3 from that M4A. */
    private suspend fun remuxFromCache(
        context: Context,
        song: Song,
        format: MusicExportFormat,
        download: DownloadRequest,
        onUpdate: (MusicExportUpdate) -> Unit,
    ) {
        val m4a = File.createTempFile("nuvio-remux-", ".m4a", context.cacheDir)
        try {
            // Remuxing is most of the work for M4A; for MP3 it is the first half.
            val share = if (format == MusicExportFormat.Mp3) 0.5f else 1f
            // No numeric 0 here: the transformer reports nothing until decoding starts, so a real
            // 0 would pin the bar at 0% for the whole setup. Unmeasured shows a moving bar instead.
            onUpdate(MusicExportUpdate("Extracting audio", null))
            val remuxStarted = android.os.SystemClock.elapsedRealtime()
            var lastReported = 0f
            val mime = CacheRemuxer.remuxToM4a(
                context,
                download,
                m4a,
                expectedBytes = MusicDownloads.downloadedBytes(song.videoId),
                // An MP3 is made from the original sound: converting it twice would only lose quality.
                toAac = format == MusicExportFormat.M4a,
            ) { fraction ->
                if (fraction > lastReported) {
                    lastReported = fraction
                    onUpdate(MusicExportUpdate("Extracting audio", fraction * share))
                }
            }
            ExportAttempt.note(
                "remuxed $mime ${m4a.length()} bytes in " +
                    "${android.os.SystemClock.elapsedRealtime() - remuxStarted}ms"
            )
            when (format) {
                MusicExportFormat.M4a -> {
                    onUpdate(MusicExportUpdate("Saving", 0.97f))
                    save(context, song, m4a)
                    onUpdate(MusicExportUpdate("Saving", 1f))
                }
                MusicExportFormat.Mp3 -> {
                    onUpdate(MusicExportUpdate("Converting to MP3", share))
                    val mp3 = File.createTempFile("nuvio-mp3-", ".mp3", context.cacheDir)
                    try {
                        val encodeStarted = android.os.SystemClock.elapsedRealtime()
                        Mp3Encoder.encode(
                            input = m4a,
                            output = mp3,
                            bitrateKbps = MP3_BITRATE_KBPS,
                            onProgress = { fraction ->
                                onUpdate(
                                    MusicExportUpdate(
                                        "Converting to MP3",
                                        share + fraction * (0.9f - share),
                                    )
                                )
                            },
                        )
                        ExportAttempt.note(
                            "encoded mp3 in " +
                                "${android.os.SystemClock.elapsedRealtime() - encodeStarted}ms"
                        )
                        onUpdate(MusicExportUpdate("Saving", 0.95f))
                        save(context, song, mp3)
                        onUpdate(MusicExportUpdate("Saving", 1f))
                    } finally {
                        mp3.delete()
                    }
                }
            }
        } finally {
            m4a.delete()
        }
    }

    /** Thrown when the track exposes no fetchable single-file audio format. */
    private object NoStream : Exception("no single-file audio format")

    /** Records what an export attempt did, to a file readable over adb. */
    internal object ExportAttempt {
        @Volatile
        var lastReason: String? = null
            private set

        /** Where the last successful export landed, for the confirmation message. */
        @Volatile
        var lastSavedLocation: String? = null
            internal set

        private val lines = mutableListOf<String>()

        private fun logFile(context: Context): File =
            File(context.getExternalFilesDir(null) ?: context.filesDir, "export-debug.txt")

        fun note(message: String) {
            lines += message
        }

        suspend fun run(context: Context, format: MusicExportFormat, videoId: String, block: suspend () -> Unit): MusicExportResult {
            lines.clear()
            lines += "=== export ${format.extension} $videoId ${System.currentTimeMillis()} ==="
            lastSavedLocation = null
            return try {
                block()
                lines += "OK saved=${ExportAttempt.lastSavedLocation}"
                lastReason = null
                MusicExportResult.Exported
            } catch (error: Throwable) {
                lastReason = "${format.extension}: ${error::class.simpleName}: ${error.message}"
                lines += "FAIL $lastReason"
                lines += error.stackTraceToString().take(4000)
                if (error === NoStream) MusicExportResult.NotExportable else MusicExportResult.Failed
            } finally {
                runCatching { logFile(context).writeText(lines.joinToString("\n")) }
            }
        }
    }

    /**
     * Re-encode to MP3: the source is AAC or Opus, so it is decoded to PCM with MediaCodec and
     * encoded with LAME. This is lossy-to-lossy and slower than the copy, which is why M4A stays
     * the default.
     */
    private suspend fun exportMp3(
        context: Context,
        song: Song,
        stream: ResolvedMusicStream,
        onUpdate: (MusicExportUpdate) -> Unit = {},
    ) {
        val temp = File.createTempFile("nuvio-export-", ".bin", context.cacheDir)
        val mp3 = File.createTempFile("nuvio-mp3-", ".mp3", context.cacheDir)
        try {
            onUpdate(MusicExportUpdate("Downloading the track", null))
            downloadToFile(song, stream, temp)
            onUpdate(MusicExportUpdate("Converting to MP3", null))
            Mp3Encoder.encode(
                input = temp,
                output = mp3,
                bitrateKbps = MP3_BITRATE_KBPS,
                onProgress = { fraction -> onUpdate(MusicExportUpdate("Converting to MP3", fraction)) },
            )
            onUpdate(MusicExportUpdate("Saving", 1f))
            save(context, song, mp3)
        } finally {
            temp.delete()
            mp3.delete()
        }
    }

    /**
     * Reads the stream through the download cache. Bytes the app already downloaded come off
     * disk; anything missing falls through to the network. This is what makes export work for a
     * completed download even when the original URL has expired or rejects a second fetch.
     */
    private fun openCachedStream(stream: ResolvedMusicStream): InputStream? {
        val source = MusicDownloads.cacheBackedDataSource() ?: return null
        val key = stream.cacheKey ?: stream.url
        return runCatching {
            source.open(
                androidx.media3.datasource.DataSpec.Builder()
                    .setUri(android.net.Uri.parse(stream.url))
                    .setKey(key)
                    .build(),
            )
            DataSourceInputStream(source)
        }.getOrNull()
    }

    /** Adapts a media3 [androidx.media3.datasource.DataSource] to an [InputStream]. */
    private class DataSourceInputStream(
        private val source: androidx.media3.datasource.DataSource,
    ) : InputStream() {
        private val buffer = ByteArray(64 * 1024)
        private var offset = 0
        private var available = 0
        private var ended = false

        override fun read(): Int {
            if (!fill()) return -1
            return buffer[offset++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (!fill()) return -1
            val take = minOf(len, available - offset)
            System.arraycopy(buffer, offset, b, off, take)
            offset += take
            return take
        }

        private fun fill(): Boolean {
            if (offset < available) return true
            if (ended) return false
            val read = source.read(buffer, 0, buffer.size)
            if (read == androidx.media3.common.C.RESULT_END_OF_INPUT || read <= 0) {
                ended = true
                return false
            }
            offset = 0
            available = read
            return true
        }

        override fun close() {
            runCatching { source.close() }
        }
    }

    /** A download that stored a playable media file, rather than a manifest of segments. */
    private fun DownloadRequest.isMediaFile(): Boolean {
        val type = mimeType.orEmpty()
        if (type.contains("dash", ignoreCase = true)) return false
        if (type.contains("mpegurl", ignoreCase = true)) return false
        return type.startsWith("audio/") || type.startsWith("video/")
    }

    private fun downloadToFile(song: Song, stream: ResolvedMusicStream, target: File) {
        val cached = openCachedStream(stream)
        if (cached != null) {
            cached.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            ExportAttempt.note("read ${target.length()} bytes from cache")
            return
        }
        fetchToFile(stream, target)
    }

    /**
     * Fetches through the player's own network stack. googlevideo ties a URL to the client that
     * requested it, so a separate HTTP client is answered with 403 even while the same URL keeps
     * playing; using the download's data source keeps the request identical to one that works.
     */
    private fun fetchToFile(stream: ResolvedMusicStream, target: File) {
        val source = MusicDownloads.exportDataSource()
        val dataSpec = androidx.media3.datasource.DataSpec.Builder()
            .setUri(android.net.Uri.parse(stream.url))
            .setKey(stream.url)
            .build()
        source.open(dataSpec)
        try {
            val input = DataSourceInputStream(source)
            target.outputStream().use { output -> input.copyTo(output) }
        } finally {
            runCatching { source.close() }
        }
        ExportAttempt.note("fetched ${target.length()} bytes via player data source")
    }

    private suspend fun download(context: Context, song: Song, stream: ResolvedMusicStream) {
        val temp = File.createTempFile("nuvio-export-", ".bin", context.cacheDir)
        try {
            downloadToFile(song, stream, temp)
            // The combined stream also has the video: keep just the sound.
            if (stream.carriesVideo || stream.mimeType?.startsWith("audio/") != true) {
                val audioOnly = File.createTempFile("nuvio-audio-", ".m4a", context.cacheDir)
                try {
                    ExportAttempt.note("stripped audio: ${AudioTrackStripper.stripToAudio(temp, audioOnly)} ${audioOnly.length()} bytes")
                    save(context, song, audioOnly)
                } finally {
                    audioOnly.delete()
                }
            } else {
                save(context, song, temp)
            }
        } finally {
            temp.delete()
        }
    }

    /**
     * Saves [file] so any player can list it: in a format they know, with the song's details and
     * cover inside, and named for what it really is rather than what its server called it.
     */
    private suspend fun save(context: Context, song: Song, file: File) {
        val temporary = mutableListOf<File>()
        fun temp(extension: String) = File.createTempFile("nuvio-save-", extension, context.cacheDir).also { temporary += it }
        try {
            var ready = file
            var container = SongFileTags.containerOf(ready)
            val codec = audioCodec(ready)
            ExportAttempt.note("made $container with $codec inside")
            if (needsConverting(container, codec)) {
                ready = temp(".m4a").also { CacheRemuxer.fileToM4a(context, file, it) }
                container = SongFileTags.containerOf(ready)
            } else if (container == SongContainer.MP4 && SongFileTags.isFragmented(ready)) {
                ready = temp(".m4a").also { AudioTrackStripper.stripToAudio(file, it) }
            }
            val kind = container ?: error("This song's format isn't known")
            val tags = SongTags(song.title.ifBlank { song.videoId }, song.artist, song.albumName, SongCover.jpeg(song.thumbnailUrl))
            when (kind) {
                SongContainer.MP4 -> {
                    // On a copy: a file that can't take the details is still worth saving without them.
                    val tagged = temp(".m4a")
                    runCatching { ready.copyTo(tagged, overwrite = true); SongFileTags.writeMp4(tagged, tags) }
                        .onSuccess { ready = tagged }
                        .onFailure { ExportAttempt.note("no details written: ${it.message}") }
                }
                SongContainer.MP3 -> ready = temp(".mp3").also { SongFileTags.writeMp3(ready, it, tags) }
                else -> Unit
            }
            ready.inputStream().use { store(context, fileName(song, kind.extension), kind.mimeType, it) }
        } finally {
            temporary.forEach { it.delete() }
        }
    }

    /** Opus and Vorbis, and AAC without a proper file around it, are what other music apps leave out. */
    internal fun needsConverting(container: SongContainer?, codec: String?): Boolean =
        container == null || container == SongContainer.WEBM || container == SongContainer.OGG ||
            container == SongContainer.ADTS || codec == "audio/opus" || codec == "audio/vorbis"

    private fun audioCodec(file: File): String? {
        val extractor = android.media.MediaExtractor()
        return runCatching {
            extractor.setDataSource(file.absolutePath)
            (0 until extractor.trackCount).firstNotNullOfOrNull { index ->
                extractor.getTrackFormat(index).getString(android.media.MediaFormat.KEY_MIME)?.takeIf { it.startsWith("audio/") }
            }
        }.getOrNull().also { extractor.release() }
    }

    private fun store(context: Context, fileName: String, mimeType: String, source: InputStream) {
        // The folder the user picked in Music settings. Downloads only start once one is picked (see MusicDownloadsScreen).
        val treeUri = MusicSettings.exportTreeUri.value ?: error("Choose a download folder first")
        ExportAttempt.lastSavedLocation = storeInChosenFolder(context, treeUri, fileName, mimeType, source)
            ?: error("The chosen download folder can't be written to. Choose it again.")
    }

    /**
     * Writes into the folder the user picked, through the access the app was given when they picked it. Returns null
     * (having read nothing) when that folder can't be written to any more.
     */
    private fun storeInChosenFolder(
        context: Context,
        treeUri: String,
        fileName: String,
        mimeType: String,
        source: InputStream,
    ): String? {
        val uri = Uri.parse(treeUri)
        val folder = runCatching {
            val granted = context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
            if (granted) DocumentFile.fromTreeUri(context, uri)?.takeIf { it.isDirectory && it.canWrite() } else null
        }.getOrNull() ?: return null
        val target = folder.createFile(mimeType, fileName) ?: return null
        try {
            val output = context.contentResolver.openOutputStream(target.uri, "w")
                ?: error("Could not open the exported file")
            output.use { source.copyTo(it) }
        } catch (error: Exception) {
            runCatching { target.delete() }
            throw error
        }
        listForOtherApps(context, target.uri)
        return "${folder.name ?: "Chosen folder"}/${target.name ?: fileName}"
    }

    /** Has the phone read the finished file, so Samsung Music, Spotify and Files list it right away. */
    private fun listForOtherApps(context: Context, file: Uri) {
        if (file.authority != "com.android.externalstorage.documents") return
        val id = runCatching { android.provider.DocumentsContract.getDocumentId(file) }.getOrNull() ?: return
        @Suppress("DEPRECATION")
        val path = pathOf(id, Environment.getExternalStorageDirectory().path) ?: return
        android.media.MediaScannerConnection.scanFile(context.applicationContext, arrayOf(path), null, null)
    }

    /** "primary:Music/Song.m4a" as a path on the phone, or on its memory card for any other name. */
    internal fun pathOf(documentId: String, primary: String): String? {
        val volume = documentId.substringBefore(':', "").ifBlank { return null }
        val inside = documentId.substringAfter(':').ifBlank { return null }
        return if (volume == "primary") "$primary/$inside" else "/storage/$volume/$inside"
    }

    internal fun fileName(song: Song, extension: String): String {
        val artist = song.artist.trim()
        val title = song.title.trim().ifBlank { song.videoId }
        val base = if (artist.isBlank()) title else "$artist - $title"
        return "${base.replace(unsafeNameCharacters, "_").trim()}.$extension"
    }

    private const val MP3_BITRATE_KBPS = 256
    private const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

}
