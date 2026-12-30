package com.nuvio.app.music

import com.nuvio.app.music.engine.data.musicIoDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Bridges the shared Live TV sync to the iOS Music library. iOS keeps the shared Music
 * library/sync implementation that predates the Android-only Music rewrite, so exported
 * keys and merging match its format (music_liked / music_playlists).
 */
internal actual object MusicSyncBridge {
    actual val keys: Set<String> = MusicLibrarySync.KEYS

    actual val changes: Flow<Unit> = merge(
        MusicLibrary.liked.drop(1).map { },
        MusicLibrary.playlists.drop(1).map { },
    )

    actual suspend fun removedSourceIds(): Set<String> = emptySet()

    actual suspend fun forgetRemovedSources(ids: Set<String>) = Unit

    actual suspend fun exportForSync(): Map<String, JsonObject> =
        withContext(musicIoDispatcher) { MusicLibrarySync.export() }

    actual fun hasMusic(data: JsonObject?): Boolean = MusicLibrarySync.hasMusic(data)

    actual suspend fun importFromSync(data: JsonObject): Boolean =
        withContext(musicIoDispatcher) { MusicLibrarySync.import(data) }

    actual fun needsFirstRead(data: JsonObject): Boolean = MusicLibrarySync.hasMusic(data)

    /** The shared source-list merge already combines music_liked/music_playlists for iOS. */
    actual fun combined(merged: JsonObject, local: JsonObject, remote: JsonObject): Map<String, JsonElement?> =
        emptyMap()

    actual fun useNuvioAccount(userId: String) = Unit
}
