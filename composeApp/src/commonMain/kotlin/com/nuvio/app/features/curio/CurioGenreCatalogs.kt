package com.nuvio.app.features.curio

import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.catalog.fetchCatalogPage
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.PosterShape
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

/**
 * Titles for the Documentary and Anime chips, ported from the TV app (core/curio/CurioGenreCatalogs.kt). Home's
 * catalogs seldom hold documentaries or anime, so this asks each installed addon that offers the genre for its first
 * page, and asks Kitsu for anime. Each answer is kept for a while so the chip is quick the second time.
 */
internal object CurioGenreCatalogs {
    private val cache = HashMap<CurioFilter, Pair<Long, List<MetaPreview>>>()

    /** The titles for [filter], from every installed addon that offers its genre, plus Kitsu for anime. */
    suspend fun fetch(filter: CurioFilter): List<MetaPreview> {
        val now = currentMillis()
        cache[filter]?.let { (at, items) -> if (now - at < CACHE_MS) return items }

        val addons = AddonRepository.uiState.value.addons
        val sources = addons
            .filter { it.enabled && it.manifest != null }
            .flatMap { addon -> sourcesFor(addon.manifestUrl, addon.manifest!!.catalogs, filter) }
            .take(MAX_SOURCES)

        val addonItems = coroutineScope {
            sources.map { source -> async { load(source, filter) } }.awaitAll().flatten()
        }
        // Anime is also asked of Kitsu, which needs no addon, so anime still shows when no installed addon has it.
        val kitsuItems = if (filter == CurioFilter.Anime) kitsuAnime() else emptyList()
        val items = (addonItems + kitsuItems)
            .distinctBy { it.id }
            .let { if (filter == CurioFilter.Anime) collapseSeasons(it) else it }
        // An empty answer is not kept, so a catalogue that failed once is asked again next time.
        if (items.isNotEmpty()) cache[filter] = now to items
        return items
    }

    private fun sourcesFor(manifestUrl: String, catalogs: List<AddonCatalog>, filter: CurioFilter): List<Source> =
        catalogs
            // Anime catalogues are often typed "anime"; they are kept, and their titles are shelved as series.
            .filter { it.type == "movie" || it.type == "series" || it.type.equals("anime", ignoreCase = true) }
            .filterNot { catalog -> catalog.extra.any { it.name == "search" && it.isRequired } }
            .mapNotNull { catalog ->
                when {
                    filter == CurioFilter.Anime && catalog.type.equals("anime", ignoreCase = true) ->
                        Source(manifestUrl, catalog, genre = null)
                    else -> genreOptionFor(catalog, genreFor(filter))?.let { Source(manifestUrl, catalog, genre = it) }
                }
            }

    private suspend fun load(source: Source, filter: CurioFilter): List<MetaPreview> {
        val page = try {
            withTimeoutOrNull(LOAD_TIMEOUT_MS) {
                fetchCatalogPage(
                    manifestUrl = source.manifestUrl,
                    type = source.catalog.type,
                    catalogId = source.catalog.id,
                    genre = source.genre,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        val tag = genreFor(filter)
        return page.items.map { it.withGenre(tag).asShelfType() }
    }

    /** [genre] is the value to ask for, or null when the whole catalogue is the genre (an anime catalogue). */
    private data class Source(val manifestUrl: String, val catalog: AddonCatalog, val genre: String?)

    /** The genre name a chip asks addons for. */
    private fun genreFor(filter: CurioFilter): String = when (filter) {
        CurioFilter.Documentary -> "Documentary"
        CurioFilter.Anime -> "Anime"
    }

    /** The value for the genre extra, or null when the catalogue has no such genre. */
    private fun genreOptionFor(catalog: AddonCatalog, wanted: String): String? {
        val extra = catalog.extra.firstOrNull { it.name.equals("genre", ignoreCase = true) } ?: return null
        if (extra.options.isEmpty()) return wanted
        return extra.options.firstOrNull { it.equals(wanted, ignoreCase = true) }
    }

    /** Kitsu's most-tracked anime, overall and within each mood's categories, as one list. */
    private suspend fun kitsuAnime(): List<MetaPreview> {
        val gate = Semaphore(KITSU_PARALLEL)
        val pages = coroutineScope {
            (listOf<String?>(null) + KITSU_MOOD_CATEGORIES.keys).map { category ->
                async { gate.withPermit { CurioKitsu.popular(category) } }
            }.awaitAll()
        }
        return pages.flatten()
    }

    private fun MetaPreview.withGenre(genre: String): MetaPreview =
        if (genres.any { it.equals(genre, ignoreCase = true) }) this else copy(genres = genres + genre)

    /** Curio shelves only movies and series, so a title of another type is shelved as a series. */
    private fun MetaPreview.asShelfType(): MetaPreview =
        if (type == "movie" || type == "series") this else copy(type = "series")

    private const val CACHE_MS = 30 * 60 * 1000L
    private const val LOAD_TIMEOUT_MS = 20_000L
    /** A cap on how many addon catalogs one chip asks, so a long addon list cannot stall the page. */
    private const val MAX_SOURCES = 8
    private const val KITSU_PARALLEL = 3

    /** Kitsu's category slug for each genre a mood reads, mapped to the genre name Curio writes. */
    internal val KITSU_MOOD_CATEGORIES: Map<String, String> = linkedMapOf(
        "action" to "action",
        "adventure" to "adventure",
        "comedy" to "comedy",
        "drama" to "drama",
        "fantasy" to "fantasy",
        "horror" to "horror",
        "mystery" to "mystery",
        "romance" to "romance",
        "science-fiction" to "science fiction",
        "slice-of-life" to "slice of life",
        "sports" to "sports",
        "supernatural" to "supernatural",
        "thriller" to "thriller",
    )
}

/** Kitsu: anime lists, and the TMDB id a Kitsu title maps to (for its trailer, backdrop and logo). */
internal object CurioKitsu {
    private val json = Json { ignoreUnknownKeys = true }
    private val found = HashMap<String, String>()

    /** One Kitsu list as Curio titles. [category] is a Kitsu category slug, or null for the overall list. */
    suspend fun popular(category: String?): List<MetaPreview> {
        val url = buildString {
            append("https://kitsu.io/api/edge/anime?page[limit]=20&sort=-userCount")
            if (category != null) append("&filter[categories]=$category")
        }
        val list = try {
            withTimeoutOrNull(LOAD_TIMEOUT_MS) { json.decodeFromString<KitsuList>(httpGetText(url)) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        val categoryNames = list.included.associate { it.id to it.attributes.title.orEmpty().trim().lowercase() }
        val rowGenre = category?.let { CurioGenreCatalogs.KITSU_MOOD_CATEGORIES[it] }
        return list.data.mapNotNull { dto ->
            val fromKitsu = dto.relationships?.categories?.data.orEmpty()
                .mapNotNull { categoryNames[it.id]?.takeIf(String::isNotBlank) }
            dto.toPreview(categories = fromKitsu + listOfNotNull(rowGenre))
        }
    }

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

    private fun KitsuAnimeDto.toPreview(categories: List<String>): MetaPreview? {
        if (attributes.nsfw == true) return null
        val title = attributes.canonicalTitle?.takeIf { it.isNotBlank() } ?: return null
        return MetaPreview(
            id = "kitsu:$id",
            type = if (attributes.subtype.equals("movie", ignoreCase = true)) "movie" else "series",
            name = title,
            poster = attributes.posterImage?.let { it.large ?: it.medium },
            posterShape = PosterShape.Poster,
            banner = attributes.coverImage?.let { it.large ?: it.medium },
            description = attributes.synopsis?.takeIf { it.isNotBlank() },
            releaseInfo = attributes.startDate?.take(4),
            // Kitsu's score is out of 100; Curio uses out of ten.
            imdbRating = attributes.averageRating?.toDoubleOrNull()?.div(10.0)?.let { (it * 10).roundToInt() / 10.0 }?.toString(),
            genres = (listOf("Anime") + categories).distinctBy { it.lowercase() },
        )
    }
}

@Serializable
internal data class KitsuImage(val large: String? = null, val medium: String? = null)

@Serializable
internal data class KitsuAnimeAttributes(
    val canonicalTitle: String? = null,
    val subtype: String? = null,
    val nsfw: Boolean? = null,
    val posterImage: KitsuImage? = null,
    val coverImage: KitsuImage? = null,
    val synopsis: String? = null,
    val averageRating: String? = null,
    val startDate: String? = null,
)

@Serializable
internal data class KitsuRef(val id: String)

@Serializable
internal data class KitsuCategoryRelation(val data: List<KitsuRef>? = null)

@Serializable
internal data class KitsuRelationships(val categories: KitsuCategoryRelation? = null)

@Serializable
internal data class KitsuAnimeDto(
    val id: String,
    val attributes: KitsuAnimeAttributes = KitsuAnimeAttributes(),
    val relationships: KitsuRelationships? = null,
)

@Serializable
internal data class KitsuCategoryAttributes(val title: String? = null)

@Serializable
internal data class KitsuIncluded(val id: String, val attributes: KitsuCategoryAttributes = KitsuCategoryAttributes())

@Serializable
internal data class KitsuList(
    val data: List<KitsuAnimeDto> = emptyList(),
    val included: List<KitsuIncluded> = emptyList(),
)

@Serializable
internal data class KitsuMappingAttributes(
    @SerialName("externalSite") val externalSite: String? = null,
    @SerialName("externalId") val externalId: String? = null,
)

@Serializable
internal data class KitsuMapping(val attributes: KitsuMappingAttributes = KitsuMappingAttributes())

@Serializable
internal data class KitsuMappings(val data: List<KitsuMapping> = emptyList())

private val SeasonWording = Regex("""[:\s]+(?:the\s+)?(?:final\s+season|\d+(?:st|nd|rd|th)\s+season|season\s+\d+|season\s+(?:two|three|four|five)|part\s+\d+).*$""")
private val RomanSequel = Regex("""\s+(?:ii|iii|iv|v)$""")

/** The name a show's seasons share, so "Boku no Hero Academia 2" and "Boku no Hero Academia" get the same key. */
internal fun seasonFamilyKey(title: String): String {
    val lower = title.lowercase().replace(SeasonWording, "").replace(RomanSequel, "")
    val words = lower.replace(Regex("[^a-z0-9]+"), " ").trim().replace(Regex("\\s+\\d+$"), "").trim()
    return words.ifBlank { title.lowercase() }
}

/** One title per show: the first season kept, with the genres of its later seasons added. */
internal fun collapseSeasons(items: List<MetaPreview>): List<MetaPreview> {
    val kept = LinkedHashMap<String, MetaPreview>()
    items.forEach { item ->
        val key = seasonFamilyKey(item.name)
        val first = kept[key]
        kept[key] = if (first == null) item else first.copy(genres = (first.genres + item.genres).distinctBy { it.lowercase() })
    }
    return kept.values.toList()
}

/** The current time in milliseconds, for cache timestamps. */
private fun currentMillis(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()

