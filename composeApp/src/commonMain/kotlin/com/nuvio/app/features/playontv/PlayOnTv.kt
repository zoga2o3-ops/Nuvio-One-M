package com.nuvio.app.features.playontv

import com.nuvio.app.features.kids.KidsGate
import com.nuvio.app.features.kids.KidsProfiles
import kotlinx.coroutines.flow.StateFlow
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.kids_pin_enter

/** A movie or an episode, as the TV needs it. [poster] is for this phone only: the TV finds its own pictures. */
data class TvTitle(
    val id: String, val type: String, val videoId: String, val name: String,
    val season: Int? = null, val episode: Int? = null, val episodeName: String? = null, val poster: String? = null,
    /** All episodes of the show, to choose one from first. Stays on this phone. */
    val episodes: List<TvEpisode> = emptyList(),
)

data class TvEpisode(val title: TvTitle, val picture: String?, val watched: Boolean)

/** Something the TV found to play it from. [size] in bytes, 0 when it isn't known. */
data class TvSource(val id: String, val quality: String, val about: String, val from: String, val size: Long)

/** What there is to choose from so far. */
data class TvSources(
    val title: TvTitle, val tv: String, val list: List<TvSource> = emptyList(),
    /** More may come. */ val loading: Boolean = true,
    /** One was chosen, and the TV is opening it. */ val starting: Boolean = false,
    /** The last one chosen didn't play. */ val failed: Boolean = false,
)

/** A TV this phone has been connected to. */
data class TvPlace(val id: String, val name: String)

enum class TvStep { CONNECTING, OPENING, PICK, PLAYING, PAUSED }

/** What the bar at the bottom shows. */
data class TvNow(val tv: String, val title: TvTitle, val step: TvStep)

/** What has to be asked or said before the title can play. */
sealed interface TvAsk {
    val title: TvTitle

    data class Which(override val title: TvTitle) : TvAsk
    data class Busy(override val title: TvTitle, val tv: TvPlace, val playing: String) : TvAsk
    /** It didn't answer. */
    data class Away(override val title: TvTitle, val tv: TvPlace) : TvAsk
    /** Nobody has been chosen on the TV yet. */
    data class Who(override val title: TvTitle, val tv: TvPlace) : TvAsk
    /** Its version can't be given a title. */
    data class Old(override val title: TvTitle, val tv: TvPlace) : TvAsk
    /** It doesn't know this phone any more. */
    data class Forgotten(override val title: TvTitle, val tv: TvPlace) : TvAsk
}

interface TvSender {
    /** The one used last comes first. */
    val tvs: StateFlow<List<TvPlace>>
    val now: StateFlow<TvNow?>
    val ask: StateFlow<TvAsk?>
    /** Not null while a source is being chosen here. */
    val sources: StateFlow<TvSources?>

    fun refresh()
    /** To [tv], or to the only one there is; with more than one it asks. */
    fun send(title: TvTitle, tv: TvPlace? = null)
    /** Yes, stop what is playing there. */
    fun goOn()
    fun dismiss()
    fun pause()
    /** Plays from [source]. Null: the TV picks. */
    fun choose(source: TvSource?)
    /** Leaves without choosing. */
    fun chooseNothing()
}

/** Plays something on the TV from this phone. Without a [sender] nothing of it is shown. */
object PlayOnTv {
    var sender: TvSender? = null

    /** From a kids profile only after the parent's PIN, like the TV remote: the TV may be in a grown-up's profile. */
    fun send(title: TvTitle) {
        val to = sender ?: return
        if (!KidsProfiles.on || KidsProfiles.parentHere.value) to.send(title)
        else KidsGate.pin(Res.string.kids_pin_enter) { to.send(title) }
    }
}
