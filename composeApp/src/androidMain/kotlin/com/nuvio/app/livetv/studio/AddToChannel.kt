package com.nuvio.app.livetv.studio

import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.getString
import nuvio.composeapp.generated.resources.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.hub.HubHost
import com.nuvio.app.features.hub.HubPages
import com.nuvio.app.hub.*
import com.nuvio.app.livetv.LiveTv
import com.nuvio.app.livetv.community.CommunityModel
import com.nuvio.app.livetv.data.CustomChannelDef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The quick way onto a 24/7 channel, from a title's page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddToChannelSheet(item: MetaPreview, imdbId: String?, poster: String?, onDone: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val repository = remember { LiveTv.get(context).repository }
    var title by remember { mutableStateOf<StudioTitle?>(null) }
    var channels by remember { mutableStateOf<List<CustomChannelDef>>(emptyList()) }
    var seasons by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var target by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf(item.name) }
    var shuffle by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var shared by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }
    LaunchedEffect(item.id) {
        channels = withContext(Dispatchers.IO) { repository.customChannels() }
        val found = ChannelStudioData.title(item.studioType, item.id) ?: imdbId?.takeIf { it != item.id }?.let { ChannelStudioData.title(item.studioType, it) }
        if (found == null) { Hub.say(getString(Res.string.hub_couldnt_be_looked_up_try_again, item.name)); onDone(); return@LaunchedEffect }
        title = found
        name = found.name
        val all = found.entries.mapNotNullTo(LinkedHashSet()) { it.season }
        // Specials are left out unless there is nothing else.
        seasons = all.filterTo(LinkedHashSet()) { it > 0 }.ifEmpty { all }
        found.key.substringAfter(':').takeIf { it.startsWith("tt") }?.let { shared = CommunityModel.get(context).countWith(it) }
    }
    val t = title
    if (t == null) {
        HubSheet(stringResource(Res.string.hub_add_to_a_24_7_channel), onDone) { Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Hub.accent) } }
        return
    }
    val isShow = t.key.startsWith("series:")
    val all = t.entries.mapNotNull { it.season }.distinct().sorted()
    val chosen = if (isShow) t.entries.filter { it.season == null || it.season in seasons } else t.entries
    HubSheet(
        stringResource(Res.string.hub_add_to_a_24_7_channel), { if (!saving) onDone() }, if (isShow) stringResource(Res.string.hub_pick_the_seasons_to_add) else t.name, canClose = !saving, footer = {
            HubButton(
                if (isShow) pluralStringResource(Res.plurals.hub_add_episodes, chosen.size, chosen.size, lengthWords(chosen.sumOf { it.durationMs })) else stringResource(Res.string.hub_add_movie, lengthWords(chosen.sumOf { it.durationMs })),
                Modifier.weight(1f), primary = true, enabled = chosen.isNotEmpty() && !saving
            ) {
                saving = true
                scope.launch {
                    val to = target
                    val on = try {
                        if (to == null) repository.createCustomChannel(name.trim().ifBlank { t.name }, poster ?: t.poster, shuffle, chosen)?.name
                        else channels.firstOrNull { it.id == to }?.name?.takeIf { repository.addEntriesToCustomChannel(to, chosen) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    saving = false
                    Hub.say(if (on != null) getString(Res.string.hub_added_to, on) else getString(Res.string.hub_the_channel_couldnt_be_saved_try_again))
                    if (on != null) close(onDone)
                }
            }
        }
    ) {
        if (isShow && all.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            all.forEach { n ->
                val on = n in seasons
                if (n == 0) HubChip(stringResource(Res.string.hub_specials), on) { seasons = if (on) seasons - n else seasons + n }
                else HubChip("$n", on, Modifier.width(48.dp), wide = false) { seasons = if (on) seasons - n else seasons + n }
            }
        }
        HubText(stringResource(Res.string.hub_add_to), size = 14, weight = FontWeight.SemiBold)
        HubGroup(inSheet = true) {
            HubChoice(stringResource(Res.string.hub_new_channel), target == null) { target = null }
            channels.forEach { c ->
                HubLine()
                HubChoice(c.name, target == c.id, sub = pluralStringResource(Res.plurals.hub_videos, c.entries.size, c.entries.size)) { target = c.id }
            }
        }
        if (target == null) {
            HubField(stringResource(Res.string.hub_name), name, ChannelStudioState.MAX_NAME, hint = t.name) { name = it }
            HubGroup(inSheet = true) { HubSwitchItem(stringResource(Res.string.hub_shuffle), shuffle, sub = stringResource(Res.string.hub_plays_everything_in_a_mixed_order)) { shuffle = !shuffle } }
        }
        HubPromo(stringResource(Res.string.hub_open_in_channel_builder), stringResource(Res.string.hub_set_times_episodes_and_sources), Icons.Rounded.Tune) {
            val base = channels.firstOrNull { it.id == target }
            val def = (base ?: newChannel(name.trim().ifBlank { t.name }, shuffle, poster ?: t.poster.orEmpty())).withVideos(t, chosen, on = true)
            close { onDone(); openStudio(def, base) }
        }
        shared?.takeIf { it.first > 0 }?.let { (n, more) ->
            HubPromo(stringResource(Res.string.hub_browse_community), if (more) stringResource(Res.string.hub_more_than_channels_with_this_title, n) else pluralStringResource(Res.plurals.hub_channels_with_this_title, n, n), Icons.Rounded.Groups) {
                close { onDone(); HubHost.open?.invoke(HubPages.COMMUNITY, "with:${t.key.substringAfter(':')}:${t.name}") }
            }
        }
    }
}
