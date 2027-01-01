package com.nuvio.app.features.discord

import com.nuvio.app.features.settings.AppIconOption
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The words on a card, in the viewer's language. */
internal class DiscordWords(val paused: String, val live: String, val get: String, val imdb: String, val youTube: String, val party: String)

internal object DiscordCard {
    const val APP_ID = "1587919369000722556"
    const val APP_URL = "https://github.com/zoga2o3-ops/Nuvio-One"
    private const val FIRST_LINE = 34
    /** Discord refuses a line that is longer. */
    private const val LONGEST = 128

    /** Pictures anybody may see. Every other address could hold a provider's login or a key, so it never leaves the phone. */
    private val PUBLIC = setOf(
        "images.metahub.space", "episodes.metahub.space", "image.tmdb.org", "artworks.thetvdb.com", "i.ytimg.com", "img.youtube.com",
        "yt3.ggpht.com", "lh3.googleusercontent.com", "yt3.googleusercontent.com",
    )
    private val ADDRESS = Regex("https://([A-Za-z0-9.-]+)/[^?#@\\s]*")
    private val IMDB = Regex("tt\\d{5,12}")

    fun publicPicture(url: String?): String? = url?.trim()?.takeIf { u -> ADDRESS.matchEntire(u)?.groupValues?.get(1)?.lowercase() in PUBLIC }

    fun imdb(contentId: String?): String? = contentId?.substringBefore(':')?.takeIf(IMDB::matches)

    /** The poster of a movie or show by its public id, whatever poster service this phone uses. */
    fun posterOf(contentId: String?): String? = imdb(contentId)?.let { "https://images.metahub.space/poster/medium/$it/img" }

    /** Long titles are cut in the first line, so "on Nuvio One" still fits; the whole title is under it. */
    fun short(title: String): String {
        if (title.length <= FIRST_LINE) return title
        val cut = title.take(FIRST_LINE - 2)
        return cut.substringBeforeLast(' ', cut).trimEnd(' ', ',', '.', ':', '-') + "…"
    }

    /** The icon among the app's pictures at Discord. Its number, as only Discord on a computer looks one up by name. */
    fun logo(choice: String, icon: AppIconOption): String = when (AppIconOption.entries.firstOrNull { it.name == choice } ?: icon) {
        AppIconOption.ORIGINAL -> "1587924324684406945"
        AppIconOption.ARCTIC_BLUE -> "1587927042626822204"
        AppIconOption.EMERALD -> "1587927042521960458"
        AppIconOption.ROSE_GOLD -> "1587927042438201345"
        AppIconOption.COPPER -> "1587927042375028767"
        AppIconOption.GRAPHITE -> "1587927042408579263"
    }

    private fun line(text: String): String? = text.trim().takeIf { it.isNotEmpty() }
        ?.let { if (it.length < 2) "$it " else if (it.length > LONGEST) it.take(LONGEST - 1) + "…" else it }

    /** What stands under the title. */
    fun second(item: DiscordItem, choices: DiscordChoices): String = if (item.episode == null) item.sub else when (choices.episode) {
        DiscordChoices.NONE -> ""
        DiscordChoices.NUMBER -> item.episode
        else -> listOfNotNull(item.episode, item.name?.takeIf { it.isNotBlank() }).joinToString(" · ")
    }

    /** At most two; the same one isn't shown twice. [party] is the invitation to the party that is open now. */
    fun buttons(item: DiscordItem, choices: DiscordChoices, party: String?, words: DiscordWords): List<Pair<String, String>> =
        listOf(choices.button1, choices.button2).distinct().mapNotNull { b ->
            when (b) {
                DiscordChoices.GET -> words.get to APP_URL
                DiscordChoices.ABOUT -> item.about?.let { (if (item.kind == DiscordItem.Kind.TUBE) words.youTube else words.imdb) to it }
                DiscordChoices.PARTY -> party?.takeIf { it.startsWith("https://") && item.kind == DiscordItem.Kind.TITLE }?.let { words.party to it }
                else -> null
            }
        }

    /** [picture] is Discord's own name for the big picture, null when there is none to show. */
    fun activity(item: DiscordItem, choices: DiscordChoices, picture: String?, logo: String, party: String?, words: DiscordWords): JsonObject {
        val browsing = item.kind == DiscordItem.Kind.BROWSING
        val note = when {
            item.paused -> words.paused
            item.kind == DiscordItem.Kind.LIVE -> words.live
            else -> item.road?.takeIf { choices.road }?.let(::line)
        }
        val buttons = buttons(item, choices, party, words)
        return buildJsonObject {
            put("application_id", APP_ID)
            put("name", if (browsing || choices.line == DiscordChoices.APP) "Nuvio One" else "${short(item.title)} on Nuvio One")
            put("type", when { browsing || choices.type == DiscordChoices.PLAY -> 0; item.kind == DiscordItem.Kind.MUSIC -> 2; else -> 3 })
            line(item.title)?.let { put("details", it) }
            line(second(item, choices))?.let { put("state", it) }
            put("assets", buildJsonObject {
                put("large_image", picture ?: logo)
                if (note != null) put("large_text", note)
                if (picture != null) { put("small_image", logo); put("small_text", "Nuvio One") }
            })
            if (choices.time && !item.paused && item.end > item.start && item.start > 0) put("timestamps", buildJsonObject { put("start", item.start); put("end", item.end) })
            if (buttons.isNotEmpty()) {
                put("buttons", JsonArray(buttons.map { JsonPrimitive(it.first) }))
                put("metadata", buildJsonObject { put("button_urls", JsonArray(buttons.map { JsonPrimitive(it.second) })) })
            }
        }
    }
}
