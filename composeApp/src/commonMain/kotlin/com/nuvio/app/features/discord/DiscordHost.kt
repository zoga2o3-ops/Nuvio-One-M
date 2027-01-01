package com.nuvio.app.features.discord

import kotlin.concurrent.Volatile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A code to approve on Discord's own page; [link] opens that page with the code filled in. */
data class DiscordCode(val code: String, val link: String, internal val device: String, internal val everySeconds: Int, internal val until: Long)

data class DiscordState(
    val connected: Boolean = false,
    val name: String = "",
    val choices: DiscordChoices = DiscordChoices(),
    val code: DiscordCode? = null,
    val asking: Boolean = false,
    val failed: Boolean = false,
    /** A card that isn't about anything playing, shown for a minute. */
    val testing: Boolean = false,
)

/** What the shared pages ask of Discord. Android fills it in. */
interface DiscordDoor {
    val state: StateFlow<DiscordState>
    fun connect()
    fun stopConnecting()
    fun disconnect()
    fun choose(change: (DiscordChoices) -> DiscordChoices)
    fun test()
    /** A time of day as this phone writes it. */
    fun clock(ms: Long): String
    /** Past the profile and PIN screens, or back at them. */
    fun inside(value: Boolean)
    fun removeProfile(profile: Int)
}

/** What the full player plays. [channel] is set for Live TV. */
data class DiscordVideo(
    val title: String, val type: String?, val contentId: String?, val channel: String?, val live: Boolean, val season: Int?, val episode: Int?, val episodeName: String?,
    val pictures: List<String?>, val sourceUrl: String, val positionMs: Long, val durationMs: Long, val playing: Boolean, val loading: Boolean,
)

object DiscordHost {
    @Volatile var door: DiscordDoor? = null
    private val none = MutableStateFlow(DiscordState())
    val state: StateFlow<DiscordState> get() = door?.state ?: none

    /** The player on the screen, asked on the main thread. */
    @Volatile var video: (() -> DiscordVideo?)? = null
}
