package com.nuvio.app.roads

import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.hub.HubHost
import com.nuvio.app.features.watched.WatchedItem
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watched.episodePlaybackId
import com.nuvio.app.features.watched.releasedPlayableEpisodes
import com.nuvio.app.features.watched.toEpisodeWatchedItem
import com.nuvio.app.features.watched.toSeriesWatchedItem
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import com.nuvio.app.hub.artOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal data class RoadPoint(val x: Float, val y: Float)

/** One piece of the road, a cubic curve. */
internal data class RoadSegment(val from: RoadPoint, val c1: RoadPoint, val c2: RoadPoint, val to: RoadPoint)

/** Consecutive stops with the same group name. [offset] is the first one's place on the route. */
internal data class RoadChapter(val title: String, val offset: Int, val stops: List<FranchiseStop>,
    /** Set for the franchise's big one, whose own card opens its stretch of road. */
    val finale: FranchiseFinale? = null
) {
    val cast: List<Pair<FranchiseCharacter, FranchiseStop>> = stops.flatMap { s -> s.node.introduces.map { it to s } }.take(9)
}

internal object Road {
    /** Catmull-Rom through [p] as cubic curves; piece i ends at point i + 1. */
    fun segments(p: List<RoadPoint>): List<RoadSegment> = (0 until p.size - 1).map { i ->
        val a = p[maxOf(0, i - 1)]
        val b = p[i]
        val c = p[i + 1]
        val d = p[minOf(p.size - 1, i + 2)]
        RoadSegment(b, RoadPoint(b.x + (c.x - a.x) / 6, b.y + (c.y - a.y) / 6), RoadPoint(c.x - (d.x - b.x) / 6, c.y - (d.y - b.y) / 6), c)
    }

    fun chapters(stops: List<FranchiseStop>, untitled: String, finale: FranchiseFinale? = null): List<RoadChapter> {
        val out = ArrayList<RoadChapter>()
        var start = 0
        for (i in 1..stops.size) {
            if (i == stops.size || stops[i].node.group != stops[start].node.group || stops[i].node.key == FranchiseFinale.FINALE_KEY) {
                val last = stops[start].node.key == FranchiseFinale.FINALE_KEY
                out += RoadChapter(if (last) stops[start].node.title else stops[start].node.group.ifBlank { untitled }, start, stops.subList(start, i).toList(), finale.takeIf { last })
                start = i
            }
        }
        return out
    }
}

/** What can be done with a stop. */
internal object RoadActions {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun playLater(roads: FranchiseRepository, s: FranchiseStop) { scope.launch { play(roads, s) } }

    /** Opens the title's sources, where it was left off. */
    suspend fun play(roads: FranchiseRepository, s: FranchiseStop) {
        val n = s.node
        // Add-ons go by the IMDb id.
        val id = n.imdb ?: n.tmdb?.let { roads.imdbOf(RoadItem.Stop(null, it, n.tv, n.title, n.year)) } ?: n.contentId
        val video = if (s.season != null && s.episode != null) "$id:${s.season}:${s.episode}" else id
        val at = WatchProgressRepository.progressForVideo(video)?.takeIf { it.isResumable }?.lastPositionMs
        HubHost.play?.invoke(HubHost.Play(n.contentType, id, video, n.title, s.season, s.episode, id.takeIf { it.startsWith("tt") }?.let { artOf(it) }, id.takeIf { it.startsWith("tt") }?.let { artOf(it, "background") }, at))
    }

    /** False when its episodes couldn't be looked up. */
    suspend fun setWatched(s: FranchiseStop, on: Boolean): Boolean {
        val n = s.node
        if (!n.tv) {
            val items = n.ids.map { WatchedItem(id = it, type = "movie", name = n.title, poster = n.imdb?.let { id -> artOf(id) }, releaseInfo = "${n.year}", markedAtEpochMs = 0L) }
            if (on) WatchedRepository.markWatched(items.first()) else WatchedRepository.unmarkWatched(items)
            n.ids.forEach { WatchProgressRepository.clearProgress(it, it) }
            return true
        }
        val meta = try {
            withTimeoutOrNull(20_000) { MetaDetailsRepository.fetch("series", n.contentId) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return false
        val episodes = meta.releasedPlayableEpisodes(CurrentDateProvider.todayIsoDate()).filter { v -> v.season?.let { a -> v.episode?.let { b -> FranchiseProgress.covers(n, a to b) } } == true }
        if (episodes.isEmpty()) return false
        val items = episodes.map { meta.toEpisodeWatchedItem(it) }
        if (on) WatchedRepository.markWatched(items) else {
            // The whole show can no longer count as watched.
            WatchedRepository.unmarkWatched(items + meta.toSeriesWatchedItem())
            WatchedRepository.updateFullyWatchedSeries(id = meta.id, type = meta.type, isFullyWatched = false)
        }
        WatchProgressRepository.clearProgress(videoIds = episodes.map(meta::episodePlaybackId), parentMetaId = meta.id)
        return true
    }
}
