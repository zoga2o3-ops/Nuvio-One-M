package com.nuvio.app.features.kids

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.hub.HubPages
import com.nuvio.app.features.player.PlayerLaunch
import com.nuvio.app.features.player.PlayerLaunchStore
import com.nuvio.app.features.streams.StreamLaunchStore
import com.nuvio.app.navigation.CatalogRoute
import com.nuvio.app.navigation.CollectionEditorPageRoute
import com.nuvio.app.navigation.CollectionEditorRoute
import com.nuvio.app.navigation.DetailRoute
import com.nuvio.app.navigation.DownloadShowRoute
import com.nuvio.app.navigation.DownloadsRoute
import com.nuvio.app.navigation.FolderDetailRoute
import com.nuvio.app.navigation.HubRoute
import com.nuvio.app.navigation.PartyRoute
import com.nuvio.app.navigation.PlayerRoute
import com.nuvio.app.navigation.SettingsDestinationRoute
import com.nuvio.app.navigation.StreamRoute
import com.nuvio.app.navigation.TabsRoute
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

internal data class KidsTitle(val id: String, val type: String, val name: String = "")

/** Whether a kids profile may see a page. */
internal sealed interface KidsPage {
    data object Open : KidsPage
    data object Off : KidsPage
    /** Settings, after the PIN. */
    data object Parent : KidsPage
    /** Goes by the title's rating. */
    data class Title(val title: KidsTitle) : KidsPage
}

/** Every page of the app. One that isn't named here stays shut. */
internal fun kidsPage(route: NavKey): KidsPage = when (route) {
    is TabsRoute, is CatalogRoute, is FolderDetailRoute, is DownloadsRoute, is DownloadShowRoute -> KidsPage.Open
    is DetailRoute -> KidsPage.Title(KidsTitle(route.id, route.type, route.title.orEmpty()))
    is StreamRoute -> StreamLaunchStore.get(route.launchId)?.let { l ->
        KidsPage.Title(KidsTitle(l.parentMetaId ?: l.videoId, l.parentMetaType ?: l.type, l.title))
    } ?: KidsPage.Off
    is PlayerRoute -> PlayerLaunchStore.get(route.launchId)?.let(::kidsPage) ?: KidsPage.Off
    is HubRoute -> if (route.page == HubPages.ROADS || (route.page == HubPages.ROAD && route.arg in KidsProfiles.now.roads)) KidsPage.Open else KidsPage.Off
    is PartyRoute -> KidsPage.Off
    is SettingsDestinationRoute, is CollectionEditorRoute, is CollectionEditorPageRoute -> KidsPage.Parent
    else -> KidsPage.Off
}

internal fun kidsPage(launch: PlayerLaunch): KidsPage {
    val live = launch.parentMetaId.startsWith("livetv:")
    return when {
        live -> if (!launch.providerVod && KidsProfiles.playsChannel((launch.channelRequest?.channelKey ?: launch.videoId)?.removePrefix("ts:"))) KidsPage.Open else KidsPage.Off
        launch.contentType == "youtube" -> if (launch.videoId in KidsTube.approved) KidsPage.Open else KidsPage.Off
        else -> KidsPage.Title(KidsTitle(launch.parentMetaId, launch.parentMetaType, launch.title))
    }
}

/** The OneTube videos found to be from an approved channel. Only these play. */
object KidsTube {
    private val known = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())
    val approved: Set<String> get() = known.value
    fun approve(video: String) { known.value = known.value + video }
    fun forget() { known.value = emptySet() }
}

/** Draws [content] only when the kids profile in use may see the page. Changes nothing for other profiles. */
@Composable
fun KidsDoor(route: NavKey, onBack: () -> Unit, content: @Composable () -> Unit) {
    val rules by KidsProfiles.active.collectAsStateWithLifecycle()
    if (!rules.on) return content()
    // KidsTimeHost says why. A player stays, paused, and goes on when a parent adds time.
    if (route !is PlayerRoute && kidsOver()) return Box(Modifier.fillMaxSize().background(MaterialTheme.nuvio.colors.background))
    val once by KidsProfiles.once.collectAsStateWithLifecycle()
    val parent by KidsProfiles.parentHere.collectAsStateWithLifecycle()
    when (val page = remember(route, rules) { kidsPage(route) }) {
        KidsPage.Open -> content()
        KidsPage.Off -> KidsShut(onBack)
        KidsPage.Parent -> if (parent) content() else KidsShut(onBack)
        is KidsPage.Title -> {
            var allowed by remember(route, rules, once) { mutableStateOf<Boolean?>(null) }
            LaunchedEffect(route, rules, once) { allowed = KidsRatings.allows(page.title.id, page.title.type) }
            when (allowed) {
                true -> content()
                false -> KidsAskPage(page.title.name, page.title, onBack)
                null -> Box(Modifier.fillMaxSize().background(MaterialTheme.nuvio.colors.background), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.nuvio.colors.accent)
                }
            }
        }
    }
}

@Composable
private fun KidsShut(onBack: () -> Unit) =
    KidsNothing(stringResource(Res.string.kids_off_title), Modifier.background(MaterialTheme.nuvio.colors.background), onBack)
