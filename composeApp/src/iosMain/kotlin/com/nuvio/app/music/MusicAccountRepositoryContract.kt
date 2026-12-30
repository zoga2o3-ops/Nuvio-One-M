package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.HomeShelf
import com.nuvio.app.music.engine.data.model.Song

/** A playlist that lives on the signed-in YouTube Music account. */
data class MusicAccountPlaylist(
    val id: String,
    val title: String,
    val thumbnailUrl: String?,
    val count: Int? = null
)

/** The account's Liked Music and playlists. */
data class MusicAccountLibrary(
    val liked: List<Song>,
    val playlists: List<MusicAccountPlaylist>
)

/**
 * The signed-in half of the Music section: the personalised Music home, Liked Music and the
 * account's playlists. Android bridges the YouTube engine's signed-in OAuth account; iOS uses
 * authenticated TV InnerTube requests with the shared device-code account engine.
 */
