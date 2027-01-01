package com.nuvio.app.livetv.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.nuvio.app.hub.*
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** One row in the group picker. */
internal data class GroupChoice(
    val id: String,
    val title: String,
    val count: Int = 0,
    val locked: Boolean = false,
)

/** Which group the channel list shows, with a search box because playlists can bring hundreds. */
@Composable
internal fun GroupPickerDialog(
    choices: List<GroupChoice>,
    selected: String,
    onSelect: (String) -> Unit,
    onHidden: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    var find by remember { mutableStateOf("") }
    LiveFullPage(stringResource(Res.string.live_tv_ui_groups), onDismiss, actions = {
        if (onHidden != null) LiveTopButton(stringResource(Res.string.settings_homescreen_hidden), onClick = onHidden)
    }) {
        HubSearch(find, stringResource(Res.string.ltv_search_groups), Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { find = it }
        LazyColumn(Modifier.weight(1f), contentPadding = hubEnd()) {
            items(choices.filter { find.isBlank() || it.title.contains(find.trim(), true) }, key = { it.id }) { c ->
                HubItem(
                    c.title, sub = if (c.count > 0) channelsText( c.count) else null, on = c.id == selected, role = Role.RadioButton,
                    end = { if (c.locked) HubIcon(Icons.Rounded.Lock, Hub.muted, 18.dp) else HubTick(c.id == selected, round = true) }
                ) { onSelect(c.id) }
                HubLine()
            }
        }
    }
}
