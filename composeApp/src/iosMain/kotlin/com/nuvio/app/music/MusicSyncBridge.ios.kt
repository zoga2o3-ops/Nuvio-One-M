package com.nuvio.app.music

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.json.JSONObject

/**
 * Bridges the shared Live TV / Nuvio account setup sync to the beta11 Music stores on iOS.
 *
 * Mirrors the Android implementation: the library, saved albums/artists, taste signals, add-ons and
 * the per-account sync data all use the new Music storage, so the phone, TV and this iOS build
 * exchange the same `music_data` / `music_addons` setup entries.
 */
internal actual object MusicSyncBridge {
    private fun context() = com.nuvio.app.music.next.musicAppContext()

    actual val keys: Set<String> =
        com.nuvio.app.music.next.MusicLibrarySync.KEYS + com.nuvio.app.music.next.MusicAddonsSync.KEY

    actual val changes: Flow<Unit> = merge(
        com.nuvio.app.music.next.MusicLibrary.liked.drop(1).map { },
        com.nuvio.app.music.next.MusicLibrary.playlists.drop(1).map { },
        com.nuvio.app.music.next.MusicSaved.albums.drop(1).map { },
        com.nuvio.app.music.next.MusicSaved.artists.drop(1).map { },
        com.nuvio.app.music.next.MusicTasteSignals.revision.drop(1).map { },
        com.nuvio.app.music.next.MusicLibrarySync.changes.drop(1).map { },
        com.nuvio.app.music.next.MusicAddonRegistry.edits.drop(1).map { },
    )

    actual suspend fun removedSourceIds(): Set<String> {
        val ctx = context()
        return runCatching {
            com.nuvio.app.music.next.MusicLibrary.init(ctx)
            com.nuvio.app.music.next.MusicLibrary.backupRemovedIds()
        }.getOrDefault(emptySet()) + runCatching {
            com.nuvio.app.music.next.MusicAddonsSync.removedIds(ctx)
        }.getOrDefault(emptySet())
    }

    actual suspend fun forgetRemovedSources(ids: Set<String>) {
        if (ids.isEmpty()) return
        runCatching { com.nuvio.app.music.next.MusicLibrary.forgetBackupRemoved(ids) }
        runCatching { com.nuvio.app.music.next.MusicAddonsSync.forgetRemoved(context(), ids) }
    }

    actual suspend fun exportForSync(): Map<String, JsonObject> {
        val ctx = context()
        val library = runCatching { com.nuvio.app.music.next.MusicLibrarySync.export(ctx) }.getOrDefault(emptyMap())
        val addons = runCatching {
            mapOf(com.nuvio.app.music.next.MusicAddonsSync.KEY to com.nuvio.app.music.next.MusicAddonsSync.export(ctx))
        }.getOrDefault(emptyMap())
        return (library + addons).mapValues { (_, value) ->
            Json.parseToJsonElement(value.toString()) as? JsonObject ?: JsonObject(emptyMap())
        }
    }

    actual fun hasMusic(data: JsonObject?): Boolean {
        if (data == null) return false
        return runCatching {
            com.nuvio.app.music.next.MusicLibrarySync.hasMusic(JSONObject(data.toString()))
        }.getOrDefault(false)
    }

    actual suspend fun importFromSync(data: JsonObject): Boolean {
        val ctx = context()
        val setup = musicOf(data)
        val library = runCatching { com.nuvio.app.music.next.MusicLibrarySync.import(ctx, setup) }.getOrDefault(false)
        val addons = runCatching { com.nuvio.app.music.next.MusicAddonsSync.import(ctx, setup) }.getOrDefault(false)
        return library || addons
    }

    actual fun needsFirstRead(data: JsonObject): Boolean {
        val ctx = context()
        return runCatching {
            com.nuvio.app.music.next.MusicLibrarySync.needsFirstRead(ctx, musicOf(data))
        }.getOrDefault(false)
    }

    actual fun combined(merged: JsonObject, local: JsonObject, remote: JsonObject): Map<String, JsonElement?> {
        if (com.nuvio.app.music.next.MusicLibrarySync.KEYS.none { it in local || it in remote || it in merged }) return emptyMap()
        return runCatching {
            val out = musicOf(merged)
            com.nuvio.app.music.next.MusicLibrarySync.combine(out, musicOf(local), musicOf(remote))
            com.nuvio.app.music.next.MusicLibrarySync.KEYS.associateWith { key ->
                out.optJSONObject(key)?.let { Json.parseToJsonElement(it.toString()) }
            }
        }.getOrDefault(emptyMap())
    }

    actual fun useNuvioAccount(userId: String) {
        runCatching { com.nuvio.app.music.next.MusicLibrarySync.useNuvioAccount(context(), userId) }
    }

    private fun musicOf(data: JsonObject): JSONObject =
        JSONObject(JsonObject(data.filterKeys { it in keys }).toString())
}
