package com.nuvio.app.livetv.data

/**
 * Playlists made from an M3U file instead of a link. Their address is "upload:<id>", the same as on the
 * TV app, so a synced setup means the same on both. The picked file waits under [waiting] until the
 * playlist is next read, then becomes its stored copy. The file itself stays on the device it was picked on.
 */
object PlaylistUploads {
    const val SCHEME = "upload:"
    const val DIR = "playlist_uploads"

    fun isUpload(url: String): Boolean = url.startsWith(SCHEME)

    fun idOf(url: String): String = url.removePrefix(SCHEME).filter { it.isLetterOrDigit() || it == '-' }

    /** The file picked for [id] and not read yet, inside the Live TV folder. */
    fun waiting(id: String): String = "$DIR/$id.m3u"

    /** Whether the start of a file is a channel list: its header or its first channel. */
    fun looksLikePlaylist(start: String): Boolean =
        start.contains("#EXTM3U", ignoreCase = true) || start.contains("#EXTINF", ignoreCase = true)

    /** A name for the playlist from the file's own name. */
    fun nameFrom(fileName: String): String =
        fileName.trim().replace(Regex("\\.gz$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\.(m3u8?|txt)$", RegexOption.IGNORE_CASE), "").trim().take(100)
}
