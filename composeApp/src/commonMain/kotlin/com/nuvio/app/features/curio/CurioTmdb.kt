package com.nuvio.app.features.curio

import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.buildTmdbUrl
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The artwork Curio looks up for the title in focus, ported from the TV app. Each call returns null when it fails, so a
 * missing answer only means a missing picture, never a crash.
 */
internal object CurioTmdb {
    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun apiKey(): String = TmdbSettingsRepository.effectiveApiKey()

    private suspend inline fun <reified T> get(endpoint: String, query: Map<String, String> = emptyMap()): T? = try {
        val url = buildTmdbUrl(endpoint = endpoint, apiKey = apiKey(), query = query)
        json.decodeFromString<T>(httpGetText(url))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** TMDB's logo for a title, English first, or null when TMDB has none. */
    suspend fun logoUrl(tmdbId: Int, movie: Boolean): String? {
        val images = images(tmdbId, movie) ?: return null
        val logos = images.logos.orEmpty()
        val pick = logos.firstOrNull { it.iso6391 == "en" } ?: logos.firstOrNull()
        return pick?.filePath?.let { "https://image.tmdb.org/t/p/w500$it" }
    }

    /** TMDB's full-width backdrop for a title, English or unlabelled first, or null. */
    suspend fun backdropUrl(tmdbId: Int, movie: Boolean): String? {
        val images = images(tmdbId, movie) ?: return null
        val backdrops = images.backdrops.orEmpty()
        val pick = backdrops.firstOrNull { it.iso6391 == null || it.iso6391 == "en" } ?: backdrops.firstOrNull()
        return pick?.filePath?.let { "https://image.tmdb.org/t/p/w1280$it" }
    }

    private suspend fun images(tmdbId: Int, movie: Boolean): ImageList? {
        val endpoint = if (movie) "movie/$tmdbId/images" else "tv/$tmdbId/images"
        return get<ImageList>(endpoint)
    }

    /** A TMDB title that is not a film is a series for Curio. */
    suspend fun tmdbIdFromTvdb(tvdbId: Int, movie: Boolean): Int? {
        val response = get<FindResponse>(
            "find/$tvdbId",
            mapOf("external_source" to "tvdb_id"),
        ) ?: return null
        return if (movie) response.movieResults.firstOrNull()?.id else response.tvResults.firstOrNull()?.id
    }
}

@Serializable
internal data class ImagePath(
    @SerialName("file_path") val filePath: String? = null,
    @SerialName("iso_639_1") val iso6391: String? = null,
)

@Serializable
internal data class ImageList(
    val logos: List<ImagePath>? = null,
    val backdrops: List<ImagePath>? = null,
)

@Serializable
internal data class FindMatch(val id: Int)

@Serializable
internal data class FindResponse(
    @SerialName("movie_results") val movieResults: List<FindMatch> = emptyList(),
    @SerialName("tv_results") val tvResults: List<FindMatch> = emptyList(),
)
