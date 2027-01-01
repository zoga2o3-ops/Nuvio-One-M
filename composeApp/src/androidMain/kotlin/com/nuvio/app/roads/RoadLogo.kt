package com.nuvio.app.roads

import androidx.compose.runtime.mutableStateMapOf

/**
 * The logo a road map somebody made wears in place of its name. Only a choice is kept, never a picture:
 * null follows the first title, an IMDb id is that title's logo, "p:mcu" is one that comes with the app,
 * and [NAME] shows the name instead.
 */
internal object RoadLogo {
    const val NAME = ""
    private const val PACK = "p:"
    /** Automatic looks no further than this for a title that has a logo. */
    private const val TRIED = 12
    private val valid = Regex("tt\\d{7,10}")

    /** Logos the service said it doesn't have. One that only couldn't be loaded isn't here. */
    private val gone = mutableStateMapOf<String, Boolean>()

    fun parse(s: String?): String? = s?.takeIf { it == NAME || valid.matches(it) || it.startsWith(PACK) && it.drop(PACK.length) in FranchiseRepository.ownLogos }

    /** The logo of one of the app's road maps, as a choice. */
    fun ofPack(id: String): String? = if (id in FranchiseRepository.ownLogos) PACK + id else FranchiseRepository.titleLogos[id]

    fun packId(logo: String?): String = logo?.takeIf { it.startsWith(PACK) }?.drop(PACK.length).orEmpty()

    fun url(logo: String?): String? = when {
        logo.isNullOrEmpty() -> null
        logo.startsWith(PACK) -> "file:///android_asset/franchises/logos/${logo.drop(PACK.length)}.webp"
        else -> "https://images.metahub.space/logo/medium/$logo/img"
    }

    fun has(logo: String): Boolean = url(logo) !in gone
    fun markGone(url: String) { gone[url] = true }

    fun automatic(ids: List<String>): String = ids.take(TRIED).firstOrNull(::has) ?: NAME

    /** The logo in use for the titles [ids], in their order. A chosen title that was taken off the road goes back to automatic. */
    fun of(choice: String?, ids: List<String>): String = when {
        choice == null -> automatic(ids)
        choice == NAME || choice.startsWith(PACK) -> choice
        choice in ids && has(choice) -> choice
        else -> automatic(ids)
    }

    fun ids(nodes: List<FranchiseNode>): List<String> = nodes.mapNotNull { it.imdb }.distinct()
    fun ofRoad(pack: FranchisePack): String = of(pack.logo, ids(pack.nodesOf(pack.routes.first())))
    fun ofRoad(map: RoadMap): String = of(map.logo, map.stops.mapNotNull { it.imdb }.distinct())
}
