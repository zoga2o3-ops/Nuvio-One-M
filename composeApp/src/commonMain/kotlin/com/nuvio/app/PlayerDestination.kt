package com.nuvio.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.party.PartyMedia
import com.nuvio.app.features.player.ExternalPlayerIntentResult
import com.nuvio.app.features.player.ExternalPlayerPlatform
import com.nuvio.app.features.player.PlayerLaunch
import com.nuvio.app.features.player.PlayerLaunchStore
import com.nuvio.app.features.player.PlayerScreen
import com.nuvio.app.features.watchprogress.ResumePromptRepository
import com.nuvio.app.navigation.DetailRoute
import com.nuvio.app.navigation.NuvioNavigator
import com.nuvio.app.navigation.PlayerRoute
import kotlinx.coroutines.launch

@Composable
internal fun PlayerDestination(
    route: PlayerRoute,
    navController: NuvioNavigator,
    externalPlayerId: String?,
    externalPlayerNotConfiguredText: String,
    externalPlayerFailedText: String,
    onExternalPlayerLaunch: (PlayerLaunch) -> Unit,
    launchExternalPlayer: (ExternalPlayerIntentResult.Success) -> Boolean,
    openExternalStreamUrl: (String) -> Boolean,
    onOpenPartyMedia: (PartyMedia) -> Unit,
    onBackOverride: (() -> Unit)? = null,
) {
    val guardedOnBack = rememberGuardedPopBackStack(navController, route)
    val onBack = onBackOverride ?: guardedOnBack
    val launch = remember(route.launchId) { PlayerLaunchStore.get(route.launchId) }
    if (launch == null) {
        LaunchedEffect(route.launchId) {
            onBack()
        }
        Box(modifier = Modifier.fillMaxSize())
        return
    }
    LaunchedEffect(launch.videoId) {
        launch.videoId?.let { ResumePromptRepository.markPlayerEntered(it) }
    }
    val channelScope = rememberCoroutineScope()
    var channelMoving by remember(route.launchId) { mutableStateOf(false) }
    PlayerScreen(
        profileId = launch.profileId,
        title = launch.title,
        sourceUrl = launch.sourceUrl,
        sourceAudioUrl = launch.sourceAudioUrl,
        sourceHeaders = launch.sourceHeaders,
        sourceResponseHeaders = launch.sourceResponseHeaders,
        externalSubtitles = launch.externalSubtitles,
        streamType = launch.streamType,
        logo = launch.logo,
        poster = launch.poster,
        background = launch.background,
        seasonNumber = launch.seasonNumber,
        episodeNumber = launch.episodeNumber,
        episodeTitle = launch.episodeTitle,
        episodeThumbnail = launch.episodeThumbnail,
        streamTitle = launch.streamTitle,
        streamSubtitle = launch.streamSubtitle,
        initialBingeGroup = launch.bingeGroup,
        pauseDescription = launch.pauseDescription,
        providerName = launch.providerName,
        providerAddonId = launch.providerAddonId,
        contentType = launch.contentType,
        videoId = launch.videoId,
        parentMetaId = launch.parentMetaId,
        parentMetaType = launch.parentMetaType,
        torrentInfoHash = launch.torrentInfoHash,
        torrentFileIdx = launch.torrentFileIdx,
        torrentFilename = launch.torrentFilename,
        torrentTrackers = launch.torrentTrackers,
        initialPositionMs = launch.initialPositionMs,
        initialProgressFraction = launch.initialProgressFraction,
        contentLanguage = launch.contentLanguage,
        subtitleExtras = launch.subtitleExtras,
        launchId = route.launchId,
        sourceFilename = launch.sourceFilename,
        stream = launch.stream,
        sourceFromLinkCache = launch.sourceFromLinkCache,
        sourceAutoSelected = launch.sourceAutoSelected,
        isVod = launch.providerVod,
        providerNextEpisode = launch.providerNextEpisode,
        providerFollowingEpisodes = launch.providerFollowingEpisodes,
        isChannel = launch.channelRequest != null,
        channelCutMs = launch.channelCutMs,
        channelMovieId = launch.channelMovieId,
        onOpenProviderEpisode = channel@{ next ->
            val following = launch.channelRequest
            if (following != null) {
                if (channelMoving) return@channel
                channelMoving = true
                channelScope.launch {
                    val show = try {
                        com.nuvio.app.features.livetv.LiveTvHost.seriesResolve?.invoke(following)
                    } finally {
                        channelMoving = false
                    } ?: return@launch
                    val showLaunch = launch.copy(
                        title = show.title,
                        sourceUrl = show.url,
                        sourceHeaders = show.headers,
                        externalSubtitles = show.externalSubtitles,
                        streamTitle = show.title,
                        streamSubtitle = show.subtitle,
                        seasonNumber = show.vodSeason,
                        episodeNumber = show.vodEpisode,
                        episodeTitle = show.vodEpisodeTitle,
                        initialPositionMs = show.startPositionMs ?: 0L,
                        initialProgressFraction = null,
                        providerNextEpisode = show.vodNext,
                        channelRequest = show.channelRequest,
                        channelCutMs = show.channelCutMs,
                        channelMovieId = show.channelMovieId,
                    )
                    // Takes this show's place: Back leaves the channel, however long it has been on.
                    navController.navigate(PlayerRoute(launchId = PlayerLaunchStore.put(showLaunch), title = showLaunch.title)) {
                        popUpTo<PlayerRoute> { inclusive = true }
                    }
                }
                return@channel
            }
            val nextLaunch = launch.copy(
                title = next.title,
                sourceUrl = next.url,
                poster = next.poster,
                background = next.poster,
                streamTitle = next.title,
                streamSubtitle = null,
                videoId = next.url,
                parentMetaId = "livetv:" + next.url,
                seasonNumber = next.season,
                episodeNumber = next.episode,
                episodeTitle = null,
                initialPositionMs = 0L,
                initialProgressFraction = null,
                providerVod = true,
                providerNextEpisode = launch.providerFollowingEpisodes.firstOrNull(),
                providerFollowingEpisodes = launch.providerFollowingEpisodes.drop(1),
            )
            val nextId = PlayerLaunchStore.put(nextLaunch)
            navController.navigate(PlayerRoute(launchId = nextId, title = next.title))
        },
        onBack = onBack,
        onOpenInExternalPlayer = { request ->
            val playerLaunch = PlayerLaunch(
                profileId = launch.profileId,
                title = launch.title,
                sourceUrl = request.sourceUrl,
                sourceHeaders = request.sourceHeaders,
                logo = launch.logo,
                poster = launch.poster,
                background = launch.background,
                seasonNumber = launch.seasonNumber,
                episodeNumber = launch.episodeNumber,
                episodeTitle = launch.episodeTitle,
                episodeThumbnail = launch.episodeThumbnail,
                streamTitle = request.streamTitle ?: launch.streamTitle,
                streamSubtitle = launch.streamSubtitle,
                bingeGroup = launch.bingeGroup,
                pauseDescription = launch.pauseDescription,
                providerName = launch.providerName,
                providerAddonId = launch.providerAddonId,
                contentType = launch.contentType,
                videoId = launch.videoId,
                parentMetaId = launch.parentMetaId,
                parentMetaType = launch.parentMetaType,
                initialPositionMs = request.resumePositionMs,
                subtitleExtras = launch.subtitleExtras,
            )
            onExternalPlayerLaunch(playerLaunch)
            val intentResult = ExternalPlayerPlatform.buildIntent(
                request = request,
                playerId = externalPlayerId,
            )
            when (intentResult) {
                is ExternalPlayerIntentResult.Success -> {
                    val launched = launchExternalPlayer(intentResult)
                    if (!launched) {
                        NuvioToastController.show(externalPlayerFailedText)
                    } else if (externalPlayerId == "infuse") {
                        onBack()
                    }
                }
                ExternalPlayerIntentResult.NotConfigured -> {
                    NuvioToastController.show(externalPlayerNotConfiguredText)
                }
                ExternalPlayerIntentResult.Failed -> {
                    NuvioToastController.show(externalPlayerFailedText)
                }
            }
        },
        onOpenExternalUrl = { url ->
            openExternalStreamUrl(url)
        },
        onOpenMetaDetails = { preview ->
            onBack()
            navController.navigate(
                DetailRoute(
                    type = preview.type,
                    id = preview.id,
                    title = preview.name,
                ),
            )
        },
        onOpenPartyMedia = onOpenPartyMedia,
        modifier = Modifier.fillMaxSize(),
    )
}
