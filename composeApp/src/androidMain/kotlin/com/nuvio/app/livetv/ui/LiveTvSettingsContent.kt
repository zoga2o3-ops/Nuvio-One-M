package com.nuvio.app.livetv.ui

import androidx.compose.runtime.saveable.rememberSaveable
import com.nuvio.app.livetv.data.UpdateInterval
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import com.nuvio.app.hub.*
import org.jetbrains.compose.resources.StringResource
import com.nuvio.app.livetv.LiveTv
import com.nuvio.app.livetv.model.ChannelSort
import com.nuvio.app.livetv.model.ZapMode
import com.nuvio.app.livetv.model.LiveTvGroupTags
import com.nuvio.app.livetv.model.LiveTvSettings
import com.nuvio.app.livetv.data.addonCatalogPlaylist
import com.nuvio.app.livetv.data.toCustomEntry
import com.nuvio.app.livetv.record.SmbClient
import com.nuvio.app.livetv.record.SmbConfig
import com.nuvio.app.livetv.record.SmbSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/** The topics of the Live TV settings that have rows of their own, in the order they are listed. */
private enum class Topic(val id: String, val icon: ImageVector, val title: StringResource, val line: StringResource) {
    CHANNELS("chan", Icons.Rounded.Tv, Res.string.ltv_topic_channels, Res.string.ltv_topic_channels_line),
    LOOPS("loops", Icons.Rounded.DashboardCustomize, Res.string.hub_your_24_7_channels, Res.string.ltv_topic_loops_line),
    GUIDE("guide", Icons.Rounded.CalendarViewWeek, Res.string.live_tv_ui_guide, Res.string.ltv_topic_guide_line),
    PLAYBACK("play", Icons.Rounded.PlayArrow, Res.string.compose_settings_page_playback, Res.string.ltv_topic_play_line),
    PAUSE("pause", Icons.Rounded.Replay, Res.string.live_tv_ui_pause_and_rewind, Res.string.ltv_topic_pause_line),
    RECORDINGS("recs", Icons.Rounded.FiberManualRecord, Res.string.live_tv_ui_recordings, Res.string.ltv_topic_recs_line),
    SCREEN("screen", Icons.Rounded.Layers, Res.string.live_tv_ui_on_screen, Res.string.ltv_topic_screen_line),
    LOOK("look", Icons.Rounded.Palette, Res.string.ltv_topic_look, Res.string.ltv_topic_look_line),
    HOME("home", Icons.Rounded.Home, Res.string.live_tv_ui_home_screen, Res.string.ltv_topic_home_line),
    SPORTS("sports", Icons.Rounded.SportsSoccer, Res.string.yt_tab_sports, Res.string.ltv_topic_sports_line),
    LOCK("lock", Icons.Rounded.Lock, Res.string.live_tv_ui_parental_controls, Res.string.ltv_topic_lock_line),
    SYNC("sync", Icons.Rounded.CloudSync, Res.string.ltv_topic_sync, Res.string.ltv_topic_sync_line),
    RESET("reset", Icons.Rounded.RestartAlt, Res.string.ltv_topic_reset, Res.string.ltv_topic_reset_line),
}

/** Pages that are more than a list of rows. */
internal object LiveSettingsPage {
    const val SOURCES = "sources"
    const val GROUPS = "groups"
    const val ORDER = "order"
    const val HIDDEN = "hidden"
    const val RECORDINGS = "recs"
}

/** What is being looked for in the settings; the rows that don't match step aside. */
private val LocalFind = compositionLocalOf { "" }

@Composable
private fun found(vararg texts: String?): Boolean = LocalFind.current.let { f -> f.isBlank() || texts.any { it != null && it.contains(f, true) } }

/** The Live TV settings: the topics, and a search box that goes through every setting in them. */
@Composable
fun LiveTvSettingsContent() {
    val context = LocalContext.current.applicationContext
    val vm: LiveTvViewModel = viewModel { LiveTvViewModel(context) }
    var find by rememberSaveable { mutableStateOf("") }
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val user by vm.user.collectAsStateWithLifecycle()
    val words = find.trim()
    @Composable fun Row(icon: ImageVector, title: String, line: String, to: String, value: Int = 0) {
        if (found(title, line)) HubItem(title, sub = line, icon = icon, value = value.takeIf { it > 0 }?.toString(), opens = true) { page = to }
    }
    @Composable fun Row(t: Topic) = Row(t.icon, stringResource(t.title), stringResource(t.line), t.id)
    CompositionLocalProvider(LocalFind provides words) {
        Column(Modifier.fillMaxWidth()) {
            HubSearch(find, stringResource(Res.string.ltv_search_settings), Modifier.padding(top = 4.dp, bottom = 6.dp)) { find = it }
            LiveUnlessEmpty(none = { LiveNothing(stringResource(Res.string.ltv_no_setting)) }) {
                SettingsBlock(stringResource(Res.string.live_tv_section_channels)) {
                    val lists = playlists.count { !it.isSeries }
                    Row(
                        Icons.Rounded.PlaylistPlay, stringResource(Res.string.ltv_playlists_and_guides),
                        if (lists > 0) stringResource(Res.string.ltv_playlists_count, lists) else stringResource(Res.string.live_tv_ui_add_a_playlist), LiveSettingsPage.SOURCES
                    )
                    Row(Icons.Rounded.Visibility, stringResource(Res.string.live_tv_ui_show_or_hide_groups), stringResource(Res.string.live_tv_ui_show_or_hide_groups_description), LiveSettingsPage.GROUPS)
                    Row(Icons.Rounded.SwapVert, stringResource(Res.string.live_tv_ui_order_of_groups), stringResource(Res.string.ltv_order_line), LiveSettingsPage.ORDER)
                    Row(Topic.CHANNELS)
                    Row(Icons.Rounded.VisibilityOff, stringResource(Res.string.ltv_hidden_channels), stringResource(Res.string.ltv_hidden_line), LiveSettingsPage.HIDDEN, user.hiddenChannels.size + user.hiddenGroups.size)
                    Row(Topic.LOOPS)
                }
                SettingsBlock(stringResource(Res.string.ltv_topics_watching)) { listOf(Topic.GUIDE, Topic.PLAYBACK, Topic.PAUSE, Topic.RECORDINGS, Topic.SCREEN).forEach { Row(it) } }
                SettingsBlock(stringResource(Res.string.ltv_topics_app)) { listOf(Topic.LOOK, Topic.HOME, Topic.SPORTS, Topic.LOCK, Topic.SYNC, Topic.RESET).forEach { Row(it) } }
                if (words.length > 1) LiveTvTopic(null, vm)
            }
        }
    }
    page?.let { LiveTvSettingsPages(it, vm) { page = null } }
}

/** One page of the settings over whatever is open, from the settings themselves or from Live TV's own menus. */
@Composable
internal fun LiveTvSettingsPages(page: String, vm: LiveTvViewModel, onDismiss: () -> Unit) {
    when (page) {
        LiveSettingsPage.SOURCES -> LiveTvSourcesPage(vm, onDismiss)
        LiveSettingsPage.GROUPS -> GroupVisibilityPage(vm, onDismiss)
        LiveSettingsPage.ORDER -> GroupOrderPage(vm, onDismiss)
        LiveSettingsPage.HIDDEN -> {
            val user by vm.user.collectAsStateWithLifecycle()
            val channels by vm.allChannels.collectAsStateWithLifecycle()
            HiddenDialog(
                groups = user.hiddenGroups.map { id -> id to (user.groupNames[id] ?: channels.firstOrNull { it.groupId == id }?.group ?: id) },
                channels = channels.filter { it.key in user.hiddenChannels },
                onShowGroup = { vm.setGroupHidden(it, false) }, onShowChannel = { vm.setChannelHidden(it, false) }, onShowAll = { vm.showAllHidden() }, onDismiss = onDismiss,
            )
        }
        else -> Topic.entries.firstOrNull { it.id == page }?.let { t ->
            LiveFullPage(stringResource(t.title), onDismiss) {
                CompositionLocalProvider(LocalFind provides "", LocalInset provides true) { LiveScroll { LiveTvTopic(page, vm) } }
            }
        }
    }
}

/** The settings of one topic, or of all of them for the search. */
@Composable
private fun LiveTvTopic(only: String?, sources: LiveTvViewModel) {
    val context = LocalContext.current.applicationContext
    val live = remember { LiveTv.get(context) }
    LaunchedEffect(Unit) {
        // Counts a shared channel out when its last copy here is removed.
        com.nuvio.app.livetv.community.CommunityModel.get(context)
    }
    val settings by live.prefs.settings.collectAsStateWithLifecycle(initialValue = LiveTvSettings())
    val profileId by live.profile.activeProfileId.collectAsStateWithLifecycle()
    val playlists by sources.playlists.collectAsStateWithLifecycle()
    val user by sources.user.collectAsStateWithLifecycle()
    val allChannels by sources.allChannels.collectAsStateWithLifecycle()
    var showGroupTags by remember { mutableStateOf(false) }
    var groupTags by remember { mutableStateOf<List<LiveTvGroupTags.Tag>>(emptyList()) }
    var scanningTags by remember { mutableStateOf(false) }
    val notifications = rememberLiveTvNotificationPermission()
    val scope = rememberCoroutineScope()
    fun change(transform: (LiveTvSettings) -> LiveTvSettings) {
        scope.launch { live.prefs.updateSettings(transform) }
    }
    var unlock by remember { mutableStateOf<String?>(null) }
    var pinStep by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    var editHomeRowTitle by remember { mutableStateOf(false) }
    var showSmbConfig by remember { mutableStateOf(false) }
    var smbConfig by remember { mutableStateOf(SmbSettings.load(context)) }

    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
        Column(Modifier.fillMaxWidth()) {
            if (only == null || only == "look") SettingsBlock(stringResource(Res.string.ltv_look)) {
                val newLook = stringResource(Res.string.ltv_look_new)
                val classicLook = stringResource(Res.string.ltv_look_classic)
                val classic = LiveTvLook.classic(context)
                ChoiceRow(stringResource(Res.string.ltv_look), if (classic) classicLook else newLook, listOf(newLook to false, classicLook to true)) { LiveTvLook.setClassic(context, it) }
            }
            if (only == null || only == "chan") SettingsBlock(if (only == null) stringResource(Res.string.live_tv_section_channels) else null) {
            ChoiceRow(
                stringResource(Res.string.live_tv_ui_sort_channels),
                when (settings.channelSort) { ChannelSort.PLAYLIST -> stringResource(Res.string.live_tv_ui_as_in_the_playlist); ChannelSort.NUMBER -> stringResource(Res.string.live_tv_ui_by_number); ChannelSort.NAME -> stringResource(Res.string.live_tv_ui_by_name) },
                listOf(stringResource(Res.string.live_tv_ui_as_in_the_playlist) to ChannelSort.PLAYLIST, stringResource(Res.string.live_tv_ui_by_number) to ChannelSort.NUMBER, stringResource(Res.string.live_tv_ui_by_name) to ChannelSort.NAME),
            ) { v -> change { it.copy(channelSort = v) } }
            ChoiceRow(
                stringResource(Res.string.live_tv_ui_channel_up_down_within),
                if (settings.zapMode == ZapMode.GROUP) stringResource(Res.string.live_tv_ui_current_group) else stringResource(Res.string.live_tv_ui_all_channels_choice),
                listOf(stringResource(Res.string.live_tv_ui_current_group) to ZapMode.GROUP, stringResource(Res.string.live_tv_ui_all_channels_choice) to ZapMode.ALL),
            ) { v -> change { it.copy(zapMode = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_reverse_channel_up_down), "Up goes to the previous channel instead of the next one.", settings.reverseZap) { v -> change { it.copy(reverseZap = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_remember_the_last_group), "Open Live TV on the group you were in.", settings.rememberLastGroup) { v -> change { it.copy(rememberLastGroup = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_all_channels_group), null, settings.showAllChannelsGroup) { v -> change { it.copy(showAllChannelsGroup = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_favorites_group), null, settings.showFavoritesGroup) { v -> change { it.copy(showFavoritesGroup = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_recent_group), "Channels you watched lately.", settings.showRecentGroup) { v -> change { it.copy(showRecentGroup = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_channel_count_on_groups), null, settings.showGroupCounts) { v -> change { it.copy(showGroupCounts = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_channel_numbers), null, settings.showChannelNumbers) { v -> change { it.copy(showChannelNumbers = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_channel_logos), null, settings.showChannelLogos) { v -> change { it.copy(showChannelLogos = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_compact_rows), "Fit more channels on screen.", settings.compactRows) { v -> change { it.copy(compactRows = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_number_channels_in_order), "1, 2, 3 down the list you see, whatever the playlist says.", settings.sequentialNumbers) { v -> change { it.copy(sequentialNumbers = v) } }
            ActionLine(
                title = stringResource(Res.string.live_tv_ui_filter_by_group_tag),
                detail = if (user.groupTagFilters.isEmpty()) {
                    stringResource(Res.string.live_tv_ui_filter_by_group_tag_description)
                } else {
                    stringResource(Res.string.live_tv_ui_group_tags_selected, user.groupTagFilters.size)
                },
            ) { showGroupTags = true }
            var editNames by remember { mutableStateOf(false) }
            ActionLine(stringResource(Res.string.live_tv_ui_clean_up_channel_names), if (settings.nameRemovals.isBlank()) stringResource(Res.string.live_tv_ui_remove_tags_hint) else stringResource(Res.string.live_tv_ui_removing, settings.nameRemovals)) { editNames = true }
            SwitchRow(stringResource(Res.string.live_tv_ui_also_clean_group_names), "Take the same words off group names too.", settings.cleanGroupNames) { v -> change { it.copy(cleanGroupNames = v) } }
            if (editNames) {
                TextPromptDialog(
                    title = stringResource(Res.string.live_tv_ui_words_to_remove_from_names),
                    initial = settings.nameRemovals,
                    hint = stringResource(Res.string.live_tv_ui_separate_them_with_commas_for_example_us_hd_fhd_4k),
                    onOk = { v -> change { it.copy(nameRemovals = v) }; editNames = false },
                    onDismiss = { editNames = false },
                )
            }
            ActionLine(stringResource(Res.string.live_tv_ui_put_channels_back_in_playlist_order), "Forget the order you set with Move earlier / later.") { scope.launch { live.prefs.resetChannelOrder() } }

            }
            // Your 24/7 channels. The list that holds them has no link, so it isn't among the playlists; its switch is here.
            val aggregate = playlists.firstOrNull { it.id == com.nuvio.app.livetv.data.SeriesChannels.AGGREGATE_ID }
            val entries = aggregate?.let { com.nuvio.app.livetv.data.SeriesChannels.parseEntries(it.seriesEntries) }.orEmpty()
            var removeEntry by remember { mutableStateOf<com.nuvio.app.livetv.data.SeriesChannels.Entry?>(null) }
            if (only == null || only == "loops") SettingsBlock(if (only == null) stringResource(Res.string.hub_your_24_7_channels) else null) {
                if (aggregate != null) {
                    val on = aggregate.enabled && aggregate.id !in user.hiddenPlaylists
                    SwitchRow(stringResource(Res.string.ltv_show_loops), stringResource(Res.string.ltv_show_loops_line), on) { v ->
                        if (v && !aggregate.enabled) sources.setPlaylistEnabled(aggregate.id, true)
                        sources.setPlaylistVisible(aggregate.id, v)
                    }
                }
                ActionLine(stringResource(Res.string.hub_your_24_7_channels), stringResource(Res.string.hub_channel_builder_line), Icons.Rounded.DashboardCustomize) {
                    com.nuvio.app.features.hub.HubHost.open?.invoke(com.nuvio.app.features.hub.HubPages.CHANNELS, "")
                }
                ActionLine(stringResource(Res.string.hub_browse_community), stringResource(Res.string.hub_channels_other_people_made), Icons.Rounded.People) {
                    com.nuvio.app.features.hub.HubHost.open?.invoke(com.nuvio.app.features.hub.HubPages.COMMUNITY, "")
                }
                entries.forEach { e -> ActionLine(e.name.ifBlank { e.seriesId }, stringResource(Res.string.live_tv_series_channel_remove), Icons.Rounded.Tv) { removeEntry = e } }
            }
            removeEntry?.let { entry ->
                LiveAsk(entry.name, stringResource(Res.string.live_tv_series_channel_remove_confirm, entry.name), stringResource(Res.string.live_tv_series_channel_remove), { removeEntry = null }) {
                    removeEntry = null
                    scope.launch {
                        live.repository.removeSeriesChannel(setOf(entry.seriesId))
                        tell(context, getString(Res.string.live_tv_series_channel_removed_notice, entry.name))
                    }
                }
            }
            if (only == null || only == "guide") SettingsBlock(if (only == null) stringResource(Res.string.live_tv_ui_guide) else null) {
            SwitchRow(stringResource(Res.string.live_tv_ui_24_hour_clock), null, settings.use24HourClock) { v -> change { it.copy(use24HourClock = v) } }
            StepperRow(stringResource(Res.string.live_tv_ui_shift_the_guide), "${settings.epgOffsetMinutes / 60.0} hours".replace(".0 ", " "),
                onMinus = { change { it.copy(epgOffsetMinutes = (it.epgOffsetMinutes - 30).coerceAtLeast(-12 * 60)) } },
                onPlus = { change { it.copy(epgOffsetMinutes = (it.epgOffsetMinutes + 30).coerceAtMost(12 * 60)) } })
            StepperRow(stringResource(Res.string.live_tv_ui_days_of_guide_to_keep), "${settings.epgFutureDays} days ahead",
                onMinus = { change { it.copy(epgFutureDays = (it.epgFutureDays - 1).coerceAtLeast(1)) } },
                onPlus = { change { it.copy(epgFutureDays = (it.epgFutureDays + 1).coerceAtMost(14)) } })
            StepperRow(stringResource(Res.string.live_tv_ui_past_programmes), "${settings.epgPastHours} hours back",
                onMinus = { change { it.copy(epgPastHours = (it.epgPastHours - 12).coerceAtLeast(0)) } },
                onPlus = { change { it.copy(epgPastHours = (it.epgPastHours + 12).coerceAtMost(7 * 24)) } })
            val compact = stringResource(Res.string.ltv_size_compact)
            val standard = stringResource(Res.string.ltv_size_standard)
            val large = stringResource(Res.string.live_tv_ui_large)
            val largest = stringResource(Res.string.live_tv_ui_extra_large)
            ChoiceRow(
                stringResource(Res.string.live_tv_ui_guide_size),
                when (settings.guideSize) { "COMPACT" -> compact; "LARGE" -> large; "XLARGE" -> largest; else -> standard },
                listOf(compact to "COMPACT", standard to "STANDARD", large to "LARGE", largest to "XLARGE"),
            ) { v -> change { it.copy(guideSize = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_show_start_and_end_times), "Both times under each show, in taller rows.", settings.showProgramTimes) { v -> change { it.copy(showProgramTimes = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_show_episode_numbers), "\"S2 E5\" under a show's name.", settings.showEpisodeNumbers) { v -> change { it.copy(showEpisodeNumbers = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_line_for_the_current_time), null, settings.showNowLine) { v -> change { it.copy(showNowLine = v) } }
            val onlyWhenAsked = stringResource(Res.string.live_tv_updates_only_when_asked)
            ChoiceRow(
                stringResource(Res.string.live_tv_ui_refresh_the_guide),
                if (UpdateInterval.isAutomatic(settings.epgRefreshHours)) "Every ${settings.epgRefreshHours} hours" else onlyWhenAsked,
                listOf(6, 12, 24, 48).map { "Every $it hours" to it } + (onlyWhenAsked to UpdateInterval.MANUAL),
            ) { v -> change { it.copy(epgRefreshHours = v) } }
            // The same choice as "Only when I ask" below. Back on: as often as before, or once a day.
            val autoPlaylists = UpdateInterval.isAutomatic(settings.playlistRefreshHours)
            var hoursBefore by rememberSaveable { mutableStateOf(UpdateInterval.DEFAULT_PLAYLIST_HOURS) }
            SwitchRow(stringResource(Res.string.live_tv_updates_auto_playlists), stringResource(Res.string.live_tv_updates_auto_playlists_desc), autoPlaylists) { v ->
                if (!v && autoPlaylists) hoursBefore = settings.playlistRefreshHours
                change { it.copy(playlistRefreshHours = if (v) hoursBefore else UpdateInterval.MANUAL) }
            }
            ChoiceRow(
                stringResource(Res.string.live_tv_ui_refresh_playlists),
                if (autoPlaylists) "Every ${settings.playlistRefreshHours} hours" else onlyWhenAsked,
                listOf(6, 12, 24, 48, 168).map { "Every $it hours" to it } + (onlyWhenAsked to UpdateInterval.MANUAL),
            ) { v -> change { it.copy(playlistRefreshHours = v) } }

            }
            if (only == null || only == "play") SettingsBlock(if (only == null) stringResource(Res.string.compose_settings_page_playback) else null) {
            SwitchRow(stringResource(Res.string.live_tv_ui_reconnect_when_a_channel_drops), "Try again a few times before giving up.", settings.autoReconnect) { v -> change { it.copy(autoReconnect = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_prefer_hls_for_catch_up), "Gives replays a length, so you can skip around.", settings.catchupPreferHls) { v -> change { it.copy(catchupPreferHls = v) } }
            StepperRow(stringResource(Res.string.live_tv_ui_catch_up_time_shift), "${settings.catchupShiftMinutes} minutes",
                onMinus = { change { it.copy(catchupShiftMinutes = (it.catchupShiftMinutes - 5).coerceAtLeast(-180)) } },
                onPlus = { change { it.copy(catchupShiftMinutes = (it.catchupShiftMinutes + 5).coerceAtMost(180)) } })

            ChoiceRow(
                stringResource(Res.string.live_tv_ui_buffer_size),
                when (settings.bufferSize) { "small" -> stringResource(Res.string.live_tv_ui_small); "large" -> stringResource(Res.string.live_tv_ui_large); "xlarge" -> stringResource(Res.string.live_tv_ui_extra_large); else -> stringResource(Res.string.live_tv_ui_normal) },
                listOf(stringResource(Res.string.live_tv_ui_small_fastest) to "small", stringResource(Res.string.live_tv_ui_normal) to "normal", stringResource(Res.string.live_tv_ui_large_poor) to "large", stringResource(Res.string.live_tv_ui_extra_large) to "xlarge"),
            ) { v -> change { it.copy(bufferSize = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_try_another_copy_when_a_channel_won_t_play), "Another channel with the same name takes over.", settings.autoBackupChannel) { v -> change { it.copy(autoBackupChannel = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_closed_captions_on_by_default), "Turn captions on when a channel has them.", settings.captionsByDefault) { v -> change { it.copy(captionsByDefault = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_dolby_dts_passthrough), "Send surround sound on untouched. Off: the phone decodes it.", settings.audioPassthrough) { v -> change { it.copy(audioPassthrough = v) } }
            ChoiceRow(
                stringResource(Res.string.live_tv_ui_frame_rate),
                if (settings.frameRateMode == "OFF") stringResource(Res.string.live_tv_ui_leave_as_it_is) else stringResource(Res.string.live_tv_ui_match_the_picture),
                listOf(stringResource(Res.string.live_tv_ui_leave_as_it_is) to "OFF", stringResource(Res.string.live_tv_ui_match_the_picture_motion) to "START"),
            ) { v -> change { it.copy(frameRateMode = v) } }

            }
            if (only == null || only == "pause") SettingsBlock(if (only == null) stringResource(Res.string.live_tv_ui_pause_and_rewind) else null) {
            SwitchRow(stringResource(Res.string.live_tv_ui_pause_and_rewind), "Pausing a channel keeps recording it, so you carry on where you stopped.", settings.timeshiftEnabled) { v -> change { it.copy(timeshiftEnabled = v) } }
            StepperRow(stringResource(Res.string.live_tv_ui_keep_the_last), "${settings.timeshiftMinutes} minutes",
                onMinus = { change { it.copy(timeshiftMinutes = (it.timeshiftMinutes - 5).coerceAtLeast(5)) } },
                onPlus = { change { it.copy(timeshiftMinutes = (it.timeshiftMinutes + 5).coerceAtMost(30)) } })
            SwitchRow(stringResource(Res.string.live_tv_ui_rewind_anytime), "Keep the last minutes while you watch, so you can rewind without pausing. Uses a second connection to your provider.", settings.rewindAlways) { v -> change { it.copy(rewindAlways = v) } }

            }
            if (only == null || only == "sports") SettingsBlock(if (only == null) stringResource(Res.string.yt_tab_sports) else null) {
            val sports = remember { live.sports }
            val sportsSettings by sports.settings.collectAsStateWithLifecycle()
            if (!notifications.canNotify) {
                ActionLine(
                    stringResource(Res.string.live_tv_ui_turn_on_notifications),
                    stringResource(Res.string.live_tv_ui_scoring_alerts_and_team_reminders_need_notification_permissi),
                    onClick = notifications.ask,
                )
            }
            ChoiceRow(
                stringResource(Res.string.live_tv_ui_your_region),
                com.nuvio.app.livetv.sports.SportsCatalog.regionName(com.nuvio.app.livetv.sports.SportsCatalog.regionOf(sportsSettings)),
                com.nuvio.app.livetv.sports.SportsCatalog.regions.map { (code, name) -> name to code },
            ) { v -> sports.updateSettings { it.copy(region = v) } }
            ChoiceRow(
                stringResource(Res.string.live_tv_ui_channels_from),
                com.nuvio.app.livetv.sports.ChannelRegions.all.firstOrNull { it.first == sportsSettings.channelRegion }?.second ?: stringResource(Res.string.live_tv_ui_all_regions),
                com.nuvio.app.livetv.sports.ChannelRegions.all.map { (code, name) -> name to code },
            ) { v -> sports.updateSettings { it.copy(channelRegion = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_video_window), "Watch games in a window at the top of the Sports page. Off: games open full screen.", sportsSettings.videoWindow) { v -> sports.updateSettings { it.copy(videoWindow = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_games_in_the_calendar), "Show games of the teams you follow on the Calendar.", settings.calendarSports) { v -> change { it.copy(calendarSports = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_hide_scores), "Keep results off the screen until you're ready.", sportsSettings.hideScores) { v -> sports.updateSettings { it.copy(hideScores = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_scoring_alerts), "A notification when a team you follow scores, and the final score when the game ends.", sportsSettings.scoringAlerts) { v ->
                if (v) notifications.ask()
                sports.updateSettings { it.copy(scoringAlerts = v) }
            }
            SwitchRow(stringResource(Res.string.live_tv_ui_remind_me_about_my_teams), "A notification before every game of a team you follow, without asking for each one.", sportsSettings.remindMyTeams) { v ->
                if (v) notifications.ask()
                sports.updateSettings { it.copy(remindMyTeams = v) }
            }
            SwitchRow(stringResource(Res.string.live_tv_ui_switch_to_the_game), "Open the game's channel by itself a minute before it starts, with a few seconds to cancel. Needs the app open.", sportsSettings.autoSwitch) { v -> sports.updateSettings { it.copy(autoSwitch = v) } }
            StepperRow(stringResource(Res.string.live_tv_ui_remind_me_before_a_game), "${sportsSettings.remindMinutes} minutes",
                onMinus = { sports.updateSettings { it.copy(remindMinutes = (it.remindMinutes - 5).coerceAtLeast(0)) } },
                onPlus = { sports.updateSettings { it.copy(remindMinutes = (it.remindMinutes + 5).coerceAtMost(120)) } })
            SwitchRow(stringResource(Res.string.live_tv_ui_only_games_on_my_channels), "Leave out games none of your channels show.", sportsSettings.onlyOnMyChannels) { v -> sports.updateSettings { it.copy(onlyOnMyChannels = v) } }
            SwitchRow(stringResource(Res.string.live_tv_ui_best_channel_first), "Put the likeliest channel at the top of a game's list.", sportsSettings.bestChannelFirst) { v -> sports.updateSettings { it.copy(bestChannelFirst = v) } }
            ActionLine(stringResource(Res.string.live_tv_ui_forget_the_channels_i_picked), "Undo every \"Wrong channel?\" fix.") { sports.clearFixes() }

            }
            if (only == null || only == "recs") SettingsBlock(if (only == null) stringResource(Res.string.live_tv_ui_recordings) else null) {
            StepperRow(stringResource(Res.string.live_tv_ui_start_recording_early), "${settings.recordPreMinutes} minutes",
                onMinus = { change { it.copy(recordPreMinutes = (it.recordPreMinutes - 1).coerceAtLeast(0)) } },
                onPlus = { change { it.copy(recordPreMinutes = (it.recordPreMinutes + 1).coerceAtMost(30)) } })
            StepperRow(stringResource(Res.string.live_tv_ui_keep_recording_after_the_show), "${settings.recordPostMinutes} minutes",
                onMinus = { change { it.copy(recordPostMinutes = (it.recordPostMinutes - 1).coerceAtLeast(0)) } },
                onPlus = { change { it.copy(recordPostMinutes = (it.recordPostMinutes + 1).coerceAtMost(60)) } })
            val storage = remember { com.nuvio.app.livetv.record.RecordingStorage.choices() }
            ChoiceRow(
                stringResource(Res.string.live_tv_ui_save_recordings_to),
                storage.firstOrNull { it.id == settings.recordingStorage }?.label ?: stringResource(Res.string.live_tv_ui_this_device),
                storage.map { (if (it.isSmb) it.label else "${it.label}  (${com.nuvio.app.livetv.record.RecordingStorage.sizeLabel(it.freeBytes)} free)") to it.id },
            ) { v -> change { it.copy(recordingStorage = v) } }
            SwitchRow(
                stringResource(Res.string.live_tv_ui_save_recordings_to_smb),
                stringResource(Res.string.live_tv_ui_smb_mirror_description),
                settings.recordingSmbEnabled,
            ) { enabled ->
                if (enabled && smbConfig == null) {
                    showSmbConfig = true
                } else {
                    change { it.copy(recordingSmbEnabled = enabled) }
                }
            }
            ActionLine(
                title = stringResource(Res.string.live_tv_ui_smb_share),
                detail = smbConfig?.label ?: stringResource(Res.string.live_tv_ui_smb_not_set),
                onClick = { showSmbConfig = true },
            )
            ChoiceRow(
                stringResource(Res.string.live_tv_ui_when_space_runs_low),
                if (settings.recordingSpaceRule == "DELETE_OLDEST") stringResource(Res.string.live_tv_ui_delete_the_oldest_recording) else stringResource(Res.string.live_tv_ui_stop_recording),
                listOf(stringResource(Res.string.live_tv_ui_stop_recording) to "STOP", stringResource(Res.string.live_tv_ui_delete_the_oldest_recording) to "DELETE_OLDEST"),
            ) { v -> change { it.copy(recordingSpaceRule = v) } }

            }
            if (only == null || only == "screen") SettingsBlock(if (only == null) stringResource(Res.string.live_tv_ui_on_screen) else null) {
            SwitchRow(stringResource(Res.string.live_tv_ui_4k_fhd_hd_badges), "Next to channels you've watched.", settings.showQualityBadges) { v -> change { it.copy(showQualityBadges = v) } }
            ChoiceRow(
                stringResource(Res.string.live_tv_ui_clock_over_the_picture),
                if (settings.clockMode == "always") stringResource(Res.string.live_tv_ui_always) else stringResource(Res.string.settings_playback_auto_sync_tolerance_off),
                listOf(stringResource(Res.string.settings_playback_auto_sync_tolerance_off) to "never", "Always" to "always"),
            ) { v -> change { it.copy(clockMode = v) } }
            ChoiceRow(
                stringResource(Res.string.live_tv_ui_clock_position),
                when (settings.clockPosition) { "top_left" -> stringResource(Res.string.live_tv_ui_top_left); "bottom_left" -> stringResource(Res.string.live_tv_ui_bottom_left); "bottom_right" -> stringResource(Res.string.live_tv_ui_bottom_right); else -> stringResource(Res.string.live_tv_ui_top_right) },
                listOf(stringResource(Res.string.live_tv_ui_top_left) to "top_left", stringResource(Res.string.live_tv_ui_top_right) to "top_right", stringResource(Res.string.live_tv_ui_bottom_left) to "bottom_left", stringResource(Res.string.live_tv_ui_bottom_right) to "bottom_right"),
            ) { v -> change { it.copy(clockPosition = v) } }
            ChoiceRow(
                stringResource(Res.string.live_tv_ui_clock_size),
                when (settings.clockSize) { "small" -> stringResource(Res.string.live_tv_ui_small); "large" -> stringResource(Res.string.live_tv_ui_large); else -> stringResource(Res.string.live_tv_ui_medium) },
                listOf(stringResource(Res.string.live_tv_ui_small) to "small", stringResource(Res.string.live_tv_ui_medium) to "medium", stringResource(Res.string.live_tv_ui_large) to "large"),
            ) { v -> change { it.copy(clockSize = v) } }
            StepperRow(stringResource(Res.string.live_tv_ui_clock_opacity), "${settings.clockOpacity} %",
                onMinus = { change { it.copy(clockOpacity = (it.clockOpacity - 10).coerceAtLeast(20)) } },
                onPlus = { change { it.copy(clockOpacity = (it.clockOpacity + 10).coerceAtMost(100)) } })
            SwitchRow(stringResource(Res.string.live_tv_ui_clock_background), "A soft dark pill behind the clock.", settings.clockBackground) { v -> change { it.copy(clockBackground = v) } }

            }
            if (only == null || only == "look") SettingsBlock(stringResource(Res.string.live_tv_ui_starting)) {
            var startPage by remember { mutableStateOf(LiveTvStart.startPage(context)) }
            ChoiceRow(
                stringResource(Res.string.live_tv_ui_open_the_app_on),
                if (startPage == "LIVE_TV") stringResource(Res.string.compose_nav_live_tv) else stringResource(Res.string.compose_nav_home),
                listOf(stringResource(Res.string.compose_nav_home) to "HOME", stringResource(Res.string.compose_nav_live_tv) to "LIVE_TV"),
            ) { v -> LiveTvStart.setStartPage(context, v); startPage = v }
            SwitchRow(stringResource(Res.string.live_tv_ui_play_the_last_channel), "When Live TV opens, start the channel you watched last.", settings.autoPlayLastChannel) { v -> change { it.copy(autoPlayLastChannel = v) } }

            }
            if (only == null || only == "home") SettingsBlock(if (only == null) stringResource(Res.string.live_tv_ui_home_screen) else null) {
            val homeRowOn = settings.homeRowEnabled && profileId !in settings.homeRowHiddenProfiles
            SwitchRow(
                stringResource(Res.string.live_tv_ui_home_row),
                "Show your channels on Nuvio's Home screen for this profile.",
                homeRowOn,
            ) { v ->
                change {
                    it.copy(
                        homeRowEnabled = true,
                        homeRowHiddenProfiles = if (v) it.homeRowHiddenProfiles - profileId else it.homeRowHiddenProfiles + profileId,
                    )
                }
            }
            if (homeRowOn) {
                ChoiceRow(
                    stringResource(Res.string.live_tv_ui_channels_in_the_row),
                    when (settings.homeRowSource) {
                        "recent" -> stringResource(Res.string.live_tv_ui_recently_watched)
                        "favorites", "" -> stringResource(Res.string.live_tv_filter_favorites)
                        else -> user.customGroups.firstOrNull { it.id == settings.homeRowSource }?.name
                            ?: stringResource(Res.string.live_tv_filter_favorites)
                    },
                    buildList {
                        add(stringResource(Res.string.live_tv_filter_favorites) to "favorites")
                        add(stringResource(Res.string.live_tv_ui_recently_watched) to "recent")
                        user.customGroups.forEach { add(it.name to it.id) }
                    },
                ) { v -> change { it.copy(homeRowSource = v) } }
                val liveTvTitle = stringResource(Res.string.live_tv_title)
                ActionLine(
                    stringResource(Res.string.live_tv_ui_row_title),
                    settings.homeRowTitle.ifBlank { liveTvTitle },
                ) { editHomeRowTitle = true }
                ChoiceRow(
                    stringResource(Res.string.live_tv_ui_row_order),
                    when (settings.homeRowSort) {
                        "number" -> stringResource(Res.string.live_tv_ui_channel_number)
                        "ending" -> stringResource(Res.string.live_tv_ui_ending_soonest)
                        else -> stringResource(Res.string.live_tv_ui_your_order)
                    },
                    listOf(
                        stringResource(Res.string.live_tv_ui_your_order) to "yours",
                        stringResource(Res.string.live_tv_ui_channel_number) to "number",
                        stringResource(Res.string.live_tv_ui_ending_soonest) to "ending",
                    ),
                ) { v -> change { it.copy(homeRowSort = v) } }
                ChoiceRow(
                    stringResource(Res.string.live_tv_ui_channels_shown),
                    if (settings.homeRowLimit == 0) stringResource(Res.string.live_tv_ui_filter_all) else "${settings.homeRowLimit}",
                    listOf(
                        "10" to 10,
                        "20" to 20,
                        "40" to 40,
                        stringResource(Res.string.live_tv_ui_filter_all) to 0,
                    ),
                ) { v -> change { it.copy(homeRowLimit = v) } }
                SwitchRow(stringResource(Res.string.live_tv_ui_hide_no_listings), null, settings.homeRowHidePlaceholders) { v -> change { it.copy(homeRowHidePlaceholders = v) } }
                SwitchRow(stringResource(Res.string.live_tv_ui_show_next), null, settings.homeRowShowNext) { v -> change { it.copy(homeRowShowNext = v) } }
                SwitchRow(stringResource(Res.string.live_tv_ui_compact_cards), null, settings.homeRowCompact) { v -> change { it.copy(homeRowCompact = v) } }
            }
            SwitchRow(
                stringResource(Res.string.live_tv_ui_new_episodes_on_home),
                stringResource(Res.string.live_tv_ui_new_episodes_on_home_description),
                settings.calendarNewEpisodeCards,
            ) { v -> change { it.copy(calendarNewEpisodeCards = v) } }
            SwitchRow(
                stringResource(Res.string.live_tv_ui_continue_watching_on_home),
                "Show On Demand titles you started.",
                settings.onDemandHomeRowEnabled,
            ) { v -> change { it.copy(onDemandHomeRowEnabled = v) } }

            }
            if (only == null || only == "sync") SettingsBlock(stringResource(Res.string.live_tv_ui_sync_with_your_nuvio_account)) {
                AccountSyncSection(live)
            }
            if (only == null || only == "sync") SettingsBlock(stringResource(Res.string.live_tv_ui_sync_with_google_drive)) {
                DriveSyncSection(live)
            }

            if (only == null || only == "lock") SettingsBlock(if (only == null) stringResource(Res.string.live_tv_ui_parental_controls) else null) {
            if (settings.parentalPin.isBlank()) {
                ActionLine(stringResource(Res.string.live_tv_ui_set_a_pin), "Then long-press a group to lock it.") { pinStep = "set" }
            } else {
                ActionLine(stringResource(Res.string.live_tv_ui_change_pin), null) { pinStep = "verify-change" }
                ActionLine(stringResource(Res.string.live_tv_ui_remove_pin), "Locked groups open freely again.") { pinStep = "verify-remove" }
            }

            if (settings.parentalPin.isNotBlank()) {
                ChoiceRow(
                    stringResource(Res.string.live_tv_ui_lock_again),
                    when (settings.relockMinutes) {
                        -1 -> stringResource(Res.string.live_tv_ui_when_i_leave_live_tv)
                        0 -> stringResource(Res.string.live_tv_ui_when_app_closes)
                        60 -> stringResource(Res.string.live_tv_ui_after_1_hour)
                        1 -> stringResource(Res.string.live_tv_ui_after_1_minute)
                        else -> stringResource(Res.string.live_tv_ui_after_n_minutes, settings.relockMinutes)
                    },
                    listOf(stringResource(Res.string.live_tv_ui_when_i_leave_live_tv) to "-1", stringResource(Res.string.live_tv_ui_after_1_minute) to "1", stringResource(Res.string.live_tv_ui_after_5_minutes) to "5", stringResource(Res.string.live_tv_ui_after_15_minutes) to "15", stringResource(Res.string.live_tv_ui_after_1_hour) to "60", stringResource(Res.string.live_tv_ui_when_app_closes) to "0"),
                ) { v -> change { it.copy(relockMinutes = v.toIntOrNull() ?: -1) } }
                SwitchRow(stringResource(Res.string.live_tv_ui_lock_adult_groups_automatically), "Groups with an adult name need the PIN too.", settings.lockAdultContent) { v -> change { it.copy(lockAdultContent = v) } }
                user.lockedGroups.filterNot { it.startsWith("vod:") }.forEach { id ->
                    val name = user.groupNames[id] ?: user.customGroups.firstOrNull { it.id == id }?.name ?: allChannels.firstOrNull { it.groupId == id }?.group ?: return@forEach
                    ActionLine(name, stringResource(Res.string.ltv_locked_tap), Icons.Rounded.Lock) { unlock = id }
                }
            }

            }
            if (only == null || only == "reset") SettingsBlock(if (only == null) stringResource(Res.string.compose_player_reset) else null) {
            ActionLine(stringResource(Res.string.live_tv_ui_clear_names_numbers_and_group_order), "Hidden channels and favorites stay as they are.") { confirmReset = true }
            }
        }
    }

    unlock?.let { id ->
        PinDialog(title = stringResource(Res.string.live_tv_ui_enter_your_pin), expected = settings.parentalPin, onPin = { sources.setGroupLocked(id, false); unlock = null }, onDismiss = { unlock = null })
    }
    when (pinStep) {
        "set", "change" -> PinDialog(
            title = stringResource(Res.string.live_tv_ui_choose_a_new_pin),
            setting = true,
            onPin = { pin -> change { it.copy(parentalPin = pin) }; pinStep = null },
            onDismiss = { pinStep = null },
        )
        "verify-change" -> PinDialog(
            title = stringResource(Res.string.live_tv_ui_enter_your_current_pin),
            expected = settings.parentalPin,
            onPin = { pinStep = "change" },
            onDismiss = { pinStep = null },
        )
        "verify-remove" -> PinDialog(
            title = stringResource(Res.string.live_tv_ui_enter_your_pin_to_remove_it),
            expected = settings.parentalPin,
            onPin = {
                change { it.copy(parentalPin = "") }
                scope.launch { live.userState.value.lockedGroups.forEach { id -> live.prefs.setGroupLocked(id, false) } }
                pinStep = null
            },
            onDismiss = { pinStep = null },
        )
    }
    if (confirmReset) {
        LiveAsk(
            stringResource(Res.string.live_tv_ui_clear_your_edits), stringResource(Res.string.live_tv_ui_channel_names_channel_numbers_group_names_and_group_order_go),
            stringResource(Res.string.settings_custom_poster_clear), { confirmReset = false }
        ) {
            confirmReset = false
            scope.launch { live.prefs.resetChannelEdits(); live.prefs.resetGroupEdits() }
        }
    }
    if (showGroupTags) {
        GroupTagsDialog(
            tags = groupTags,
            selected = user.groupTagFilters,
            scanning = scanningTags,
            channelCount = allChannels.size,
            onScan = { countriesOnly ->
                scope.launch {
                    scanningTags = true
                    groupTags = withContext(Dispatchers.Default) {
                        LiveTvGroupTags.scan(allChannels, countriesOnly = countriesOnly)
                    }
                    scanningTags = false
                }
            },
            onToggle = { tag, enabled -> sources.setGroupTagFilter(tag, enabled) },
            onClear = { sources.clearGroupTagFilters() },
            onDismiss = { showGroupTags = false },
        )
    }
    if (editHomeRowTitle) {
        TextPromptDialog(
            title = stringResource(Res.string.live_tv_ui_row_title), initial = settings.homeRowTitle,
            onOk = { title -> change { it.copy(homeRowTitle = title) }; editHomeRowTitle = false }, onDismiss = { editHomeRowTitle = false },
        )
    }
    if (showSmbConfig) {
        SmbConfigDialog(
            initial = smbConfig,
            onSave = { config ->
                SmbSettings.save(context, config)
                smbConfig = config
                if (!settings.recordingSmbEnabled) {
                    change { it.copy(recordingSmbEnabled = true) }
                }
                showSmbConfig = false
            },
            onClear = {
                SmbSettings.clear(context)
                smbConfig = null
                change { it.copy(recordingSmbEnabled = false) }
                showSmbConfig = false
            },
            onDismiss = { showSmbConfig = false },
        )
    }
}

@Composable
private fun SmbConfigDialog(
    initial: SmbConfig?,
    onSave: (SmbConfig) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val appContext = LocalContext.current.applicationContext
    var host by remember(initial) { mutableStateOf(initial?.host.orEmpty()) }
    var port by remember(initial) { mutableStateOf((initial?.port ?: 445).toString()) }
    var share by remember(initial) { mutableStateOf(initial?.share.orEmpty()) }
    var folder by remember(initial) { mutableStateOf(initial?.folder.orEmpty()) }
    var domain by remember(initial) { mutableStateOf(initial?.domain.orEmpty()) }
    var username by remember(initial) { mutableStateOf(initial?.username.orEmpty()) }
    var password by remember(initial) { mutableStateOf(initial?.password.orEmpty()) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var finding by remember { mutableStateOf(false) }
    var findResult by remember { mutableStateOf<String?>(null) }
    var foundComputers by remember { mutableStateOf<List<String>>(emptyList()) }
    var asking by remember { mutableStateOf(false) }

    fun current(): SmbConfig? {
        val hostValue = host.trim()
        val shareValue = share.trim()
        if (hostValue.isBlank() || shareValue.isBlank()) return null
        return SmbConfig(
            host = hostValue,
            port = (port.toIntOrNull() ?: 445).coerceIn(1, 65535),
            share = shareValue,
            folder = folder.trim('/'),
            domain = domain.trim(),
            username = username,
            password = password,
        )
    }

    LiveFullPage(stringResource(Res.string.live_tv_ui_smb_share), onDismiss, actions = {
        if (initial != null) LiveTopButton(stringResource(Res.string.live_tv_ui_smb_clear), !testing) { asking = true }
    }, footer = {
        HubButton(stringResource(if (testing) Res.string.live_tv_ui_smb_testing else Res.string.live_tv_ui_smb_test), Modifier.weight(1f), enabled = !testing && current() != null) {
            val config = current() ?: return@HubButton
            testing = true
            testResult = null
            scope.launch {
                val result = withContext(Dispatchers.IO) { SmbClient.test(config) }
                testing = false
                testResult = if (result.isSuccess) {
                    val free = result.getOrDefault(0L)
                    if (free > 0) getString(Res.string.live_tv_ui_smb_connected_free, com.nuvio.app.livetv.record.RecordingStorage.sizeLabel(free))
                    else getString(Res.string.live_tv_ui_smb_connected)
                } else result.exceptionOrNull()?.message ?: getString(Res.string.live_tv_ui_smb_connection_failed)
            }
        }
        HubButton(stringResource(Res.string.live_tv_ui_smb_save), Modifier.weight(1f), primary = true, enabled = !testing && current() != null) { current()?.let(onSave) }
    }) {
        LiveScroll {
            // Find on network: fills the address in, so it never has to be typed.
            LiveRows(Modifier.padding(top = 6.dp)) {
                HubItem(
                    if (finding) stringResource(Res.string.ltv_looking) else stringResource(Res.string.live_tv_ui_find_on_network), sub = findResult, icon = Icons.Rounded.Search, enabled = !finding && !testing,
                    end = if (finding) ({ Spinner() }) else null
                ) {
                    finding = true
                    findResult = null
                    foundComputers = emptyList()
                    scope.launch {
                        com.nuvio.app.livetv.record.NetworkFolderFinder.search(appContext).collect { state ->
                            foundComputers = state.found.map { it.host }
                            findResult = when {
                                state.noNetwork -> "This phone isn't on Wi-Fi or Ethernet"
                                state.found.isNotEmpty() -> "${state.found.size} found so far"
                                state.searching -> "Looking for computers on your network"
                                state.vpnInTheWay -> "A VPN is carrying the app's connections; only devices that announce themselves were found"
                                else -> "No computers found. Type the address instead."
                            }
                            if (!state.searching) finding = false
                        }
                    }
                }
                foundComputers.forEach { address -> HubItem(address, icon = Icons.Rounded.Computer, on = host == address, role = Role.RadioButton, end = { HubTick(host == address, round = true) }) { host = address } }
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                testResult?.let { HubInfo(it) }
                HubField(stringResource(Res.string.live_tv_ui_smb_host), host, 200, keyboard = KeyboardType.Ascii) { host = it }
                HubField(stringResource(Res.string.live_tv_ui_smb_share_name), share, 200, keyboard = KeyboardType.Ascii) { share = it }
                HubField(stringResource(Res.string.live_tv_ui_smb_folder), folder, 400, keyboard = KeyboardType.Ascii) { folder = it }
                HubField(stringResource(Res.string.live_tv_ui_smb_username), username, 200, keyboard = KeyboardType.Ascii) { username = it }
                HubField(stringResource(Res.string.live_tv_ui_smb_password), password, 400, keyboard = KeyboardType.Password) { password = it }
                HubField(stringResource(Res.string.live_tv_ui_smb_domain), domain, 200, keyboard = KeyboardType.Ascii) { domain = it }
                HubField(stringResource(Res.string.live_tv_ui_smb_port), port, 5, keyboard = KeyboardType.Number) { port = it.filter(Char::isDigit) }
            }
        }
    }
    if (asking) LiveAsk(stringResource(Res.string.ltv_remove_share), stringResource(Res.string.ltv_remove_share_line), stringResource(Res.string.action_remove), { asking = false }) { asking = false; onClear() }
}

@Composable
private fun SettingsBlock(title: String?, content: @Composable () -> Unit) =
    LiveUnlessEmpty({ if (title != null) HubHeading(title) else Spacer(Modifier.height(6.dp)) }) { LiveRows(inset = if (LocalInset.current) 16.dp else 0.dp, content = content) }

/** Pages of their own keep room at the sides; the list of topics stands on a page that already has it. */
private val LocalInset = compositionLocalOf { false }

@Composable
private fun SwitchRow(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    if (found(title, detail)) HubSwitchItem(title, checked, detail) { onChange(!checked) }
}

@Composable
private fun ActionLine(title: String, detail: String?, icon: ImageVector? = null, onClick: () -> Unit) {
    if (found(title, detail)) HubItem(title, sub = detail, icon = icon, opens = true, onClick = onClick)
}

/** A line that only tells you something. */
@Composable
private fun TextLine(text: String) {
    if (LocalFind.current.isBlank()) HubText(text, Modifier.padding(horizontal = 16.dp, vertical = 12.dp), 14, color = Hub.muted)
}

@Composable
private fun StepperRow(title: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    if (!found(title, value)) return
    @Composable fun Step(sign: String, label: String, onClick: () -> Unit) = Box(
        Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(Hub.text.copy(alpha = .1f)).clickable(onClickLabel = label, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center
    ) { HubText(sign, size = 22, weight = FontWeight.SemiBold) }
    HubItem(title, sub = value, end = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Step("\u2212", stringResource(Res.string.ltv_less), onMinus)
            Step("+", stringResource(Res.string.ltv_more), onPlus)
        }
    }, onClick = null)
}

@Composable
private fun <T> ChoiceRow(title: String, current: String, options: List<Pair<String, T>>, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    if (found(title, current)) HubItem(title, sub = current, opens = true) { open = true }
    if (!open) return
    // Some choices say a little more in the list than on the row.
    val at = options.firstOrNull { it.first == current } ?: options.firstOrNull { it.first.startsWith(current) }
    if (options.size > 12) LivePick(
        title, options.mapIndexed { i, o -> "$i" to o.first }, picked = options.indexOf(at).toString(), onDismiss = { open = false }, onPick = { i -> open = false; onPick(options[i.toInt()].second) }
    ) else LiveChoices(title, options, { it == at?.second }, { open = false }, onPick = onPick)
}

/** Syncs your Live TV setup through your own Google Drive, shared with the TV app. */
@Composable
private fun AccountSyncSection(live: LiveTv) {
    val sync = remember { live.cloudSync }
    val state by sync.state.collectAsStateWithLifecycle()
    var confirmDelete by remember { mutableStateOf(false) }

    if (!state.available) {
        TextLine(stringResource(Res.string.live_tv_ui_setup_sync_works_with_the_official_nuvio_server_it_isn_t_ava))
        return
    }
    if (!state.signedIn) {
        TextLine(stringResource(Res.string.live_tv_ui_sign_in_to_your_nuvio_account_profile_account_to_keep_your_l))
        return
    }
    TextLine("Signed in as ${state.email ?: "your Nuvio account"}.")
    SwitchRow(
        stringResource(Res.string.live_tv_ui_setup_sync),
        stringResource(Res.string.live_tv_ui_setup_sync_description),
        state.enabled,
    ) { v -> if (v) sync.turnOn() else sync.turnOff() }
    if (state.enabled) {
        TextLine(if (state.lastSyncMs > 0) {
                stringResource(Res.string.live_tv_ui_last_synced, java.text.DateFormat.getDateTimeInstance(
                    java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT
                ).format(java.util.Date(state.lastSyncMs)))
            } else stringResource(Res.string.live_tv_ui_not_synced_yet))
        ActionLine(stringResource(Res.string.settings_simkl_sync_now), stringResource(Res.string.live_tv_ui_check_changes)) { sync.syncNow() }
        ActionLine(stringResource(Res.string.live_tv_ui_restore_the_previous_copy), stringResource(Res.string.live_tv_ui_bring_back_saved)) { sync.restorePrevious() }
        ActionLine(stringResource(Res.string.live_tv_ui_delete_the_saved_copy), stringResource(Res.string.live_tv_ui_delete_keeps_device)) { confirmDelete = true }
    }
    if (state.busy) TextLine(stringResource(Res.string.live_tv_ui_working))
    state.message?.let {
        TextLine(it)
    }

    if (confirmDelete) {
        LiveAsk(
            stringResource(Res.string.live_tv_ui_delete_the_saved_live_tv_setup), stringResource(Res.string.live_tv_ui_your_nuvio_account_s_saved_copy_is_removed_this_device_keeps),
            stringResource(Res.string.action_delete), { confirmDelete = false }
        ) { confirmDelete = false; sync.deleteCloudCopy() }
    }
}

@Composable
private fun DriveSyncSection(live: LiveTv) {
    val sync = live.driveSync
    val state by sync.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val codeCopied = stringResource(Res.string.settings_tracking_device_code_copied)
    val googleCodeLabel = stringResource(Res.string.live_tv_ui_google_code)
    val scope = rememberCoroutineScope()
    var askRestore by remember { mutableStateOf<com.nuvio.app.livetv.sync.LiveTvDriveSync.BackupInfo?>(null) }
    var checking by remember { mutableStateOf(false) }

    if (!state.available) {
        TextLine(stringResource(Res.string.live_tv_ui_google_drive_sync_isn_t_set_up_in_this_build_no_google_clien))
        return
    }
    if (!state.connected) {
        ActionLine(
            stringResource(Res.string.live_tv_ui_connect_google_drive),
            stringResource(Res.string.live_tv_ui_keeps_your_groups_favorites_names_and_playlists_in_step_with),
        ) { sync.beginSignIn() }
    } else {
        val connectedBase = state.email?.let {
            stringResource(Res.string.live_tv_ui_connected_as, stringResource(Res.string.settings_debrid_connected), it)
        } ?: stringResource(Res.string.settings_debrid_connected)
        TextLine(if (state.lastSyncMs > 0) stringResource(
                Res.string.live_tv_ui_connected_last_synced_short,
                connectedBase,
                java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(state.lastSyncMs)),
            ) else stringResource(Res.string.live_tv_ui_connected, connectedBase))
        SwitchRow(stringResource(Res.string.live_tv_ui_sync_automatically), stringResource(Res.string.live_tv_ui_backup_soon), state.autoSync) { sync.setAutoSync(it) }
        if (com.nuvio.app.features.usenet.UsenetRepository.isSupported) {
            val usenet by sync.usenetSync.collectAsStateWithLifecycle()
            SwitchRow(stringResource(Res.string.live_tv_ui_sync_usenet), stringResource(Res.string.live_tv_ui_sync_usenet_description), usenet) { sync.setUsenetSync(it) }
        }
        ActionLine(stringResource(Res.string.live_tv_ui_back_up_now), stringResource(Res.string.live_tv_ui_save_setup_to_drive)) { sync.backUpNow() }
        ActionLine(stringResource(Res.string.live_tv_ui_restore_from_google_drive), stringResource(Res.string.live_tv_ui_replace_with_saved)) {
            scope.launch {
                checking = true
                val info = sync.backupInfo()
                checking = false
                if (info == null) android.widget.Toast.makeText(context, getString(Res.string.live_tv_ui_no_backup_found_in_google_drive_yet), android.widget.Toast.LENGTH_SHORT).show()
                else askRestore = info
            }
        }
        ActionLine(stringResource(Res.string.live_tv_disconnect), stringResource(Res.string.live_tv_ui_stops_syncing)) { sync.disconnect() }
    }
    if (state.busy || checking) TextLine(stringResource(Res.string.live_tv_ui_working))
    state.message?.let { TextLine(it) }

    state.signIn?.let { p ->
        // The browser opens at Google's page with the code already in it: choose your account and approve.
        androidx.compose.runtime.LaunchedEffect(p.userCode) {
            // The code goes on the clipboard too, to paste if Google's page asks for it.
            runCatching {
                (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                    .setPrimaryClip(android.content.ClipData.newPlainText(googleCodeLabel, p.userCode))
            }
            runCatching {
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(p.qrUrl)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        HubSheet(stringResource(Res.string.live_tv_ui_connect_google_drive), { sync.cancelSignIn() }, stringResource(Res.string.live_tv_ui_your_browser_opens_google_s_page_if_it_asks_for_a_code_paste), footer = {
            HubButton(stringResource(Res.string.settings_tracking_device_code_copy), Modifier.weight(1f)) {
                runCatching {
                    (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                        .setPrimaryClip(android.content.ClipData.newPlainText(googleCodeLabel, p.userCode))
                    tell(context, codeCopied)
                }
            }
            HubButton(stringResource(Res.string.ltv_open_google), Modifier.weight(1f), primary = true) {
                runCatching {
                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(p.qrUrl)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        }) {
            HubText(p.userCode, Modifier.fillMaxWidth(), 34, FontWeight.Bold, align = TextAlign.Center)
            HubText(p.url, Modifier.fillMaxWidth(), 14, align = TextAlign.Center)
            HubText(stringResource(Res.string.live_tv_ui_this_window_closes_by_itself_once_you_ve_approved_it), Modifier.fillMaxWidth(), 13, color = Hub.muted, align = TextAlign.Center)
        }
    }
    askRestore?.let { info ->
        LiveAsk(
            stringResource(Res.string.live_tv_ui_restore_from_google_drive_2),
            stringResource(
                Res.string.live_tv_ui_saved_on_device,
                java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(info.savedAtMs)),
                if (info.fromThisTv) stringResource(Res.string.live_tv_ui_this_device) else info.device,
            ), stringResource(Res.string.live_tv_ui_restore), { askRestore = null }
        ) { askRestore = null; sync.restoreNow() }
    }
}

/** Which groups of your playlists are listed. Your own groups always are; those you delete instead. */
@Composable
private fun GroupVisibilityPage(vm: LiveTvViewModel, onDismiss: () -> Unit) {
    val channels by vm.allChannels.collectAsStateWithLifecycle()
    val user by vm.user.collectAsStateWithLifecycle()
    var find by rememberSaveable { mutableStateOf("") }
    val groups by produceState<List<LiveGroup>?>(null, channels, user.groupNames) {
        value = withContext(Dispatchers.Default) { channels.groupBy { it.groupId }.map { (id, list) -> LiveGroup(id, user.groupNames[id] ?: list.first().group, list.size) } }
    }
    val all = groups
    val ids = all.orEmpty().mapTo(HashSet()) { it.id }
    val off = ids.count { it in user.hiddenGroups }
    LiveFullPage(stringResource(Res.string.live_tv_ui_show_or_hide_groups), onDismiss, stringResource(Res.string.ltv_shown_hidden, ids.size - off, off), actions = {
        if (off > 0) LiveTopButton(stringResource(Res.string.live_tv_ui_show_all)) { vm.updateGroupVisibility(show = ids, hide = emptySet()) }
        else if (ids.isNotEmpty()) LiveTopButton(stringResource(Res.string.ltv_hide_all)) { vm.updateGroupVisibility(show = emptySet(), hide = ids) }
    }) {
        HubSearch(find, stringResource(Res.string.ltv_search_groups), Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { find = it }
        LazyColumn(Modifier.weight(1f), contentPadding = hubEnd()) {
            if (all == null) item { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { Spinner() } }
            else if (all.isEmpty()) item { LiveNothing(stringResource(Res.string.live_tv_ui_group_tags_no_channels)) }
            items(all.orEmpty().filter { find.isBlank() || it.title.contains(find.trim(), true) }, key = { it.id }) { g ->
                val on = g.id !in user.hiddenGroups
                HubSwitchItem(g.title, on, channelsText( g.count), modifier = Modifier.alpha(if (on) 1f else .6f)) { vm.setGroupHidden(g.id, on) }
                HubLine()
            }
        }
    }
}

/** The order the groups are listed in: yours, the playlist's or by name. */
@Composable
private fun GroupOrderPage(vm: LiveTvViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val live = remember { LiveTv.get(context) }
    val settings by live.prefs.settings.collectAsStateWithLifecycle(initialValue = LiveTvSettings())
    val channels by vm.allChannels.collectAsStateWithLifecycle()
    val user by vm.user.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val list by produceState<List<LiveGroup>?>(null, channels, user.groupNames, user.customGroups, user.groupOrder, settings.groupSort) {
        value = withContext(Dispatchers.Default) {
            val ranks = com.nuvio.app.livetv.model.PlaylistGroupOrder.ranks
            val all = user.customGroups.map { LiveGroup(it.id, it.name, it.channelKeys.size) } +
                channels.groupBy { it.groupId }.map { (id, c) -> LiveGroup(id, user.groupNames[id] ?: c.first().group, c.size) }.sortedBy { ranks[it.id] ?: Int.MAX_VALUE }
            when (settings.groupSort) {
                "playlist" -> all
                "name" -> all.sortedBy { it.title.lowercase() }
                else -> { val at = user.groupOrder.withIndex().associate { it.value to it.index }; all.sortedBy { at[it.id] ?: Int.MAX_VALUE } }
            }
        }
    }
    LiveFullPage(stringResource(Res.string.live_tv_ui_order_of_groups), onDismiss) {
        val sorts = listOf("custom", "playlist", "name")
        LiveSegments(
            listOf(stringResource(Res.string.live_tv_ui_your_order), stringResource(Res.string.ltv_playlist_order), stringResource(Res.string.ltv_a_to_z)), sorts.indexOf(settings.groupSort).coerceAtLeast(0),
            Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
        ) { i -> scope.launch { live.prefs.updateSettings { it.copy(groupSort = sorts[i]) } } }
        val now = list
        if (now == null) Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { Spinner() }
        else if (now.isEmpty()) LiveNothing(stringResource(Res.string.live_tv_ui_group_tags_no_channels))
        else LiveDragList(now, { it.id }, { vm.saveGroupOrder(it.map { g -> g.id }) }, Modifier.weight(1f), header = { item { HubNote(stringResource(Res.string.ltv_drag_group_note)) } }) { g ->
            val off = g.id in user.hiddenGroups
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                HubText(g.title, weight = FontWeight.SemiBold, color = if (off) Hub.muted else Hub.text, maxLines = 1)
                HubText(if (off) stringResource(Res.string.settings_homescreen_hidden) else channelsText( g.count), size = 13, color = Hub.muted)
            }
        }
    }
}

@Composable
private fun GroupTagsDialog(
    tags: List<LiveTvGroupTags.Tag>,
    selected: Set<String>,
    scanning: Boolean,
    channelCount: Int,
    onScan: (Boolean) -> Unit,
    onToggle: (String, Boolean) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    var countriesOnly by remember { mutableStateOf(true) }
    LiveFullPage(stringResource(Res.string.live_tv_ui_filter_by_group_tag), onDismiss, actions = {
        if (selected.isNotEmpty()) LiveTopButton(stringResource(Res.string.live_tv_ui_group_tags_clear), onClick = onClear)
    }) {
        LiveScroll {
            HubNote(stringResource(Res.string.live_tv_ui_group_tags_hint))
            LiveRows {
                HubSwitchItem(stringResource(Res.string.live_tv_ui_group_tags_countries_only), countriesOnly, stringResource(Res.string.live_tv_ui_group_tags_countries_only_desc)) {
                    countriesOnly = !countriesOnly
                    onScan(countriesOnly)
                }
                HubItem(
                    when {
                        scanning -> stringResource(Res.string.live_tv_ui_group_tags_scanning)
                        tags.isEmpty() && countriesOnly -> stringResource(Res.string.live_tv_ui_group_tags_scan_countries)
                        tags.isEmpty() -> stringResource(Res.string.live_tv_ui_group_tags_scan)
                        countriesOnly -> stringResource(Res.string.live_tv_ui_group_tags_scan_countries_again)
                        else -> stringResource(Res.string.live_tv_ui_group_tags_scan_again)
                    }, icon = Icons.Rounded.Refresh, enabled = !scanning && channelCount > 0
                ) { onScan(countriesOnly) }
            }
            when {
                scanning -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { Spinner() }
                tags.isNotEmpty() -> LiveChips(Modifier.padding(16.dp)) {
                    tags.forEach { tag ->
                        val on = selected.any { it.equals(tag.label, ignoreCase = true) }
                        HubChip("${tag.label} (${tag.channelCount})", on) { onToggle(tag.label, !on) }
                    }
                }
                channelCount == 0 -> LiveNothing(stringResource(Res.string.live_tv_ui_group_tags_no_channels))
                else -> LiveNothing(stringResource(if (countriesOnly) Res.string.live_tv_ui_group_tags_empty_countries else Res.string.live_tv_ui_group_tags_empty))
            }
        }
    }
}
