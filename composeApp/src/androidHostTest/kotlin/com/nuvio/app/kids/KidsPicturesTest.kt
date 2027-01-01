package com.nuvio.app.kids

import com.nuvio.app.features.usenet.UsenetPlatform
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.nuvio.app.core.auth.AuthStorage
import com.nuvio.app.core.network.ServerConfigurationStorage
import com.nuvio.app.core.poster.CustomPosterUrlStorage
import com.nuvio.app.core.storage.AppFileCache
import com.nuvio.app.core.sync.SyncClientIdentityStorage
import com.nuvio.app.core.ui.CardDepthStyleStorage
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.core.ui.PosterCardStyleStorage
import com.nuvio.app.features.addons.AddonHttpClientProvider
import com.nuvio.app.features.addons.AddonStorage
import com.nuvio.app.features.anilist.PlatformAniListAuthPersistence
import com.nuvio.app.features.anilist.PlatformAniListSyncStorage
import com.nuvio.app.features.collection.CollectionMobileSettingsStorage
import com.nuvio.app.features.collection.CollectionStorage
import com.nuvio.app.features.curio.CurioStorage
import com.nuvio.app.features.debrid.DebridSettingsStorage
import com.nuvio.app.features.details.MetaScreenSettingsStorage
import com.nuvio.app.features.details.OmdbEpisodeRatingsStorage
import com.nuvio.app.features.details.OmdbSettingsStorage
import com.nuvio.app.features.details.SeasonViewModeStorage
import com.nuvio.app.features.downloads.DownloadsSettingsStorage
import com.nuvio.app.features.downloads.DownloadsStorage
import com.nuvio.app.features.home.HomeCatalogSettingsStorage
import com.nuvio.app.features.library.LibraryDisplaySettingsStorage
import com.nuvio.app.features.library.LibraryReleaseScheduleStorage
import com.nuvio.app.features.library.LibraryStorage
import com.nuvio.app.features.mdblist.MdbListSettingsStorage
import com.nuvio.app.features.mdblist.PlatformMdbListAuthPersistence
import com.nuvio.app.features.mdblist.PlatformMdbListSyncStorage
import com.nuvio.app.features.membership.MemberAssetStorage
import com.nuvio.app.features.notifications.EpisodeReleaseNotificationsStorage
import com.nuvio.app.features.p2p.P2pSettingsStorage
import com.nuvio.app.features.player.PlayerSettingsStorage
import com.nuvio.app.features.player.PlayerTrackPreferenceStorage
import com.nuvio.app.features.plugins.PluginStorage
import com.nuvio.app.features.profiles.AvatarStorage
import com.nuvio.app.features.profiles.ProfilePinCacheStorage
import com.nuvio.app.features.profiles.ProfileStorage
import com.nuvio.app.features.publicmetadb.PlatformPublicMetaDbAuthPersistence
import com.nuvio.app.features.publicmetadb.PlatformPublicMetaDbSyncStorage
import com.nuvio.app.features.ratings.UserRatingsStorage
import com.nuvio.app.features.search.DiscoverSelectionStorage
import com.nuvio.app.features.search.SearchHistoryStorage
import com.nuvio.app.features.servers.ServerStorage
import com.nuvio.app.features.settings.ProfileTitleFactsStorage
import com.nuvio.app.features.settings.ThemeSettingsStorage
import com.nuvio.app.features.simkl.SimklAuthStorage
import com.nuvio.app.features.simkl.SimklSyncStorage
import com.nuvio.app.features.streams.BingeGroupCacheStorage
import com.nuvio.app.features.streams.StreamBadgeSettingsStorage
import com.nuvio.app.features.streams.StreamLinkCacheStorage
import com.nuvio.app.features.tmdb.TmdbSettingsStorage
import com.nuvio.app.features.trakt.TraktAuthStorage
import com.nuvio.app.features.trakt.TraktCommentsStorage
import com.nuvio.app.features.trakt.TraktLibraryStorage
import com.nuvio.app.features.trakt.TraktSettingsStorage
import com.nuvio.app.features.watched.WatchedStorage
import com.nuvio.app.features.watchprogress.ContinueWatchingEnrichmentStorage
import com.nuvio.app.features.watchprogress.ContinueWatchingPreferencesStorage
import com.nuvio.app.features.watchprogress.ResumePromptStorage
import com.nuvio.app.features.watchprogress.WatchProgressStorage
import com.nuvio.app.features.wetrakr.PlatformWeTrakrAuthPersistence
import com.nuvio.app.features.wetrakr.PlatformWeTrakrSyncStorage
import com.nuvio.app.music.MusicPrefs
import com.nuvio.app.features.kids.*
import kotlinx.coroutines.flow.flowOf
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.nuvio.app.livetv.model.LiveChannel
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The kids pages by touch. With ROAD_SHOTS set to a folder, pictures of them go there. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp-xhdpi")
class KidsPicturesTest {
    @get:Rule val compose = createComposeRule()

    @Before fun start() {
        val context = RuntimeEnvironment.getApplication()
        MusicPrefs.initialize(context)
        UsenetPlatform.initialize(context)
        ThemeSettingsStorage.initialize(context)
        SyncClientIdentityStorage.initialize(context)
        AddonHttpClientProvider.initialize(context)
        AddonStorage.initialize(context)
        AuthStorage.initialize(context)
        ServerConfigurationStorage.initialize(context)
        LibraryStorage.initialize(context)
        AppFileCache.initialize(context)
        WatchedStorage.initialize(context)
        MetaScreenSettingsStorage.initialize(context)
        com.nuvio.app.features.shuffle.EpisodeShuffleStorage.initialize(context)
        HomeCatalogSettingsStorage.initialize(context)
        CurioStorage.initialize(context)
        PlayerSettingsStorage.initialize(context)
        PlayerTrackPreferenceStorage.initialize(context)
        P2pSettingsStorage.initialize(context)
        ProfileStorage.initialize(context)
        AvatarStorage.initialize(context)
        ProfilePinCacheStorage.initialize(context)
        MemberAssetStorage.initialize(context)
        DiscoverSelectionStorage.initialize(context)
        SearchHistoryStorage.initialize(context)
        SeasonViewModeStorage.initialize(context)
        PosterCardStyleStorage.initialize(context)
        CustomPosterUrlStorage.initialize(context)
        CardDepthStyleStorage.initialize(context)
        DebridSettingsStorage.initialize(context)
        TmdbSettingsStorage.initialize(context)
        OmdbEpisodeRatingsStorage.initialize(context)
        OmdbSettingsStorage.initialize(context)
        UserRatingsStorage.initialize(context)
        MdbListSettingsStorage.initialize(context)
        TraktAuthStorage.initialize(context)
        TraktCommentsStorage.initialize(context)
        TraktLibraryStorage.initialize(context)
        TraktSettingsStorage.initialize(context)
        PlatformMdbListAuthPersistence.initialize(context)
        ServerStorage.initialize(context)
        PlatformMdbListSyncStorage.initialize(context)
        PlatformAniListAuthPersistence.initialize(context)
        PlatformAniListSyncStorage.initialize(context)
        PlatformWeTrakrAuthPersistence.initialize(context)
        PlatformWeTrakrSyncStorage.initialize(context)
        PlatformPublicMetaDbAuthPersistence.initialize(context)
        PlatformPublicMetaDbSyncStorage.initialize(context)
        SimklAuthStorage.initialize(context)
        SimklSyncStorage.initialize(context)
        LibraryDisplaySettingsStorage.initialize(context)
        LibraryReleaseScheduleStorage.initialize(context)
        ContinueWatchingPreferencesStorage.initialize(context)
        ResumePromptStorage.initialize(context)
        ContinueWatchingEnrichmentStorage.initialize(context)
        EpisodeReleaseNotificationsStorage.initialize(context)
        WatchProgressStorage.initialize(context)
        StreamLinkCacheStorage.initialize(context)
        StreamBadgeSettingsStorage.initialize(context)
        BingeGroupCacheStorage.initialize(context)
        ProfileTitleFactsStorage.initialize(context)
        PluginStorage.initialize(context)
        CollectionMobileSettingsStorage.initialize(context)
        CollectionStorage.initialize(context)
        DownloadsStorage.initialize(context)
        DownloadsSettingsStorage.initialize(context)
    }

    private fun shot(name: String) {
        val dir = System.getenv("ROAD_SHOTS") ?: return
        // Posters come from the internet.
        repeat(12) { Thread.sleep(150); compose.waitForIdle() }
        compose.runOnIdle {
            val global = Class.forName("android.view.WindowManagerGlobal")
            val views = global.getDeclaredField("mViews").apply { isAccessible = true }.get(global.getMethod("getInstance").invoke(null)) as List<*>
            views.filterIsInstance<View>().filter { it.width > 0 && it.height > 0 }.let { l ->
                val out = Bitmap.createBitmap(l.first().width, l.first().height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                l.forEach { it.draw(canvas) }
                File(dir, "$name.png").apply { parentFile?.mkdirs() }.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }

    private fun tap(text: String) { compose.onAllNodesWithText(text).onLast().let { n ->
            n.performClick()
        }
        compose.waitForIdle()
    }

    @Test fun `a parent sets up a kids profile`() {
        KidsProfiles.forgetForTests()
        KidsSetup.open.value = null
        KidsGate.close()
        KidsRatings.lookUp = { _, _ -> mapOf("US" to listOf("PG")) }
        KidsRatings.numberOf = { _, _, _ -> 5 }
        KidsHost.channels = { flowOf(listOf("Pip & Friends", "Toon Harbor", "Little Lantern").map { KidsChannel("k|$it", it, "Kids", null) } + KidsChannel("k|r", "Reef TV", "Nature", null)) }
        KidsHost.followedTube = { listOf(KidsTubeChannel("UC1", "Paper Crafts")) }
        KidsHost.searchTube = { listOf(KidsTubeChannel("UC2", "Counting Songs")) }
        KidsHost.roads = { flowOf(listOf(KidsRoadChoice("toy", "Toy Shelf", null, listOf(KidsRoadTitle(5, "tt5", false))))) }
        compose.setContent { NuvioTheme { androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) { KidsProfileCard(2, "Mia"); KidsGateHost() } } }
        tap("Kids Profile")
        shot("kids-newpin")
        repeat(2) { "1234".forEach { tap("$it") } }
        assertTrue(KidsProfiles.rules(2).on)
        shot("kids-code")
        tap("I wrote it down")
        shot("kids-setup")
        tap("Live TV")
        tap("Pip & Friends")
        shot("kids-live")
        compose.runOnIdle { assertEquals(setOf("k|Pip & Friends"), KidsProfiles.rules(2).live); KidsSetup.show(2, "Mia") }
        compose.waitForIdle()
        tap("OneTube")
        tap("Paper Crafts")
        shot("kids-tube")
        compose.runOnIdle { assertEquals("UC1", KidsProfiles.rules(2).tube.single().id); KidsSetup.show(2, "Mia") }
        compose.waitForIdle()
        tap("Franchise Road Maps")
        tap("Toy Shelf")
        shot("kids-roads")
        compose.runOnIdle { assertEquals(setOf("tt5", "tmdb:movie:5"), KidsProfiles.rules(2).roads["toy"]!!.titles) }
    }

    @Test fun `what a child sees`() {
        KidsProfiles.forgetForTests()
        KidsSetup.open.value = null
        KidsGate.close()
        KidsProfiles.change(2) { it.copy(on = true, pin = KidsSeal.seal("1234")) }
        KidsProfiles.setProfile(2)
        KidsRatings.numberOf = { _, _, _ -> 7 }
        KidsRatings.lookUp = { _, _ -> mapOf("US" to listOf("R")) }
        var page by androidx.compose.runtime.mutableIntStateOf(0)
        val live = listOf("Pip & Friends", "Toon Harbor").map { LiveChannel(it, "p", "P", it, null, null, null, "g", "Kids", 1, "") }
        val videos = listOf(KidsVideo("a", "UC1", "Make a paper boat", "Paper Crafts", System.currentTimeMillis() - 86_400_000), KidsVideo("b", "UC1", "Fold a crane", "Paper Crafts", 0))
        compose.setContent { NuvioTheme { androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
            when (page) {
                0 -> KidsLiveList(Modifier, live, { "Morning songs" to "9:30" }) {}
                1 -> KidsTubeList(Modifier, videos, null, false) {}
                2 -> KidsDoor(com.nuvio.app.navigation.DetailRoute("movie", "tt7", "Night Reel"), {}) { androidx.compose.material3.Text("The page") }
                else -> KidsNothing("Nothing to show yet")
            }
            KidsGateHost()
        } } }
        compose.onNodeWithText("Morning songs, until 9:30").let { compose.onAllNodesWithText("Morning songs, until 9:30") }
        shot("kids-tab-live")
        compose.runOnIdle { page = 1 }
        shot("kids-tab-tube")
        compose.runOnIdle { page = 2 }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Allow this time").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(compose.onAllNodesWithText("The page").fetchSemanticsNodes().isEmpty())
        shot("kids-ask")
        tap("Allow this time")
        shot("kids-pin")
        "1234".forEach { tap("$it") }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("The page").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { KidsGate.me("Mia", {}, {}) }
        shot("kids-me")
        compose.runOnIdle { KidsGate.close(); page = 3 }
        shot("kids-nothing")
    }

    @Test fun `time limits`() {
        val real = KidsWatch.clock
        var now = KidsMoment(1_800_000_000_000, "2026-12-30", 18 * 3600, 3)
        try {
            KidsProfiles.forgetForTests()
            KidsWatch.forgetForTests()
            KidsWatch.clock = { now }
            KidsGate.close()
            KidsProfiles.change(2) { it.copy(on = true, pin = KidsSeal.seal("1234"), time = KidsTime(limit = true, hours = true)) }
            KidsWatch.cloud = { """{"devices":[{"id":"tv","seconds":5700,"age":5,"playing":{"title":"Boat Film","where":"Living Room TV"}}],"added":[],"setup":1}""" }
            KidsSetup.show(2, "Mia")
            var child by androidx.compose.runtime.mutableStateOf(false)
            compose.setContent { NuvioTheme { androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
                if (child) { KidsTimeLeft(); KidsTimeHost(Modifier) {} }
                KidsGateHost()
            } } }
            compose.waitUntil(10_000) { compose.onAllNodesWithText("25 min left today").fetchSemanticsNodes().isNotEmpty() }
            shot("kids-time-main")
            tap("Add 30 min")
            "1234".forEach { tap("$it") }
            compose.onNodeWithText("55 min left today").assertIsDisplayed()
            tap("Daily time limit")
            tap("4 h")
            shot("kids-time-limit")
            compose.runOnIdle { assertEquals(240, KidsProfiles.rules(2).time.weekend); KidsSetup.show(2, "Mia") }
            compose.waitForIdle()
            tap("Allowed hours")
            shot("kids-time-hours")
            compose.runOnIdle { KidsSetup.open.value = null; now = now.copy(second = 20 * 3600); KidsProfiles.setProfile(2); child = true }
            compose.waitForIdle()
            compose.onNodeWithText("Watching is closed for now").assertIsDisplayed()
            shot("kids-time-closed")
            tap("Add time")
            "1234".forEach { tap("$it") }
            shot("kids-time-add")
            tap("15 min")
            assertTrue(compose.onAllNodesWithText("Watching is closed for now").fetchSemanticsNodes().isEmpty())
            compose.onNodeWithText("Can watch until 8:15 PM").assertIsDisplayed()
        } finally {
            KidsSetup.open.value = null
            KidsWatch.forgetForTests()
            KidsWatch.clock = real
        }
    }
}
