package com.nuvio.app.livetv.data

/** How often playlists and guides are downloaded again by themselves. */
object UpdateInterval {
    /** "Only when I ask": saved as 0 hours, as the TV and desktop apps save it, since the choice syncs. */
    const val MANUAL = 0
    const val DEFAULT_PLAYLIST_HOURS = 24

    fun isAutomatic(hours: Int): Boolean = hours > MANUAL

    /**
     * Whether a saved file is due to be downloaded again. One that was never downloaded ([savedAt] null)
     * always is, so a new playlist loads even when updates are manual.
     */
    fun due(hours: Int, savedAt: Long?, now: Long): Boolean =
        savedAt == null || isAutomatic(hours) && now - savedAt > hours * 60L * 60L * 1000L
}
