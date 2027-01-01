package com.nuvio.app.kids

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.mediaserviceinterfaces.data.SearchOptions
import com.nuvio.app.core.ui.NuvioAsyncImage
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.kids.KidsChannel
import com.nuvio.app.features.kids.KidsHost
import com.nuvio.app.features.kids.KidsNothing
import com.nuvio.app.features.kids.KidsProfiles
import com.nuvio.app.features.kids.KidsRoadChoice
import com.nuvio.app.features.kids.KidsRoadTitle
import com.nuvio.app.features.kids.KidsTubeChannel
import com.nuvio.app.features.livetv.LiveTvPlayRequest
import com.nuvio.app.features.youtube.YouTubePlayRequest
import com.nuvio.app.livetv.LiveTv
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.player.LiveTvReconnect
import com.nuvio.app.livetv.ui.liveTvRequest
import com.nuvio.app.roads.FranchiseRepository
import com.nuvio.app.youtube.AccountScope
import com.nuvio.app.youtube.YouTubeAccountScopes
import com.nuvio.app.youtube.YouTubeViewModel
import com.nuvio.app.youtube.youTubeFullPlayerRequest
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** Whether a kids profile is in use. */
@Composable
internal fun kidsHere(): Boolean = KidsProfiles.active.collectAsStateWithLifecycle().value.on

/** What the parent's pages need from Live TV, OneTube and the road maps. Called once, when the app starts. */
internal object KidsPages {
    fun install(context: Context) {
        val app = context.applicationContext
        KidsHost.channels = {
            val live = LiveTv.get(app)
            live.store.everyChannel.map { l -> l.map { KidsChannel(it.key, it.name, it.group, it.logo) } }
                .onStart { live.repository.ensureLoaded() }.flowOn(Dispatchers.Default)
        }
        KidsHost.followedTube = {
            withContext(Dispatchers.IO) {
                val engine = YouTubeAccountScopes.engine(app, AccountScope.ONETUBE)
                if (engine.signInService.isSigned) engine.contentService.subscribedChannelsObserve.blockingFirst()?.mediaItems.orEmpty()
                    .mapNotNull(::channel).distinctBy { it.id }.sortedBy { it.name.lowercase() }
                else emptyList()
            }
        }
        KidsHost.searchTube = { text ->
            withContext(Dispatchers.IO) {
                YouTubeAccountScopes.engine(app, AccountScope.ONETUBE).contentService.getSearchObserve(text, SearchOptions.TYPE_CHANNEL).blockingFirst()
                    .flatMap { it.mediaItems.orEmpty() }.mapNotNull(::channel).distinctBy { it.id }
            }
        }
        KidsHost.roads = {
            FranchiseRepository.get(app).everyPack.map { packs ->
                packs?.map { p ->
                    KidsRoadChoice(p.id, p.name, p.nodes.firstNotNullOfOrNull { it.imdb }?.let { "https://images.metahub.space/poster/small/$it/img" },
                        p.nodes.map { KidsRoadTitle(it.tmdb, it.imdb, it.tv) })
                }?.sortedBy { it.name.lowercase() }
            }
        }
        KidsHost.giveRoads = { ids, from, to -> FranchiseRepository.get(app).giveRoads(ids, from, to) }
    }

    private fun channel(i: MediaItem): KidsTubeChannel? {
        val id = i.channelId?.takeIf { it.isNotBlank() } ?: return null
        return i.title?.takeIf { it.isNotBlank() }?.let { KidsTubeChannel(id, it, i.cardImageUrl) }
    }
}

/** Live TV in a kids profile: the channels a parent picked, and what is on. */
@Composable
internal fun KidsLivePage(modifier: Modifier, onPlay: (LiveTvPlayRequest) -> Unit) {
    val context = LocalContext.current
    val live = remember { LiveTv.get(context.applicationContext) }
    val rules by KidsProfiles.active.collectAsStateWithLifecycle()
    val channels by live.store.displayChannels.collectAsStateWithLifecycle()
    val programs by live.repository.programs.collectAsStateWithLifecycle()
    val status by live.repository.status.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        live.repository.ensureLoaded()
        while (true) {
            now = System.currentTimeMillis()
            runCatching { live.repository.ensureRange(now - 30 * 60_000L, now + 6 * 3_600_000L) }
            delay(30_000)
        }
    }
    if (channels.isEmpty()) {
        if (rules.live.isNotEmpty() && status.loading) KidsWaiting(modifier) else KidsNothing(stringResource(Res.string.kids_no_channels), modifier)
        return
    }
    val clock = remember { DateFormat.getTimeFormat(context) }
    KidsLiveList(modifier, channels, on = { c ->
        programs[c.key]?.firstOrNull { it.isLive(now) }?.let { it.displayTitle() to clock.format(Date(it.stopMs)) }
    }) { c ->
        LiveTvReconnect.arm(c.url, c.key)
        onPlay(liveTvRequest(c, programs[c.key], System.currentTimeMillis()))
    }
}

/** [on] is what is on a channel, and until when. */
@Composable
internal fun KidsLiveList(modifier: Modifier, channels: List<LiveChannel>, on: (LiveChannel) -> Pair<String, String>?, onPick: (LiveChannel) -> Unit) {
    val colors = MaterialTheme.nuvio.colors
    NuvioScreen(modifier) {
        stickyHeader { NuvioScreenHeader(title = stringResource(Res.string.kids_live)) }
        items(channels.size, key = { channels[it].key }) { at ->
            val c = channels[at]
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.surfaceCard)
                    .clickable(role = Role.Button) { onPick(c) }.heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(13.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(52.dp, 44.dp).clip(RoundedCornerShape(12.dp)).background(colors.surfaceElevated), contentAlignment = Alignment.Center) {
                    if (c.logo.isNullOrBlank()) Text(c.name.trim().take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = colors.textSecondary)
                    else NuvioAsyncImage(c.logo, "", Modifier.fillMaxSize().padding(5.dp), ContentScale.Fit)
                }
                Column(Modifier.weight(1f)) {
                    Text(c.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    on(c)?.let { (title, until) ->
                        Text(stringResource(Res.string.kids_live_until, title, until), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** OneTube in a kids profile: the newest videos of the channels a parent approved, and nothing else. */
@Composable
internal fun KidsTubePage(modifier: Modifier, onPlay: (YouTubePlayRequest) -> Unit) {
    val context = LocalContext.current.applicationContext
    val rules by KidsProfiles.active.collectAsStateWithLifecycle()
    val engine: YouTubeViewModel = viewModel(key = "kids") { YouTubeViewModel(context, forKids = true) }
    var videos by remember(rules.tube) { mutableStateOf<List<KidsVideo>?>(null) }
    var failed by remember(rules.tube) { mutableStateOf(false) }
    var again by remember { mutableIntStateOf(0) }
    var opening by remember { mutableStateOf<String?>(null) }
    var broken by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(rules.tube, again) {
        failed = false
        try {
            videos = KidsFeeds.newest(rules.tube, other = engine::uploadsOf)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    val list = videos
    when {
        rules.tube.isEmpty() -> KidsNothing(stringResource(Res.string.kids_no_channels), modifier)
        failed -> Box(modifier.fillMaxSize().clickable { again++ }, contentAlignment = Alignment.Center) { KidsNothing(stringResource(Res.string.kids_tube_failed)) }
        list == null -> KidsWaiting(modifier)
        list.isEmpty() -> KidsNothing(stringResource(Res.string.kids_home_empty), modifier)
        else -> KidsTubeList(modifier, list, opening, broken) { v ->
            if (opening != null) return@KidsTubeList
            opening = v.id
            broken = false
            scope.launch {
                try {
                    onPlay(youTubeFullPlayerRequest(engine.kidsVideo(v)))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    broken = true
                } finally {
                    opening = null
                }
            }
        }
    }
}

@Composable
internal fun KidsTubeList(modifier: Modifier, videos: List<KidsVideo>, opening: String?, broken: Boolean, onPick: (KidsVideo) -> Unit) {
    val colors = MaterialTheme.nuvio.colors
    NuvioScreen(modifier) {
        stickyHeader { NuvioScreenHeader(title = stringResource(Res.string.kids_tube_newest)) }
        if (broken) item { Text(stringResource(Res.string.kids_tube_wont_play), style = MaterialTheme.typography.bodyMedium, color = colors.danger) }
        items(videos.size, key = { videos[it].id }) { at ->
            val v = videos[at]
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(v) }, verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp)).background(colors.surfaceCard), contentAlignment = Alignment.Center) {
                    NuvioAsyncImage(v.image, "", Modifier.fillMaxSize(), ContentScale.Crop)
                    if (opening == v.id) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .5f)), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = colors.accent) }
                }
                Column {
                    Text(v.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val age = v.published.takeIf { it > 0 }?.let { DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString() }
                    Text(listOfNotNull(v.channel, age).joinToString(", "), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun KidsWaiting(modifier: Modifier) = Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = MaterialTheme.nuvio.colors.accent) }
