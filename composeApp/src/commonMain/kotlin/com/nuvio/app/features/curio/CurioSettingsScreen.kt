package com.nuvio.app.features.curio

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.features.curio.engine.CurioPicksStore
import com.nuvio.app.features.curio.engine.CurioTrackerRatings
import com.nuvio.app.features.tracking.TrackingProviderId
import com.nuvio.app.features.tracking.TrackingProviderRegistry
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsGroupDivider
import com.nuvio.app.features.settings.SettingsNavigationRow
import com.nuvio.app.features.settings.SettingsSection
import com.nuvio.app.features.settings.SettingsSwitchRow
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.curio_settings_ask_sub
import nuvio.composeapp.generated.resources.curio_settings_ask_title
import nuvio.composeapp.generated.resources.curio_settings_hidden_none
import nuvio.composeapp.generated.resources.curio_settings_hidden_row_sub
import nuvio.composeapp.generated.resources.curio_settings_hidden_row_title
import nuvio.composeapp.generated.resources.curio_settings_hidden_title
import nuvio.composeapp.generated.resources.curio_settings_hidden_unhide
import nuvio.composeapp.generated.resources.curio_settings_hidden_unknown_short
import nuvio.composeapp.generated.resources.curio_settings_ratings
import nuvio.composeapp.generated.resources.curio_settings_trackers_export_sub
import nuvio.composeapp.generated.resources.curio_settings_trackers_export_title
import nuvio.composeapp.generated.resources.curio_settings_trakt_export_sub
import nuvio.composeapp.generated.resources.curio_settings_trakt_export_title
import nuvio.composeapp.generated.resources.curio_settings_trakt_import_sub
import nuvio.composeapp.generated.resources.curio_settings_trakt_import_title
import nuvio.composeapp.generated.resources.settings_curio_title
import org.jetbrains.compose.resources.stringResource

/** The Curio settings page: the Curio rows on Home, and how trailers play on the Curio page. Ported from TV. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CurioSettingsScreen(
    onBack: () -> Unit,
) {
    val profileId = ProfileRepository.activeProfileId
    val revision by CurioStateRepository.revision.collectAsStateWithLifecycle()
    val stored = remember(profileId, revision) { CurioStateRepository.current(profileId) }
    NuvioScreen(modifier = Modifier.fillMaxSize()) {
        stickyHeader {
            NuvioScreenHeader(
                title = stringResource(Res.string.settings_curio_title),
                onBack = onBack,
            )
        }
        curioSettingsContent(isTablet = false, stored = stored, profileId = profileId)
    }
}

internal fun LazyListScope.curioSettingsContent(
    isTablet: Boolean,
    stored: CurioStoredState,
    profileId: Int,
) {
    val homeKeys = stored.homeRowKeys()
    val setRow: (String, Boolean) -> Unit = { key, shown ->
        val chosen = homeKeys.toMutableSet()
        if (shown) chosen.add(key) else chosen.remove(key)
        CurioStateRepository.update(profileId) { it.copy(homeRows = curioAllRowKeys().filter { row -> row in chosen }) }
    }

    item(key = "curio_settings_home_rows") {
        SettingsSection(title = "Home rows", isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                CurioHomeType.entries.forEachIndexed { index, section ->
                    if (index > 0) SettingsGroupDivider(isTablet = isTablet)
                    if (section.hasMoods) {
                        CurioMoodRowsSetting(
                            section = section,
                            homeKeys = homeKeys,
                            isTablet = isTablet,
                            onSet = setRow,
                        )
                    } else {
                        val key = curioRowHomeKey(section, CurioMood.ForYou)
                        SettingsSwitchRow(
                            title = "${section.homeRowTitle()} row",
                            description = "A row of ${section.homeRowTitle().lowercase()} picks on Home",
                            checked = key in homeKeys,
                            isTablet = isTablet,
                            onCheckedChange = { setRow(key, it) },
                        )
                    }
                }
            }
        }
    }

    item(key = "curio_settings_trailers") {
        SettingsSection(title = "Trailers", isTablet = isTablet) {
            SettingsGroup(isTablet = isTablet) {
                SettingsSwitchRow(
                    title = "Trailers on Curio",
                    description = "Play a title's trailer while it's focused on the Curio page",
                    checked = stored.trailers != false,
                    isTablet = isTablet,
                    onCheckedChange = { on -> CurioStateRepository.update(profileId) { it.copy(trailers = on) } },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = "Play trailers muted",
                    description = "Curio's trailers play without sound",
                    checked = stored.trailersMuted == true,
                    isTablet = isTablet,
                    onCheckedChange = { on -> CurioStateRepository.update(profileId) { it.copy(trailersMuted = on) } },
                )
            }
        }
    }

    item(key = "curio_settings_ratings") { CurioRatingsSetting(stored, profileId, isTablet) }
    item(key = "curio_settings_hidden") { CurioHiddenSetting(stored, profileId, isTablet) }
}

/** How ratings are asked for, and which trackers they come from and go to. A tracker's switches show once it is connected. */
@Composable
private fun CurioRatingsSetting(stored: CurioStoredState, profileId: Int, isTablet: Boolean) {
    val connected by TrackingProviderRegistry.connectedProviderIds.collectAsStateWithLifecycle()
    val otherTrackers by CurioTrackerRatings.connectedNames.collectAsStateWithLifecycle(initialValue = emptyList())
    SettingsSection(title = stringResource(Res.string.curio_settings_ratings), isTablet = isTablet) {
        SettingsGroup(isTablet = isTablet) {
            SettingsSwitchRow(
                title = stringResource(Res.string.curio_settings_ask_title),
                description = stringResource(Res.string.curio_settings_ask_sub),
                checked = stored.askAfterWatching != false,
                isTablet = isTablet,
                onCheckedChange = { on -> CurioStateRepository.update(profileId) { it.copy(askAfterWatching = on) } },
            )
            if (TrackingProviderId.TRAKT in connected) {
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.curio_settings_trakt_import_title),
                    description = stringResource(Res.string.curio_settings_trakt_import_sub),
                    checked = stored.traktImport == true,
                    isTablet = isTablet,
                    onCheckedChange = { on ->
                        CurioStateRepository.update(profileId) { it.copy(traktImport = on) }
                        if (on) CurioPicksStore.requestRebuild()
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.curio_settings_trakt_export_title),
                    description = stringResource(Res.string.curio_settings_trakt_export_sub),
                    checked = stored.traktExport == true,
                    isTablet = isTablet,
                    onCheckedChange = { on -> CurioStateRepository.update(profileId) { it.copy(traktExport = on) } },
                )
            }
            if (otherTrackers.isNotEmpty()) {
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.curio_settings_trackers_export_title),
                    description = stringResource(Res.string.curio_settings_trackers_export_sub, otherTrackers.joinToString(", ")),
                    checked = stored.trackersExport == true,
                    isTablet = isTablet,
                    onCheckedChange = { on -> CurioStateRepository.update(profileId) { it.copy(trackersExport = on) } },
                )
            }
        }
    }
}

/** The titles marked Not for me, newest first. Tapping one brings it back. */
@Composable
private fun CurioHiddenSetting(stored: CurioStoredState, profileId: Int, isTablet: Boolean) {
    var open by rememberSaveable { mutableStateOf(false) }
    val times = stored.ratedAt.orEmpty()
    val keys = stored.dismissed.asReversed().sortedByDescending { times[it] ?: 0L }
    SettingsSection(title = stringResource(Res.string.curio_settings_hidden_title), isTablet = isTablet) {
        SettingsGroup(isTablet = isTablet) {
            SettingsNavigationRow(
                title = stringResource(Res.string.curio_settings_hidden_row_title) + if (keys.isEmpty()) "" else " (${keys.size})",
                description = stringResource(
                    if (keys.isEmpty()) Res.string.curio_settings_hidden_none else Res.string.curio_settings_hidden_row_sub,
                ),
                isTablet = isTablet,
                onClick = { open = !open },
            )
            if (open) {
                val names = remember(keys) { CurioPicksStore.ratedTitles(keys).associate { it.key to it.name } }
                keys.forEach { key ->
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsNavigationRow(
                        title = names[key] ?: stringResource(Res.string.curio_settings_hidden_unknown_short),
                        description = stringResource(Res.string.curio_settings_hidden_unhide),
                        isTablet = isTablet,
                        onClick = { CurioStateRepository.react(profileId, key, CurioReaction.Cleared) },
                    )
                }
            }
        }
    }
}

/** Movies or Series: a row to open, then one switch for each mood. */
@Composable
private fun CurioMoodRowsSetting(
    section: CurioHomeType,
    homeKeys: List<String>,
    isTablet: Boolean,
    onSet: (String, Boolean) -> Unit,
) {
    var open by rememberSaveable(section.storageKey) { mutableStateOf(false) }
    val onCount = CurioMood.entries.count { curioRowHomeKey(section, it) in homeKeys }
    SettingsNavigationRow(
        title = section.homeRowTitle(),
        description = if (onCount == 0) "No rows on" else "$onCount row${if (onCount == 1) "" else "s"} on",
        isTablet = isTablet,
        onClick = { open = !open },
    )
    if (open) {
        CurioMood.entries.forEach { mood ->
            val key = curioRowHomeKey(section, mood)
            SettingsSwitchRow(
                title = mood.homeRowTitle(),
                description = "A ${section.homeRowTitle().lowercase()} row of ${mood.homeRowTitle().lowercase()} picks on Home",
                checked = key in homeKeys,
                isTablet = isTablet,
                horizontalPadding = if (isTablet) 36.dp else 32.dp,
                onCheckedChange = { onSet(key, it) },
            )
        }
    }
}
