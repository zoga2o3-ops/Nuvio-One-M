package com.nuvio.app.features.settings

import com.nuvio.app.AppScreenTab
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.assertEquals

class NavBarPinsTest {

    @Test
    fun missingStoredValueUsesDefaultPins() {
        assertEquals(DEFAULT_NAV_PINNED_TABS, parseNavPinnedTabs(null))
    }

    @Test
    fun parseDropsFixedTabsUnknownNamesAndDuplicates() {
        val parsed = parseNavPinnedTabs("Search,Music,Bogus,Music,Settings,LiveTv,YouTube")
        assertEquals(listOf(AppScreenTab.Music, AppScreenTab.LiveTv), parsed)
    }

    @Test
    fun encodeRoundTripsThroughParse() {
        val tabs = listOf(AppScreenTab.YouTube, AppScreenTab.Library)
        assertEquals(tabs, parseNavPinnedTabs(encodeNavPinnedTabs(tabs)))
    }

    @Test
    fun pinningWhenRoomReplacesTheOldestPin() {
        val current = listOf(AppScreenTab.Home, AppScreenTab.Library)
        assertEquals(
            listOf(AppScreenTab.Library, AppScreenTab.Music),
            togglePinnedNavTab(current, AppScreenTab.Music),
        )
    }

    @Test
    fun pinningWithRoomAppendsWithoutDroppingAnything() {
        assertEquals(
            listOf(AppScreenTab.Home, AppScreenTab.YouTube),
            togglePinnedNavTab(listOf(AppScreenTab.Home), AppScreenTab.YouTube),
        )
    }

    @Test
    fun togglingAPinnedTabUnpinsIt() {
        assertEquals(
            listOf(AppScreenTab.Library),
            togglePinnedNavTab(listOf(AppScreenTab.Home, AppScreenTab.Library), AppScreenTab.Home),
        )
    }

    @Test
    fun fixedTabsCannotBePinned() {
        val current = listOf(AppScreenTab.Home)
        assertEquals(current, togglePinnedNavTab(current, AppScreenTab.Settings))
        assertEquals(current, togglePinnedNavTab(current, AppScreenTab.Search))
    }

    @Test
    fun curioPinSharesTheSlotsAndReplacesTheOldestTabWhenFull() {
        val full = NavPins(listOf(AppScreenTab.Home, AppScreenTab.Library), curio = false)
        val pinned = togglePinnedCurio(full)
        assertTrue(pinned.curio)
        assertEquals(listOf(AppScreenTab.Library), pinned.tabs)
        assertEquals(full.copy(curio = true, tabs = listOf(AppScreenTab.Library)), pinned)
        assertEquals(NavPins(listOf(AppScreenTab.Library), curio = false), togglePinnedCurio(pinned))
    }

    @Test
    fun curioPinRoundTripsThroughStorageAndKeepsTheSlotLimit() {
        val pins = NavPins(listOf(AppScreenTab.Home), curio = true)
        val raw = encodeNavPins(pins)
        assertEquals(pins, parseNavPins(raw))
        // With Curio pinned only one tab fits, so the second stored tab is dropped on the way in.
        assertEquals(NavPins(listOf(AppScreenTab.Home), curio = true), parseNavPins("Home,Library,Curio"))
    }

    @Test
    fun togglingATabKeepsCurioPinned() {
        val pins = NavPins(listOf(AppScreenTab.Home), curio = true)
        val next = togglePinnedTab(pins, AppScreenTab.Library)
        assertTrue(next.curio)
        assertEquals(listOf(AppScreenTab.Library), next.tabs)
    }

    @Test
    fun theRemoteSharesTheSlotsWithCurioAndTheTabs() {
        val full = NavPins(listOf(AppScreenTab.Library, AppScreenTab.Music), curio = true)
        val pinned = togglePinnedRemote(full)
        assertEquals(NavPins(listOf(AppScreenTab.Music), curio = true, remote = true), pinned)
        assertEquals(pinned, parseNavPins(encodeNavPins(pinned)))
        assertEquals(listOf(AppScreenTab.LiveTv), togglePinnedTab(pinned, AppScreenTab.LiveTv).tabs)
        assertEquals(pinned.copy(remote = false), togglePinnedRemote(pinned))
    }

    @Test
    fun theRemoteIsOnTheNewBarsOnlyOnceItIsAdded() {
        assertTrue("remote" !in parseNavNewPins(null))
        assertEquals(listOf("library", "remote"), parseNavNewPins("library,remote"))
    }
}
