package com.nuvio.app.music

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import com.nuvio.app.music.engine.data.model.Song
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** A song as a normal file on the phone, where other music apps see it too. */
internal data class MusicSongFile(
    val song: Song,
    val uri: String,
    val extension: String,
    val bytes: Long,
    /** Where it is, in words: "Music/Nuvio One". */
    val place: String,
) {
    val videoId: String get() = song.videoId
}

/** The files made so far, and the downloads that still have to become one. */
internal data class MusicSongFileList(
    val files: List<MusicSongFile> = emptyList(),
    val wanted: Set<String> = emptySet(),
) {
    /** A song has one file per format: a new one takes the place of the old one. */
    fun with(file: MusicSongFile) = copy(
        files = files.filterNot { it.videoId == file.videoId && it.extension == file.extension } + file,
        wanted = wanted - file.videoId,
    )

    fun without(videoId: String) = copy(files = files.filterNot { it.videoId == videoId }, wanted = wanted - videoId)

    fun write(): String = JSONObject()
        .put("wanted", JSONArray(wanted.toList()))
        .put(
            "files",
            JSONArray(
                files.map {
                    JSONObject()
                        .put("song", MusicDownloadQueue.songToJson(it.song))
                        .put("uri", it.uri)
                        .put("extension", it.extension)
                        .put("bytes", it.bytes)
                        .put("place", it.place)
                }
            )
        )
        .toString()

    companion object {
        fun read(text: String?): MusicSongFileList = runCatching {
            val json = JSONObject(text ?: return MusicSongFileList())
            val files = json.getJSONArray("files")
            val wanted = json.getJSONArray("wanted")
            MusicSongFileList(
                files = (0 until files.length()).mapNotNull { index ->
                    val entry = files.getJSONObject(index)
                    MusicSongFile(
                        song = MusicDownloadQueue.songFromJson(entry.getJSONObject("song")) ?: return@mapNotNull null,
                        uri = entry.getString("uri"),
                        extension = entry.getString("extension"),
                        bytes = entry.optLong("bytes"),
                        place = entry.optString("place"),
                    )
                },
                wanted = (0 until wanted.length()).mapTo(LinkedHashSet()) { wanted.getString(it) },
            )
        }.getOrDefault(MusicSongFileList())
    }
}

internal data class MusicSongFilesState(
    /** Only the files that are really there. */
    val files: List<MusicSongFile> = emptyList(),
    val waiting: Set<String> = emptySet(),
    val saving: String? = null,
    /** How far [saving] is, or null while that can't be measured. */
    val fraction: Float? = null,
    val failed: Map<String, String> = emptyMap(),
)

/**
 * Turns finished downloads into files, one after the other. The downloader keeps its bytes in a store only this app can
 * read; once the file is there, the song plays from the file and the stored copy is deleted.
 */
internal object MusicSongFiles {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val work = Channel<Unit>(Channel.CONFLATED)
    private val lock = Any()
    private var app: Context? = null
    private var list = MusicSongFileList()
    private var missing: Set<String> = emptySet()

    private val _state = MutableStateFlow(MusicSongFilesState())
    val state: StateFlow<MusicSongFilesState> = _state.asStateFlow()

    private fun listFile(context: Context) = File(context.filesDir, "music_song_files.json")

    fun init(context: Context) {
        synchronized(lock) {
            if (app != null) return
            app = context.applicationContext
            list = MusicSongFileList.read(runCatching { listFile(context).readText() }.getOrNull())
            show()
        }
        scope.launch {
            check()
            work.trySend(Unit)
            for (next in work) saveWaiting()
        }
    }

    /** Before Android 10 an app can't write to the shared Music folder, so a folder has to be picked there. */
    fun hasPlace(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q || MusicSettings.exportTreeUri.value != null

    /** Makes files of these downloads, now or at the next start of the app. */
    fun want(ids: Collection<String>) {
        if (ids.isEmpty()) return
        change { it.copy(wanted = it.wanted + ids) }
        _state.update { it.copy(failed = it.failed - ids.toSet()) }
        work.trySend(Unit)
    }

    fun add(file: MusicSongFile) {
        val old = synchronized(lock) { list.files.firstOrNull { it.videoId == file.videoId && it.extension == file.extension } }
        change { it.with(file) }
        _state.update { it.copy(failed = it.failed - file.videoId) }
        if (old != null && old.uri != file.uri && !MusicDownloads.inPlayer(file.videoId)) erase(old)
    }

    /** The song's file, or null when there is none or it was deleted or moved by another app. */
    fun fileOf(videoId: String): MusicSongFile? =
        synchronized(lock) { list.files.filter { it.videoId == videoId } }.firstOrNull { exists(it.uri) }

    /** Takes the song off the list and deletes its files from the phone. */
    fun delete(videoId: String) {
        val gone = synchronized(lock) { list.files.filter { it.videoId == videoId } }
        change { it.without(videoId) }
        _state.update { it.copy(failed = it.failed - videoId) }
        if (gone.isNotEmpty()) scope.launch { gone.forEach(::erase) }
    }

    /**
     * Looks which files are still there. One that isn't stays on the list: it may be on a memory card that is out.
     */
    fun check() {
        val files = synchronized(lock) { list.files }
        val gone = files.filterNot { exists(it.uri) }.mapTo(HashSet()) { it.uri }
        synchronized(lock) {
            missing = gone
            show()
        }
        files.filter { it.uri !in gone }.map { it.videoId }.distinct().forEach(MusicDownloads::dropStored)
    }

    private suspend fun saveWaiting() {
        val context = app ?: return
        while (true) {
            val id = synchronized(lock) { list.wanted.firstOrNull { it !in _state.value.failed } } ?: return
            val song = MusicDownloads.storedSong(id)
            if (song == null) {
                change { it.copy(wanted = it.wanted - id) }
                continue
            }
            _state.update { it.copy(saving = id, fraction = null) }
            val format = MusicExportFormat.entries.firstOrNull { it.extension == MusicSettings.exportFormat.value } ?: MusicExportFormat.M4a
            val done = MusicExporter.export(context, song, format) { update -> _state.update { it.copy(fraction = update.fraction) } }
            // Deleted while it was being made.
            if (done.file != null && MusicDownloads.storedSong(id) == null) delete(id)
            _state.update {
                it.copy(
                    saving = null,
                    fraction = null,
                    failed = if (done.file == null) it.failed + (id to done.reason.orEmpty()) else it.failed,
                )
            }
            if (done.file != null) MusicDownloads.dropStored(id)
            delay(50)
        }
    }

    private fun change(edit: (MusicSongFileList) -> MusicSongFileList) {
        synchronized(lock) {
            val next = edit(list)
            if (next == list) return
            list = next
            show()
        }
        scope.launch { write() }
    }

    private fun write() {
        val context = app ?: return
        synchronized(this) {
            val text = synchronized(lock) { list.write() }
            runCatching {
                // Through a second file, so a phone that switches off halfway doesn't lose the list.
                val target = listFile(context)
                val next = File(target.path + ".tmp")
                next.writeText(text)
                if (!next.renameTo(target)) next.copyTo(target, overwrite = true)
            }
        }
    }

    private fun show() {
        missing = missing.intersect(list.files.mapTo(HashSet()) { it.uri })
        _state.update { it.copy(files = list.files.filter { file -> file.uri !in missing }, waiting = list.wanted) }
    }

    private fun exists(uri: String): Boolean {
        val context = app ?: return false
        return runCatching { context.contentResolver.openFileDescriptor(Uri.parse(uri), "r")?.use { true } ?: false }.getOrDefault(false)
    }

    private fun erase(file: MusicSongFile) {
        val resolver = app?.contentResolver ?: return
        val uri = Uri.parse(file.uri)
        runCatching {
            if (DocumentsContract.isDocumentUri(app, uri)) DocumentsContract.deleteDocument(resolver, uri)
            else resolver.delete(uri, null, null)
        }
    }
}
