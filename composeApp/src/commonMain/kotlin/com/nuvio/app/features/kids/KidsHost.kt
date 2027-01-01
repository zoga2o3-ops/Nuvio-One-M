package com.nuvio.app.features.kids

import kotlinx.coroutines.flow.Flow

/** A Live TV channel a parent can pick. */
data class KidsChannel(val key: String, val name: String, val group: String, val logo: String?)

/** A title of a road map, by the ids it is known by. */
data class KidsRoadTitle(val tmdb: Int?, val imdb: String?, val tv: Boolean) {
    val ids: Set<String> get() = setOfNotNull(imdb, tmdb?.let { KidsRatings.tmdbKey(it, tv) })
}

data class KidsRoadChoice(val id: String, val name: String, val image: String?, val titles: List<KidsRoadTitle>)

/** Live TV, OneTube and the road maps live in Android-only code, which fills these in at start-up. */
object KidsHost {
    /** Every channel, whatever the profile in use may watch. */
    var channels: (() -> Flow<List<KidsChannel>>)? = null
    var followedTube: (suspend () -> List<KidsTubeChannel>)? = null
    /** Throws when the search didn't work. */
    var searchTube: (suspend (String) -> List<KidsTubeChannel>)? = null
    /** Null until they are read. */
    var roads: (() -> Flow<List<KidsRoadChoice>?>)? = null
    /** Copies road maps that only one profile has to another. */
    var giveRoads: (suspend (ids: Set<String>, from: Int, to: Int) -> Unit)? = null
}
