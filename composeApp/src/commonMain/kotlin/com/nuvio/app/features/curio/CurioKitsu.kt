package com.nuvio.app.features.curio

import com.nuvio.app.features.addons.httpGetText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Finds the TMDB title behind a Kitsu anime. */
internal object CurioKitsu {
    private val json = Json { ignoreUnknownKeys = true }
    private val found = HashMap<String, String>()

    /** The TMDB id for a Kitsu title, through Kitsu's TheTVDB mapping. Null when there is none. */
    suspend fun tmdbIdFor(kitsuId: String, movie: Boolean): Int? {
        val key = "$kitsuId:${if (movie) "movie" else "series"}"
        found[key]?.let { return it.toIntOrNull() }
        val mappings = try {
            withTimeoutOrNull(LOAD_TIMEOUT_MS) {
                json.decodeFromString<KitsuMappings>(httpGetText("https://kitsu.io/api/edge/anime/$kitsuId/mappings"))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return null
        // Kitsu writes a season as "305074/2" (series id, then season number), so only the id before the slash is the series.
        val tvdb = mappings.data.firstNotNullOfOrNull { mapping ->
            mapping.attributes.takeIf { it.externalSite == "thetvdb" }?.externalId
        }?.substringBefore('/')?.toIntOrNull() ?: return null
        val tmdb = CurioTmdb.tmdbIdFromTvdb(tvdb, movie) ?: return null
        found[key] = tmdb.toString()
        return tmdb
    }

    private const val LOAD_TIMEOUT_MS = 20_000L
}

@Serializable
internal data class KitsuMappingAttributes(
    @SerialName("externalSite") val externalSite: String? = null,
    @SerialName("externalId") val externalId: String? = null,
)

@Serializable
internal data class KitsuMapping(val attributes: KitsuMappingAttributes = KitsuMappingAttributes())

@Serializable
internal data class KitsuMappings(val data: List<KitsuMapping> = emptyList())
