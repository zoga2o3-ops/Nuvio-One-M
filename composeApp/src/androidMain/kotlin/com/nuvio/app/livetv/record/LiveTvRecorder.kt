package com.nuvio.app.livetv.record

import android.content.Context
import android.util.Log
import com.nuvio.app.livetv.data.LiveTvRepository
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.player.LiveWatching
import com.nuvio.app.livetv.player.TsSegmenter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_ui_combine_busy
import nuvio.composeapp.generated.resources.live_tv_ui_combine_done
import nuvio.composeapp.generated.resources.live_tv_ui_combine_failed
import nuvio.composeapp.generated.resources.live_tv_ui_combine_no_config
import nuvio.composeapp.generated.resources.live_tv_ui_combine_no_pieces
import nuvio.composeapp.generated.resources.live_tv_ui_combine_stop_first
import nuvio.composeapp.generated.resources.live_tv_ui_smb_no_share
import nuvio.composeapp.generated.resources.live_tv_ui_smb_upload_failed
import org.jetbrains.compose.resources.getString
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Records Live TV channels to the device, and keeps the list of recordings.
 *
 * Each recording is a folder of short pieces with a playlist (the same format as an HLS
 * channel), so it can be watched, paused and skipped through while it's still recording. TS
 * channels are cut into pieces as they arrive ([TsSegmenter]); HLS channels' own pieces are
 * saved as they appear. A dropped connection is retried until the stop time, with the gap
 * marked so playback carries on across it.
 *
 * While anything is recording, [LiveTvRecordingService] keeps the app running in the
 * background (and the box awake, with Wi-Fi on).
 */
class LiveTvRecorder(
    private val context: Context,
    private val prefs: com.nuvio.app.livetv.data.LiveTvPreferences
) {
    val appContext: Context get() = context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val stopRequested = ConcurrentHashMap.newKeySet<String>()
    private val smbMirrors = ConcurrentHashMap<String, SmbMirror>()
    /** Catch-up downloads going on: recording id -> the provider (playlist) it's from. */
    private val catchupSources = ConcurrentHashMap<String, String>()

    /**
     * A catch-up download from this provider is going on. Most accounts allow one connection at
     * a time, so a second one would make the provider close the first part way through.
     */
    fun catchupBusy(sourceId: String?): Boolean = sourceId != null && sourceId in catchupSources.values

    private val _recordings = MutableStateFlow<List<LiveTvRecording>>(emptyList())
    /** Every recording, newest first. */
    val recordings: StateFlow<List<LiveTvRecording>> = _recordings.asStateFlow()

    /** The Recordings settings (where to save, what to do when space runs low), kept up to date. */
    @Volatile private var settings = com.nuvio.app.livetv.model.LiveTvSettings()

    /** Where new recordings go: the chosen drive, or this device if it isn't plugged in. */
    fun currentStorage(): RecordingStorage.Choice = RecordingStorage.resolve(context, settings.recordingStorage)

    init {
        scope.launch {
            settings = runCatching { prefs.currentSettings() }.getOrDefault(settings)
            load()
            prefs.settings.collect { settings = it }
        }
        // A drive plugged in or taken out: its recordings appear or go from the list.
        runCatching {
            val filter = android.content.IntentFilter().apply {
                addAction(android.content.Intent.ACTION_MEDIA_MOUNTED)
                addAction(android.content.Intent.ACTION_MEDIA_UNMOUNTED)
                addAction(android.content.Intent.ACTION_MEDIA_EJECT)
                addAction(android.content.Intent.ACTION_MEDIA_REMOVED)
                addDataScheme("file")
            }
            val receiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context, i: android.content.Intent) { scope.launch { delay(1_500); load() } }
            }
            androidx.core.content.ContextCompat.registerReceiver(context, receiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        }
    }

    /** The recording running on [channelKey], if any. */
    fun activeFor(channelKey: String): LiveTvRecording? =
        _recordings.value.firstOrNull { it.channelKey == channelKey && it.isRecording }

    fun playlistFile(rec: LiveTvRecording): File = File(rec.dir, RecordingMedia.PLAYLIST)

    /**
     * What plays a recording: the one file it was joined into once it finished, or while it is
     * still being made (or when the join couldn't be done) its playlist.
     */
    fun mediaFile(rec: LiveTvRecording): File = RecordingMedia.mediaFile(rec)

    /** A link the player can open (recordings are served to the player on this device only). */
    fun playUrl(rec: LiveTvRecording): String = LiveTvRecordingServer.urlFor(
        id = rec.id,
        dir = File(rec.dir),
        smb = if (rec.smb) SmbSettings.load(context) else null,
        remoteDir = if (rec.smb) rec.shareDir + "/" else null,
        fileName = mediaFile(rec).name,
    )

    /** Re-reads local folders and the share (Recordings tab opened). */
    fun refresh() {
        scope.launch {
            load()
            refreshRemote(force = true)
        }
    }

    @Volatile private var remoteScanAt = 0L
    private val remoteIds = HashSet<String>()

    /**
     * Recordings made on another device are complete folders on the share. Read every
     * `info.json` (the phone's `recordings/` folder and the TV's root layout) and merge them
     * in; a recording that also exists locally always wins.
     */
    private fun refreshRemote(force: Boolean = false) {
        val config = SmbSettings.load(context) ?: return
        val now = System.currentTimeMillis()
        if (!force && now - remoteScanAt < 30_000) return
        remoteScanAt = now
        scope.launch {
            val scanned = runCatching { readRemoteRecordings(config) }.getOrDefault(emptyList())
            val local = _recordings.value.filter { it.id !in remoteIds }
            remoteIds.clear()
            remoteIds += scanned.map { it.id }
            val localIds = local.mapTo(HashSet()) { it.id }
            _recordings.value = (local + scanned.filter { it.id !in localIds })
                .sortedByDescending { it.startedAtMs }
        }
    }

    private fun readRemoteRecordings(config: SmbConfig): List<LiveTvRecording> =
        listOf("", "recordings").flatMap { root ->
            SmbClient.listDirs(config, root).mapNotNull { dir ->
                // The path's last segment is the folder name; some servers return odd `name`s
                // for a subfolder listing.
                val folder = dir.path.trimEnd('/').substringAfterLast('/')
                if (folder.isBlank() || folder.startsWith(".") || folder == "Exports") return@mapNotNull null
                val remoteDir = if (root.isEmpty()) folder else "$root/$folder"
                val info = SmbClient.readText(config, "$remoteDir/info.json") ?: return@mapNotNull null
                val localDir = File(context.filesDir, "recordings_remote/$folder").absolutePath
                runCatching { LiveTvRecording.fromJson(JSONObject(info), localDir) }.getOrNull()
                    ?.let { rec ->
                        // The folder is named after the show, so it is no longer the recording's
                        // id. Take the id from info.json, which records it, and fall back to the
                        // folder name only for folders written before that.
                        val id = rec.id.ifBlank { folder }
                        // Only a recording this device is actually making is "recording now". The
                        // share's info.json can be uploaded before the recording is closed off,
                        // which otherwise left it reading as running for ever, on every device.
                        val settled = RecordingMedia.settledAfterReRead(rec, isRecordingHere = false)
                            ?: rec
                        settled.copy(id = id, smb = true, dir = localDir, smbDir = remoteDir)
                    }
            }
        }.distinctBy { it.id }

    /** Roughly how much room there is for the local copy of new recordings. */
    fun freeBytes(): Long = currentStorage().freeBytes

    /**
     * Starts recording [channel] from [url] until [stopAtMs]. Returns the new recording, or the
     * one already running on that channel.
     */
    fun start(
        channel: LiveChannel,
        url: String,
        title: String,
        episode: String?,
        description: String?,
        programStartMs: Long,
        programStopMs: Long,
        stopAtMs: Long,
        /** A catch-up download: it ends by itself (end of file / end of playlist); no reconnecting. */
        finite: Boolean = false,
        /** Other links to try if the first doesn't work (catch-up variants). */
        fallbacks: List<String> = emptyList(),
        /** Called once it's finished (done or failed). */
        onFinished: (LiveTvRecording) -> Unit = {},
        seriesId: String? = null,
        /** The player has just let go of this channel's connection: wait this long before connecting. */
        startDelayMs: Long = 0L,
        /**
         * Catch-up only: the link for the rest of the show, from this far in (ms). A download that
         * gets cut off carries on from there instead of stopping with part of the show.
         */
        resumeFrom: ((doneMs: Long) -> String?)? = null,
        /** Catch-up only: how long the whole download should be (show plus extra time), in seconds. */
        expectedSec: Double? = null
    ): LiveTvRecording {
        if (!finite) activeFor(channel.key)?.let { return it }
        val now = System.currentTimeMillis()
        val id = "rec" + now
        val storage = currentStorage()
        if (storage.id != settings.recordingStorage) {
            LiveTvNotice.show(
                if (settings.recordingStorage == RecordingStorage.SMB_ID) "The network share isn't set up, so \"$title\" is saved to this device"
                else "The drive for recordings isn't plugged in, so \"$title\" is saved to this device"
            )
        }
        val dir = File(storage.dir, id).apply { mkdirs() }
        // Kept on the network share when that is the place for recordings (as the TV app), or when the share mirror is on.
        val smb = if (storage.isSmb || settings.recordingSmbEnabled) SmbSettings.load(context) else null
        if (settings.recordingSmbEnabled && smb == null) {
            LiveTvNotice.show(runBlocking { getString(Res.string.live_tv_ui_smb_no_share, title) })
        }
        val rec = LiveTvRecording(
            id = id,
            channelKey = channel.key,
            channelName = channel.name,
            channelLogo = channel.logo,
            title = title,
            episode = episode,
            description = description,
            programStartMs = programStartMs,
            programStopMs = programStopMs,
            startedAtMs = now,
            stopAtMs = stopAtMs,
            dir = dir.absolutePath,
            seriesId = seriesId,
            fromCatchup = finite,
            smb = smb != null,
            smbDir = if (smb != null) RecordingMedia.showName(title, now) else null,
        )
        // Not enough room to start: make room (if allowed) or say so.
        if (!ensureSpace(dir, protect = id)) {
            val failed = rec.copy(status = RecordingStatus.FAILED, endedAtMs = now, problem = "Not enough storage space to record")
            save(failed); update(failed)
            LiveTvNotice.show("Not enough storage space to record \"$title\"")
            runCatching { onFinished(failed) }
            return failed
        }
        save(rec)
        update(rec)
        // One file per show: the index records where each piece went once they're joined. This
        // applies wherever the recording is kept, a drive or a share alike.
        JoinIndex.start(dir)
        if (smb != null) {
            val mirror = SmbMirror(
                config = smb,
                localDir = dir,
                remoteDir = RecordingMedia.showName(title, now) + "/",
                onProblem = { problem -> Log.w(TAG, "SMB mirror ${rec.id}: $problem") },
            )
            smbMirrors[id] = mirror
            mirror.start()
        }
        LiveTvRecordingService.start(context)
        if (finite) channel.sourceId?.let { catchupSources[id] = it }
        jobs[id] = scope.launch {
            // Accounts with one connection can refuse a new one while the old is still closing.
            if (startDelayMs > 0) delay(startDelayMs)
            // An add-on channel has no link until one is asked for, as the player asks: get it from the add-on now.
            val resolved = if (url.isBlank() && channel.addon != null) addonStreamFor(channel) else null
            if (url.isBlank() && resolved == null) {
                val failedRec = rec.copy(
                    status = RecordingStatus.FAILED,
                    endedAtMs = System.currentTimeMillis(),
                    problem = "The add-on gave no stream for this channel",
                )
                save(failedRec); update(failedRec)
                jobs.remove(id); stopRequested.remove(id); stopServiceIfIdle()
                runCatching { onFinished(failedRec) }
                return@launch
            }
            try {
                record(rec, resolved?.first ?: url, resolved?.second ?: channel.headers, finite, fallbacks, onFinished, channel.sourceId, resumeFrom, expectedSec)
            } finally {
                catchupSources.remove(id)
            }
        }
        com.nuvio.app.livetv.model.LiveTvLoadReport.add("Recording \"$title\" on ${channel.name} until ${java.util.Date(stopAtMs)}")
        return rec
    }

    /**
     * The link and headers for an add-on channel, from the add-on's stream list (the same request the player makes when
     * it opens the channel). Null when the add-on gives no playable link.
     */
    private suspend fun addonStreamFor(channel: LiveChannel): Pair<String, Map<String, String>>? {
        val addon = channel.addon ?: return null
        return runCatching {
            val manifestId = com.nuvio.app.features.addons.AddonRepository.uiState.value.addons
                .firstOrNull { it.manifestUrl == addon.manifestUrl }?.manifest?.id.orEmpty()
            val streamUrl = com.nuvio.app.features.addons.buildAddonResourceUrl(
                manifestUrl = addon.manifestUrl,
                resource = "stream",
                type = addon.channelType,
                id = addon.channelId,
            )
            val payload = com.nuvio.app.features.addons.fetchAddonResponseText(streamUrl, forceRefresh = true)
            val stream = com.nuvio.app.features.streams.StreamParser.parse(
                payload = payload,
                addonName = addon.addonName,
                addonId = manifestId,
                addonLogo = addon.addonLogo,
            ).firstOrNull { it.playableDirectUrl?.startsWith("http", ignoreCase = true) == true } ?: return@runCatching null
            stream.playableDirectUrl!! to stream.behaviorHints.proxyHeaders?.request.orEmpty()
        }.getOrNull()
    }

    /** Stops a recording now (what's recorded is kept). */
    fun stop(id: String) {
        // A remote recording belongs to another device; don't fake-stop it here.
        val remote = _recordings.value.firstOrNull { it.id == id }
        if (remote != null && remote.smb && remote.isRecording && !jobs.containsKey(id)) {
            LiveTvNotice.show("This recording is being made on another device; stop it there")
            return
        }
        stopRequested += id
        val job = jobs[id]
        job?.cancel()
        // A recording stuck waiting on a dead connection (or one whose job was lost) can ignore
        // the stop: if it is still "recording" a few seconds later, end it here.
        scope.launch {
            delay(4_000)
            val stuck = _recordings.value.firstOrNull { it.id == id }?.isRecording == true
            if (stuck) forceFinish(id)
        }
    }

    private fun forceFinish(id: String) {
        val latest = _recordings.value.firstOrNull { it.id == id } ?: return
        val dir = File(latest.dir)
        val hasPieces = playlistFileOf(dir).exists()
        if (hasPieces) runCatching { ensureEnded(playlistFileOf(dir)) }
        val sizeBeforeMirror = dirSize(dir)
        val done = latest.copy(
            status = if (hasPieces) RecordingStatus.DONE else RecordingStatus.FAILED,
            endedAtMs = System.currentTimeMillis(),
            sizeBytes = sizeBeforeMirror,
            problem = if (hasPieces) null else "Stopped before anything was recorded"
        )
        joinPieces(done, dir)
        finishJoin(done, dir)
        val mirror = smbMirrors.remove(id)
        val mirrored = mirror?.finish() == true
        if (mirrored) {
            runCatching {
                dir.listFiles()?.filter { file ->
                    file.isFile && !file.name.endsWith(".json", true) && !file.name.endsWith(".m3u8", true)
                }?.forEach { it.delete() }
            }
        }
        val settled = _recordings.value.firstOrNull { it.id == id }
        // Status and problem stay as computed above: the join may have saved its own copy, but it
        // never decides whether the recording finished. Taking them from the stored one would
        // leave a finished recording reading as "recording now" whenever the join did nothing.
        val final = done.copy(
            sizeBytes = if (mirrored) sizeBeforeMirror else dirSize(dir),
            joinedFile = settled?.joinedFile ?: done.joinedFile,
        )
        save(final); update(final)
        jobs.remove(id)?.cancel()
        catchupSources.remove(id)
        stopRequested.remove(id)
        stopServiceIfIdle()
        com.nuvio.app.livetv.model.LiveTvLoadReport.add("Recording \"${final.title}\" was stuck; ended by hand: ${final.status}")
    }

    /**
     * One file per show while it records: the finished pieces are appended onto the joined file
     * and removed, so a folder holds one `.ts` from the start rather than a pile of segments.
     *
     * The first pieces decide whether it can be done at all (plain TS of one stream); separate
     * picture and sound is kept as pieces. Every outcome is written to the recording report,
     * including doing nothing, so a folder of segments can be explained rather than guessed at.
     */
    private fun joinPieces(rec: LiveTvRecording, dir: File) {
        val outcome = runCatching<String?> {
            val idx = JoinIndex.decide(dir, rec) ?: return@runCatching "no index"
            when (idx.mode) {
                JoinIndex.Mode.PIECES -> "kept as pieces (separate picture and sound)"
                JoinIndex.Mode.JOIN -> {
                    val after = JoinIndex.join(dir, idx)
                    val added = after.pieces.size - idx.pieces.size
                    if (added > 0) "joined $added piece(s), ${after.pieces.size} in all" else null
                }
                null -> "waiting for the first pieces"
            }
        }
        outcome.onSuccess { line -> if (line != null) com.nuvio.app.livetv.model.LiveTvLoadReport.add("Recording \"${rec.title}\": $line") }
            .onFailure {
                com.nuvio.app.livetv.model.LiveTvLoadReport.add(
                    "Recording \"${rec.title}\": couldn't join its pieces " +
                        "(${it.message ?: it.javaClass.simpleName})"
                )
            }
    }

    /** Gives the joined file its final name, and says how it went. */
    private fun finishJoin(rec: LiveTvRecording, dir: File) {
        runCatching { JoinIndex.finish(dir, rec) }
            .onSuccess { idx ->
                val file = idx?.files?.firstOrNull { it.done }?.path
                    ?: idx?.files?.firstOrNull()?.path
                // Point the recording at its one file. Without this it would keep offering
                // index.m3u8, whose pieces the join has removed: the player asks for segments
                // that aren't there any more and waits on "Loading" for ever.
                if (file != null && rec.joinedFile != file) {
                    val updated = rec.copy(joinedFile = file)
                    save(updated)
                    update(updated)
                }
                com.nuvio.app.livetv.model.LiveTvLoadReport.add("Recording \"${rec.title}\": one file, ${file ?: "nothing joined"}")
            }
            .onFailure {
                com.nuvio.app.livetv.model.LiveTvLoadReport.add(
                    "Recording \"${rec.title}\": couldn't name its joined file " +
                        "(${it.message ?: it.javaClass.simpleName})"
                )
            }
    }

    /** Deletes a recording (stopping it first if it's still going). */
    fun delete(id: String) {
        val before = _recordings.value.firstOrNull { it.id == id }
        if (before != null && before.smb && before.isRecording && !jobs.containsKey(id)) {
            LiveTvNotice.show("This recording is being made on another device; stop it there first")
            return
        }
        stop(id)
        RecordingResume.clear(context, id)
        val rec = _recordings.value.firstOrNull { it.id == id }
        _recordings.value = _recordings.value.filterNot { it.id == id }
        rec?.let { r ->
            scope.launch {
                smbMirrors.remove(id)?.stop()
                Log.i(TAG, "Deleting recording $id: smb=${r.smb}, shareDir=${r.shareDir}")
                if (r.smb) {
                    SmbSettings.load(context)?.let { config ->
                        val removed = runCatching { SmbClient.deleteRecursively(config, r.shareDir) }.getOrDefault(false)
                        if (!removed) {
                            Log.w(TAG, "SMB folder for recording $id could not be removed")
                            LiveTvNotice.show("\"${r.title}\" is deleted here, but its copy on the network share could not be removed. Delete it from the share.")
                        }
                    }
                }
                runCatching { File(r.dir).deleteRecursively() }
            }
        }
        stopServiceIfIdle()
    }

    /** Changes when a running recording stops. */
    fun extend(id: String, stopAtMs: Long) {
        val rec = _recordings.value.firstOrNull { it.id == id } ?: return
        val r = rec.copy(stopAtMs = stopAtMs)
        save(r); update(r)
    }

    // ------------------------------------------------------------------ recording

    private suspend fun record(
        start: LiveTvRecording,
        firstUrl: String,
        headers: Map<String, String>,
        finite: Boolean = false,
        fallbacks: List<String> = emptyList(),
        onFinished: (LiveTvRecording) -> Unit = {},
        sourceId: String? = null,
        resumeFrom: ((doneMs: Long) -> String?)? = null,
        expectedSec: Double? = null
    ) {
        val links = ArrayDeque((listOf(firstUrl) + fallbacks).distinct())
        /** Why a connection failed, in words, and whether watching may have caused it. */
        fun dropped(what: String): String =
            if (sourceId != null && LiveWatching.sourceId == sourceId)
                "$what while this box was playing another channel from the same provider (many accounts allow only one connection at a time)"
            else what
        var url = links.removeFirst()
        val dir = File(start.dir)
        var rec = start
        var problem: String? = null
        val isHls = url.lowercase().substringBefore('?').endsWith(".m3u8") || url.contains("m3u8", ignoreCase = true)
        try {
            if (isHls) {
                problem = recordHls(rec, url, headers, dir, finite, { dropped(it) }) { d, size -> rec = progress(rec, d, size) }
            } else {
                val segmenter = TsSegmenter(dir) { _ -> }
                var first = true
                var tries = 0
                while (scope.isActive && rec.id !in stopRequested && System.currentTimeMillis() < currentStop(rec.id)) {
                    if (!first) {
                        if (finite) {
                            // A catch-up download that got cut off carries on from where it got to
                            // (a new link starting there); one that never started gets a few tries.
                            if (++tries > (if (segmenter.totalSec > 0) 10 else 3)) break
                            if (segmenter.totalSec > 0) {
                                url = resumeFrom?.invoke((segmenter.totalSec * 1000).toLong()) ?: break
                            }
                            segmenter.reconnected(); delay(3_000L * tries.coerceAtMost(5))
                        } else {
                            // A live recording reconnects until its end.
                            segmenter.reconnected(); delay(3_000)
                        }
                    }
                    first = false
                    val hadSec = segmenter.totalSec
                    try {
                        val c = open(url, headers)
                        if (c.responseCode !in 200..299) {
                            problem = dropped("The provider answered HTTP ${c.responseCode}")
                            rec = noteProblem(rec, problem)
                            c.disconnect()
                            // Catch-up: try the other link forms.
                            if (finite && links.isNotEmpty()) url = links.removeFirst()
                            continue
                        }
                        c.inputStream.use { input ->
                            val buf = ByteArray(64 * 1024)
                            var lastSave = 0L
                            while (scope.isActive && rec.id !in stopRequested && System.currentTimeMillis() < currentStop(rec.id)) {
                                val n = input.read(buf)
                                if (n < 0) break
                                segmenter.write(buf, 0, n)
                                val now = System.currentTimeMillis()
                                if (now - lastSave > 5_000) {
                                    lastSave = now
                                    rec = progress(rec, segmenter.totalSec, dirSize(dir))
                                    // Keep the folder to one growing file instead of a pile of
                                    // segments, so it's playable as it records.
                                    runCatching { joinPieces(rec, dir) }
                                    if (!ensureSpace(dir, protect = rec.id)) {
                                        problem = "Storage ran out, so it stopped early"
                                        stopRequested += rec.id
                                    }
                                }
                            }
                        }
                        problem = null
                        if (finite) {
                            // The provider closed the download. That's the end only if the whole
                            // show came in: providers also close one early (another connection
                            // on the account, often the next catch-up download), and that looks
                            // the same. Short: carry on from where it got to, unless a carry-on
                            // link brought nothing new (the provider has no more of it).
                            val got = segmenter.totalSec
                            val short = expectedSec != null && got < expectedSec - SHORT_SLACK_SEC
                            val nothingNew = tries > 0 && got - hadSec < 60.0
                            if (!short || nothingNew || rec.id in stopRequested) break
                            problem = dropped("The provider closed the download early") + "; it carried on from where it got to"
                            rec = noteProblem(rec, problem)
                            com.nuvio.app.livetv.model.LiveTvLoadReport.add(
                                "Recording \"${rec.title}\": the provider closed the download at ${got.toInt() / 60} of ${(expectedSec ?: 0.0).toInt() / 60} min; carrying on from there"
                            )
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (!dir.exists() || !dir.canWrite()) {
                            // The drive it was recording to was taken out.
                            problem = "The drive it was recording to was removed"
                            break
                        }
                        problem = dropped("The connection dropped (${e.message ?: e.javaClass.simpleName})") + "; it reconnected where it could"
                        rec = noteProblem(rec, problem)
                        Log.w(TAG, "Recording ${rec.id}: ${e.message}")
                    }
                }
                segmenter.finish(ended = true)
                rec = progress(rec, segmenter.totalSec, dirSize(dir))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Stopped by hand: finish below.
        } catch (e: Exception) {
            problem = e.message ?: e.javaClass.simpleName
        } finally {
            run {
                val latest = _recordings.value.firstOrNull { it.id == rec.id } ?: rec
                val hasPieces = playlistFileOf(dir).exists()
                if (hasPieces) ensureEnded(playlistFileOf(dir))
                val sizeBeforeMirror = dirSize(dir)
                val done = latest.copy(
                    status = if (hasPieces) RecordingStatus.DONE else RecordingStatus.FAILED,
                    endedAtMs = System.currentTimeMillis(),
                    sizeBytes = sizeBeforeMirror,
                    problem = if (hasPieces) {
                        problem?.takeIf { latest.durationSec < (latest.stopAtMs - latest.startedAtMs) / 1000.0 * 0.9 }
                    } else {
                        problem ?: "Nothing could be recorded from this channel"
                    },
                )
                // Joined and named before the mirror's last sync, so the share gets the one file
                // and loses the pieces it replaced.
                joinPieces(done, dir)
                finishJoin(done, dir)
                val mirror = smbMirrors.remove(rec.id)
                val mirrored = mirror?.finish() == true
                if (mirrored) {
                    // Metadata and the playlist stay local; the server reads the media from SMB.
                    runCatching {
                        dir.listFiles()?.filter { file ->
                            file.isFile && !file.name.endsWith(".json", true) && !file.name.endsWith(".m3u8", true)
                        }?.forEach { it.delete() }
                    }
                }
                val settled = _recordings.value.firstOrNull { it.id == done.id }
                // Status, end time and problem come from [done]: the join saves its own copy, and
                // reading those back from it would leave a finished recording marked as running
                // whenever the join had nothing to do.
                val final = done.copy(
                    sizeBytes = if (mirrored) sizeBeforeMirror else dirSize(dir),
                    joinedFile = settled?.joinedFile ?: done.joinedFile,
                    problem = if (done.problem == null && latest.smb && !mirrored) {
                        runBlocking { getString(Res.string.live_tv_ui_smb_upload_failed) }
                    } else {
                        done.problem
                    },
                )
                if (_recordings.value.any { it.id == final.id }) { save(final); update(final) }
                jobs.remove(rec.id)
                stopRequested.remove(rec.id)
                stopServiceIfIdle()
                com.nuvio.app.livetv.model.LiveTvLoadReport.add("Recording \"${final.title}\" finished: ${final.status}" + (final.problem?.let { " ($it)" } ?: ""))
                runCatching { onFinished(final) }
            }
        }
    }

    private fun currentStop(id: String): Long = _recordings.value.firstOrNull { it.id == id }?.stopAtMs ?: 0L

    /** Shows what's going wrong while it's still recording (Recordings shows it under the title). */
    private fun noteProblem(rec: LiveTvRecording, problem: String?): LiveTvRecording {
        val latest = _recordings.value.firstOrNull { it.id == rec.id } ?: rec
        val r = latest.copy(problem = problem)
        update(r)
        return r
    }

    private fun progress(rec: LiveTvRecording, durationSec: Double, size: Long): LiveTvRecording {
        val latest = _recordings.value.firstOrNull { it.id == rec.id } ?: rec
        val r = latest.copy(durationSec = durationSec, sizeBytes = size, problem = if (durationSec > latest.durationSec) null else latest.problem)
        save(r); update(r)
        return r
    }

    /** HLS channel: saves each piece as it appears. Returns a problem, or null. */
    private suspend fun recordHls(
        rec: LiveTvRecording,
        url: String,
        headers: Map<String, String>,
        dir: File,
        finite: Boolean,
        dropped: (String) -> String,
        onProgress: (Double, Long) -> Unit
    ): String? {
        var mediaUrl = url
        var text = com.nuvio.app.livetv.player.LiveHttp.fetch(mediaUrl, headers).let { (t, u) -> mediaUrl = u; t }
        if (text.contains("#EXT-X-STREAM-INF")) {
            val lines = text.lines()
            var best = -1L
            var bestUri: String? = null
            lines.forEachIndexed { i, l ->
                if (l.startsWith("#EXT-X-STREAM-INF")) {
                    val bw = Regex("""BANDWIDTH=(\d+)""").find(l)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    val uri = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                    if (uri != null && bw >= best) { best = bw; bestUri = uri }
                }
            }
            mediaUrl = resolve(mediaUrl, bestUri ?: return "This channel's stream couldn't be read")
            text = com.nuvio.app.livetv.player.LiveHttp.fetch(mediaUrl, headers).let { (t, u) -> mediaUrl = u; t }
        }
        if (text.contains("#EXT-X-KEY") && !text.contains("METHOD=NONE")) return "This channel is encrypted and can't be recorded"
        data class Seg(val seq: Long, val dur: Double, val name: String, val disc: Boolean)
        val saved = ArrayList<Seg>()
        var lastSeq = -1L
        var mapLine: String? = null
        var target = 6
        var total = 0.0
        var gap = false
        val playlist = playlistFileOf(dir)
        fun writePlaylist(ended: Boolean) {
            if (saved.isEmpty()) return
            val sb = StringBuilder("#EXTM3U\n#EXT-X-VERSION:6\n#EXT-X-TARGETDURATION:").append(target + 1).append('\n')
            sb.append("#EXT-X-MEDIA-SEQUENCE:0\n#EXT-X-PLAYLIST-TYPE:EVENT\n")
            mapLine?.let { sb.append(it).append('\n') }
            saved.forEach { s ->
                if (s.disc) sb.append("#EXT-X-DISCONTINUITY\n")
                sb.append("#EXTINF:").append(String.format(java.util.Locale.US, "%.3f", s.dur)).append(",\n").append(s.name).append('\n')
            }
            if (ended) sb.append("#EXT-X-ENDLIST\n")
            val tmp = File(dir, "index.m3u8.tmp")
            tmp.writeText(sb.toString())
            if (!tmp.renameTo(playlist)) { tmp.copyTo(playlist, overwrite = true); tmp.delete() }
        }
        var problem: String? = null
        var n = 0L
        val tries = if (finite) 3 else 1
        var shownAt = System.currentTimeMillis()
        while (scope.isActive && rec.id !in stopRequested && System.currentTimeMillis() < currentStop(rec.id)) {
            val lines = text.lines()
            var seq = Regex("""#EXT-X-MEDIA-SEQUENCE:(\d+)""").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            target = Regex("""#EXT-X-TARGETDURATION:(\d+)""").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: target
            if (mapLine == null) {
                Regex("""#EXT-X-MAP:URI="([^"]+)"""").find(text)?.groupValues?.get(1)?.let { m ->
                    download(resolve(mediaUrl, m), headers, File(dir, "init.mp4"))
                    mapLine = "#EXT-X-MAP:URI=\"init.mp4\""
                }
            }
            var dur = 0.0
            for (l in lines) {
                when {
                    l.startsWith("#EXTINF:") -> dur = l.removePrefix("#EXTINF:").substringBefore(',').toDoubleOrNull() ?: target.toDouble()
                    l.isNotBlank() && !l.startsWith("#") -> {
                        if (seq > lastSeq) {
                            val ext = if (mapLine != null) "m4s" else "ts"
                            val name = "seg$n.$ext"
                            var savedPiece = false
                            for (t in 1..tries.coerceAtLeast(1)) {
                                savedPiece = download(resolve(mediaUrl, l), headers, File(dir, name))
                                if (savedPiece || rec.id in stopRequested) break
                                delay(1_000L * t)
                            }
                            if (savedPiece) {
                                saved += Seg(n, dur, name, gap)
                                gap = false
                                n++
                                total += dur
                                lastSeq = seq
                                // A long catch-up list shows (and plays) its saved part as it comes in.
                                val tNow = System.currentTimeMillis()
                                if (finite && tNow - shownAt > 5_000) {
                                    shownAt = tNow
                                    writePlaylist(ended = false)
                                    onProgress(total, dirSize(dir))
                                }
                            }
                        }
                        seq++
                    }
                }
            }
            writePlaylist(ended = false)
            onProgress(total, dirSize(dir))
            // A finished playlist (a catch-up show): everything's saved.
            if (finite && text.contains("#EXT-X-ENDLIST")) break
            delay((target * 1000L / 2).coerceIn(1_000L, 6_000L))
            text = try {
                com.nuvio.app.livetv.player.LiveHttp.fetch(mediaUrl, headers).let { (t, u) -> mediaUrl = u; t }
            } catch (e: Exception) {
                problem = dropped("The connection dropped (${e.message ?: e.javaClass.simpleName})") + "; it reconnected where it could"
                gap = saved.isNotEmpty()
                // A live channel's list moves on while it's away, so it starts again at the newest
                // pieces. A catch-up show's list is the same one: carry on from the last piece
                // saved (starting over saved the start of the show twice).
                if (!finite) lastSeq = -1L
                delay(3_000)
                continue
            }
        }
        writePlaylist(ended = true)
        return problem
    }

    // ------------------------------------------------------------------ list and files

    private fun playlistFileOf(dir: File) = File(dir, "index.m3u8")

    /** Adds the "finished" mark to a playlist if it hasn't got one. */
    private fun ensureEnded(playlist: File) = runCatching {
        val text = playlist.readText()
        if (!text.contains("#EXT-X-ENDLIST")) playlist.appendText("#EXT-X-ENDLIST\n")
    }

    private fun dirSize(dir: File): Long = runCatching { dir.listFiles()?.sumOf { it.length() } ?: 0L }.getOrDefault(0L)

    private fun save(rec: LiveTvRecording) {
        runCatching {
            val dir = File(rec.dir).apply { mkdirs() }
            val tmp = File(dir, "info.json.tmp")
            tmp.writeText(rec.toJson().toString())
            val f = File(dir, "info.json")
            if (!tmp.renameTo(f)) { tmp.copyTo(f, overwrite = true); tmp.delete() }
        }
    }

    @Synchronized
    private fun update(rec: LiveTvRecording) {
        val list = _recordings.value.filterNot { it.id == rec.id } + rec
        _recordings.value = list.sortedByDescending { it.startedAtMs }
    }

    /**
     * Makes sure there's room to keep recording in [dir]: below 500 MB free, either deletes the
     * oldest finished recordings on that drive (if set to) or says no. [protect]: never deleted.
     */
    private fun ensureSpace(dir: File, protect: String): Boolean {
        fun free() = runCatching { dir.usableSpace }.getOrDefault(Long.MAX_VALUE)
        if (free() >= MIN_FREE) return true
        if (settings.recordingSpaceRule != "DELETE_OLDEST") return false
        val drive = dir.parentFile?.absolutePath ?: return false
        val oldest = _recordings.value
            .filter { !it.isRecording && !it.smb && it.id != protect && File(it.dir).parentFile?.absolutePath == drive }
            .sortedBy { it.startedAtMs }
        for (r in oldest) {
            if (free() >= MIN_FREE) break
            LiveTvNotice.show("Storage is low: deleted the oldest recording, \"${r.title}\"")
            RecordingResume.clear(context, r.id)
            _recordings.value = _recordings.value.filterNot { it.id == r.id }
            runCatching { File(r.dir).deleteRecursively() }
        }
        return free() >= MIN_FREE
    }

    /** Reads the recordings folders on every drive. Ones that were still recording when the app closed are finished off. */
    private fun load() {
        val out = ArrayList<LiveTvRecording>()
        val folders = RecordingStorage.choices(context).map { it.dir } +
            File(context.filesDir, "recordings")
        folders.distinctBy { it.absolutePath }.flatMap { root -> root.listFiles()?.filter { it.isDirectory }.orEmpty() }.forEach { d ->
            val info = File(d, "info.json")
            val rec = runCatching { LiveTvRecording.fromJson(JSONObject(info.readText()), d.absolutePath) }.getOrNull() ?: return@forEach
            // A folder joined before this version knew about joins: give it its VOD playlist.
            runCatching { JoinIndex.rewritePlaylist(d, rec.durationSec) }
            if (rec.isRecording && !jobs.containsKey(rec.id)) {
                val playlist = playlistFileOf(d)
                val fixed = if (playlist.exists()) {
                    ensureEnded(playlist)
                    rec.copy(status = RecordingStatus.DONE, endedAtMs = d.lastModified(), sizeBytes = dirSize(d),
                        problem = "The app closed before it finished, so it stops early")
                } else rec.copy(status = RecordingStatus.FAILED, problem = "The app closed before anything was recorded")
                // Persisted before the join: if the join has nothing to do, this is the only
                // write that stops the folder reading as "recording now" on a later start.
                save(fixed)
                // Finish the join that was interrupted, now the recording is over.
                joinPieces(fixed, d)
                finishJoin(fixed, d)
                val settled = _recordings.value.firstOrNull { it.id == fixed.id }
                out += fixed.copy(joinedFile = settled?.joinedFile ?: fixed.joinedFile)
            } else out += rec
        }
        val running = _recordings.value.filter { it.isRecording }
        _recordings.value = (out.filterNot { o -> running.any { it.id == o.id } } + running).sortedByDescending { it.startedAtMs }
        refreshRemote()
    }

    /** A combine-to-one-file job in progress. */
    data class CombineProgress(val title: String, val doneBytes: Long, val totalBytes: Long)

    private val _combine = MutableStateFlow<CombineProgress?>(null)
    val combineProgress: StateFlow<CombineProgress?> = _combine.asStateFlow()

    /**
     * Joins a finished recording's HLS segments into one `.ts`. [toShare] writes it to the
     * share's `Exports` folder; otherwise it is written next to a local recording.
     */
    fun combine(id: String, toShare: Boolean, inPlace: Boolean = false) {
        val rec = _recordings.value.firstOrNull { it.id == id } ?: return
        if (_combine.value != null) {
            LiveTvNotice.show(runBlocking { getString(Res.string.live_tv_ui_combine_busy) })
            return
        }
        if (rec.isRecording) {
            LiveTvNotice.show(runBlocking { getString(Res.string.live_tv_ui_combine_stop_first) })
            return
        }
        if (rec.durationSec <= 0) {
            LiveTvNotice.show(runBlocking { getString(Res.string.live_tv_ui_combine_no_pieces) })
            return
        }
        if (toShare && SmbSettings.load(context) == null) {
            LiveTvNotice.show(runBlocking { getString(Res.string.live_tv_ui_combine_no_config) })
            return
        }
        scope.launch {
            _combine.value = CombineProgress(rec.title, 0L, rec.sizeBytes)
            val result = RecordingCombine.combine(context, rec, toShare) { done, total ->
                _combine.value = CombineProgress(rec.title, done, total)
            }
            _combine.value = null
            result.fold(
                onSuccess = { combined ->
                    // A manual export is a copy for the user. With the join in place, [inPlace]
                    // makes that copy the recording's own media and drops the pieces it replaced.
                    if (inPlace) {
                        tidyJoined(rec, combined)
                    } else {
                        LiveTvNotice.show(getString(Res.string.live_tv_ui_combine_done, combined.destination))
                    }
                },
                onFailure = {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    LiveTvNotice.show(
                        getString(
                            Res.string.live_tv_ui_combine_failed,
                            it.message ?: it.javaClass.simpleName
                        )
                    )
                }
            )
        }
    }

    fun stopServiceIfIdle() {
        if (jobs.isEmpty() || _recordings.value.none { it.isRecording }) LiveTvRecordingService.stop(context)
    }

    /**
     * Makes the joined file the recording's media, once it is confirmed to hold every byte that
     * went into it: the pieces and playlists it was made from are dropped, the joined file and
     * `info.json` stay. A recording whose joined file is short or missing keeps its pieces.
     */
    private fun tidyJoined(rec: LiveTvRecording, result: CombineResult) {
        if (!RecordingMedia.mayReplacePieces(result.destination, result.bytes, rec.dir)) {
            com.nuvio.app.livetv.model.LiveTvLoadReport.add(
                if (result.bytes <= 0L || !File(result.destination).isFile) {
                    "Recording \"${rec.title}\": joined file didn't match the pieces; they are kept"
                } else {
                    "Recording \"${rec.title}\": joined file isn't in the recording's folder; the pieces are kept"
                }
            )
            return
        }
        val joined = File(result.destination)
        runCatching { RecordingMedia.piecesToDelete(rec.dir, joined.name).forEach { it.deleteRecursively() } }
            .onSuccess {
                // The recording stays in the list: the joined file is what it plays now, and it
                // is still the one place that recording is. Forgetting it here is what made it
                // disappear from Recordings and refuse to play.
                val updated = rec.copy(joinedFile = joined.name, sizeBytes = joined.length())
                save(updated)
                update(updated)
                LiveTvNotice.show(runBlocking { getString(Res.string.live_tv_ui_combine_done, joined.name) })
            }
            .onFailure {
                com.nuvio.app.livetv.model.LiveTvLoadReport.add(
                    "Recording \"${rec.title}\": couldn't remove the pieces it was joined from " +
                        "(${it.message ?: it.javaClass.simpleName}); the joined file is used anyway"
                )
            }
    }

    private fun open(url: String, headers: Map<String, String>): HttpURLConnection =
        com.nuvio.app.livetv.player.LiveHttp.open(url, headers, 30_000)

    private fun fetchText(url: String, headers: Map<String, String>): String =
        open(url, headers).inputStream.use { it.readBytes().toString(Charsets.UTF_8) }

    private fun download(url: String, headers: Map<String, String>, to: File): Boolean = runCatching {
        val tmp = File(to.parentFile, to.name + ".part")
        open(url, headers).inputStream.use { input -> tmp.outputStream().use { input.copyTo(it, 64 * 1024) } }
        tmp.renameTo(to)
    }.getOrDefault(false)

    private fun resolve(base: String, ref: String): String = runCatching { URL(URL(base), ref).toString() }.getOrDefault(ref)

    private companion object {
        const val TAG = "LiveTvRecorder"
        /** Below this much free space, recording stops (or the oldest recordings make room). */
        const val MIN_FREE = 500L * 1024 * 1024
        /** A catch-up download this much shorter than asked for was cut off (links go by the minute). */
        const val SHORT_SLACK_SEC = 120.0
    }
}
