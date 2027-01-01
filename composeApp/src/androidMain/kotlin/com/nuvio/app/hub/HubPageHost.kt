package com.nuvio.app.hub

import android.content.Context
import androidx.compose.runtime.Composable
import com.nuvio.app.features.hub.HubHost
import com.nuvio.app.features.hub.HubPages
import com.nuvio.app.features.livetv.LiveTvHost
import com.nuvio.app.livetv.community.CommunityPage
import com.nuvio.app.livetv.community.SharedChannelPage
import com.nuvio.app.livetv.studio.AddToChannelSheet
import com.nuvio.app.livetv.studio.ChannelCredits
import com.nuvio.app.livetv.studio.ChannelStudioPage
import com.nuvio.app.livetv.studio.YourChannelsPage
import com.nuvio.app.roads.RoadBuilderPage
import com.nuvio.app.roads.RoadPage
import com.nuvio.app.roads.RoadsHomeRow
import com.nuvio.app.roads.RoadsPage

/** Puts Community, Road Maps and Channel Builder in the app. Called once, when it starts. */
internal object HubPageHost {
    fun install(context: Context) {
        val app = context.applicationContext
        HubHost.page = { name, arg, onBack -> HubPageOf(name, arg, onBack) }
        HubHost.homeRow = { RoadsHomeRow() }
        HubHost.roadMapsOn = { com.nuvio.app.roads.FranchiseRepository.get(app).onHome }
        HubHost.setRoadMapsOn = { com.nuvio.app.roads.FranchiseRepository.get(app).setOnHome(it) }
        LiveTvHost.addToChannelDialog = { item, imdbId, poster, onDone -> AddToChannelSheet(item, imdbId, poster, onDone) }
        LiveTvHost.skipChannelCredits = { ChannelCredits.skips(app) }
    }
}

@Composable
private fun HubPageOf(name: String, arg: String, onBack: () -> Unit) = when (name) {
    HubPages.CHANNELS -> YourChannelsPage(onBack)
    HubPages.STUDIO -> ChannelStudioPage(arg, onBack)
    HubPages.COMMUNITY -> CommunityPage(arg, onBack)
    HubPages.SHARED_CHANNEL -> SharedChannelPage(arg, onBack)
    HubPages.ROADS -> RoadsPage(onBack)
    HubPages.ROAD -> RoadPage(arg, onBack = onBack)
    HubPages.ROAD_BUILDER -> RoadBuilderPage(arg, onBack)
    else -> Unit
}
