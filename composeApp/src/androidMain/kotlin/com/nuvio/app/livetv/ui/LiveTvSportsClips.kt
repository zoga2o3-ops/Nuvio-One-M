package com.nuvio.app.livetv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.youtube.YouTubeHost
import com.nuvio.app.livetv.sports.SportsRepository
import com.nuvio.app.livetv.sports.SportsVideo
import com.nuvio.app.youtube.YouTubeViewModel
import com.nuvio.app.youtube.youTubeFullPlayerRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.sports_clip_failed
import org.jetbrains.compose.resources.getString

/** Where a video comes from, in the words the app uses. Saved lists can still have the old name. */
internal val SportsVideo.shownSource: String get() = if (youtubeId != null) "OneTube" else source

/** Starts a game's videos. A OneTube video's page isn't a stream, so its links are looked up first. */
@Stable
internal class ClipPlayer(private val scope: CoroutineScope, private val open: suspend (SportsVideo) -> Boolean) {
    /** The video being looked up. */
    var opening by mutableStateOf<String?>(null)
        private set

    fun play(video: SportsVideo) {
        if (opening != null) return
        opening = video.id
        scope.launch {
            try {
                val ok = try { open(video) } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
                if (!ok) NuvioToastController.show(getString(Res.string.sports_clip_failed))
            } finally {
                opening = null
            }
        }
    }
}

@Composable
internal fun rememberClipPlayer(repo: SportsRepository, playVideo: (String, String) -> Unit): ClipPlayer {
    val context = LocalContext.current.applicationContext
    // Only its lookup is used here; this way it doesn't load OneTube's feeds.
    val engine: YouTubeViewModel = viewModel(key = "sports-clips") { YouTubeViewModel(context, forKids = true) }
    val play by rememberUpdatedState(playVideo)
    val scope = rememberCoroutineScope()
    return remember(repo, engine) {
        ClipPlayer(scope) { video ->
            val id = video.youtubeId
            if (id != null) {
                val request = youTubeFullPlayerRequest(engine.video(id, video.title))
                YouTubeHost.openOnTop?.let { it(request); true } ?: false
            } else {
                repo.highlightUrl(video)?.takeIf { it.isNotBlank() }?.let { play(it, video.title); true } ?: false
            }
        }
    }
}
