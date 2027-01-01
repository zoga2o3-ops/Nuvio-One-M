package com.nuvio.app.livetv.studio

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.app.livetv.data.ChannelSlot
import com.nuvio.app.livetv.data.CustomChannelDef
import com.nuvio.app.livetv.data.CustomChannelEntry
import java.time.LocalDate
import java.util.UUID

internal enum class StudioTab { SLOTS, TITLES, SOURCES, PREVIEW }

/** What is open over the tabs. */
internal enum class StudioScreen { MAIN, SEARCH, EPISODES }

/** Which release is being picked: for a whole title, or for one episode of it. */
internal data class StudioPick(val pinKey: String, val heading: String, val sample: CustomChannelEntry)

/** Everything the builder holds while it is open. Nothing is saved until Save. */
@Stable
internal class ChannelStudioState(initial: CustomChannelDef, private val saved: CustomChannelDef?) {
    val isNew: Boolean get() = saved == null
    var def by mutableStateOf(initial)

    /** A new channel nothing was put on yet has nothing to lose. */
    val changed: Boolean get() = if (saved == null) def.entries.isNotEmpty() else def != saved

    var tab by mutableStateOf(if (initial.entries.isEmpty()) StudioTab.TITLES else StudioTab.SLOTS)
    var screen by mutableStateOf(StudioScreen.MAIN)
    /** 0 is Monday. */
    var day by mutableIntStateOf(LocalDate.now().dayOfWeek.value - 1)

    /** The time slot in the editor. */
    var slot by mutableStateOf<ChannelSlot?>(null)
        private set
    var slotIsNew by mutableStateOf(false)
        private set
    var choosingTitle by mutableStateOf(false)
    /** A title found for the slot in the editor; it joins the channel when the slot is added. */
    private var found by mutableStateOf<StudioTitle?>(null)

    var searchingForSlot by mutableStateOf(false)
        private set
    var menu by mutableStateOf<StudioTitle?>(null)
    var episodesOf by mutableStateOf<StudioTitle?>(null)
        private set
    var season by mutableIntStateOf(1)
    var pick by mutableStateOf<StudioPick?>(null)

    val titles = mutableStateMapOf<String, StudioTitle>()

    fun rename(name: String) { def = def.copy(name = name.replace('\n', ' ').take(MAX_NAME)) }

    /** The channel with the editor's changes in it, for the hints under the slot. */
    fun working(): CustomChannelDef {
        val slot = slot ?: return def
        return withFound(slot).withSlot(slot)
    }

    private fun withFound(slot: ChannelSlot): CustomChannelDef =
        found?.takeIf { it.key == slot.what }?.let { def.withTitle(it, slotOnly = true) } ?: def

    /** The name of a title key; null for a slot that plays any of the channel's movies. */
    fun nameOf(what: String): String? = if (what == ChannelSlot.MOVIES) null else
        def.entries.firstOrNull { it.titleKey == what }?.parentTitle?.ifBlank { null }
            ?: found?.takeIf { it.key == what }?.name ?: titles[what]?.name ?: def.name

    fun posterOf(what: String): String? = titles[what]?.poster ?: found?.takeIf { it.key == what }?.poster

    /** The title with all its videos when they are known, otherwise what the channel has of it. */
    fun titleOf(key: String): StudioTitle =
        titles[key] ?: StudioTitle(key, nameOf(key).orEmpty(), null, def.entries.filter { it.titleKey == key })

    fun editSlot(existing: ChannelSlot) {
        found = null
        slot = existing
        slotIsNew = false
        choosingTitle = false
    }

    /** A new slot on the day that is showing, at [atMinute] or in the first free evening hour. */
    fun newSlot(title: StudioTitle? = null, atMinute: Int? = null) {
        val used = def.plan.slots.map { it.what }.toSet()
        val what = title?.key
            ?: def.titleKeys.firstOrNull { it.startsWith("series:") && it !in used }
            ?: def.titleKeys.firstOrNull() ?: return
        found = title
        menu = null
        screen = StudioScreen.MAIN
        tab = StudioTab.SLOTS
        slotIsNew = true
        choosingTitle = false
        slot = ChannelSlot(
            id = UUID.randomUUID().toString().take(8),
            what = what,
            atMinute = atMinute ?: def.freeStart(day),
            days = setOf(day),
            episodes = if (what.startsWith("series:")) 2 else 1
        )
    }

    fun changeSlot(change: (ChannelSlot) -> ChannelSlot) { slot = slot?.let(change) }

    fun slotPlays(what: String, title: StudioTitle? = null) {
        if (title != null) found = title
        val movie = !what.startsWith("series:")
        changeSlot { it.copy(what = what, episodes = if (movie) 1 else it.episodes, next = "") }
        choosingTitle = false
        screen = StudioScreen.MAIN
    }

    fun toggleSlotDay(d: Int) = changeSlot { it.copy(days = if (d in it.days) it.days - d else it.days + d) }

    /** False while the slot has no day to play on. */
    fun keepSlot(): Boolean {
        val done = slot ?: return false
        if (done.days.isEmpty()) return false
        def = withFound(done).withSlot(done)
        found?.let { titles[it.key] = it }
        if (day !in done.days) day = done.days.min()
        closeSlot()
        return true
    }

    fun removeSlot() {
        slot?.let { def = def.withoutSlot(it.id) }
        closeSlot()
    }

    fun closeSlot() {
        slot = null
        found = null
        choosingTitle = false
    }

    fun openSearch(forSlot: Boolean) {
        searchingForSlot = forSlot
        screen = StudioScreen.SEARCH
    }

    /** Puts a title on the channel, or takes it off again. */
    fun toggleTitle(title: StudioTitle) {
        if (title.key in def.titleKeys) def = def.withoutTitle(title.key) else {
            titles[title.key] = title
            def = def.withTitle(title, slotOnly = false)
        }
    }

    fun openEpisodes(title: StudioTitle) {
        menu = null
        titles[title.key] = title
        episodesOf = title
        season = title.entries.firstOrNull { e -> def.entries.any { sameVideo(it, e) } }?.season
            ?: title.entries.firstOrNull()?.season ?: 1
        screen = StudioScreen.EPISODES
    }

    fun removeTitle(key: String) {
        def = def.withoutTitle(key)
        menu = null
    }

    /** One step back inside the builder. False when Back should leave it. */
    fun back(): Boolean {
        when {
            pick != null -> pick = null
            screen == StudioScreen.EPISODES -> {
                // A show with every episode turned off is no longer on the channel.
                def = def.tidied()
                episodesOf = null
                screen = StudioScreen.MAIN
            }
            screen == StudioScreen.SEARCH -> screen = StudioScreen.MAIN
            menu != null -> menu = null
            choosingTitle -> choosingTitle = false
            slot != null -> closeSlot()
            else -> return false
        }
        return true
    }

    companion object {
        const val MAX_NAME = 40
    }
}
