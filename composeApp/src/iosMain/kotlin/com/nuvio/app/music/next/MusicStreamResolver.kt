package com.nuvio.app.music.next

import android.content.Context
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class MusicUnplayable(message: String, val lasting: Boolean) : IllegalStateException(message)

data class ResolvedMusicStream(
    val videoId: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val mimeType: String? = null,
    val carriesVideo: Boolean = false,
    val cacheKey: String? = null,
    val sourceName: String? = null,
    val lookedUpAt: Long = musicElapsedRealtimeMs(),
    val audioOnly: Boolean = false,
) {
    val isFresh: Boolean get() = musicElapsedRealtimeMs() - lookedUpAt < 20 * 60 * 1000L
}

/**
 * iOS stream-info facade. Playback itself is performed by the established AVPlayer engine; the source selector
 * and signal-path screen read the same provider catalogue while live stream probing is wired to the iOS engine.
 */
object MusicStreamResolver {
    private val _missed = MutableStateFlow<SourceMiss?>(null)
    val missed: StateFlow<SourceMiss?> = _missed.asStateFlow()
    var pickedProviderId: String? = null
        private set

    fun init(context: Context) = Unit

    fun providerOptionsFor(song: Song): List<MusicStreamProvider> {
        val addons = MusicAddonRegistry.configs.value.map {
            ProviderAddon(
                id = it.id,
                name = it.displayName,
                enabled = it.enabled,
                requiresLossless = it.requiresLossless,
            )
        }
        val isLocal = song.localUri != null || song.localPath != null ||
            song.videoId.startsWith("local:") || song.videoId.startsWith("webdav:") || song.videoId.startsWith("navidrome:")
        return streamProviderOptions(
            videoId = song.videoId,
            isVideo = song.isVideo,
            isLocal = isLocal,
            monochromeOn = MusicMonochrome.enabled,
            dataSaverActive = MusicSettings.dataSaverActive.value,
            addons = addons,
        )
    }

    fun checkSources(song: Song, providerIds: List<String>) {
        for (providerId in providerIds) {
            MusicSourceProbe.lookup(song.videoId, providerId) { null }
        }
    }

    fun activeStream(videoId: String): ResolvedMusicStream? = null
}
