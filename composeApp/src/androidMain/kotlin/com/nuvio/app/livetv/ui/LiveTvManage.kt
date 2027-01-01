package com.nuvio.app.livetv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.nuvio.app.hub.*
import com.nuvio.app.livetv.model.EpgAssignment
import com.nuvio.app.livetv.model.EpgSourceChannels
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.player.PictureShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** Asks for one line of text (a name, a number). An empty answer clears it. */
@Composable
internal fun TextPromptDialog(
    title: String,
    initial: String,
    hint: String? = null,
    numeric: Boolean = false,
    label: String? = null,
    onOk: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(250); runCatching { focus.requestFocus() } }
    HubSheet(title, onDismiss, hint, footer = {
        HubButton(stringResource(Res.string.action_cancel), Modifier.weight(1f)) { close(onDismiss) }
        HubButton(stringResource(Res.string.action_save), Modifier.weight(1f), primary = true) { close { onOk(text.trim()) } }
    }) {
        HubField(label.orEmpty(), text, 400, focus = focus, keyboard = if (numeric) KeyboardType.Number else KeyboardType.Text) {
            text = if (numeric) it.filter(Char::isDigit).take(5) else it
        }
    }
}

/** What you can do with a channel, from a long press. */
@Composable
internal fun ChannelSheet(
    channel: LiveChannel, favorite: Boolean, shape: PictureShape, title: String?, ownLogo: Boolean,
    onFullScreen: () -> Unit, onMultiview: (() -> Unit)?, onFavorite: () -> Unit, onRecord: (() -> Unit)?, onRemind: (() -> Unit)?,
    onAddToGroup: () -> Unit, onCopyToGroup: () -> Unit, onRemoveFromGroup: (() -> Unit)?, onMove: (() -> Unit)?, onBuilder: (() -> Unit)?,
    onGuide: () -> Unit, onLogo: () -> Unit, onRename: (String?) -> Unit, onNumber: (Int?) -> Unit, onShape: (PictureShape) -> Unit,
    onHide: () -> Unit, onLock: (() -> Unit)?, onDismiss: () -> Unit
) {
    var at by remember { mutableStateOf("") }
    var name by remember { mutableStateOf(channel.name) }
    var number by remember { mutableStateOf(if (channel.number > 0) channel.number.toString() else "") }
    val typing = at == "name" || at == "number"
    HubSheet(
        when (at) {
            "edit" -> stringResource(Res.string.ltv_edit_channel)
            "name" -> stringResource(Res.string.live_tv_ui_rename_channel)
            "number" -> stringResource(Res.string.live_tv_ui_channel_number)
            "shape" -> stringResource(Res.string.live_tv_ui_picture_shape)
            else -> channel.name
        }, onDismiss,
        when (at) {
            "" -> title
            "name" -> stringResource(Res.string.live_tv_ui_leave_it_empty_to_go_back_to_the_playlist_s_name)
            "number" -> stringResource(Res.string.live_tv_ui_leave_it_empty_to_use_the_playlist_s_number)
            else -> channel.name
        },
        onBack = when (at) { "" -> null; "edit" -> ({ at = "" }); else -> ({ at = "edit" }) },
        lead = if (at.isEmpty()) ({ ChannelMark(channel, 44.dp) }) else null,
        footer = if (!typing) null else ({
            HubButton(stringResource(Res.string.action_cancel), Modifier.weight(1f)) { at = "edit" }
            HubButton(stringResource(Res.string.action_save), Modifier.weight(1f), primary = true) {
                close { if (at == "name") onRename(name.trim().ifBlank { null }) else onNumber(number.toIntOrNull()); onDismiss() }
            }
        })
    ) {
        when (at) {
            "name" -> HubField("", name, 200) { name = it }
            "number" -> HubField("", number, 5, keyboard = KeyboardType.Number) { number = it.filter(Char::isDigit) }
            "shape" -> HubGroup(inSheet = true) { PictureShape.entries.forEach { s -> HubChoice(s.label, s == shape) { onShape(s); at = "edit" } } }
            "edit" -> HubGroup(inSheet = true) {
                HubItem(stringResource(Res.string.stream_info_name), icon = Icons.Rounded.Edit, value = channel.name.take(28), opens = true) { at = "name" }
                HubItem(stringResource(Res.string.live_tv_ui_channel_number), icon = Icons.Rounded.Tag, value = channel.number.takeIf { it > 0 }?.toString(), opens = true) { at = "number" }
                HubItem(stringResource(Res.string.ltv_logo), icon = Icons.Rounded.Image, value = if (ownLogo) null else stringResource(Res.string.ltv_its_own), opens = true) { close { onDismiss(); onLogo() } }
                HubItem(stringResource(Res.string.live_tv_ui_guide), icon = Icons.Rounded.CalendarViewWeek, opens = true) { close { onDismiss(); onGuide() } }
                HubItem(stringResource(Res.string.live_tv_ui_picture_shape), icon = Icons.Rounded.AspectRatio, value = shape.label, opens = true) { at = "shape" }
            }
            else -> {
                LiveQuicks(
                    listOfNotNull(
                        LiveQuick(if (favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder, stringResource(Res.string.ltv_favorite), favorite) { close { onDismiss(); onFavorite() } },
                        onRecord?.let { LiveQuick(Icons.Rounded.FiberManualRecord, stringResource(Res.string.live_tv_ui_record)) { close { onDismiss(); it() } } },
                        onRemind?.let { LiveQuick(Icons.Rounded.Notifications, stringResource(Res.string.live_tv_ui_remind_me)) { close { onDismiss(); it() } } },
                        onMultiview?.let { LiveQuick(Icons.Rounded.GridView, stringResource(Res.string.live_tv_ui_multiview)) { close { onDismiss(); it() } } },
                    )
                )
                HubGroup(inSheet = true) {
                    HubItem(stringResource(Res.string.ltv_watch_full_screen), icon = Icons.Rounded.PlayArrow) { close { onDismiss(); onFullScreen() } }
                    HubItem(stringResource(Res.string.ltv_add_to_my_group), icon = Icons.Rounded.CreateNewFolder) { close { onDismiss(); onAddToGroup() } }
                    HubItem(stringResource(Res.string.ltv_copy_to_group), icon = Icons.Rounded.ContentCopy) { close { onDismiss(); onCopyToGroup() } }
                    if (onRemoveFromGroup != null) HubItem(stringResource(Res.string.live_tv_ui_remove_from_this_group), icon = Icons.Rounded.FolderOff) { close { onDismiss(); onRemoveFromGroup() } }
                    if (onMove != null) HubItem(stringResource(Res.string.ltv_change_channel_order), icon = Icons.Rounded.SwapVert) { close { onDismiss(); onMove() } }
                    if (onBuilder != null) HubItem(stringResource(Res.string.ltv_change_what_it_plays), icon = Icons.Rounded.DashboardCustomize) { close { onDismiss(); onBuilder() } }
                    HubItem(stringResource(Res.string.ltv_edit_channel), sub = stringResource(Res.string.ltv_edit_channel_line), icon = Icons.Rounded.Edit, opens = true) { at = "edit" }
                }
                HubGroup(inSheet = true) {
                    if (onLock != null) HubItem(stringResource(Res.string.ltv_lock_its_group), icon = Icons.Rounded.Lock) { close { onDismiss(); onLock() } }
                    HubItem(stringResource(Res.string.live_tv_ui_hide_channel), sub = stringResource(Res.string.ltv_bring_back_line), icon = Icons.Rounded.VisibilityOff, bad = true) { close { onDismiss(); onHide() } }
                }
            }
        }
    }
}

/** What you can do with a group, from a long press. */
@Composable
internal fun GroupSheet(
    group: LiveGroup, locked: Boolean, onOpen: (() -> Unit)?, onGuide: (() -> Unit)?, onRename: (String?) -> Unit, onOrder: () -> Unit, onLock: () -> Unit,
    onHide: () -> Unit, onDelete: (() -> Unit)?, onDismiss: () -> Unit
) {
    var at by remember { mutableStateOf("") }
    var name by remember { mutableStateOf(group.title) }
    HubSheet(
        when (at) { "name" -> stringResource(Res.string.live_tv_ui_rename_group); "delete" -> stringResource(Res.string.ltv_delete_named, group.title); else -> group.title }, onDismiss,
        when (at) {
            "name" -> stringResource(Res.string.live_tv_ui_leave_it_empty_to_go_back_to_the_playlist_s_name)
            "delete" -> stringResource(Res.string.ltv_delete_group_line)
            else -> channelsText( group.count)
        },
        onBack = if (at.isEmpty()) null else ({ at = "" }),
        lead = if (at.isEmpty()) ({ LiveMark(if (onDelete != null) Icons.Rounded.Folder else Icons.Rounded.Tv) }) else null,
        footer = when (at) {
            "name" -> ({
                HubButton(stringResource(Res.string.action_cancel), Modifier.weight(1f)) { at = "" }
                HubButton(stringResource(Res.string.action_save), Modifier.weight(1f), primary = true) { close { onRename(name.trim().ifBlank { null }); onDismiss() } }
            })
            "delete" -> ({
                HubButton(stringResource(Res.string.action_cancel), Modifier.weight(1f)) { at = "" }
                HubButton(stringResource(Res.string.action_delete), Modifier.weight(1f), bad = true) { close { onDelete?.invoke(); onDismiss() } }
            })
            else -> null
        }
    ) {
        if (at == "name") HubField("", name, 200) { name = it }
        if (at.isEmpty()) {
            if (onOpen != null || onGuide != null) HubGroup(inSheet = true) {
                if (onOpen != null) HubItem(stringResource(Res.string.ltv_open), icon = Icons.AutoMirrored.Rounded.FormatListBulleted) { close { onDismiss(); onOpen() } }
                if (onGuide != null) HubItem(stringResource(Res.string.ltv_open_in_guide), icon = Icons.Rounded.CalendarViewWeek) { close { onDismiss(); onGuide() } }
            }
            HubGroup(inSheet = true) {
                HubItem(stringResource(Res.string.live_tv_ui_rename), icon = Icons.Rounded.Edit, opens = true) { at = "name" }
                HubItem(stringResource(Res.string.ltv_change_group_order), icon = Icons.Rounded.SwapVert, opens = true) { close { onDismiss(); onOrder() } }
                HubItem(stringResource(if (locked) Res.string.live_tv_ui_remove_pin_lock else Res.string.live_tv_ui_lock_with_pin), icon = if (locked) Icons.Rounded.LockOpen else Icons.Rounded.Lock) { close { onDismiss(); onLock() } }
            }
            HubGroup(inSheet = true) {
                if (onDelete != null) HubItem(stringResource(Res.string.live_tv_ui_delete_this_group), icon = Icons.Rounded.Delete, bad = true) { at = "delete" }
                else HubItem(stringResource(Res.string.live_tv_ui_hide_group), sub = stringResource(Res.string.ltv_bring_back_line), icon = Icons.Rounded.VisibilityOff, bad = true) { close { onDismiss(); onHide() } }
            }
        }
    }
}

/** A four-digit PIN: asks for it, or sets a new one when [setting]. */
@Composable
internal fun PinDialog(
    title: String,
    setting: Boolean = false,
    expected: String? = null,
    onPin: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    // A phone on its side has no room for four rows.
    val low = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 480
    HubSheet(
        title, onDismiss, if (setting) stringResource(Res.string.live_tv_ui_choose_four_digits_you_ll_need_them_to_open_locked_groups) else null,
        footer = if (!setting) null else ({
            HubButton(stringResource(Res.string.live_tv_ui_set_pin), Modifier.weight(1f), primary = true, enabled = pin.length == 4) { close { onPin(pin) } }
        })
    ) {
        val typed = stringResource(Res.string.ltv_digits_typed, pin.length)
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).semantics { contentDescription = typed }, Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally)) {
            repeat(4) { i ->
                val color = if (wrong) Hub.bad else Hub.text
                Box(Modifier.size(16.dp).clip(CircleShape).then(if (i < pin.length) Modifier.background(color) else Modifier.border(2.dp, if (wrong) Hub.bad else Hub.muted, CircleShape)))
            }
        }
        // Always there, so the keys don't jump when it has something to say.
        HubText(if (wrong) stringResource(Res.string.live_tv_ui_that_pin_is_wrong) else "", Modifier.fillMaxWidth(), 14, color = Hub.bad, align = androidx.compose.ui.text.style.TextAlign.Center)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            (if (low) listOf("123456", "7890<") else listOf("123", "456", "789", " 0<")).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(if (low) 14.dp else 22.dp)) {
                    row.forEach { k ->
                        if (k == ' ') { Spacer(Modifier.size(66.dp)); return@forEach }
                        Box(
                            Modifier.size(66.dp).clip(CircleShape).background(if (k == '<') androidx.compose.ui.graphics.Color.Transparent else Hub.text.copy(alpha = .1f)).clickable(role = Role.Button) {
                                wrong = false
                                if (k == '<') { pin = pin.dropLast(1); return@clickable }
                                if (pin.length >= 4) return@clickable
                                pin += k
                                if (!setting && pin.length == 4) {
                                    val done = pin
                                    if (expected != null && done != expected) { wrong = true; pin = "" } else close { onPin(done) }
                                }
                            }, contentAlignment = Alignment.Center
                        ) {
                            if (k == '<') HubIcon(Icons.AutoMirrored.Rounded.Backspace, label = stringResource(Res.string.action_delete)) else HubText(k.toString(), size = 26, weight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

/** Hidden groups and channels, with a way to bring them back. */
@Composable
internal fun HiddenDialog(
    groups: List<Pair<String, String>>,
    channels: List<LiveChannel>,
    onShowGroup: (String) -> Unit,
    onShowChannel: (String) -> Unit,
    onShowAll: () -> Unit,
    onDismiss: () -> Unit,
) = LiveFullPage(stringResource(Res.string.ltv_hidden_channels), onDismiss, actions = {
    if (groups.isNotEmpty() || channels.isNotEmpty()) LiveTopButton(stringResource(Res.string.live_tv_ui_show_all), onClick = onShowAll)
}) {
    if (groups.isEmpty() && channels.isEmpty()) { LiveNothing(stringResource(Res.string.ltv_nothing_hidden_line)); return@LiveFullPage }
    val show = stringResource(Res.string.layout_ratings_show)
    LazyColumn(Modifier.weight(1f), contentPadding = hubEnd()) {
        if (channels.isNotEmpty()) item { HubHeading(stringResource(Res.string.live_tv_section_channels), first = true) }
        items(channels, key = { "c" + it.key }) { c ->
            HubItem(c.name, sub = c.group, lead = { ChannelMark(c) }, end = { HubButton(show, small = true) { onShowChannel(c.key) } }, onClick = null)
            HubLine()
        }
        if (groups.isNotEmpty()) item { HubHeading(stringResource(Res.string.live_tv_ui_groups), first = channels.isEmpty()) }
        items(groups, key = { "g" + it.first }) { (id, title) ->
            HubItem(title, lead = { LiveMark(Icons.Rounded.Tv) }, end = { HubButton(show, small = true) { onShowGroup(id) } }, onClick = null)
            HubLine()
        }
    }
}

/** Choose which guide channel feeds a playlist channel. */
@Composable
internal fun GuidePickerDialog(
    channelName: String,
    sources: List<EpgSourceChannels>,
    onPick: (EpgAssignment?) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf(channelName.take(20)) }
    val results by produceState(emptyList<Pair<EpgAssignment, Pair<String, String>>>(), sources, query) {
        val q = query.trim().lowercase()
        if (q.length < 2) { value = emptyList(); return@produceState }
        delay(150)
        value = withContext(Dispatchers.Default) {
            sources.flatMap { src ->
                src.channels.filter { e -> e.id.lowercase().contains(q) || e.names.any { it.lowercase().contains(q) } }
                    .take(40).map { e -> EpgAssignment(src.sourceId, e.id) to ((e.names.firstOrNull() ?: e.id) to src.name) }
            }.take(80).distinctBy { it.first }
        }
    }
    LiveFullPage(stringResource(Res.string.live_tv_ui_guide_for, channelName), onDismiss) {
        HubSearch(query, stringResource(Res.string.live_tv_ui_search_the_guide), Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { query = it }
        LazyColumn(Modifier.weight(1f), contentPadding = hubEnd()) {
            item {
                LiveRows(Modifier.padding(top = 6.dp, bottom = 10.dp)) {
                    HubItem(stringResource(Res.string.live_tv_ui_automatic_let_the_app_match_it), icon = Icons.Rounded.AutoAwesome) { onPick(null) }
                    HubItem(stringResource(Res.string.live_tv_ui_no_guide_for_this_channel), icon = Icons.Rounded.Block) { onPick(EpgAssignment.None) }
                }
            }
            items(results, key = { it.first.toString() }) { (a, label) -> HubItem(label.first, sub = label.second, icon = Icons.Rounded.CalendarViewWeek) { onPick(a) }; HubLine() }
            if (results.isEmpty() && query.trim().length >= 2) item { LiveNothing(stringResource(Res.string.ltv_nothing_found)) }
        }
    }
}
