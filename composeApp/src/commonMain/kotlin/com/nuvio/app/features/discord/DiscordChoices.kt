package com.nuvio.app.features.discord

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What somebody chose to show on Discord. Kept for each profile; the TV reads and writes the same text. */
@Serializable
data class DiscordChoices(
    val all: Boolean = true,
    val movies: Boolean = true,
    val live: Boolean = true,
    val tube: Boolean = true,
    val music: Boolean = true,
    /** "Browsing Nuvio One" while the app is open and nothing plays. */
    val browsing: Boolean = true,
    /** [TITLE]: "Heat on Nuvio One". [APP]: "Nuvio One". */
    val line: String = TITLE,
    /** [FULL], [NUMBER] or [NONE]. */
    val episode: String = FULL,
    val picture: Boolean = true,
    /** The name of an app icon, or empty for the app icon's own color. */
    val logo: String = "",
    val time: Boolean = true,
    /** "Marvel · 14 of 62" for a title of a road map that is under way. */
    val road: Boolean = true,
    val hidePaused: Boolean = false,
    /** [GET], [ABOUT], [PARTY] or [NONE]. */
    val button1: String = GET,
    val button2: String = ABOUT,
    /** [AUTO]: watching or listening. [PLAY]: playing, like a game. */
    val type: String = AUTO,
    /** "online", "idle" or "dnd". */
    val status: String = "online",
    /** Nothing is shown until then, in clock time. */
    val until: Long = 0L,
    /** Titles that are never shown: name by id. */
    val hidden: Map<String, String> = emptyMap(),
    /** The same choices on the account's other devices. */
    val same: Boolean = true,
    /** When somebody last changed something; 0 when nobody did. */
    val changed: Long = 0L,
) {
    fun shows(kind: DiscordItem.Kind, now: Long): Boolean = all && now >= until && when (kind) {
        DiscordItem.Kind.TITLE -> movies
        DiscordItem.Kind.LIVE -> live
        DiscordItem.Kind.TUBE -> tube
        DiscordItem.Kind.MUSIC -> music
        DiscordItem.Kind.BROWSING -> browsing
    }

    fun hides(id: String?, name: String): Boolean =
        hidden.isNotEmpty() && (key(id) in hidden || hidden.values.any { it.equals(name.trim(), ignoreCase = true) })

    fun hiding(id: String?, name: String, hide: Boolean): DiscordChoices {
        val rest = hidden.filterNot { (k, v) -> k == key(id) || v.equals(name.trim(), ignoreCase = true) }
        return copy(hidden = if (hide) (rest + (key(id) to name.trim())).entries.toList().takeLast(MOST_HIDDEN).associate { it.toPair() } else rest)
    }

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        const val TITLE = "title"
        const val APP = "app"
        const val FULL = "full"
        const val NUMBER = "number"
        const val NONE = "none"
        const val GET = "get"
        const val ABOUT = "about"
        const val PARTY = "party"
        const val AUTO = "auto"
        const val PLAY = "play"
        const val MOST_HIDDEN = 200

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }

        fun decode(text: String?): DiscordChoices? = text?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() }

        /** A show by its public id, whichever episode it is. */
        fun key(id: String?): String = id.orEmpty().trim().let { if (it.startsWith("tt")) it.substringBefore(':') else it }.ifEmpty { "-" }
    }
}

/** What is playing, as it is told to Discord. [start] and [end] are clock times, 0 when there is nothing to count. */
data class DiscordItem(
    val kind: Kind,
    val title: String,
    val sub: String = "",
    /** "S2 E3", or null for something without episodes; [name] is the episode's own name. */
    val episode: String? = null,
    val name: String? = null,
    val picture: String? = null,
    val start: Long = 0L,
    val end: Long = 0L,
    val paused: Boolean = false,
    val id: String? = null,
    /** Where a title can be looked up, if that is a public page. */
    val about: String? = null,
    val road: String? = null,
) {
    enum class Kind { TITLE, LIVE, TUBE, MUSIC, BROWSING }

    /** The same card apart from the clock, which only counts when it has jumped. */
    fun sameAs(other: DiscordItem?): Boolean = other != null && copy(start = 0, end = 0) == other.copy(start = 0, end = 0) &&
        (paused || kotlin.math.abs(start - other.start) < 5_000 && kotlin.math.abs(end - other.end) < 5_000)
}
