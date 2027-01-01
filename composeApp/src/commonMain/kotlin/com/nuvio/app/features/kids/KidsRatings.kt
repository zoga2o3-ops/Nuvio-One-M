package com.nuvio.app.features.kids

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.drive.createDriveKeyValueStore
import com.nuvio.app.features.addons.httpRequestRaw
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.buildTmdbUrl
import io.ktor.util.date.GMTDate
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A title's rating on the US scale, whatever country it was found for. */
object KidsScale {
    private val GB_MOVIE = mapOf("U" to "G", "PG" to "PG", "12" to "PG-13", "12A" to "PG-13", "15" to "R", "18" to "NC-17", "R18" to "NC-17")
    private val GB_SHOW = mapOf("U" to "TV-G", "PG" to "TV-PG", "12" to "TV-14", "12A" to "TV-14", "15" to "TV-MA", "18" to "TV-MA")
    private val DE_MOVIE = mapOf("0" to "G", "6" to "PG", "12" to "PG-13", "16" to "R", "18" to "NC-17")
    private val DE_SHOW = mapOf("0" to "TV-G", "6" to "TV-PG", "12" to "TV-14", "16" to "TV-MA", "18" to "TV-MA")

    fun known(rating: String?): String? = rating?.trim()?.uppercase()?.takeIf { it in KidsAges.MOVIES || it in KidsAges.SHOWS }

    /** [byCountry]: every rating found, by country code. The US first; then the strictest of the UK's and Germany's. */
    fun of(byCountry: Map<String, List<String>>, tv: Boolean): String? {
        KidsAges.highest(byCountry["US"].orEmpty().mapNotNull(::known))?.let { return it }
        fun from(country: String, table: Map<String, String>) = byCountry[country].orEmpty().mapNotNull { table[it.trim().uppercase()] }
        return KidsAges.highest(from("GB", if (tv) GB_SHOW else GB_MOVIE) + from("DE", if (tv) DE_SHOW else DE_MOVIE))
    }
}

/** Looks up what a title is rated, and keeps the answers. */
object KidsRatings {
    /** [rating] null: it has none, or ([failed]) it couldn't be looked up. */
    data class Found(val rating: String?, val failed: Boolean, val ids: Set<String>)

    private const val DAY = 86_400_000L
    private val SHOWS = setOf("series", "tv", "show", "tvshow", "anime")

    private val store by lazy { createDriveKeyValueStore("kids_ratings") }
    private val slots = Semaphore(12)
    private val lock = SynchronizedObject()
    private val known = HashMap<String, Found>()

    /** Asks TMDB for every country's rating of one title. Null: no answer. */
    internal var lookUp: suspend (number: Int, tv: Boolean) -> Map<String, List<String>>? = ::ask
    internal var numberOf: suspend (id: String, tv: Boolean, imdb: String?) -> Int? = { id, tv, imdb ->
        TmdbService.ensureTmdbId(id, if (tv) "tv" else "movie", imdb)?.toIntOrNull()
    }

    suspend fun find(id: String, type: String, hint: String? = null, imdb: String? = null): Found {
        val base = baseOf(id)
        val key = "$type|$base"
        synchronized(lock) { known[key] }?.let { return it }
        val ids = LinkedHashSet(aliases(id, type))
        imdb?.takeIf { it.startsWith("tt") }?.let { ids += it.substringBefore(':') }
        val tv = type.lowercase() in SHOWS
        // Channels, events and the like are never rated.
        if (!tv && type.lowercase() != "movie") return Found(KidsScale.known(hint), false, ids)
        KidsScale.known(hint)?.let { return Found(it, false, ids) }
        saved(key)?.let { s -> return Found(s.first, false, ids + s.second).also { keep(key, it) } }
        return try {
            slots.withPermit {
                val number = numberOf(base.removePrefix("tmdb:tv:").removePrefix("tmdb:movie:"), tv, imdb)
                    ?: return@withPermit Found(null, !base.startsWith("kitsu"), ids)
                ids += tmdbKey(number, tv)
                val answer = lookUp(number, tv) ?: return@withPermit Found(null, true, ids)
                Found(KidsScale.of(answer, tv), false, ids).also {
                    keep(key, it)
                    store.putString(key, listOf(it.rating.orEmpty(), GMTDate().timestamp / DAY, tmdbKey(number, tv)).joinToString("|"))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Found(null, true, ids)
        }
    }

    private fun keep(key: String, found: Found) = synchronized(lock) { known[key] = found }

    private fun saved(key: String): Pair<String?, String>? {
        val p = store.getString(key)?.split('|') ?: return null
        val age = GMTDate().timestamp / DAY - (p.getOrNull(1)?.toLongOrNull() ?: return null)
        // One without a rating may get one soon; a rating hardly ever changes.
        if (age !in 0..(if (p[0].isEmpty()) 7L else 180L)) return null
        return p[0].ifEmpty { null } to p.getOrNull(2).orEmpty()
    }

    private suspend fun ask(number: Int, tv: Boolean): Map<String, List<String>>? {
        val url = buildTmdbUrl(if (tv) "tv/$number/content_ratings" else "movie/$number/release_dates", TmdbSettingsRepository.effectiveApiKey())
        val answer = httpRequestRaw("GET", url, emptyMap(), "")
        if (answer.status == 404) return emptyMap()
        return if (answer.status in 200..299) byCountry(answer.body, tv) else null
    }

    internal fun byCountry(body: String, tv: Boolean): Map<String, List<String>> {
        fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val results = ((Json.parseToJsonElement(body) as? JsonObject)?.get("results") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        return results.groupBy({ it.text("iso_3166_1").uppercase() }) { r ->
            if (tv) listOf(r.text("rating"))
            else (r["release_dates"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().map { it.text("certification") }
        }.mapValues { it.value.flatten() }
    }

    suspend fun allows(id: String, type: String, hint: String? = null, imdb: String? = null): Boolean {
        val rules = KidsProfiles.now
        if (!rules.on || KidsProfiles.picked(aliases(id, type) + setOfNotNull(imdb))) return true
        val f = find(id, type, hint, imdb)
        return KidsProfiles.picked(f.ids) || (!f.failed && rules.allowsRating(f.rating))
    }

    /** What of [list] may be shown now. The list itself when no kids profile is in use. */
    suspend fun <T> keep(list: List<T>, allows: suspend (T) -> Boolean): List<T> {
        if (!KidsProfiles.on || list.isEmpty()) return list
        val ok = coroutineScope { list.map { async { allows(it) } }.awaitAll() }
        return if (ok.all { it }) list else list.filterIndexed { i, _ -> ok[i] }
    }

    suspend fun titles(list: List<MetaPreview>): List<MetaPreview> = keep(list) { allows(it.id, it.type, it.ageRating) }

    /** Rows with only what may be shown; one with nothing left is dropped. */
    suspend fun rows(list: List<HomeCatalogSection>): List<HomeCatalogSection> =
        list.map { s -> titles(s.items).let { if (it === s.items) s else s.copy(items = it) } }.filter { it.items.isNotEmpty() || !KidsProfiles.on }

    private const val HERO = 8
    private val KIDS_GENRES = setOf("animation", "family", "kids", "children")

    /** The turning titles at the top: made for children first, and filled up from the [rows] when most of them were left out. */
    fun hero(allowed: List<MetaPreview>, rows: List<HomeCatalogSection>): List<MetaPreview> =
        (allowed + rows.flatMap { it.items }.filter { !it.banner.isNullOrBlank() })
            .distinctBy { it.id }.sortedByDescending { t -> t.genres.any { it.lowercase() in KIDS_GENRES } }.take(HERO)

    /** Every way a title is known that its id already tells. */
    fun aliases(id: String, type: String): Set<String> {
        val base = baseOf(id)
        val number = base.takeIf { it.startsWith("tmdb:") }?.removePrefix("tmdb:")?.toIntOrNull()
        return setOfNotNull(base, number?.let { tmdbKey(it, type.lowercase() in SHOWS) })
    }

    fun tmdbKey(id: Int, tv: Boolean): String = if (tv) "tmdb:tv:$id" else "tmdb:movie:$id"

    /** The title an id belongs to: "tt123:1:4" is an episode of "tt123". */
    fun baseOf(id: String): String {
        val s = id.trim()
        if (s.startsWith("tt")) return s.substringBefore(':')
        val p = s.split(':')
        return if (p.size > 2 && p[0].all { it.isLetter() } && p[1].all { it.isDigit() }) "${p[0]}:${p[1]}" else s
    }

    internal fun forgetForTests() {
        synchronized(lock) { known.clear() }
        lookUp = ::ask
    }
}

/**
 * [value] as it may be shown in the profile in use: untouched outside a kids profile. In one, [hidden] stands in until
 * [limit] has looked up what is allowed, so nothing shows before it is known to be.
 */
@Composable
fun <T> kidsLimited(value: T, hidden: T, limit: suspend (T) -> T): T {
    val rules by KidsProfiles.active.collectAsStateWithLifecycle()
    val once by KidsProfiles.once.collectAsStateWithLifecycle()
    var shown by remember(rules, once) { mutableStateOf(hidden) }
    if (!rules.on) return value
    LaunchedEffect(value, rules, once) { shown = limit(value) }
    return shown
}
