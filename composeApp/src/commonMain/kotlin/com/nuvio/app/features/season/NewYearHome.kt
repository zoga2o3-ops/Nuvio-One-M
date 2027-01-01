package com.nuvio.app.features.season

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.nuvio.app.core.drive.createDriveKeyValueStore
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.kids.KidsWatch
import com.nuvio.app.features.player.MiniPlayerController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.new_year_words
import org.jetbrains.compose.resources.stringResource

/** The New Year fireworks over Home's big picture. [visible]: Home is the page on screen. */
@Composable
internal fun NewYearHome(visible: Boolean, wide: Boolean, modifier: Modifier) {
    val store = remember { createDriveKeyValueStore("season") }
    // Nothing is asked for outside these days, or once they were seen.
    val due = remember { NewYear.inSeason(KidsWatch.clock().day) && !store.getBoolean(NewYear.PLAYED, false) }
    if (!due || !visible) return
    NewYearSky(
        stringResource(Res.string.new_year_words), if (wide) NewYearPlace.Wide else NewYearPlace.Upright, few = false, modifier,
        mayPlay = {
            !MiniPlayerController.isActive && withTimeoutOrNull(8_000) {
                try {
                    NewYear.wanted(httpGetText(NewYear.ADDRESS))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    false
                }
            } == true
        },
        onPlayed = { store.putBoolean(NewYear.PLAYED, true) }
    )
}
