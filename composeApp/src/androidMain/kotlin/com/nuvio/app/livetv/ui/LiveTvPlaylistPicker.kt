package com.nuvio.app.livetv.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.nuvio.app.hub.*
import com.nuvio.app.livetv.model.PlaylistSource
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * The Playlists button in the Live TV header: a small card to choose which playlist the
 * channel list shows, without opening the full playlist manager.
 */
@Composable
internal fun PlaylistPickerDialog(
    playlists: List<PlaylistSource>,
    channelCounts: Map<String, Int>,
    selected: String?,
    onSelect: (String?) -> Unit,
    onManage: () -> Unit,
    onDismiss: () -> Unit,
) {
    HubSheet(stringResource(Res.string.live_tv_ui_playlists), onDismiss, stringResource(Res.string.ltv_pick_playlist)) {
        HubGroup(inSheet = true) {
            HubChoice(stringResource(Res.string.live_tv_ui_all_playlists), selected == null, channelsText( channelCounts.values.sum())) { close { onSelect(null) } }
            playlists.filter { it.enabled }.forEach { p ->
                HubChoice(p.name, selected == p.id, channelsText( channelCounts[p.id] ?: p.channelCount) + ", " + playlistKind(p)) { close { onSelect(p.id) } }
            }
        }
        HubButton(stringResource(Res.string.live_tv_ui_manage_playlists), Modifier.fillMaxWidth()) { close(onManage) }
    }
}
