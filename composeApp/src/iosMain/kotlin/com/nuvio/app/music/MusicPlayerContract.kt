package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.flow.StateFlow

enum class RepeatMode { OFF, ALL, ONE }

/** Result of adding a song to the queue from outside the Music screens. */
enum class QueueAddResult { ADDED, STARTED, ALREADY_QUEUED, INVALID }

/** What the Music player is doing right now; observed by the Music screens and the media controls. */
data class MusicPlaybackState(
    val song: Song? = null,
    val queue: List<Song> = emptyList(),
    val index: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    /** Where the current stream came from: YouTube, an addon name, WebDAV, Navidrome; null on this device. */
    val playbackSource: String? = null,
    /** Selected encoded audio track details; null until the audio engine reports them. */
    val audioCodec: String? = null,
    val audioSampleRateHz: Int? = null,
    val audioChannelCount: Int? = null,
    val audioBitrate: Int? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val shuffle: Boolean = false,
    val error: String? = null,
    val sleepTimerMinutes: Int? = null,
    val sleepTimerRemainingMs: Long? = null,
    val videoAvailable: Boolean = false,
    val videoLoading: Boolean = false,
    val videoSong: Song? = null
) {
    val upNext: List<Song>
        get() = if (queue.isEmpty() || index < 0) emptyList()
        else queue.drop(index + 1).take(40)
}

/**
 * The Music section's player. The queue is kept here rather than in the audio engine because
 * each track's stream URL has to be resolved first; the player holds one item at a time and the
 * queue decides what comes next.
 *
 * Android plays through an audio-only ExoPlayer owned by [MusicPlaybackService]; iOS uses AVPlayer.
 */

/** The songs the explicit filter lets through: all of them when it is off, otherwise every song not marked explicit. */
internal fun keepForExplicitFilter(songs: List<Song>, filterOn: Boolean): List<Song> =
    if (!filterOn) songs else songs.filter { it.isExplicit != true }
