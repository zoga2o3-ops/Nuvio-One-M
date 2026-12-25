package com.nuvio.app.features.curio.engine

import com.nuvio.app.features.curio.CurioKitsu
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.WatchProgressRepository

/** Looks ids up through the app's TMDB service, which already caches both directions. */
internal object CurioIdLookup : IdLookup {
    override suspend fun kitsuToIds(kitsuId: String, kind: TitleKind): KitsuIds? {
        val listed = CurioAnimeIds.idsFor(kitsuId, kind)
        val tmdb = listed?.tmdb ?: CurioKitsu.tmdbIdFor(kitsuId, movie = kind == TitleKind.Movie)
        return if (tmdb == null && listed?.imdb == null) null else KitsuIds(tmdb, listed?.imdb)
    }

    override suspend fun imdbToTmdb(imdb: String, kind: TitleKind): Int? =
        TmdbService.ensureTmdbId(imdb, mediaType(kind))?.toIntOrNull()

    override suspend fun tmdbToImdb(tmdb: Int, kind: TitleKind): String? =
        TmdbService.tmdbToImdb(tmdb, mediaType(kind))

    private fun mediaType(kind: TitleKind): String = if (kind == TitleKind.Movie) "movie" else "series"
}

/**
 * Everything this profile has watched, one row per title: watch progress from here or from a connected tracker, and
 * what was marked watched.
 */
internal object CurioHistoryReader {
    private class Acc(val kind: TitleKind, val id: String) {
        var progress = 0f
        var episodes = 0
        var last = 0L
    }

    fun read(nowMs: Long): List<RawWatched> {
        WatchProgressRepository.ensureLoaded()
        WatchedRepository.ensureLoaded()
        return historyOf(
            progress = WatchProgressRepository.uiState.value.entries,
            watched = WatchedRepository.uiState.value.items,
            nowMs = nowMs,
        )
    }

    fun historyOf(progress: List<WatchProgressEntry>, watched: List<WatchedItem>, nowMs: Long): List<RawWatched> {
        val rows = LinkedHashMap<String, Acc>()
        fun row(kind: TitleKind, id: String) = rows.getOrPut("${kind.key}:${id.trim().lowercase()}") { Acc(kind, id) }

        val finishedEpisodes = HashMap<String, HashSet<Pair<Int, Int>>>()
        for (p in progress) {
            if (p.parentMetaId.isBlank()) continue
            val kind = if (p.seasonNumber != null) TitleKind.Series else kindOf(p.parentMetaType.ifBlank { p.contentType }) ?: continue
            val acc = row(kind, p.parentMetaId)
            val fraction = p.progressFraction
            acc.progress = maxOf(acc.progress, if (p.isEffectivelyCompleted && fraction < CurioWeights.FINISHED_FRACTION) 1f else fraction)
            acc.last = maxOf(acc.last, p.lastUpdatedEpochMs)
            val s = p.seasonNumber
            val e = p.episodeNumber
            if (s != null && e != null && (fraction >= CurioWeights.FINISHED_FRACTION || p.isEffectivelyCompleted)) {
                finishedEpisodes.getOrPut("${kind.key}:${p.parentMetaId.trim().lowercase()}") { HashSet() }.add(s to e)
            }
        }
        finishedEpisodes.forEach { (key, eps) -> rows[key]?.let { it.episodes = maxOf(it.episodes, eps.size) } }

        // Films marked watched, and the episodes watched of each show, wherever the mark came from.
        val unknownAge = nowMs - CurioWeights.UNKNOWN_WATCH_AGE_DAYS * TasteProfile.DAY_MS
        watched.filter { it.id.isNotBlank() && it.season == null && it.episode == null && kindOf(it.type) == TitleKind.Movie }
            .forEach { item ->
                val acc = row(TitleKind.Movie, item.id)
                acc.progress = 1f
                if (acc.last == 0L) acc.last = unknownAge
            }
        watched.filter { it.id.isNotBlank() && kindOf(it.type) == TitleKind.Series }
            .groupBy { it.id.trim().lowercase() }
            .forEach { (_, marks) ->
                // A mark with no episode is a whole series marked watched.
                val episodes = marks.filter { it.season != null && it.episode != null }.distinctBy { it.season to it.episode }.size
                val acc = row(TitleKind.Series, marks.first().id)
                acc.episodes = maxOf(acc.episodes, episodes)
                acc.progress = 1f
                if (acc.last == 0L) acc.last = unknownAge
            }

        return rows.values.map { RawWatched(it.kind, it.id, it.progress, it.episodes, if (it.last == 0L) unknownAge else it.last) }
    }

    private fun kindOf(type: String): TitleKind? = when (type.trim().lowercase()) {
        "movie" -> TitleKind.Movie
        "series", "tv", "anime" -> TitleKind.Series
        else -> null
    }
}
