package com.nuvio.app.features.settings

import com.nuvio.app.AppScreenTab

/** How many sections the user can pin to the phone bar. Search and Settings are always on it, and More is always last. */
internal const val NAV_PINNABLE_SLOTS = 3

/**
 * Sections that may be pinned. Home, Search and Settings are always on the bar and cannot
 * be pinned or hidden, so they are not in this list (stored Home pins are dropped on load).
 */
internal val NAV_PINNABLE_TABS: List<AppScreenTab> = listOf(
    AppScreenTab.Library,
    AppScreenTab.YouTube,
    AppScreenTab.Music,
    AppScreenTab.LiveTv,
)

internal val DEFAULT_NAV_PINNED_TABS: List<AppScreenTab> = listOf(AppScreenTab.Library)

/** Reads the stored pin list. Unknown names, fixed tabs and duplicates are dropped; missing data uses the default. */
internal fun parseNavPinnedTabs(raw: String?): List<AppScreenTab> {
    if (raw == null) return DEFAULT_NAV_PINNED_TABS
    val parsed = raw.split(",")
        .mapNotNull { name -> AppScreenTab.entries.firstOrNull { it.name == name.trim() } }
    return normalizeNavPinnedTabs(parsed)
}

internal fun encodeNavPinnedTabs(tabs: List<AppScreenTab>): String =
    tabs.joinToString(",") { it.name }

/** Keeps only pinnable tabs, drops duplicates, and keeps at most [NAV_PINNABLE_SLOTS], in their given order. */
internal fun normalizeNavPinnedTabs(tabs: List<AppScreenTab>): List<AppScreenTab> =
    tabs.filter { it in NAV_PINNABLE_TABS }
        .distinct()
        .take(NAV_PINNABLE_SLOTS)

/**
 * Pins [tab] if it is not pinned yet. When the bar is full, the oldest pin is replaced, so the
 * user can always pin something without a dead end. Unpins it if it is already pinned.
 */
internal fun togglePinnedNavTab(current: List<AppScreenTab>, tab: AppScreenTab): List<AppScreenTab> {
    if (tab !in NAV_PINNABLE_TABS) return current
    if (tab in current) return current.filterNot { it == tab }
    val kept = if (current.size >= NAV_PINNABLE_SLOTS) current.drop(current.size - NAV_PINNABLE_SLOTS + 1) else current
    return kept + tab
}

/** The token Curio is stored under in the pin list. It shares the pin slots with the tabs. */
internal const val NAV_CURIO_PIN_TOKEN = "Curio"

/** The TV remote's own, the same way. */
internal const val NAV_REMOTE_PIN_TOKEN = "Remote"

/** Everything pinned to the phone bar: the tabs, and whether Curio and the TV remote are pinned too. */
internal data class NavPins(val tabs: List<AppScreenTab>, val curio: Boolean, val remote: Boolean = false) {
    /** The slots that are left for tabs. */
    val room: Int get() = NAV_PINNABLE_SLOTS - (if (curio) 1 else 0) - (if (remote) 1 else 0)
}

/** Reads the stored pin list, including the Curio token. Missing data uses the default. */
internal fun parseNavPins(raw: String?): NavPins {
    if (raw == null) return NavPins(DEFAULT_NAV_PINNED_TABS, curio = false)
    val tokens = raw.split(",").map { it.trim() }
    val tabs = tokens.mapNotNull { name -> AppScreenTab.entries.firstOrNull { it.name == name } }
    return normalizeNavPins(NavPins(tabs, curio = NAV_CURIO_PIN_TOKEN in tokens, remote = NAV_REMOTE_PIN_TOKEN in tokens))
}

internal fun encodeNavPins(pins: NavPins): String =
    (pins.tabs.map { it.name } + listOfNotNull(NAV_CURIO_PIN_TOKEN.takeIf { pins.curio }, NAV_REMOTE_PIN_TOKEN.takeIf { pins.remote })).joinToString(",")

/** Keeps the pinnable tabs without duplicates, and never more pins than [NAV_PINNABLE_SLOTS] (Curio and the remote take one each). */
internal fun normalizeNavPins(pins: NavPins): NavPins {
    return pins.copy(tabs = pins.tabs.filter { it in NAV_PINNABLE_TABS }.distinct().take(pins.room))
}

/** Pins or unpins a tab. When the bar is full, the oldest tab pin is replaced, as before. */
internal fun togglePinnedTab(pins: NavPins, tab: AppScreenTab): NavPins {
    if (tab !in NAV_PINNABLE_TABS) return pins
    if (tab in pins.tabs) return pins.copy(tabs = pins.tabs.filterNot { it == tab })
    val room = pins.room
    val kept = if (pins.tabs.size >= room) pins.tabs.drop(pins.tabs.size - room + 1) else pins.tabs
    return pins.copy(tabs = kept + tab)
}

/**
 * Pins or unpins Curio. When the bar is full, the oldest tab pin makes room for it, so Curio can always be pinned.
 */
internal fun togglePinnedCurio(pins: NavPins): NavPins {
    if (pins.curio) return pins.copy(curio = false)
    val tabs = if (pins.tabs.size >= pins.room) pins.tabs.drop(1) else pins.tabs
    return pins.copy(tabs = tabs, curio = true)
}

/** Pins or unpins the TV remote, making room the way Curio does. */
internal fun togglePinnedRemote(pins: NavPins): NavPins {
    if (pins.remote) return pins.copy(remote = false)
    val tabs = if (pins.tabs.size >= pins.room) pins.tabs.drop(1) else pins.tabs
    return pins.copy(tabs = tabs, remote = true)
}

/**
 * The sections the Floating button and Auto-hide bars can show, in their default order. Home, Search and
 * Profile are always on those bars; these are the ones the user can remove. Classic keeps its own pins.
 */
internal val NAV_NEW_SECTION_IDS: List<String> = listOf("library", "youtube", "music", "livetv", "curio", "remote")

/** Nothing stored yet means every section is on the bar. The TV remote is a shortcut that has to be added. */
internal val DEFAULT_NAV_NEW_PINS: List<String> = NAV_NEW_SECTION_IDS - "remote"

internal fun normalizeNavNewPins(ids: List<String>): List<String> =
    ids.filter { it in NAV_NEW_SECTION_IDS }.distinct()

internal fun parseNavNewPins(raw: String?): List<String> =
    if (raw == null) DEFAULT_NAV_NEW_PINS else normalizeNavNewPins(raw.split(",").map { it.trim() })

internal fun encodeNavNewPins(ids: List<String>): String = normalizeNavNewPins(ids).joinToString(",")
