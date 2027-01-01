package com.nuvio.app.livetv.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.nuvio.app.livetv.platform.LiveTvFiles
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Copies an M3U file the user picked into the app, so the playlist keeps working if the file is moved or deleted. */
object PlaylistFilePick {
    /** Room for very large lists, without filling the phone. */
    private const val MAX_BYTES = 1_000_000_000L

    /** The picked file's own name, or an empty text. */
    fun nameOf(context: Context, uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/').orEmpty()

    /** False when the file can't be read or has no channels in it. */
    suspend fun keep(context: Context, uri: Uri, id: String): Boolean = withContext(Dispatchers.IO) {
        val target = LiveTvFiles.path(PlaylistUploads.waiting(id))?.let(::File) ?: return@withContext false
        runCatching { context.contentResolver.openInputStream(uri)?.use { keep(it, target) } }.getOrNull() == true
    }

    /** Plain or .gz, kept zipped like downloaded playlists. */
    internal fun keep(input: InputStream, target: File): Boolean {
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        try {
            val source = BufferedInputStream(input, 64 * 1024)
            source.mark(4)
            val zipped = source.read() == 0x1f && source.read() == 0x8b
            source.reset()
            val out = part.outputStream()
            (if (zipped) out else GZIPOutputStream(out, 64 * 1024)).use { o ->
                val buf = ByteArray(64 * 1024)
                var read = 0L
                while (true) {
                    val n = source.read(buf)
                    if (n < 0) break
                    read += n
                    if (read > MAX_BYTES) return false
                    o.write(buf, 0, n)
                }
            }
            if (!PlaylistUploads.looksLikePlaylist(start(part))) return false
            target.delete()
            return part.renameTo(target)
        } finally {
            part.delete()
        }
    }

    private fun start(zipped: File): String = GZIPInputStream(zipped.inputStream()).use { z ->
        val head = ByteArray(8 * 1024)
        var n = 0
        while (n < head.size) { val r = z.read(head, n, head.size - n); if (r < 0) break; n += r }
        String(head, 0, n, Charsets.UTF_8)
    }
}
