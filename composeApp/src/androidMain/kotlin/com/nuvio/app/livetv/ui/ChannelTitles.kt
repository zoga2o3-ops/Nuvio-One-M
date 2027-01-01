package com.nuvio.app.livetv.ui

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.livetv.data.SeriesChannels
import com.nuvio.app.livetv.data.SeriesEpisode
import com.nuvio.app.livetv.data.SeriesSchedule

/** One season offered in the picker: its number and the playout items it would add. */
data class ChannelSeasonOption(val season: Int, val episodes: List<SeriesEpisode>)

/** The parent id a title is stored under in custom channels (its IMDb id when it has one). */
fun customParentId(meta: MetaDetails): String = SeriesChannels.canonicalId(meta.id, meta.imdbId)

/** Season options for a show, from its watchable episodes (specials excluded, as channels do). */
fun metaSeasonOptions(meta: MetaDetails): List<ChannelSeasonOption> {
    val parentId = customParentId(meta)
    return meta.videos.filter { it.available && it.id.isNotBlank() }
        .groupBy { it.season ?: 0 }
        .entries.sortedBy { it.key }
        .map { (season, videos) ->
            ChannelSeasonOption(
                season = season,
                episodes = videos.map { video ->
                    SeriesEpisode(
                        videoId = video.id,
                        season = video.season,
                        episode = video.episode,
                        title = video.title,
                        durationMs = SeriesSchedule.durationMsOrDefault(video.runtime, meta.runtime),
                        parentType = "series",
                        parentId = parentId,
                        parentTitle = meta.name
                    )
                }
            )
        }
}

/** The single playout item for a film, or null when this meta is not a film. */
fun metaMovieEntry(meta: MetaDetails): SeriesEpisode? {
    if (!meta.type.equals("movie", ignoreCase = true)) return null
    return SeriesEpisode(
        videoId = meta.id,
        season = null,
        episode = null,
        title = meta.name,
        durationMs = SeriesSchedule.durationMsOrDefault(null, meta.runtime, fallbackMinutes = 115),
        parentType = "movie",
        parentId = customParentId(meta),
        parentTitle = meta.name
    )
}
