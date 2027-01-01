package com.nuvio.one.link

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Raised only when an older app could misread a message. New fields and new messages don't need it. */
const val LINK_VERSION = 1
/** Fixed. The TV app's phone setup pages use 8080 to 8109, so this stays clear of them. */
const val LINK_PORT = 8230
const val HELLO_PATH = "/nuvio/hello"
const val SOCKET_PATH = "/nuvio/link"

/** Between the watch and the phone app: the phone advertises the capability, both use the path. */
const val PHONE_CAPABILITY = "nuvio_tv_link"
const val WEAR_PATH = "/nuvio/tv"
/** Games, between the watch and the phone app itself: these work without a TV. */
const val SPORTS_PATH = "/nuvio/sports"
/** The sound of a game, from the phone to the watch: AAC in ADTS. */
const val LISTEN_PATH = "/nuvio/listen"

/** What the TV answers at [HELLO_PATH], so a remote can find it on the home network. */
@Serializable
data class Hello(val app: String = "", val v: Int = 0, val id: String = "", val name: String = "")

/** Everything that travels between a remote and the TV, one JSON object a message, its type in "t". */
@Serializable
sealed interface Msg

/* ---- connecting, over Wi-Fi only (see TvDoor and RemoteKeys) ---- */

@Serializable @SerialName("pair") data class Pair(val v: Int, val id: String, val name: String, val kind: String, val pub: String) : Msg
@Serializable @SerialName("pairStart") data class PairStart(val id: String, val name: String, val pub: String) : Msg
@Serializable @SerialName("pairCode") data class PairCode(val proof: String) : Msg
@Serializable @SerialName("pairOk") data class PairOk(val proof: String) : Msg
@Serializable @SerialName("pairNo") data class PairNo(val left: Int) : Msg
@Serializable @SerialName("login") data class Login(val v: Int, val id: String, val nonce: String) : Msg
@Serializable @SerialName("challenge") data class Challenge(val nonce: String, val proof: String) : Msg
@Serializable @SerialName("proof") data class Proof(val proof: String) : Msg
/** The TV no longer knows this remote (it was removed there), or doesn't let devices connect. */
@Serializable @SerialName("denied") data object Denied : Msg

/* ---- remote to TV ---- */

/** Sent on opening, to get the state and the picks. Through the phone it also starts the updates. */
@Serializable @SerialName("open") data class Open(val v: Int) : Msg
/** The remote was put away: the phone can stop passing updates on. */
@Serializable @SerialName("close") data object Close : Msg
@Serializable @SerialName("ping") data object Ping : Msg
/** up down left right ok back home pp rew ff guide. [hold]: a long press. */
@Serializable @SerialName("key") data class Key(val k: String, val hold: Boolean = false) : Msg
/** [step] -1 or 1; [mute] flips the sound; [full] sets App volume back to 100%. */
@Serializable @SerialName("volume") data class Volume(val step: Int = 0, val mute: Boolean = false, val full: Boolean = false) : Msg
@Serializable @SerialName("play") data class Play(val id: String) : Msg
@Serializable @SerialName("channel") data class Channel(val step: Int) : Msg
@Serializable @SerialName("song") data class Song(val step: Int) : Msg
@Serializable @SerialName("next") data object NextEpisode : Msg
@Serializable @SerialName("track") data class Track(val kind: String, val id: String) : Msg
@Serializable @SerialName("stop") data object Stop : Msg
@Serializable @SerialName("find") data class Find(val q: String) : Msg
/** Asks for a picture by the id the TV gave it. [px] is the longer side wanted. */
@Serializable @SerialName("art") data class Art(val id: String, val px: Int) : Msg
/** Goes to [ms] in what is playing. */
@Serializable @SerialName("seek") data class Seek(val ms: Long) : Msg
/** Back to what is on right now, on a channel that is behind. */
@Serializable @SerialName("golive") data object GoLive : Msg
/** Asks for a [Page]: a section's name, or the [Item.page] of something on another one. [tab] is one of the page's own. */
@Serializable @SerialName("browse") data class Browse(val id: String, val tab: String = "") : Msg
/** Does [act], one of [Item.acts], with that item. An empty [id] is what is playing, with its [Playing.acts]. */
@Serializable @SerialName("do") data class Do(val id: String, val act: String) : Msg
/** Everything that goes in the TV's open text field, [sealed] unless it is a search. [done] presses its OK. */
@Serializable @SerialName("type") data class Type(val text: String = "", val sealed: String = "", val done: Boolean = false) : Msg
/** Asks for the [Details] of what is playing. */
@Serializable @SerialName("about") data object About : Msg
/** Changes who is watching. [pin] is sealed, for a profile that has one. */
@Serializable @SerialName("watchas") data class WatchAs(val id: String, val pin: String = "") : Msg

/** Asks for [Sports]. [alerts], to the phone only: whether the watch wants to hear about games while it is closed. */
@Serializable @SerialName("getgames") data class GetGames(val alerts: Boolean = true) : Msg
/** Asks for [GameInfo] of the game with that id. */
@Serializable @SerialName("getgame") data class GetGame(val id: String) : Msg
/** Does something with a game: "watch", "multi" and "clips" are for the TV; "remind", "switch" and "alert" have an "un" too. */
@Serializable @SerialName("gamedo") data class GameDo(val id: String, val act: String) : Msg
/** Multiview: gives the sound to that pane. [full]: fills the screen with it. */
@Serializable @SerialName("pane") data class PanePick(val at: Int, val full: Boolean = false) : Msg
/** To the phone only: sends the sound of a game to the watch, or stops. */
@Serializable @SerialName("listen") data class Listen(val id: String, val on: Boolean) : Msg

/* ---- TV to remote ---- */

@Serializable @SerialName("pong") data object Pong : Msg
@Serializable @SerialName("state") data class State(
    val name: String, val play: Playing? = null, val sound: Sound = Sound(), val theme: Theme = Theme(),
    /** Multiview, while it is open. */ val panes: List<Pane> = emptyList()
) : Msg
@Serializable @SerialName("picks") data class Picks(val resume: List<Item> = emptyList(), val channels: List<Item> = emptyList()) : Msg
@Serializable @SerialName("found") data class Found(val q: String, val items: List<Item> = emptyList()) : Msg
/** A JPEG, base64, at most 60 KB of it: the phone can't pass on more than 100 KB at a time. Empty when there is none. */
@Serializable @SerialName("picture") data class Picture(val id: String, val px: Int, val jpeg: String = "") : Msg
/**
 * What this TV can do beyond the first version's messages, sent when it changes. [once] is good for sealing one
 * thing, and a new one follows. [who] is the profile that is on; empty while the TV asks who is watching.
 */
@Serializable @SerialName("can") data class Can(
    val sections: List<String> = emptyList(), val profiles: List<Person> = emptyList(), val who: String = "", val once: String = ""
) : Msg
@Serializable @SerialName("page") data class Page(
    val id: String, val tab: String = "", val title: String = "", val tabs: List<Choice> = emptyList(), val rows: List<Shelf> = emptyList(),
    /** Something is still being looked for; another one follows. */ val loading: Boolean = false
) : Msg
/**
 * A text field is open on the TV, or not any more. Only a [live] one (a search) is told and shown while it is typed in;
 * what goes in any other is sealed and sent when it is finished. [hide]: it is a password.
 */
@Serializable @SerialName("field") data class Field(val on: Boolean, val text: String = "", val live: Boolean = false, val hide: Boolean = false) : Msg
@Serializable @SerialName("details") data class Details(
    /** [Playing.id] */ val id: String, val story: String = "", val genres: List<String> = emptyList(), val facts: List<Fact> = emptyList(), val cast: List<Item> = emptyList()
) : Msg
/** How it went with a PIN. [wait]: seconds until another try counts. */
@Serializable @SerialName("pinned") data class Pinned(val ok: Boolean, val wait: Int = 0) : Msg
/** Games. [part]: only the ones that changed. Nothing in it is an address: crests are asked for with [Art], by [Side.art]. */
@Serializable @SerialName("sports") data class Sports(val games: List<Game> = emptyList(), val part: Boolean = false) : Msg
@Serializable @SerialName("gameinfo") data class GameInfo(
    val id: String, val events: List<Moment> = emptyList(), val stats: List<Stat> = emptyList(), val form: List<Fact> = emptyList(),
    val table: String = "", val rows: List<Rank> = emptyList(), /** What [Rank.points] is: points, wins... */ val points: String = "",
    /** The table counts the scores right now. */ val now: Boolean = false,
    val loading: Boolean = false
) : Msg
/** kind: goal or final. [side] is who scored, in [Game.sides]. [text]: who it was, when that is known. [tv]: the TV is showing it. */
@Serializable @SerialName("gamenews") data class GameNews(val kind: String, val game: Game, val side: Int = -1, val text: String = "", val tv: Boolean = false) : Msg
/** How [Listen] goes: "on", "off", "none" (no channel) or "failed". */
@Serializable @SerialName("listening") data class Listening(val id: String, val how: String) : Msg
/** A short line to show, such as "No sources found". */
@Serializable @SerialName("notice") data class Notice(val text: String) : Msg

/* ---- phone to watch only ---- */

/** [setUp]: the phone app is connected to a TV. [tvOn]: that TV answers right now. */
@Serializable @SerialName("phone") data class PhoneStatus(val setUp: Boolean, val tvOn: Boolean) : Msg
/** A key of the watch's own, which the phone asked the TV for: the watch can then use Wi-Fi without a code. */
@Serializable @SerialName("grant") data class Grant(val tvId: String, val name: String, val address: String, val key: String) : Msg
/** The phone asks for this first, so the TV can list the watch by its own id and name. */
@Serializable @SerialName("whoami") data class WhoAmI(val id: String, val name: String) : Msg

/* ---- parts ---- */

/** kind: live, movie, show, video or music. [art] and [logo] are picture ids, never addresses. */
@Serializable data class Item(
    val id: String, val kind: String, val title: String, val sub: String = "", val art: String = "", val color: String = "",
    /** How far into it somebody is, 0 to 1. */ val done: Float = 0f,
    /** Minutes left of it. */ val left: Int = 0,
    /** What can be done with it: "start" (from the beginning), "open", "next", "queue", "remind", "like"... */ val acts: List<String> = emptyList(),
    /** It opens another [Page] instead of playing. */ val page: String = "",
    /** A second line: why it was picked, a game's score. */ val note: String = "",
    /** It is on the TV right now. */ val on: Boolean = false,
    /** A game: who plays, when it starts, and whether it has. A line of a song: when it is sung. */ val sides: List<Side> = emptyList(), val at: Long = 0, val live: Boolean = false,
    /** A comment. */ val likes: String = "", val replies: String = ""
)
@Serializable data class Side(val name: String, val score: String = "", val art: String = "", val color: String = "", val short: String = "")
/** state: pre, live or post. [id] is the same on the phone and the TV. */
@Serializable data class Game(
    val id: String, val league: String, /** football, hockey, basketball... */ val sport: String, val state: String, val sides: List<Side> = emptyList(), val title: String = "",
    /** When it starts. */ val at: Long = 0, /** "64'", "Q4 3:12", "Final". */ val clock: String = "", /** How far it is, 0 to 1. */ val done: Float = 0f,
    /** A team or league somebody follows. */ val mine: Boolean = false, /** The channel that shows it, empty when none does. */ val channel: String = "",
    val remind: Boolean = false, val switch: Boolean = false, val alert: Boolean = false, val table: Boolean = false
)
/** kind: goal, yellow, red, sub, break, play or other. [text] is who, or what happened. side: 0 or 1 in [Game.sides], -1 for neither. */
@Serializable data class Moment(val kind: String, val clock: String, val text: String, val sub: String = "", val side: Int = -1)
/** In the order of [Game.sides]. [share]: the first one's part of the bar, below 0 without a bar. */
@Serializable data class Stat(val name: String, val a: String, val b: String, val share: Float = -1f)
@Serializable data class Rank(val pos: String, val name: String, val art: String = "", val color: String = "", val played: String = "", val points: String = "", val mine: Boolean = false)
@Serializable data class Pane(val title: String, val game: Game? = null, val on: Boolean = false, val art: String = "")
/** Items under a heading. [look]: "posters", "squares", "lines", "songs", "videos", "games", "comments", "plays", "lyrics" (with times) or "words" (without). */
@Serializable data class Shelf(val title: String = "", val look: String = "lines", val items: List<Item> = emptyList())
@Serializable data class Fact(val name: String, val value: String)
/** Somebody who watches on this TV. */
@Serializable data class Person(val id: String, val name: String, val color: String = "", val art: String = "", val pin: Boolean = false)

/**
 * What is on. Times are in milliseconds. For live TV [pos] and [length] are how far into the show it is, and
 * [channel] is the channel's name while [title] is the show's.
 */
@Serializable data class Playing(
    val id: String, val kind: String, val title: String, val sub: String = "", val channel: String = "",
    val art: String = "", val logo: String = "", val color: String = "",
    val pos: Long = 0, val length: Long = 0, val speed: Float = 1f, val paused: Boolean = false, val loading: Boolean = false,
    /** It can be moved to another place. */ val seek: Boolean = false, /** A channel that is behind what is on now. */ val behind: Boolean = false,
    /** Music: [repeat] is 0 off, 1 the queue, 2 this song. */ val shuffle: Boolean = false, val repeat: Int = 0,
    /** It is liked, or in the Library. */ val saved: Boolean = false, val acts: List<String> = emptyList(),
    val next: String = "", val audio: List<Choice> = emptyList(), val subtitles: List<Choice> = emptyList(),
    /** A OneTube video's picture sizes. */ val quality: List<Choice> = emptyList(),
    /** Music: how much further the song itself is than [pos], while the sound of its video plays. Lyrics go by the song. */ val shift: Long = 0,
    /** The game this channel is showing. */ val game: Game? = null
)
@Serializable data class Choice(val id: String, val name: String, val on: Boolean = false)

/** mode: tv (the TV's own volume), app (Nuvio One's own sound, when the TV's can't be changed) or none. */
@Serializable data class Sound(val mode: String = "none", val level: Int = 0, val max: Int = 100, val muted: Boolean = false) {
    val share: Float get() = if (muted || max <= 0) 0f else (level.toFloat() / max).coerceIn(0f, 1f)
    val low: Boolean get() = mode == "app" && share <= .3f
}
/** Colors are #rrggbb: the page, the parts raised over it, and the cards. grad holds the colors the accent runs through, if any. */
@Serializable data class Theme(
    val accent: String = "", val onAccent: String = "", val name: String = "",
    val bg: String = "", val raised: String = "", val card: String = "", val grad: List<String> = emptyList()
)

object Wire {
    private val json = Json { ignoreUnknownKeys = true; classDiscriminator = "t"; encodeDefaults = false; coerceInputValues = true }
    fun write(m: Msg): String = json.encodeToString(Msg.serializer(), m)
    /** Null for a message this version doesn't know, or one that is broken. */
    fun read(s: String): Msg? = runCatching { json.decodeFromString(Msg.serializer(), s) }.getOrNull()
    fun writeHello(h: Hello): String = json.encodeToString(Hello.serializer(), h)
    fun readHello(s: String): Hello? = runCatching { json.decodeFromString(Hello.serializer(), s) }.getOrNull()?.takeIf { it.app == "nuvio-one" && it.id.isNotBlank() }
}
