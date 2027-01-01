package com.nuvio.app.roads

import com.nuvio.app.features.usenet.UsenetPlatform
import androidx.compose.ui.test.performScrollTo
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
import com.nuvio.app.hub.HubDrafts
import com.nuvio.app.livetv.community.CommunityModel
import com.nuvio.app.music.MusicPrefs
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

/** A road map's orders in the phone's builder, by touch. With ROAD_SHOTS set to a folder, pictures of it go there. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp-xhdpi")
class RoadOrderPagesTest {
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
            // The orders are in a row that can be wider than the screen.
            if (text == "Add an order") n.performScrollTo()
            n.performClick()
        }
        compose.waitForIdle()
    }

    @Test fun `orders are added, arranged and removed`() {
        val model = CommunityModel.get(RuntimeEnvironment.getApplication())
        compose.waitUntil(20_000) { model.roads.story.unknown(listOf(film(1))).isEmpty() }
        val d = RoadDraft(model, RoadDraft.empty().copy(orders = listOf(RoadOrder(OrderKind.RELEASE))), false)
        val id = HubDrafts.put(d)
        compose.setContent { NuvioTheme { RoadBuilderPage(id, {}) } }
        compose.runOnIdle { (1..6).forEach { d.toggle(film(it)) }; d.toggle(RoadItem.Stop("tt9999999", 999, false, "Nobody knows", 2020)) }
        compose.runOnIdle { assertEquals("Film 4", d.map.stops.first().title) }
        shot("phone-release")
        tap("Add an order")
        shot("phone-add")
        tap("Chronological")
        compose.runOnIdle {
            assertEquals(OrderKind.STORY, d.order.kind)
            assertEquals(listOf("Film 1", "Nobody knows"), d.map.stops.let { listOf(it.first().title, it.last().title) })
            assertEquals(1, d.lost)
        }
        shot("phone-story")
        compose.runOnIdle { d.move(0, 1); assertEquals(false, d.order.auto); assertEquals("Film 2", d.map.stops.first().title) }
        tap("Chronological")
        compose.onNodeWithText("You've arranged this one yourself.").assertIsDisplayed()
        shot("phone-order")
        tap("Open this one first")
        compose.runOnIdle { assertEquals(OrderKind.STORY, d.map.orders.first().kind); assertEquals(0, d.map.open) }
        tap("Add an order")
        tap("Essentials")
        compose.runOnIdle { assertEquals(DraftPage.PICKS, d.page) }
        tap("Film 1")
        tap("Film 2")
        shot("phone-picks")
        compose.runOnIdle { assertEquals(2, d.picked.size); d.picksDone(); assertEquals(OrderKind.SHORT, d.order.kind); assertEquals(2, d.map.stops.size) }
        tap("Add an order")
        tap("Your own")
        shot("phone-own")
        compose.runOnIdle { assertEquals(OrderKind.OWN, d.order.kind); d.renameOrder("First time") }
        tap("Done")
        compose.runOnIdle { assertTrue(d.ordersLeft.isEmpty()) }
        shot("phone-four")
        tap("Film 2")
        compose.onNodeWithText("Remove from every order").assertIsDisplayed()
        shot("phone-title")
        tap("Remove from every order")
        compose.runOnIdle { assertTrue(d.map.all().none { o -> o.stops.any { it.title == "Film 2" } }) }
        tap("First time")
        tap("Remove this order")
        compose.runOnIdle { assertEquals(3, d.map.orders.size); d.openOrder(0) }
        compose.runOnIdle { d.page = DraftPage.PREVIEW }
        compose.waitUntil(20_000) { compose.onAllNodesWithText("Watch order").fetchSemanticsNodes().isNotEmpty() }
        shot("phone-road")
        tap("Watch order")
        shot("phone-road-orders")
        tap("Essentials")
        compose.onNodeWithText("Essentials").assertIsDisplayed()
    }

    @Test fun `a new road starts with its order`() {
        compose.setContent { NuvioTheme { RoadBuilderPage("", {}) } }
        tap("Start with an empty road")
        shot("phone-setup")
        tap("Your own")
        compose.onNodeWithText("Name your order").assertIsDisplayed()
        shot("phone-setup-own")
    }

    private fun film(n: Int) = RoadItem.Stop(listOf("tt0903624", "tt1170358", "tt2310332", "tt0120737", "tt0167261", "tt0167260")[n - 1], 100 + n, false, "Film $n", if (n < 4) 2011 + n else 1997 + n)
}
