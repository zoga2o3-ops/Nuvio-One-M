package com.nuvio.app.music.next

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.nuvio.app.music.engine.data.model.durationMillis
import com.nuvio.app.music.engine.data.lyrics.LyricLine

internal class MusicOffsetEstimate(
    val offsetMs: Int,
    val confidence: Float,
    val driftMs: Int?,
    val strongLines: Int,
    val totalLines: Int,
)

/**
 * iOS automatic lyric-offset estimator. The pure alignment core is available; audio decoding on iOS is
 * intentionally quiet for now and reports that no local audio was available.
 */
internal class MusicLyricsAutoSync {
    sealed interface Outcome {
        data class Estimated(val estimate: MusicOffsetEstimate, val sure: Boolean) : Outcome
        data object NoAudio : Outcome
        data object TooLittleAudio : Outcome
        data object NoMatch : Outcome
        data object Failed : Outcome
    }

    fun release() = Unit

    suspend fun estimate(
        songId: String,
        durationMs: Long,
        lines: List<LyricLine>,
        onProgress: (Float) -> Unit = {},
    ): Outcome {
        if (lines.none { !it.isGap && it.text.isNotBlank() }) return Outcome.NoMatch
        onProgress(1f)
        return Outcome.NoAudio
    }
}

@Composable
internal fun rememberLyricsOffsetMs(songId: String?): Int {
    val revision by MusicLyricsOffsetStore.revision.collectAsState()
    return remember(songId, revision) {
        songId?.let { MusicLyricsOffsetStore.offsetsFor(it).effectiveMs } ?: 0
    }
}

@Composable
internal fun LyricsTools(
    song: com.nuvio.app.music.engine.data.model.Song?,
    lyricsViewModel: MusicLyricsViewModel,
    lyricsState: MusicLyricsViewModel.State,
    modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier,
) = Unit
