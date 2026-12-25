package com.nuvio.app.features.curio.engine

import com.nuvio.app.features.addons.httpRequestRaw
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Turns a Kitsu anime into its TMDB and IMDb ids with Fribb's anime list.
 *
 * The list is asked for only when a Kitsu title needs it, and at most once a week. Only the three ids Curio uses are
 * kept, one line per title. A failed download keeps the last list. The list has no licence, so it is fetched on the
 * device and never bundled.
 */
internal object CurioAnimeIds {
    internal class Row(val tmdbTv: Int?, val tmdbMovie: Int?, val imdb: String?)

    private val lock = Mutex()
    private var rows: Map<String, Row>? = null
    private var checkedAt = 0L

    suspend fun idsFor(kitsuId: String, kind: TitleKind): KitsuIds? {
        val row = lock.withLock { current() }[kitsuId] ?: return null
        val tmdb = if (kind == TitleKind.Movie) row.tmdbMovie else row.tmdbTv
        return if (tmdb == null && row.imdb == null) null else KitsuIds(tmdb, row.imdb)
    }

    private suspend fun current(): Map<String, Row> = withContext(Dispatchers.Default) {
        if (rows == null) {
            CurioDeviceFolder.file(FILE).read()?.let { text ->
                checkedAt = text.substringBefore('\n').toLongOrNull() ?: 0L
                rows = decode(text.substringAfter('\n', ""))
            }
        }
        val now = curioNowMs()
        if (now - checkedAt >= REFRESH_MS) {
            val fresh = download()
            if (fresh != null) {
                rows = fresh
                checkedAt = now
                runCatching { CurioDeviceFolder.file(FILE).write("$now\n" + encode(fresh)) }
            } else {
                // Not asked again for an hour, so an outage does not mean one large download per title.
                checkedAt = now - REFRESH_MS + RETRY_MS
            }
        }
        rows.orEmpty()
    }

    private suspend fun download(): Map<String, Row>? = try {
        val response = httpRequestRaw(
            method = "GET",
            url = LIST_URL,
            headers = mapOf("Accept" to "application/json"),
            body = "",
            maxResponseBodyBytes = MAX_BYTES,
        )
        if (response.status in 200..299) parse(response.body).takeIf { it.isNotEmpty() } else null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    internal fun parse(json: String): Map<String, Row> {
        val out = HashMap<String, Row>()
        curioJson.decodeFromString<List<Entry>>(json).forEach { entry ->
            val kitsu = (entry.kitsu as? JsonPrimitive)?.intOrNull ?: return@forEach
            val tmdb = entry.tmdb as? JsonObject
            val imdb = when (val ids = entry.imdb) {
                is JsonArray -> ids.firstNotNullOfOrNull { (it as? JsonPrimitive)?.contentOrNull }
                is JsonPrimitive -> ids.contentOrNull
                else -> null
            }?.trim()?.lowercase()?.takeIf { TitleKeys.isImdb(it) }
            val row = Row((tmdb?.get("tv")).firstInt(), (tmdb?.get("movie")).firstInt(), imdb)
            if (row.tmdbTv != null || row.tmdbMovie != null || row.imdb != null) out[kitsu.toString()] = row
        }
        return out
    }

    private fun JsonElement?.firstInt(): Int? = when (this) {
        is JsonPrimitive -> intOrNull
        is JsonArray -> firstNotNullOfOrNull { (it as? JsonPrimitive)?.intOrNull }
        else -> null
    }

    private fun encode(rows: Map<String, Row>): String =
        rows.entries.joinToString("\n") { (kitsu, row) -> "$kitsu,${row.tmdbTv ?: ""},${row.tmdbMovie ?: ""},${row.imdb ?: ""}" }

    private fun decode(text: String): Map<String, Row> = text.lineSequence().mapNotNull { line ->
        val parts = line.split(',')
        if (parts.size != 4) null
        else parts[0] to Row(parts[1].toIntOrNull(), parts[2].toIntOrNull(), parts[3].takeIf { it.isNotEmpty() })
    }.toMap()

    @Serializable
    private class Entry(
        @SerialName("kitsu_id") val kitsu: JsonElement? = null,
        @SerialName("imdb_id") val imdb: JsonElement? = null,
        @SerialName("themoviedb_id") val tmdb: JsonElement? = null,
    )

    private const val LIST_URL = "https://raw.githubusercontent.com/Fribb/anime-lists/master/anime-list-full.json"
    private const val FILE = "kitsu_ids.txt"
    private const val MAX_BYTES = 40 * 1024 * 1024
    private const val REFRESH_MS = 7L * 24 * 60 * 60 * 1000
    private const val RETRY_MS = 60L * 60 * 1000
}
