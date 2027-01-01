package com.nuvio.app.features.kids

import com.nuvio.app.features.profiles.ProfilePinCrypto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** A OneTube channel a parent approved. */
data class KidsTubeChannel(val id: String, val name: String, val image: String? = null)

/** An approved road map. [titles] is what was in it when it was approved, so one added to it later isn't allowed by itself. */
data class KidsRoad(val name: String, val titles: Set<String>)

/** What a parent chose for one kids profile. The TV app reads and writes the same text ([encode]). */
data class KidsRules(
    val on: Boolean = false,
    /** Sealed; never the PIN or the code itself. */
    val pin: String = "",
    val recovery: String = "",
    val ratings: Set<String> = KidsAges.KIDS,
    val hideUnrated: Boolean = true,
    /** Keys of the Live TV channels. */
    val live: Set<String> = emptySet(),
    val tube: List<KidsTubeChannel> = emptyList(),
    /** By road map id. */
    val roads: Map<String, KidsRoad> = emptyMap(),
    /** Titles allowed one by one: every id each is known by, and its name. */
    val titles: Map<String, Set<String>> = emptyMap(),
    /** The profile the channels and road maps were picked from. */
    val from: Int = 1,
    val time: KidsTime = KidsTime(),
    /** When it was last changed, on whichever device: the newest wins. 0: never. */
    val changed: Long = 0,
) {
    fun allowsRating(rating: String?): Boolean = if (rating == null) !hideUnrated else rating in ratings

    /** Whether a title is allowed by name: on its own, or as part of a road map. */
    fun picked(ids: Collection<String>): Boolean =
        titles.values.any { t -> ids.any(t::contains) } || roads.values.any { r -> ids.any(r.titles::contains) }

    fun encode(): String {
        fun list(items: Collection<String>) = JsonArray(items.map(::JsonPrimitive))
        return buildJsonObject {
            put("on", on)
            put("pin", pin)
            put("recovery", recovery)
            put("ratings", list(ratings))
            put("hideUnrated", hideUnrated)
            put("live", list(live))
            put("tube", JsonArray(tube.map { t ->
                buildJsonObject {
                    put("id", t.id)
                    put("name", t.name)
                    t.image?.let { put("image", it) }
                }
            }))
            put("roads", JsonObject(roads.mapValues { (_, r) ->
                buildJsonObject {
                    put("name", r.name)
                    put("titles", list(r.titles))
                }
            }))
            put("titles", JsonObject(titles.mapValues { list(it.value) }))
            put("from", from)
            put("time", buildJsonObject {
                put("limit", time.limit)
                put("week", time.week)
                put("weekend", time.weekend)
                put("hours", time.hours)
                put("weekFrom", time.weekFrom)
                put("weekUntil", time.weekUntil)
                put("weekendFrom", time.weekendFrom)
                put("weekendUntil", time.weekendUntil)
            })
            put("changed", changed)
        }.toString()
    }

    companion object {
        /** Throws when [text] isn't a set of rules. */
        fun decode(text: String): KidsRules {
            val o = Json.parseToJsonElement(text).jsonObject
            fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull
            fun flag(key: String, default: Boolean) = (o[key] as? JsonPrimitive)?.booleanOrNull ?: default
            fun number(key: String, default: Long) = (o[key] as? JsonPrimitive)?.longOrNull ?: default
            fun set(e: JsonElement?): Set<String> = (e as? JsonArray)?.mapNotNullTo(LinkedHashSet()) { it.text() }.orEmpty()
            return KidsRules(
                on = flag("on", false),
                pin = o["pin"].text().orEmpty(),
                recovery = o["recovery"].text().orEmpty(),
                ratings = set(o["ratings"]),
                hideUnrated = flag("hideUnrated", true),
                live = set(o["live"]),
                tube = (o["tube"] as? JsonArray).orEmpty().mapNotNull { e ->
                    val t = e as? JsonObject ?: return@mapNotNull null
                    KidsTubeChannel(t["id"].text() ?: return@mapNotNull null, t["name"].text().orEmpty(), t["image"].text())
                },
                roads = (o["roads"] as? JsonObject).orEmpty().mapValues { (_, r) -> r.jsonObject.let { KidsRoad(it["name"].text().orEmpty(), set(it["titles"])) } },
                titles = (o["titles"] as? JsonObject).orEmpty().mapValues { set(it.value) },
                from = number("from", 1).toInt(),
                time = (o["time"] as? JsonObject)?.let { t ->
                    val d = KidsTime()
                    fun on(key: String) = (t[key] as? JsonPrimitive)?.booleanOrNull == true
                    fun minutes(key: String, default: Int) = (t[key] as? JsonPrimitive)?.longOrNull?.toInt() ?: default
                    KidsTime(
                        on("limit"), minutes("week", d.week), minutes("weekend", d.weekend), on("hours"),
                        minutes("weekFrom", d.weekFrom), minutes("weekUntil", d.weekUntil), minutes("weekendFrom", d.weekendFrom), minutes("weekendUntil", d.weekendUntil),
                    ).sane()
                } ?: KidsTime(),
                changed = number("changed", 1),
            )
        }
    }
}

/** The ratings a parent picks from, and the three to start with. */
object KidsAges {
    val MOVIES = listOf("G", "PG", "PG-13", "R", "NC-17")
    val SHOWS = listOf("TV-Y", "TV-Y7", "TV-G", "TV-PG", "TV-14", "TV-MA")
    val LITTLE = setOf("G", "TV-Y", "TV-G")
    val KIDS = setOf("G", "PG", "TV-Y", "TV-Y7", "TV-G", "TV-PG")
    val TEENS = KIDS + setOf("PG-13", "TV-14")

    private val ORDER = listOf("TV-Y", "G", "TV-G", "TV-Y7", "PG", "TV-PG", "PG-13", "TV-14", "R", "TV-MA", "NC-17")

    /** The one for the oldest viewers. */
    fun highest(ratings: Collection<String>): String? = ratings.filter { it in ORDER }.maxByOrNull(ORDER::indexOf)
}

/** The PIN and the recovery code are kept as a salt and a digest, the same way as on the TV. */
object KidsSeal {
    private const val CODE_DIGITS = 12

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    fun seal(secret: String): String = hex(ProfilePinCrypto.secureRandomBytes(8)).let { "$it:${ProfilePinCrypto.sha256Hex(it + secret)}" }

    fun matches(secret: String, sealed: String): Boolean {
        val salt = sealed.substringBefore(':', "")
        if (salt.isEmpty()) return false
        val a = ProfilePinCrypto.sha256Hex(salt + secret)
        val b = sealed.substringAfter(':')
        return a.length == b.length && a.indices.fold(0) { d, i -> d or (a[i].code xor b[i].code) } == 0
    }

    fun newCode(): String = buildString {
        while (length < CODE_DIGITS) ProfilePinCrypto.secureRandomBytes(CODE_DIGITS).forEach { b ->
            // 250 and up would make the low digits a little likelier.
            val n = b.toInt() and 0xff
            if (n < 250 && length < CODE_DIGITS) append(n % 10)
        }
    }

    fun shownCode(code: String): String = code.chunked(4).joinToString(" ")

    fun codeMatches(entered: String, sealed: String): Boolean =
        entered.filter(Char::isDigit).let { it.length == CODE_DIGITS && matches(it, sealed) }
}
