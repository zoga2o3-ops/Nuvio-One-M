package com.nuvio.app.livetv.ui

import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.hub.*
import com.nuvio.app.livetv.data.PlaylistFilePick
import com.nuvio.app.livetv.data.PlaylistUploads
import com.nuvio.app.livetv.data.StalkerClient
import com.nuvio.app.livetv.data.addonCatalogPlaylist
import com.nuvio.app.livetv.model.EpgSource
import com.nuvio.app.livetv.model.PlaylistAccount
import com.nuvio.app.livetv.model.PlaylistSource
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** What kind of playlist it is, in a word. */
@Composable
internal fun playlistKind(p: PlaylistSource): String = when {
    p.isAddon -> stringResource(Res.string.ltv_kind_addon)
    p.isStalker -> stringResource(Res.string.live_tv_ui_stalker_portal)
    p.isXtream -> "Xtream"
    PlaylistUploads.isUpload(p.url) -> stringResource(Res.string.ltv_kind_file)
    else -> "M3U"
}

private fun playlistIcon(p: PlaylistSource): ImageVector = when {
    p.isAddon -> Icons.Rounded.Extension
    p.isStalker -> Icons.Rounded.Router
    p.isXtream -> Icons.Rounded.Person
    PlaylistUploads.isUpload(p.url) -> Icons.Rounded.Description
    else -> Icons.Rounded.Link
}

@Composable
private fun updated(at: Long): String = if (at <= 0L) stringResource(Res.string.live_tv_ui_waiting_for_the_first_update)
else stringResource(Res.string.ltv_updated_at, DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString())

/** Your playlists and guides: what is in them, which this profile shows, and adding or removing one. */
@Composable
internal fun LiveTvSourcesPage(vm: LiveTvViewModel, onDismiss: () -> Unit) {
    val all by vm.playlists.collectAsStateWithLifecycle()
    // The list the 24/7 channels are kept in has no link, so it isn't one of yours to look after here.
    val playlists = all.filterNot { it.isSeries }
    val epgs by vm.epgSources.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val user by vm.user.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<String?>(null) }
    var openGuide by remember { mutableStateOf<String?>(null) }
    var edit by remember { mutableStateOf<String?>(null) }
    var page by remember { mutableStateOf<String?>(null) }
    fun shown(p: PlaylistSource) = p.enabled && p.id !in user.hiddenPlaylists
    fun show(p: PlaylistSource, on: Boolean) {
        if (on && !p.enabled) vm.setPlaylistEnabled(p.id, true)
        vm.setPlaylistVisible(p.id, on)
    }

    LiveFullPage(
        stringResource(Res.string.ltv_playlists_and_guides), onDismiss,
        if (status.loading) status.message?.takeIf { it.isNotBlank() } ?: stringResource(Res.string.live_tv_ui_working) else null,
        actions = { if (all.isNotEmpty() || epgs.isNotEmpty()) HubIconButton(Icons.Rounded.Refresh, stringResource(Res.string.live_tv_ui_update_all)) { vm.refresh() } }
    ) {
        LiveScroll {
            HubHeading(stringResource(Res.string.live_tv_ui_playlists), first = true, end = if (playlists.isEmpty()) null else ({ HubText(stringResource(Res.string.ltv_shown_on_profile), size = 13, color = Hub.muted) }))
            LiveRows {
                playlists.forEach { p ->
                    val line = listOfNotNull(
                        channelsText( p.channelCount).takeIf { p.channelCount > 0 }, playlistKind(p),
                        stringResource(Res.string.compose_action_off).takeIf { !p.enabled }
                    ).joinToString(", ")
                    val more = p.lastError ?: listOfNotNull(updated(p.lastUpdatedMs), accounts[p.id]?.expiryLabel()?.let { stringResource(Res.string.live_tv_ui_expires, it) }).joinToString(". ")
                    HubItem(
                        p.name, sub = line + "\n" + more, lead = { LiveMark(playlistIcon(p)) }, subColor = if (p.lastError != null) Hub.bad else Hub.muted,
                        end = { LiveSwitch(shown(p), stringResource(Res.string.ltv_show_on_profile) + ", " + p.name) { show(p, it) } }
                    ) { open = p.id }
                }
                HubItem(stringResource(Res.string.live_tv_ui_add_a_playlist), icon = Icons.Rounded.Add) { page = "add" }
            }
            HubHeading(stringResource(Res.string.live_tv_ui_guide_sources))
            LiveRows {
                epgs.forEach { g ->
                    HubItem(
                        g.name, sub = g.lastError ?: listOfNotNull(stringResource(Res.string.ltv_shows_count, g.programCount).takeIf { g.programCount > 0 }, updated(g.lastUpdatedMs)).joinToString(", "),
                        lead = { LiveMark(Icons.Rounded.CalendarViewWeek) }, subColor = if (g.lastError != null) Hub.bad else Hub.muted,
                        end = { LiveSwitch(g.enabled, g.name) { vm.setEpgEnabled(g.id, it) } }
                    ) { openGuide = g.id }
                }
                HubItem(stringResource(Res.string.live_tv_ui_add_a_guide), sub = stringResource(Res.string.ltv_add_guide_line), icon = Icons.Rounded.Add) { page = "guide" }
            }
            HubHeading(stringResource(Res.string.compose_settings_page_addons))
            LiveRows { HubItem(stringResource(Res.string.ltv_channels_from_addons), sub = stringResource(Res.string.live_tv_addon_channels_hint), icon = Icons.Rounded.Extension, opens = true) { page = "addons" } }
        }
    }

    // A newer file for a playlist that came from a file.
    val context = LocalContext.current
    var newerFor by rememberSaveable { mutableStateOf<String?>(null) }
    val unreadable = stringResource(Res.string.live_tv_settings_pick_file_failed)
    val newerPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val p = all.firstOrNull { it.id == newerFor }
        newerFor = null
        if (uri != null && p != null) vm.addM3uFile(context, p.name, uri, p.id) { ok -> if (!ok) tell(context, unreadable) }
    }
    playlists.firstOrNull { it.id == open }?.let { p ->
        PlaylistSheet(
            p, accounts[p.id], shown(p), onUpdate = { if (PlaylistUploads.isUpload(p.url)) { newerFor = p.id; newerPicker.launch(arrayOf("*/*")) } else vm.refreshOne(p.id) }, onEdit = { edit = p.id }, onShow = { show(p, it) },
            onUse = { vm.setPlaylistEnabled(p.id, it) }, onRemove = { vm.removePlaylist(p.id) }, onDismiss = { open = null }
        )
    }
    epgs.firstOrNull { it.id == openGuide }?.let { g -> GuideSheet(g, { vm.refreshOne(g.id) }, { vm.removeEpg(g.id) }) { openGuide = null } }
    playlists.firstOrNull { it.id == edit }?.let { p -> PlaylistEditPage(p, { vm.updatePlaylist(it); edit = null }) { edit = null } }
    when (page) {
        "add" -> AddPlaylistDialog({ page = null }, vm)
        "guide" -> AddEpgDialog({ page = null }) { name, url -> vm.addEpg(name, url); page = null }
        "addons" -> AddonChannelsPage(vm) { page = null }
    }
}

@Composable
private fun PlaylistSheet(
    p: PlaylistSource, account: PlaylistAccount?, shown: Boolean, onUpdate: () -> Unit, onEdit: () -> Unit, onShow: (Boolean) -> Unit, onUse: (Boolean) -> Unit,
    onRemove: () -> Unit, onDismiss: () -> Unit
) {
    var sure by remember { mutableStateOf(false) }
    HubSheet(
        if (sure) stringResource(Res.string.ltv_remove_named, p.name) else p.name, onDismiss,
        if (sure) stringResource(Res.string.live_tv_ui_its_channels_leave_your_list_you_can_add_it_again_later) else playlistKind(p) + ", " + updated(p.lastUpdatedMs).replaceFirstChar { it.lowercase() },
        onBack = if (sure) ({ sure = false }) else null, lead = if (sure) null else ({ LiveMark(playlistIcon(p)) }),
        footer = if (!sure) null else ({
            HubButton(stringResource(Res.string.action_cancel), Modifier.weight(1f)) { sure = false }
            HubButton(stringResource(Res.string.action_remove), Modifier.weight(1f), bad = true) { close { onDismiss(); onRemove() } }
        })
    ) {
        if (sure) return@HubSheet
        p.lastError?.let { HubInfo(it) }
        val facts = listOfNotNull(
            stringResource(Res.string.live_tv_section_channels) to p.channelCount.toString(),
            account?.takeIf { it.maxConnections > 0 }?.let { stringResource(Res.string.ltv_connections) to "${it.activeConnections} / ${it.maxConnections}" },
            account?.expiryLabel()?.let { stringResource(Res.string.ltv_expires) to it },
            account?.status?.takeIf { it.isNotBlank() }?.let { stringResource(Res.string.ltv_status) to it },
        )
        LiveChips { facts.forEach { (name, value) -> Column(Modifier.padding(end = 18.dp)) { HubText(name, size = 13, color = Hub.muted); HubText(value, size = 16, weight = FontWeight.SemiBold) } } }
        HubGroup(inSheet = true) {
            if (PlaylistUploads.isUpload(p.url)) HubItem(stringResource(Res.string.ltv_newer_file), sub = stringResource(Res.string.ltv_newer_file_line), icon = Icons.Rounded.Description, enabled = p.enabled) { close { onDismiss(); onUpdate() } }
            else HubItem(stringResource(Res.string.ltv_update_now), icon = Icons.Rounded.Refresh, enabled = p.enabled) { close { onDismiss(); onUpdate() } }
            HubItem(stringResource(Res.string.action_edit), sub = stringResource(Res.string.ltv_edit_playlist_line), icon = Icons.Rounded.Edit, opens = true) { close { onDismiss(); onEdit() } }
            HubSwitchItem(stringResource(Res.string.ltv_show_on_profile), shown, stringResource(Res.string.ltv_show_on_profile_line), Icons.Rounded.Person) { onShow(!shown) }
            HubSwitchItem(stringResource(Res.string.ltv_use_playlist), p.enabled, stringResource(Res.string.ltv_use_playlist_line), Icons.Rounded.PowerSettingsNew) { onUse(!p.enabled) }
        }
        HubGroup(inSheet = true) { HubItem(stringResource(Res.string.live_tv_ui_remove_this_playlist), icon = Icons.Rounded.Delete, bad = true) { sure = true } }
    }
}

@Composable
private fun GuideSheet(g: EpgSource, onUpdate: () -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    var sure by remember { mutableStateOf(false) }
    HubSheet(
        if (sure) stringResource(Res.string.ltv_remove_named, g.name) else g.name, onDismiss,
        if (sure) stringResource(Res.string.live_tv_ui_channels_using_it_lose_their_programme_listings) else updated(g.lastUpdatedMs),
        onBack = if (sure) ({ sure = false }) else null, lead = if (sure) null else ({ LiveMark(Icons.Rounded.CalendarViewWeek) }),
        footer = if (!sure) null else ({
            HubButton(stringResource(Res.string.action_cancel), Modifier.weight(1f)) { sure = false }
            HubButton(stringResource(Res.string.action_remove), Modifier.weight(1f), bad = true) { close { onDismiss(); onRemove() } }
        })
    ) {
        if (sure) return@HubSheet
        g.lastError?.let { HubInfo(it) }
        HubGroup(inSheet = true) { HubItem(stringResource(Res.string.ltv_update_now), icon = Icons.Rounded.Refresh, enabled = g.enabled) { close { onDismiss(); onUpdate() } } }
        HubGroup(inSheet = true) { HubItem(stringResource(Res.string.ltv_remove_guide), icon = Icons.Rounded.Delete, bad = true) { sure = true } }
    }
}

/** Add a guide: the link to an XMLTV file (plain or .gz). */
@Composable
internal fun AddEpgDialog(onDismiss: () -> Unit, onAdd: (name: String, url: String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    HubSheet(stringResource(Res.string.live_tv_ui_add_a_guide), onDismiss, stringResource(Res.string.ltv_add_guide_line), footer = {
        HubButton(stringResource(Res.string.action_cancel), Modifier.weight(1f)) { close(onDismiss) }
        HubButton(stringResource(Res.string.live_tv_ui_add_a_guide), Modifier.weight(1f), primary = true, enabled = url.isNotBlank()) { close { onAdd(name, url) } }
    }) {
        HubField(stringResource(Res.string.live_tv_ui_xmltv_link), url, 4000, hint = "https://", keyboard = KeyboardType.Uri) { url = it }
        HubField(stringResource(Res.string.live_tv_ui_name_optional), name, 100) { name = it }
    }
}

/** A few words side by side that share the whole width. */
@Composable
internal fun LiveSegments(names: List<String>, picked: Int, modifier: Modifier = Modifier, icons: List<ImageVector> = emptyList(), onPick: (Int) -> Unit) =
    Row(modifier.fillMaxWidth().clip(CircleShape).background(Hub.card).padding(3.dp)) {
        names.forEachIndexed { i, name ->
            val on = i == picked
            Row(
                Modifier.weight(1f).clip(CircleShape).background(if (on) Hub.text else Color.Transparent).selectable(on, role = Role.Tab) { onPick(i) }.heightIn(min = 42.dp).padding(horizontal = if (names.size > 3) 3.dp else 6.dp),
                Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally), Alignment.CenterVertically
            ) {
                val color = if (on) Hub.page else Hub.muted
                icons.getOrNull(i)?.let { HubIcon(it, color, 19.dp) }
                HubText(name, size = if (names.size > 3) 13 else 14, weight = FontWeight.SemiBold, color = color, maxLines = 1, align = TextAlign.Center)
            }
        }
    }

/** An address that knows whether it is https: typing or pasting one with it in front turns the switch. */
private class Address(first: String) {
    var text by mutableStateOf(first)
    var https by mutableStateOf(first.startsWith("https://", ignoreCase = true))
    fun type(value: String) {
        text = value
        val typed = value.trimStart()
        if (typed.startsWith("https://", ignoreCase = true)) https = true else if (typed.startsWith("http://", ignoreCase = true)) https = false
    }
    fun secure(on: Boolean) { https = on; text = PlaylistSource.stripPlaylistAddressScheme(text) }
    fun whole() = PlaylistSource.completePlaylistAddress(text, https)
}

/** Add a playlist link (M3U), an Xtream login, a Stalker portal or an M3U file from this phone. */
@Composable
internal fun AddPlaylistDialog(onDismiss: () -> Unit, vm: LiveTvViewModel, onAdded: () -> Unit = onDismiss) {
    var mode by rememberSaveable { mutableStateOf(0) }
    var name by rememberSaveable { mutableStateOf("") }
    val link = remember { Address("") }
    val server = remember { Address("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var portal by remember { mutableStateOf("") }
    var mac by remember { mutableStateOf("") }
    // The picked file: where it is, what it is called, and whether it turned out not to be a playlist.
    val context = LocalContext.current
    var file by rememberSaveable { mutableStateOf("") }
    var fileName by rememberSaveable { mutableStateOf("") }
    var badFile by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (name.isBlank() || name == PlaylistUploads.nameFrom(fileName)) name = PlaylistUploads.nameFrom(PlaylistFilePick.nameOf(context, uri))
        file = uri.toString()
        fileName = PlaylistFilePick.nameOf(context, uri)
        badFile = false
    }
    val badMac = mac.isNotBlank() && !StalkerClient.isValidMac(mac)
    val ready = when (mode) { 1 -> server.text.isNotBlank(); 2 -> portal.isNotBlank() && mac.isNotBlank() && !badMac; FILE -> file.isNotEmpty() && !working; else -> link.text.isNotBlank() }
    LiveFullPage(stringResource(Res.string.live_tv_ui_add_a_playlist), onDismiss, footer = {
        HubButton(stringResource(Res.string.live_tv_ui_add_a_playlist), Modifier.weight(1f), primary = true, enabled = ready) {
            if (mode == FILE) {
                working = true
                vm.addM3uFile(context, name, Uri.parse(file)) { ok -> working = false; if (ok) onAdded() else badFile = true }
                return@HubButton
            }
            when (mode) {
                1 -> vm.addXtream(name, server.whole(), user, pass)
                2 -> vm.addStalker(name, portal, mac)
                else -> vm.addM3u(name, link.whole())
            }
            onAdded()
        }
    }) {
        LiveScroll {
            LiveSegments(listOf(stringResource(Res.string.ltv_add_link), stringResource(Res.string.ltv_add_login), stringResource(Res.string.ltv_add_portal), stringResource(Res.string.ltv_add_file)), mode, Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { mode = it }
            HubNote(stringResource(when (mode) { 1 -> Res.string.ltv_add_login_line; 2 -> Res.string.ltv_add_portal_line; FILE -> Res.string.ltv_add_file_line; else -> Res.string.ltv_add_link_line }))
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                when (mode) {
                    1 -> {
                        HubField(stringResource(Res.string.live_tv_ui_server_address), server.text, 4000, hint = "host:port", keyboard = KeyboardType.Uri) { server.type(it) }
                        HubField(stringResource(Res.string.live_tv_username), user, 400, keyboard = KeyboardType.Ascii) { user = it }
                        HubField(stringResource(Res.string.live_tv_password), pass, 400, keyboard = KeyboardType.Password) { pass = it }
                    }
                    2 -> {
                        HubField(stringResource(Res.string.live_tv_ui_portal_address), portal, 4000, hint = "http://host/c/", keyboard = KeyboardType.Uri) { portal = it }
                        HubField(stringResource(Res.string.live_tv_stalker_mac), mac, 40, hint = "00:1A:79:AB:CD:EF", wrong = badMac, keyboard = KeyboardType.Ascii) { mac = it }
                    }
                    FILE -> {
                        HubButton(fileName.ifBlank { stringResource(Res.string.ltv_choose_file) }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Description, enabled = !working) { picker.launch(arrayOf("*/*")) }
                        if (badFile) HubInfo(stringResource(Res.string.ltv_file_wrong))
                    }
                    else -> HubField(stringResource(Res.string.live_tv_ui_playlist_link), link.text, 4000, hint = "https://", keyboard = KeyboardType.Uri) { link.type(it) }
                }
                HubField(stringResource(Res.string.live_tv_ui_name_optional), name, 100, under = stringResource(Res.string.ltv_name_helps)) { name = it }
            }
            if (mode < 2) LiveRows(Modifier.padding(top = 18.dp)) {
                val a = if (mode == 1) server else link
                HubSwitchItem(stringResource(Res.string.live_tv_ui_use_https), a.https, stringResource(Res.string.live_tv_ui_use_https_description)) { a.secure(!a.https) }
            }
        }
    }
}

/** The place of "File" among the ways to add a playlist. */
private const val FILE = 3

/** Outlines that show up on the dark dialog background. */
@Composable
internal fun fieldColors() = OutlinedTextFieldDefaults.colors(
    unfocusedBorderColor = Color(0x66FFFFFF),
    focusedBorderColor = Color.White,
    unfocusedLabelColor = Color(0xFFB0B0B0),
    focusedLabelColor = Color.White,
)

/** One playlist's options: its name, address, what to load, stream format, logos and the rarer ones. */
@Composable
private fun PlaylistEditPage(playlist: PlaylistSource, onSave: (PlaylistSource) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(playlist.name) }
    val address = remember { Address(if (playlist.isXtream) playlist.xtreamServer else if (playlist.isStalker) "" else playlist.url) }
    val fromFile = PlaylistUploads.isUpload(playlist.url) // has no address to edit
    var agent by remember { mutableStateOf(playlist.userAgent) }
    var zone by remember { mutableStateOf(playlist.serverTimezone) }
    var live by remember { mutableStateOf(playlist.importLive) }
    var vod by remember { mutableStateOf(playlist.importVod) }
    var embedded by remember { mutableStateOf(playlist.useEmbeddedEpg) }
    var format by remember { mutableStateOf(playlist.streamFormat) }
    var logos by remember { mutableStateOf(playlist.logoSource) }
    var portal by remember { mutableStateOf(playlist.stalkerPortal) }
    var mac by remember { mutableStateOf(playlist.stalkerMac) }
    var choosing by remember { mutableStateOf("") }
    val formats = listOf(stringResource(Res.string.youtube_settings_auto) to "auto", "MPEG-TS" to "ts", "HLS" to "m3u8")
    val from = listOf(stringResource(Res.string.ltv_logos_playlist) to "playlist", stringResource(Res.string.ltv_logos_guide) to "epg")
    LiveFullPage(stringResource(Res.string.ltv_edit_named, playlist.name), onDismiss, footer = {
        HubButton(stringResource(Res.string.action_save), Modifier.weight(1f), primary = true, enabled = playlist.isStalker || fromFile || address.text.isNotBlank()) {
            onSave(
                playlist.copy(
                    name = name.trim().ifBlank { playlist.name },
                    url = if (!playlist.isStalker && !playlist.isXtream && !fromFile) address.whole() else playlist.url,
                    xtreamServer = if (playlist.isXtream) address.whole() else playlist.xtreamServer,
                    userAgent = agent.trim(), serverTimezone = zone.trim(),
                    importLive = live, importVod = vod, useEmbeddedEpg = embedded, streamFormat = format, logoSource = logos,
                    stalkerPortal = if (playlist.isStalker) portal.trim().ifBlank { playlist.stalkerPortal } else playlist.stalkerPortal,
                    stalkerMac = if (playlist.isStalker) mac.trim().ifBlank { playlist.stalkerMac } else playlist.stalkerMac,
                )
            )
        }
    }) {
        LiveScroll {
            val fields = Modifier.padding(horizontal = 16.dp)
            Column(fields.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                HubField(stringResource(Res.string.stream_info_name), name, 100) { name = it }
                if (playlist.isStalker) {
                    HubField(stringResource(Res.string.live_tv_ui_portal_address), portal, 4000, keyboard = KeyboardType.Uri) { portal = it }
                    HubField(stringResource(Res.string.live_tv_stalker_mac), mac, 40, wrong = mac.isNotBlank() && !StalkerClient.isValidMac(mac), keyboard = KeyboardType.Ascii) { mac = it }
                } else if (!fromFile) HubField(stringResource(if (playlist.isXtream) Res.string.live_tv_ui_server_address else Res.string.live_tv_ui_playlist_link), address.text, 4000, keyboard = KeyboardType.Uri) { address.type(it) }
            }
            if (!playlist.isStalker && !fromFile) LiveRows(Modifier.padding(top = 18.dp)) {
                HubSwitchItem(stringResource(Res.string.live_tv_ui_use_https), address.https, stringResource(Res.string.live_tv_ui_use_https_description)) { address.secure(!address.https) }
            }
            HubHeading(stringResource(Res.string.ltv_what_to_load))
            LiveRows {
                if (playlist.isXtream) HubSwitchItem(stringResource(Res.string.live_tv_ui_live_tv_channels), live) { live = !live }
                if (!playlist.isStalker) HubSwitchItem(stringResource(Res.string.live_tv_ui_movies_and_series_on_demand), vod) { vod = !vod }
                HubSwitchItem(stringResource(Res.string.live_tv_ui_use_the_guide_the_playlist_points_to), embedded) { embedded = !embedded }
            }
            HubHeading(stringResource(Res.string.ltv_more))
            LiveRows {
                if (playlist.isXtream) HubItem(stringResource(Res.string.live_tv_ui_stream_format), value = formats.firstOrNull { it.second == format }?.first, opens = true) { choosing = "format" }
                HubItem(stringResource(Res.string.live_tv_ui_channel_logos_from), value = from.firstOrNull { it.second == logos }?.first, opens = true) { choosing = "logos" }
            }
            Column(fields.padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                HubField(stringResource(Res.string.live_tv_ui_user_agent_leave_empty_for_the_default), agent, 400, keyboard = KeyboardType.Ascii) { agent = it }
                HubField(stringResource(Res.string.live_tv_ui_server_time_zone_optional_e_g_europe_london), zone, 80, keyboard = KeyboardType.Ascii) { zone = it }
            }
        }
    }
    when (choosing) {
        "format" -> LiveChoices(stringResource(Res.string.live_tv_ui_stream_format), formats, { it == format }, { choosing = "" }) { format = it }
        "logos" -> LiveChoices(stringResource(Res.string.live_tv_ui_channel_logos_from), from, { it == logos }, { choosing = "" }) { logos = it }
    }
}

/** The Live TV catalogs of your add-ons, each with its own switch. */
@Composable
internal fun AddonChannelsPage(vm: LiveTvViewModel, onDismiss: () -> Unit) {
    val installed by vm.installedAddons.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val options = installed.addons.filter { it.enabled && it.manifest != null }.flatMap { addon ->
        addon.manifest?.catalogs.orEmpty().filter { com.nuvio.app.livetv.data.isLiveCatalogType(it.type) }.map { addon to it }
    }
    LiveFullPage(stringResource(Res.string.ltv_channels_from_addons), onDismiss, actions = {
        HubIconButton(Icons.Rounded.Refresh, stringResource(Res.string.live_tv_addon_channels_refresh)) { vm.refreshAddonChannels() }
    }) {
        if (options.isEmpty()) { LiveNothing(stringResource(Res.string.live_tv_addon_channels_none)); return@LiveFullPage }
        LazyColumn(Modifier.weight(1f), contentPadding = hubEnd()) {
            item { HubNote(stringResource(Res.string.live_tv_addon_channels_hint)) }
            items(options, key = { (addon, catalog) -> "${addon.manifestUrl}#${catalog.type}#${catalog.id}" }) { (addon, catalog) ->
                // The list's playlist is the switch: on when it exists and is enabled.
                val source = addonCatalogPlaylist(playlists, addon, catalog)
                val on = source?.enabled == true
                val line = if (source?.lastError != null) stringResource(Res.string.live_tv_addon_catalog_error)
                else listOfNotNull(addon.displayTitle, source?.let { channelsText( it.channelCount) }).joinToString(", ")
                HubItem(catalog.name, sub = line, subColor = if (source?.lastError != null) Hub.bad else Hub.muted, on = on, role = Role.Switch, end = { HubSwitch(on) }) { vm.setAddonCatalogEnabled(addon, catalog, !on) }
                HubLine()
            }
        }
    }
}
