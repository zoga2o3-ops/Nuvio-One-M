package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.nuvio.app.features.discord.DiscordHost
import com.nuvio.app.features.discord.DiscordVideo

/** Lets Discord ask what this player plays, for as long as it is there. */
@Composable
internal fun PlayerScreenRuntime.BindDiscordEffects() {
    DisposableEffect(this) {
        val ask: () -> DiscordVideo? = ::discordVideo
        DiscordHost.video = ask
        onDispose { if (DiscordHost.video === ask) DiscordHost.video = null }
    }
}

private fun PlayerScreenRuntime.discordVideo(): DiscordVideo? {
    val now = playbackSnapshot
    return DiscordVideo(
        title = title.ifBlank { activeStreamTitle }.trim(),
        type = contentType ?: parentMetaType,
        contentId = parentMetaId,
        channel = if (isLiveTvPlayback) activeVideoId.orEmpty() else null,
        live = isLiveTvPlayback,
        season = activeSeasonNumber,
        episode = activeEpisodeNumber,
        episodeName = activeEpisodeTitle,
        pictures = if (isLiveTvPlayback) listOf(activeLogo) else listOf(poster, background),
        sourceUrl = activeSourceUrl,
        positionMs = now.positionMs,
        durationMs = now.durationMs,
        playing = now.isPlaying,
        loading = now.isLoading,
    )
}
