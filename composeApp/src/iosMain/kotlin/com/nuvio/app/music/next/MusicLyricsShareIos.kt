package com.nuvio.app.music.next

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.nuvio.app.music.engine.data.model.Song

/** iOS fallback for the lyrics card sheet: shares the picked lyrics through the system share sheet. */
@Composable
internal fun LyricsShareSheet(
    song: Song,
    lines: List<String>,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(song.videoId, lines) {
        val body = buildString {
            appendLine(song.title)
            if (song.artist.isNotBlank()) appendLine(song.artist)
            appendLine()
            lines.take(12).forEach { appendLine(it) }
        }
        runCatching { com.nuvio.app.music.shareMusicText(body.trim(), "Share lyrics") }
        onDismiss()
    }
}
