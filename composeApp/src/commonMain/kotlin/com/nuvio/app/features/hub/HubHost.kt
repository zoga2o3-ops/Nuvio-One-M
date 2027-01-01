package com.nuvio.app.features.hub

import androidx.compose.runtime.Composable

/**
 * Community, Road Maps and Channel Builder live in Android-only code. The Android app sets [page]
 * and [homeRow] at start-up; the app shell, which owns navigation, sets the rest.
 */
object HubHost {
    /** Draws the page called [name] for [arg]. */
    var page: (@Composable (name: String, arg: String, onBack: () -> Unit) -> Unit)? = null

    /** The Franchise Road Maps row on Home. */
    var homeRow: (@Composable () -> Unit)? = null

    /** Whether that row is switched on, and the switch for it in Add-ons. */
    var roadMapsOn: (() -> kotlinx.coroutines.flow.Flow<Boolean>)? = null
    var setRoadMapsOn: ((Boolean) -> Unit)? = null

    var open: ((page: String, arg: String) -> Unit)? = null

    var openTitle: ((type: String, id: String, name: String, season: Int?, episode: Int?) -> Unit)? = null

    /** Finds a source for a title and plays it, from [Play.resumeMs] when it was left off. */
    var play: ((Play) -> Unit)? = null

    data class Play(
        val type: String, val id: String, val videoId: String, val name: String, val season: Int?, val episode: Int?,
        val poster: String?, val background: String?, val resumeMs: Long?,
    )

    /** The Nuvio account page, for signing in before sharing. */
    var openAccount: (() -> Unit)? = null
}

/** The names of the pages [HubHost.page] draws. */
object HubPages {
    const val CHANNELS = "channels"
    /** arg: a draft's id (see HubDrafts). */
    const val STUDIO = "studio"
    /** arg: "maps", "mine", an IMDb id to look for, or blank. */
    const val COMMUNITY = "community"
    const val SHARED_CHANNEL = "shared"
    const val ROADS = "roads"
    /** arg: a road map's id. */
    const val ROAD = "road"
    /** arg: a draft's id, or blank for a new one. */
    const val ROAD_BUILDER = "road_builder"
}
