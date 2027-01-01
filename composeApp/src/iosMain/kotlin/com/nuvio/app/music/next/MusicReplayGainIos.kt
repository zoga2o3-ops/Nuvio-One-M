package com.nuvio.app.music.next

import com.nuvio.app.music.engine.data.model.Song
import java.io.File
import kotlin.math.min
import kotlin.math.pow

/**
 * ReplayGain tags read from local/downloaded files, plus the equalizer preamp cut, applied as
 * AVPlayer volume on iOS. Gains are in dB; peaks are linear, where 1.0 is full scale.
 * Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
 */
internal data class ReplayGainReading(
    val trackGainDb: Float? = null,
    val trackPeak: Float? = null,
    val albumGainDb: Float? = null,
    val albumPeak: Float? = null,
)

/** The volume factor (0 to 1) for a song from its ReplayGain reading, with [preampDb] added. */
internal fun musicReplayGainLevel(reading: ReplayGainReading?, mode: MusicReplayGainMode, preampDb: Float): Float {
    if (reading == null || mode == MusicReplayGainMode.OFF) return 1f
    val useAlbum = mode == MusicReplayGainMode.ALBUM && reading.albumGainDb != null
    val gainDb = (if (useAlbum) reading.albumGainDb else reading.trackGainDb) ?: return 1f
    val peak = if (useAlbum) reading.albumPeak else reading.trackPeak
    var level = 10f.pow((gainDb + preampDb) / 20f)
    if (peak != null) level = min(level, 1f / peak)
    return level.coerceIn(0f, 1f)
}

/** The volume factor (0 to 1) for a negative equalizer preamp; 1 for a boost or bypassed equalizer. */
internal fun musicPreampCutFactor(preampDb: Int, bypassed: Boolean): Float =
    if (bypassed || preampDb >= 0) 1f else 10f.pow(preampDb / 20f).coerceIn(0f, 1f)

internal fun musicCurrentLevelGain(reading: ReplayGainReading?): Float {
    val rg = musicReplayGainLevel(
        reading = reading,
        mode = MusicSettings.replayGainMode.value,
        preampDb = MusicSettings.replayGainPreampDb.value.toFloat(),
    )
    val cut = musicPreampCutFactor(
        preampDb = MusicSettings.equalizerPreampDb.value,
        bypassed = !MusicSettings.equalizerEnabled.value,
    )
    return (rg * cut).coerceIn(0f, 1f)
}

private val replayGainCache = HashMap<String, ReplayGainReading?>()

/** Reads ReplayGain tags for a local/downloaded song, or null when it carries none. */
internal fun readReplayGainForSong(song: Song): ReplayGainReading? {
    val candidates = ArrayList<String>()
    song.localPath?.takeIf { it.isNotBlank() }?.let { candidates += it }
    song.localUri?.takeIf { it.isNotBlank() }?.let { candidates += it }
    runCatching {
        val downloaded = com.nuvio.app.music.MusicDownloads.downloadedSong(song.videoId)
        downloaded?.localPath?.takeIf { it.isNotBlank() }?.let { candidates += it }
        downloaded?.localUri?.takeIf { it.isNotBlank() }?.let { candidates += it }
    }
    for (raw in candidates) {
        val path = pathOf(raw) ?: continue
        val file = File(path)
        if (!file.exists() || file.length() <= 0L) continue
        val key = "${file.path}:${file.length()}:${file.lastModified()}"
        synchronized(replayGainCache) {
            if (replayGainCache.containsKey(key)) return replayGainCache[key]
        }
        val reading = runCatching { parseReplayGain(file) }.getOrNull()
        synchronized(replayGainCache) {
            if (replayGainCache.size > 64) replayGainCache.clear()
            replayGainCache[key] = reading
        }
        if (reading != null) return reading
    }
    return null
}

private fun pathOf(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.startsWith("file://")) {
        val path = trimmed.removePrefix("file://")
        return path.takeIf { it.startsWith("/") }
    }
    return trimmed.takeIf { it.startsWith("/") }
}

private fun parseReplayGain(file: File): ReplayGainReading? {
    val bytes = readHead(file, 3_000_000)
    if (bytes.size < 10) return null
    val values = HashMap<String, String>()
    when {
        asciiAt(bytes, 0, 3) == "ID3" -> parseId3(bytes, values)
        asciiAt(bytes, 0, 4) == "fLaC" -> parseFlac(bytes, values)
        asciiAt(bytes, 0, 4) == "OggS" -> parseOgg(bytes, values)
    }
    if (values.isEmpty()) return null
    fun gain(key: String): Float? = values[key]?.let(::parseReplayGainDb)
    fun peak(key: String): Float? = values[key]?.let(::parseReplayGainPeak)
    val reading = ReplayGainReading(
        trackGainDb = gain("REPLAYGAIN_TRACK_GAIN"),
        trackPeak = peak("REPLAYGAIN_TRACK_PEAK"),
        albumGainDb = gain("REPLAYGAIN_ALBUM_GAIN"),
        albumPeak = peak("REPLAYGAIN_ALBUM_PEAK"),
    )
    return reading.takeIf { it.trackGainDb != null || it.albumGainDb != null }
}

private fun parseReplayGainDb(raw: String): Float? =
    raw.replace("dB", "", ignoreCase = true).trim().toFloatOrNull()?.takeIf { it.isFinite() }

private fun parseReplayGainPeak(raw: String): Float? =
    raw.trim().toFloatOrNull()?.takeIf { it.isFinite() && it > 0f }

private fun readHead(file: File, maxBytes: Int): ByteArray {
    val size = min(file.length(), maxBytes.toLong()).toInt()
    if (size <= 0) return ByteArray(0)
    val out = ByteArray(size)
    var offset = 0
    runCatching {
        file.inputStream().use { input ->
            while (offset < size) {
                val read = input.read(out, offset, size - offset)
                if (read <= 0) break
                offset += read
            }
        }
    }
    return if (offset == size) out else out.copyOf(offset)
}

private fun asciiAt(bytes: ByteArray, at: Int, length: Int): String {
    if (at < 0 || at + length > bytes.size) return ""
    return buildString(length) {
        for (i in 0 until length) append((bytes[at + i].toInt() and 0xFF).toChar())
    }
}

private fun syncsafe(bytes: ByteArray, at: Int): Int =
    ((bytes[at].toInt() and 0x7F) shl 21) or
        ((bytes[at + 1].toInt() and 0x7F) shl 14) or
        ((bytes[at + 2].toInt() and 0x7F) shl 7) or
        (bytes[at + 3].toInt() and 0x7F)

private fun be32(bytes: ByteArray, at: Int): Int =
    ((bytes[at].toInt() and 0xFF) shl 24) or
        ((bytes[at + 1].toInt() and 0xFF) shl 16) or
        ((bytes[at + 2].toInt() and 0xFF) shl 8) or
        (bytes[at + 3].toInt() and 0xFF)

private fun le32(bytes: ByteArray, at: Int): Int =
    (bytes[at].toInt() and 0xFF) or
        ((bytes[at + 1].toInt() and 0xFF) shl 8) or
        ((bytes[at + 2].toInt() and 0xFF) shl 16) or
        ((bytes[at + 3].toInt() and 0xFF) shl 24)

private fun parseId3(bytes: ByteArray, out: MutableMap<String, String>) {
    if (bytes.size < 10) return
    val version = bytes[3].toInt() and 0xFF
    if (version != 3 && version != 4) return
    val flags = bytes[5].toInt() and 0xFF
    val headerEnd = min(bytes.size, 10 + syncsafe(bytes, 6))
    var at = 10
    if (flags and 0x40 != 0 && at + 4 <= headerEnd) {
        val extSize = if (version == 4) syncsafe(bytes, at) else be32(bytes, at)
        at += if (version == 4) extSize else 4 + extSize
    }
    while (at + 10 <= headerEnd) {
        val id = asciiAt(bytes, at, 4)
        if (id.isEmpty() || id[0] == '\u0000') break
        val frameSize = if (version == 4) syncsafe(bytes, at + 4) else be32(bytes, at + 4)
        if (frameSize <= 0 || at + 10 + frameSize > headerEnd) break
        if (id == "TXXX") parseTxxx(bytes, at + 10, frameSize, out)
        at += 10 + frameSize
    }
}

private fun parseTxxx(bytes: ByteArray, start: Int, size: Int, out: MutableMap<String, String>) {
    val end = min(bytes.size, start + size)
    if (start >= end) return
    val encoding = bytes[start].toInt() and 0xFF
    val twoByte = encoding == 1 || encoding == 2
    val descStart = start + 1
    var p = descStart
    var descEnd = end
    while (p < end) {
        if (twoByte) {
            if (p + 1 < end && bytes[p].toInt() == 0 && bytes[p + 1].toInt() == 0) {
                descEnd = p
                p += 2
                break
            }
            p += 2
        } else {
            if (bytes[p].toInt() == 0) {
                descEnd = p
                p += 1
                break
            }
            p++
        }
    }
    if (descEnd <= descStart) return
    val description = decodeId3Text(bytes, descStart, descEnd - descStart, encoding).trim().uppercase()
    if (description.isEmpty()) return
    val value = decodeId3Text(bytes, p, end - p, encoding).trim('\u0000', ' ')
    if (value.isNotEmpty()) out[description] = value
}

private fun decodeId3Text(bytes: ByteArray, offset: Int, length: Int, encoding: Int): String {
    if (length <= 0 || offset < 0 || offset + length > bytes.size) return ""
    val charset = when (encoding) {
        1 -> Charsets.UTF_16LE
        2 -> Charsets.UTF_16BE
        3 -> Charsets.UTF_8
        else -> Charsets.ISO_8859_1
    }
    return musicDecode(bytes, charset, offset, length).trim('\u0000', '\uFEFF', ' ')
}

private fun parseFlac(bytes: ByteArray, out: MutableMap<String, String>) {
    var at = 4
    while (at + 4 <= bytes.size) {
        val header = bytes[at].toInt() and 0xFF
        val last = header and 0x80 != 0
        val type = header and 0x7F
        val length = ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or
            (bytes[at + 3].toInt() and 0xFF)
        at += 4
        if (at + length > bytes.size) break
        if (type == 4) parseVorbisComments(bytes, at, length, out)
        if (last) break
        at += length
    }
}

private fun parseOgg(bytes: ByteArray, out: MutableMap<String, String>) {
    val opus = indexOfMarker(bytes, "OpusTags".encodeToByteArray())
    if (opus >= 0) {
        parseVorbisComments(bytes, opus + 8, bytes.size - opus - 8, out)
        return
    }
    val vorbis = indexOfMarker(
        bytes,
        byteArrayOf(3.toByte(), 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte()),
    )
    if (vorbis >= 0) parseVorbisComments(bytes, vorbis + 11, bytes.size - vorbis - 11, out)
}

private fun indexOfMarker(bytes: ByteArray, marker: ByteArray): Int {
    if (marker.isEmpty() || bytes.size < marker.size) return -1
    val limit = min(bytes.size - marker.size, 512_000)
    outer@ for (i in 0..limit) {
        for (j in marker.indices) {
            if (bytes[i + j] != marker[j]) continue@outer
        }
        return i
    }
    return -1
}

private fun parseVorbisComments(bytes: ByteArray, start: Int, maxLength: Int, out: MutableMap<String, String>) {
    val end = min(bytes.size, start + maxLength)
    var p = start
    if (p + 4 > end) return
    val vendorLength = le32(bytes, p)
    p += 4
    if (vendorLength < 0 || p + vendorLength > end) return
    p += vendorLength
    if (p + 4 > end) return
    val count = le32(bytes, p)
    p += 4
    if (count <= 0) return
    var i = 0
    while (i < count && p + 4 <= end) {
        val length = le32(bytes, p)
        p += 4
        if (length < 0 || p + length > end) break
        val text = musicDecode(bytes, Charsets.UTF_8, p, length)
        p += length
        val eq = text.indexOf('=')
        if (eq > 0) {
            val key = text.substring(0, eq).trim().uppercase()
            val value = text.substring(eq + 1).trim()
            if (key.isNotEmpty() && value.isNotEmpty()) out[key] = value
        }
        i++
    }
}
