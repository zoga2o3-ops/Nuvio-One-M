package com.nuvio.app.livetv.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.ui.Modifier
import com.nuvio.app.hub.*
import com.nuvio.app.livetv.LiveTv
import com.nuvio.app.livetv.sync.CloudChoice
import com.nuvio.app.livetv.sync.CloudPrompt
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * The one-time Setup Sync question, shown over Live TV when a Nuvio account is signed in.
 * A device with its own setup is never changed without an answer.
 */
@Composable
fun LiveTvCloudPrompt() {
    val context = LocalContext.current.applicationContext
    val sync = remember(context) { LiveTv.get(context).cloudSync }
    val state by sync.state.collectAsStateWithLifecycle()

    when (state.prompt) {
        CloudPrompt.BACK_UP -> HubSheet(
            stringResource(Res.string.live_tv_ui_save_your_live_tv_setup), { sync.answerBackUp(false) },
            stringResource(Res.string.live_tv_ui_keep_your_playlists_guides_favorites_sports_and_calendar_cho),
            footer = {
                HubButton(stringResource(Res.string.live_tv_ui_not_now), Modifier.weight(1f)) { close { sync.answerBackUp(false) } }
                HubButton(stringResource(Res.string.live_tv_ui_save_my_setup), Modifier.weight(1f), primary = true) { close { sync.answerBackUp(true) } }
            }
        ) {}
        CloudPrompt.CHOOSE -> HubSheet(
            stringResource(Res.string.live_tv_ui_you_have_a_saved_live_tv_setup), { sync.answerChoose(CloudChoice.LATER) },
            stringResource(Res.string.live_tv_ui_this_device_has_its_own_setup_too_combine_keeps_the_playlist),
            footer = { HubButton(stringResource(Res.string.live_tv_ui_not_now), Modifier.weight(1f)) { close { sync.answerChoose(CloudChoice.LATER) } } }
        ) {
            HubGroup(inSheet = true) {
                HubItem(stringResource(Res.string.live_tv_ui_combine_both), sub = stringResource(Res.string.ltv_combine_line), icon = Icons.Rounded.Add) { close { sync.answerChoose(CloudChoice.COMBINE) } }
                HubItem(stringResource(Res.string.live_tv_ui_use_saved), sub = stringResource(Res.string.ltv_use_saved_line), icon = Icons.Rounded.CloudDownload) { close { sync.answerChoose(CloudChoice.USE_SAVED) } }
            }
        }
        null -> Unit
    }
}
