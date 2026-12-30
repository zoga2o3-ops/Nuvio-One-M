package com.nuvio.app.music

import kotlinx.coroutines.flow.StateFlow

/** Summary of a public Spotify playlist import. */
data class SpotifyImportResult(
    val playlistName: String,
    val imported: Int,
    val matched: Int,
    val total: Int
)

/** State of the Spotify liked-songs and playlist library sync. */
data class SpotifyWebSyncState(
    val busy: Boolean = false,
    val progress: MusicText? = null,
    val result: MusicText? = null,
    val error: MusicText? = null
)

/** The desktop-style Spotify web session captured from a Spotify sign-in. */
data class SpotifyWebSessionState(
    val connected: Boolean = false,
    val accountName: String? = null
)

/**
 * Imports a public Spotify playlist by reading the track list from its embed page. Each entry is
 * matched to a YouTube Music song and written into a normal local playlist.
 *
 * No Spotify account, API key or token is involved; this only reads what the public embed page
 * already exposes.
 */

/**
 * Copies the linked Spotify account's playlists and Liked Songs into the local Music library,
 * using the desktop-style `sp_dc` web-player client. Matching is the same YouTube Music search
 * the public playlist import uses; re-syncing reuses the local playlists made last time.
 */

/**
 * The desktop-style Spotify session: the `sp_dc` cookie captured from a real Spotify sign-in.
 * On Android it is stored in the same Keystore-backed store as the other Music secrets; on iOS
 * it is kept in `NSUserDefaults`. It is never logged.
 */
