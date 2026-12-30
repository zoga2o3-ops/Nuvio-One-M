package com.nuvio.app.features.curio.engine

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.buildTmdbUrl
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A title as a discover or recommendations page describes it: enough to score roughly, not to tag moods. */
@Serializable
data class PartialTitle(
    val tmdbId: Int,
    val kind: TitleKind,
    val name: String,
    val year: Int?,
    val genres: List<Int>,
    val voteAverage: Float,
    val voteCount: Int,
    val popularity: Float,
    val language: String?,
    val poster: String?,
    val backdrop: String?,
    val overview: String?,
    val adult: Boolean,
) {
    fun toFacts(): TitleFacts = TitleFacts(
        key = TitleKeys.tmdbKey(kind, tmdbId),
        kind = kind,
        tmdbId = tmdbId,
        name = name,
        year = year,
        genres = Genres.normalize(genres),
        originalLanguage = language,
        voteAverage = voteAverage,
        voteCount = voteCount,
        popularity = popularity,
        poster = poster,
        backdrop = backdrop,
        overview = overview,
        adult = adult,
        partial = true,
    )
}

/** One discover page. Every field is optional; [genres] and [keywords] match any of the ids listed. */
data class DiscoverQuery(
    val genres: List<Int> = emptyList(),
    val allGenres: Boolean = false,
    val keywords: List<Int> = emptyList(),
    val people: List<Int> = emptyList(),
    val language: String? = null,
    val fromDate: String? = null,
    val toDate: String? = null,
    val minVotes: Int? = null,
    val minRating: Float? = null,
    val withoutGenres: List<Int> = emptyList(),
    val sortBy: String = "vote_average.desc",
    val page: Int = 1,
) {
    /** A stable text for caching a page. */
    fun cacheKey(kind: TitleKind): String =
        "d:${kind.key}:g${genres.joinToString(",")}${if (allGenres) "&" else "|"}k${keywords.joinToString(",")}" +
            ":p${people.joinToString(",")}:l$language:f$fromDate:t$toDate:v$minVotes:r$minRating:w${withoutGenres.joinToString(",")}:s$sortBy:n$page"
}

/** What the candidate search needs from TMDB. Faked in tests with recorded responses. */
interface TmdbGateway {
    suspend fun full(kind: TitleKind, tmdbId: Int): TitleFacts?
    suspend fun recommendations(kind: TitleKind, tmdbId: Int): List<PartialTitle>
    suspend fun discover(kind: TitleKind, query: DiscoverQuery): List<PartialTitle>
    suspend fun trending(kind: TitleKind): List<PartialTitle>
    suspend fun keywordId(name: String): Int?
}

/**
 * TMDB over the app's own client. At most four requests at once and about 30 a second, so a build
 * never starves playback or trips TMDB's limits.
 */
internal object CurioTmdbGateway : TmdbGateway {
    private val permits = Semaphore(MAX_PARALLEL)
    private val spacing = Mutex()
    private var lastCallAt = 0L
    private var failures = 0

    private suspend inline fun <reified T> fetch(what: String, endpoint: String, query: Map<String, String?> = emptyMap()): T? = permits.withPermit {
        spacing.withLock {
            val wait = lastCallAt + MIN_GAP_MS - curioNowMs()
            if (wait > 0) delay(wait)
            lastCallAt = curioNowMs()
        }
        try {
            val sent = query.mapNotNull { (name, value) -> value?.takeIf { it.isNotBlank() }?.let { name to it.encodeURLParameter() } }.toMap()
            val url = buildTmdbUrl(endpoint = endpoint, apiKey = TmdbSettingsRepository.effectiveApiKey(), query = sent)
            val response = httpRequestRaw(
                method = "GET",
                url = url,
                headers = mapOf("Accept" to "application/json"),
                body = "",
                maxResponseBodyBytes = MAX_BODY_BYTES,
            )
            if (response.status in 200..299) curioJson.decodeFromString<T>(response.body)
            else null.also { noteFailure("$what: HTTP ${response.status}") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The message can hold the address, and with it the key, so only the kind of error is written down.
            noteFailure("$what: ${e::class.simpleName}")
            null
        }
    }

    private fun noteFailure(text: String) {
        if (failures++ < 8) InAppLogger.warn("CurioTmdb", "TMDB call failed: $text")
    }

    override suspend fun full(kind: TitleKind, tmdbId: Int): TitleFacts? = if (kind == TitleKind.Movie) {
        fetch<CurioTmdbTitle>("full", "movie/$tmdbId", mapOf("append_to_response" to "keywords,credits,release_dates,external_ids"))
    } else {
        fetch<CurioTmdbTitle>("full", "tv/$tmdbId", mapOf("append_to_response" to "keywords,aggregate_credits,content_ratings,external_ids"))
    }?.let { toFacts(kind, it) }

    override suspend fun recommendations(kind: TitleKind, tmdbId: Int): List<PartialTitle> =
        fetch<CurioTmdbPage>("recommendations", "${path(kind)}/$tmdbId/recommendations", mapOf("page" to "1"))
            ?.results.orEmpty().mapNotNull { it.toPartial(kind, fromRecommendations = true) }

    override suspend fun discover(kind: TitleKind, query: DiscoverQuery): List<PartialTitle> {
        val genres = (if (kind == TitleKind.Series) query.genres.map(::tvGenre) else query.genres).distinct()
        val without = (if (kind == TitleKind.Series) query.withoutGenres.map(::tvGenre) else query.withoutGenres).distinct()
        val date = if (kind == TitleKind.Movie) "primary_release_date" else "first_air_date"
        val params = mapOf(
            "page" to query.page.toString(),
            "sort_by" to query.sortBy,
            "vote_count.gte" to query.minVotes?.toString(),
            "with_genres" to genres.joinToString(if (query.allGenres) "," else "|"),
            "$date.gte" to query.fromDate,
            "$date.lte" to query.toDate,
            "vote_average.gte" to query.minRating?.toDouble()?.toString(),
            "with_original_language" to query.language,
            "with_keywords" to query.keywords.joinToString("|"),
            "without_genres" to without.joinToString(","),
            // Discover can only filter films by person.
            "with_people" to if (kind == TitleKind.Movie) query.people.joinToString("|") else null,
        )
        return fetch<CurioTmdbPage>("discover", "discover/${path(kind)}", params)?.results.orEmpty().mapNotNull { it.toPartial(kind) }
    }

    override suspend fun trending(kind: TitleKind): List<PartialTitle> =
        fetch<CurioTmdbPage>("trending", "trending/${path(kind)}/week", mapOf("page" to "1"))
            ?.results.orEmpty().mapNotNull { it.toPartial(kind) }

    override suspend fun keywordId(name: String): Int? {
        val rows = fetch<CurioTmdbKeywords>("keyword", "search/keyword", mapOf("query" to name, "page" to "1"))?.results.orEmpty()
        return (rows.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: rows.firstOrNull())?.id
    }

    private fun path(kind: TitleKind): String = if (kind == TitleKind.Movie) "movie" else "tv"

    private fun tvGenre(id: Int): Int = when (id) {
        Genres.SCIFI, Genres.FANTASY -> 10765
        Genres.ACTION, Genres.ADVENTURE -> 10759
        Genres.WAR -> 10768
        else -> id
    }

    private fun CurioTmdbRow.toPartial(kind: TitleKind, fromRecommendations: Boolean = false): PartialTitle? {
        val name = (if (kind == TitleKind.Movie) title else this.name) ?: originalTitle ?: originalName ?: return null
        return PartialTitle(
            tmdbId = id, kind = kind, name = name,
            year = (releaseDate ?: firstAirDate)?.take(4)?.toIntOrNull(),
            genres = genreIds.orEmpty(), voteAverage = (voteAverage ?: 0.0).toFloat(), voteCount = voteCount ?: 0,
            popularity = if (fromRecommendations) 0f else (popularity ?: 0.0).toFloat(), language = originalLanguage,
            poster = posterPath, backdrop = backdropPath, overview = overview, adult = !fromRecommendations && adult == true,
        )
    }

    private fun toFacts(kind: TitleKind, r: CurioTmdbTitle): TitleFacts {
        val imdb = r.externalIds?.imdbId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val ref = TitleRef(kind, imdb = imdb, tmdb = r.id)
        val kw = (r.keywords?.keywords ?: r.keywords?.results).orEmpty().take(30)
        fun person(id: Int?, name: String?, path: String?) =
            if (id != null && !name.isNullOrBlank()) FactPerson(id, name, Art.person(path)) else null

        val directors: List<FactPerson>
        val writers: List<FactPerson>
        val cast: List<FactPerson>
        if (kind == TitleKind.Movie) {
            val crew = r.credits?.crew.orEmpty()
            directors = crew.filter { it.job == "Director" }.mapNotNull { person(it.id, it.name, it.profilePath) }.take(2)
            writers = crew.filter { it.job == "Screenplay" || it.job == "Writer" }.mapNotNull { person(it.id, it.name, it.profilePath) }.distinctBy { it.id }.take(2)
            cast = r.credits?.cast.orEmpty().mapNotNull { person(it.id, it.name, it.profilePath) }.take(5)
        } else {
            directors = r.createdBy.orEmpty().mapNotNull { person(it.id, it.name, it.profilePath) }.take(2)
            writers = emptyList()
            cast = r.aggregateCredits?.cast.orEmpty().mapNotNull { person(it.id, it.name, it.profilePath) }.take(5)
        }
        val cert = if (kind == TitleKind.Movie) {
            val byCountry = r.releaseDates?.results.orEmpty()
            val us = byCountry.firstOrNull { it.iso31661 == "US" }
            (us ?: byCountry.firstOrNull())?.releaseDates.orEmpty().firstOrNull { !it.certification.isNullOrBlank() }?.certification
        } else {
            val byCountry = r.contentRatings?.results.orEmpty()
            (byCountry.firstOrNull { it.iso31661 == "US" } ?: byCountry.firstOrNull())?.rating?.takeIf { it.isNotBlank() }
        }
        return TitleFacts(
            key = ref.key, kind = kind, tmdbId = r.id, imdbId = imdb,
            name = (if (kind == TitleKind.Movie) r.title else r.name) ?: "",
            year = (r.releaseDate ?: r.firstAirDate)?.take(4)?.toIntOrNull(),
            genres = Genres.normalize(r.genres.orEmpty().map { it.id }),
            keywordIds = kw.map { it.id }, keywordNames = kw.map { it.name.orEmpty().lowercase() },
            directors = directors, writers = writers, cast = cast,
            originalLanguage = r.originalLanguage,
            countries = (r.productionCountries.orEmpty().mapNotNull { it.iso31661 } + r.originCountry.orEmpty()).distinct(),
            runtimeMinutes = if (kind == TitleKind.Movie) r.runtime else r.episodeRunTime?.firstOrNull(),
            voteAverage = (r.voteAverage ?: 0.0).toFloat(), voteCount = r.voteCount ?: 0,
            popularity = (r.popularity ?: 0.0).toFloat(),
            certification = cert, collectionId = r.belongsToCollection?.id,
            poster = r.posterPath, backdrop = r.backdropPath, overview = r.overview,
            adult = r.adult ?: false, partial = false,
        )
    }

    private const val MAX_PARALLEL = 4
    private const val MIN_GAP_MS = 33L
    /** A long-running series lists every actor it ever had, which can pass a megabyte. */
    private const val MAX_BODY_BYTES = 12 * 1024 * 1024
}

@Serializable
private class CurioTmdbPage(val results: List<CurioTmdbRow>? = null)

/** One row of a discover, trending or recommendations page. */
@Serializable
private class CurioTmdbRow(
    val id: Int,
    val title: String? = null,
    val name: String? = null,
    @SerialName("original_title") val originalTitle: String? = null,
    @SerialName("original_name") val originalName: String? = null,
    val overview: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("vote_average") val voteAverage: Double? = null,
    @SerialName("vote_count") val voteCount: Int? = null,
    val popularity: Double? = null,
    @SerialName("genre_ids") val genreIds: List<Int>? = null,
    @SerialName("original_language") val originalLanguage: String? = null,
    val adult: Boolean? = null,
)

/** Everything TMDB says about one title. */
@Serializable
private class CurioTmdbTitle(
    val id: Int,
    val title: String? = null,
    val name: String? = null,
    @SerialName("original_language") val originalLanguage: String? = null,
    val overview: String? = null,
    val genres: List<CurioTmdbNamed>? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    val runtime: Int? = null,
    @SerialName("episode_run_time") val episodeRunTime: List<Int>? = null,
    @SerialName("vote_average") val voteAverage: Double? = null,
    @SerialName("vote_count") val voteCount: Int? = null,
    val popularity: Double? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
    val adult: Boolean? = null,
    @SerialName("belongs_to_collection") val belongsToCollection: CurioTmdbNamed? = null,
    @SerialName("production_countries") val productionCountries: List<CurioTmdbCountry>? = null,
    @SerialName("origin_country") val originCountry: List<String>? = null,
    @SerialName("created_by") val createdBy: List<CurioTmdbPerson>? = null,
    val keywords: CurioTmdbKeywords? = null,
    val credits: CurioTmdbCredits? = null,
    @SerialName("aggregate_credits") val aggregateCredits: CurioTmdbCredits? = null,
    @SerialName("release_dates") val releaseDates: CurioTmdbReleases? = null,
    @SerialName("content_ratings") val contentRatings: CurioTmdbContentRatings? = null,
    @SerialName("external_ids") val externalIds: CurioTmdbExternalIds? = null,
)

@Serializable
private class CurioTmdbNamed(val id: Int, val name: String? = null)

/** TMDB names the list `keywords` for a film, and `results` for a series and for a search. */
@Serializable
private class CurioTmdbKeywords(val keywords: List<CurioTmdbNamed>? = null, val results: List<CurioTmdbNamed>? = null)

@Serializable
private class CurioTmdbCountry(@SerialName("iso_3166_1") val iso31661: String? = null)

@Serializable
private class CurioTmdbPerson(
    val id: Int? = null,
    val name: String? = null,
    val job: String? = null,
    @SerialName("profile_path") val profilePath: String? = null,
)

@Serializable
private class CurioTmdbCredits(val cast: List<CurioTmdbPerson>? = null, val crew: List<CurioTmdbPerson>? = null)

@Serializable
private class CurioTmdbReleases(val results: List<CurioTmdbCountryReleases>? = null)

@Serializable
private class CurioTmdbCountryReleases(
    @SerialName("iso_3166_1") val iso31661: String? = null,
    @SerialName("release_dates") val releaseDates: List<CurioTmdbRelease>? = null,
)

@Serializable
private class CurioTmdbRelease(val certification: String? = null)

@Serializable
private class CurioTmdbContentRatings(val results: List<CurioTmdbContentRating>? = null)

@Serializable
private class CurioTmdbContentRating(@SerialName("iso_3166_1") val iso31661: String? = null, val rating: String? = null)

@Serializable
private class CurioTmdbExternalIds(@SerialName("imdb_id") val imdbId: String? = null)
