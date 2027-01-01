package com.nuvio.app.livetv.data

import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.livetv.platform.jsonArray
import com.nuvio.app.livetv.platform.jsonBoolean
import com.nuvio.app.livetv.platform.jsonInt
import com.nuvio.app.livetv.platform.jsonObject
import com.nuvio.app.livetv.platform.jsonString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** The kind of release picked for a title or an episode: looked for first, never a saved link. */
data class ChannelPin(
    val addon: String,
    val height: Int = 0,
    /** "WEB", "BluRay", "HDTV" or "" when the name doesn't say. */
    val kind: String = "",
    val group: String = "",
    val remux: Boolean = false,
    /** "DV", "HDR10+", "HDR" or "" when the name doesn't say. */
    val look: String = "",
    /** "Atmos", "TrueHD", "DTS-HD" and so on, or "" when the name doesn't say. */
    val sound: String = ""
) {
    /** What it is, in the order people look for it: "4K", "Remux", "HDR", "Atmos". */
    val traits: List<String>
        get() = listOf(
            ChannelSources.qualityName(height), if (remux) "Remux" else if (kind == "BluRay") "Blu-ray" else kind, look, sound
        ).filter { it.isNotBlank() }

    val label: String get() = (listOf(addon) + traits).filter { it.isNotBlank() }.joinToString(", ")
}

/** Where a custom channel's videos may come from. The default changes nothing. */
data class ChannelSources(
    val own: Boolean = false,
    /** Add-on names in the order to try them; [EVERYTHING_ELSE] stands for any not listed. */
    val order: List<String> = emptyList(),
    val off: Set<String> = emptySet(),
    /** Highest resolution allowed (0: any). */
    val maxHeight: Int = 0,
    /** Largest file allowed, in GB (0: any). */
    val maxGb: Int = 0,
    /** Goes on to the next show when nothing fits, instead of picking automatically. */
    val skipWhenNone: Boolean = false,
    /** Picked releases, by title key or [episodeKey]. */
    val pins: Map<String, ChannelPin> = emptyMap()
) {
    val isDefault: Boolean get() = this == NONE

    fun allows(stream: StreamItem): Boolean {
        if (!own) return true
        if (listedName(stream.addonName) in off) return false
        if (maxHeight > 0 && heightOf(stream) > maxHeight) return false
        val size = stream.behaviorHints.videoSize ?: 0L
        return maxGb <= 0 || size <= maxGb * 1_000_000_000L
    }

    private fun listedName(addon: String) = if (addon in order || addon in off) addon else EVERYTHING_ELSE

    fun pinFor(episode: SeriesEpisode): ChannelPin? =
        pins[episodeKey(episode.titleKey, episode.season, episode.episode)] ?: pins[episode.titleKey]

    /** Lower is better. Everything ranks the same when nothing was chosen. */
    fun rank(episode: SeriesEpisode, stream: StreamItem): Int {
        pinFor(episode)?.let { pin ->
            if (stream.addonName == pin.addon) {
                val sameGroup = pin.group.isNotBlank() && stream.behaviorHints.bingeGroup == pin.group
                val sameHeight = heightOf(stream) == pin.height
                val sameKind = sameHeight && kindOf(stream) == pin.kind
                val sameRemux = sameKind && isRemux(stream) == pin.remux
                val exact = sameRemux && lookOf(stream) == pin.look &&
                    // Picks saved before the sound was kept don't ask for one.
                    (pin.sound.isBlank() || soundOf(stream) == pin.sound)
                // An add-on may put a remux and a web release in one group, so what was picked counts first.
                return when {
                    exact && sameGroup -> 0
                    exact -> 1
                    sameGroup -> 2
                    sameRemux -> 3
                    sameKind -> 4
                    sameHeight -> 5
                    else -> 6
                }
            }
        }
        if (!own) return UNRANKED
        val place = order.indexOf(listedName(stream.addonName))
        return UNRANKED + if (place < 0) order.size else place
    }

    /** True when some streams are welcome before others for [episode]. */
    fun ranks(episode: SeriesEpisode): Boolean = own || pinFor(episode) != null

    fun forTitles(titles: Set<String>): ChannelSources = copy(pins = pins.filterKeys { it.substringBefore('|') in titles })

    fun toJson(): JsonObject = buildJsonObject {
        put("own", own)
        put("order", buildJsonArray { order.forEach { add(JsonPrimitive(it)) } })
        put("off", buildJsonArray { off.sorted().forEach { add(JsonPrimitive(it)) } })
        put("height", maxHeight)
        put("gb", maxGb)
        put("skip", skipWhenNone)
        put("pins", buildJsonObject {
            pins.keys.sorted().forEach { key ->
                val pin = pins.getValue(key)
                put(key, buildJsonObject {
                    put("addon", pin.addon)
                    put("height", pin.height)
                    put("kind", pin.kind)
                    put("group", pin.group)
                    put("remux", pin.remux)
                    put("look", pin.look)
                    put("sound", pin.sound)
                })
            }
        })
    }

    companion object {
        val NONE = ChannelSources()
        const val EVERYTHING_ELSE = "*"
        private const val UNRANKED = 10

        fun episodeKey(titleKey: String, season: Int?, episode: Int?) = "$titleKey|${season ?: 0}x${episode ?: 0}"

        fun fromJson(o: JsonObject?): ChannelSources {
            if (o == null) return NONE
            fun strings(name: String): List<String> = o.jsonArray(name).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.filter { it.isNotBlank() }
            val pins = LinkedHashMap<String, ChannelPin>()
            o.jsonObject("pins")?.forEach { (key, saved) ->
                val p = saved as? JsonObject ?: return@forEach
                pins[key] = ChannelPin(
                    p.jsonString("addon"), p.jsonInt("height"), p.jsonString("kind"), p.jsonString("group"),
                    p.jsonBoolean("remux"), p.jsonString("look"), p.jsonString("sound")
                )
            }
            return ChannelSources(
                own = o.jsonBoolean("own"), order = strings("order"), off = strings("off").toSet(),
                maxHeight = o.jsonInt("height"), maxGb = o.jsonInt("gb"), skipWhenNone = o.jsonBoolean("skip"), pins = pins
            )
        }

        fun pinOf(stream: StreamItem) = ChannelPin(
            stream.addonName, heightOf(stream), kindOf(stream), stream.behaviorHints.bingeGroup.orEmpty(),
            isRemux(stream), lookOf(stream), soundOf(stream)
        )

        fun qualityName(height: Int): String = when (height) {
            0 -> ""
            2160 -> "4K"
            else -> "${height}p"
        }

        private fun words(stream: StreamItem) =
            listOfNotNull(stream.name, stream.title, stream.description, stream.behaviorHints.filename)
                .joinToString(" ").lowercase()

        private val UHD = Regex("""(?<!\d)2160p?\b|\b4k\b|\buhd\b""")
        private val FHD = Regex("""(?<!\d)1080[pi]?\b|\bfhd\b|full hd""")
        private val HD = Regex("""(?<!\d)720p?\b""")
        private val SD = Regex("""(?<!\d)(480|576|360)p?\b|\bsd\b""")

        /** A stream's resolution step (2160, 1080, 720 or 480), or 0 when nothing says. */
        fun heightOf(stream: StreamItem): Int {
            val text = words(stream)
            return when {
                UHD.containsMatchIn(text) -> 2160
                FHD.containsMatchIn(text) -> 1080
                HD.containsMatchIn(text) -> 720
                SD.containsMatchIn(text) -> 480
                else -> 0
            }
        }

        private val REMUX = Regex("""\bremux\b""")
        private val DOLBY_VISION = Regex("""dolby[ ._-]?vision|\bdovi\b|\bdv\b""")
        private val HDR10_PLUS = Regex("""\bhdr10(\+|p\b|plus\b)""")
        private val HDR = Regex("""\bhdr(10)?\b|\bhlg\b""")

        fun isRemux(stream: StreamItem): Boolean = REMUX.containsMatchIn(words(stream))

        fun lookOf(stream: StreamItem): String {
            val text = words(stream)
            return when {
                DOLBY_VISION.containsMatchIn(text) -> "DV"
                HDR10_PLUS.containsMatchIn(text) -> "HDR10+"
                HDR.containsMatchIn(text) -> "HDR"
                else -> ""
            }
        }

        /** The best sound first: a release that names several carries the lesser one inside or beside it. */
        private val SOUNDS = listOf(
            "Atmos" to Regex("""\batmos\b"""),
            // Not the "x" of "DTS x265".
            "DTS:X" to Regex("""\bdts[ :._-]?x\b(?![ ._-]?26[45])"""),
            "TrueHD" to Regex("""\btrue-?hd"""),
            "DTS-HD" to Regex("""\bdts[ ._-]?(hd|ma\b)"""),
            "DTS" to Regex("""\bdts"""),
            "DD+" to Regex("""\bddp|\bdd\+|\be-?ac-?3\b|dolby digital plus"""),
            "DD" to Regex("""\bdd[ ._]?[257]\.[01]|\bac-?3\b|\bdd\b|dolby digital"""),
            "FLAC" to Regex("""\bflac"""),
            "AAC" to Regex("""\baac""")
        )

        /** Where a sound comes in a list, the best first; one that isn't named comes last. */
        fun soundPlace(sound: String): Int = SOUNDS.indexOfFirst { it.first == sound }.let { if (it < 0) SOUNDS.size else it }

        fun soundOf(stream: StreamItem): String {
            val text = words(stream)
            return SOUNDS.firstOrNull { (_, named) -> named.containsMatchIn(text) }?.first.orEmpty()
        }

        fun kindOf(stream: StreamItem): String {
            val text = words(stream)
            return when {
                Regex("""blu-?ray|\bbd-?rip|\bbrrip|\bremux""").containsMatchIn(text) -> "BluRay"
                Regex("""\bweb\b|web-?dl|web-?rip""").containsMatchIn(text) -> "WEB"
                Regex("""\bhdtv\b""").containsMatchIn(text) -> "HDTV"
                else -> ""
            }
        }
    }
}
