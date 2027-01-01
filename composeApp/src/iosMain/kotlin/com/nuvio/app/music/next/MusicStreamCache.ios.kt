package com.nuvio.app.music.next

import android.content.Context
import com.nuvio.app.music.engine.data.model.Song
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Whole progressive audio streams kept for offline playback, the iOS counterpart of Android's
 * ExoPlayer simple cache. Audio is cached by video id in the app cache; adaptive manifests and
 * downloads are not cached here. A finished file is renamed into place, so a file being written is
 * never listed or played.
 */
internal object MusicStreamCache {
    private const val DIR_NAME = "music_stream_cache"
    private const val MAX_FILE_BYTES = 64L * 1024 * 1024
    private const val MAX_FILES = 60

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Mutex()
    private val active = HashMap<String, Boolean>()

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    fun cacheDir(context: Context): File =
        File(context.applicationContext.cacheDir, DIR_NAME).apply { mkdirs() }

    private fun baseName(videoId: String): String {
        val safe = videoId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(48).ifEmpty { "track" }
        return "${safe}_${videoId.hashCode().toUInt().toString(16)}"
    }

    private fun extensionFor(mimeType: String?): String {
        val mime = mimeType?.lowercase().orEmpty()
        return when {
            mime.contains("mpeg") || mime.contains("mp3") -> ".mp3"
            mime.contains("webm") -> ".webm"
            mime.contains("flac") -> ".flac"
            mime.contains("ogg") || mime.contains("opus") -> ".ogg"
            mime.contains("wav") -> ".wav"
            mime.contains("aac") -> ".aac"
            else -> ".m4a"
        }
    }

    private fun fileFor(context: Context, videoId: String, mimeType: String?): File =
        File(cacheDir(context), baseName(videoId) + extensionFor(mimeType))

    fun cachedPath(videoId: String): String? {
        val dir = cacheDir(musicAppContext())
        val prefix = baseName(videoId) + "."
        val file = dir.listFiles()
            ?.filter { it.name.startsWith(prefix) && !it.name.endsWith(".tmp") && it.exists() && it.length() > 0L }
            ?.firstOrNull()
            ?: return null
        return file.absolutePath
    }

    fun isCacheable(mimeType: String?, url: String): Boolean {
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
        if (mime.startsWith("video/")) return false
        if (mime == "application/dash+xml" || mime.contains("mpegurl")) return false
        val lower = url.lowercase()
        if (lower.contains(".m3u8") || lower.endsWith(".mpd")) return false
        return lower.startsWith("http://") || lower.startsWith("https://")
    }

    /** Starts caching [url] after a short delay, one download at a time. */
    fun rememberStream(
        videoId: String,
        url: String,
        headers: Map<String, String>,
        mimeType: String?,
        local: Boolean,
    ) {
        if (local || videoId.isBlank() || videoId.startsWith("webdav:") || videoId.startsWith("navidrome:") || videoId.startsWith("local:")) {
            return
        }
        if (!isCacheable(mimeType, url)) return
        if (runCatching { com.nuvio.app.music.MusicDownloads.isDownloaded(videoId) }.getOrDefault(false)) return
        val context = musicAppContext()
        if (cachedPath(videoId) != null) return
        synchronized(active) {
            if (active[videoId] == true) return
            active[videoId] = true
        }
        scope.launch {
            try {
                // let the playing stream start first
                delay(1_500L)
                gate.withLock {
                    if (cachedPath(videoId) != null) return@withLock
                    val builder = Request.Builder().url(url)
                    headers.forEach { (name, value) -> builder.header(name, value) }
                    val request = builder.build()
                    val bytes = runCatching {
                        client.newCall(request).execute().use { response ->
                            if (!response.isSuccessful) return@use null
                            val body = response.body?.bytes() ?: return@use null
                            if (body.isEmpty() || body.size.toLong() > MAX_FILE_BYTES) return@use null
                            body
                        }
                    }.getOrNull() ?: return@withLock
                    val target = fileFor(context, videoId, mimeType)
                    val temp = File(target.parentFile, target.name + ".tmp")
                    runCatching {
                        temp.writeBytes(bytes)
                        if (target.exists()) target.delete()
                        if (!temp.renameTo(target)) {
                            target.writeBytes(bytes)
                            temp.delete()
                        }
                        prune(context)
                    }.onFailure {
                        runCatching { temp.delete() }
                    }
                }
            } finally {
                synchronized(active) { active.remove(videoId) }
            }
        }
    }

    private fun prune(context: Context) {
        val files = cacheDir(context).listFiles()
            ?.filter { !it.name.endsWith(".tmp") }
            ?.sortedByDescending { it.lastModified() }
            ?: return
        files.drop(MAX_FILES).forEach { runCatching { it.delete() } }
    }

    /** Whole cached songs that are not downloads, most recently played first. */
    fun cachedSongs(): List<Song> {
        val recents = runCatching { MusicLibrary.recents.value.map { it.toSong() } }.getOrDefault(emptyList())
        val downloaded = runCatching { MusicDownloads.state.value.completed.map { it.videoId }.toSet() }.getOrDefault(emptySet())
        return recents
            .distinctBy { it.videoId }
            .filter { it.videoId !in downloaded && cachedPath(it.videoId) != null }
    }
}
