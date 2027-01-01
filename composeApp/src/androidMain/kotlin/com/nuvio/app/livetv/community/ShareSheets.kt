package com.nuvio.app.livetv.community

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.hub.HubHost
import com.nuvio.app.hub.*
import com.nuvio.app.livetv.data.CustomChannelDef
import com.nuvio.app.livetv.studio.pictures
import com.nuvio.app.roads.RoadCover
import com.nuvio.app.roads.RoadMap
import com.nuvio.app.roads.RoadShareJson
import com.nuvio.app.roads.ShareStatus
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private enum class ShareStep { SIGN_IN, ASK, SENDING, SENT }

/** The words that differ between a channel and a road map. */
private class ShareWords(val ask: String, val line: String, val signIn: String, val sent: String)

/** Asks whether to share something, or to update it where it is shared already. */
@Composable
private fun ShareSheet(words: ShareWords, update: Boolean, notice: String?, art: @Composable () -> Unit, send: suspend (by: String) -> String?, onClose: () -> Unit) {
    val model = CommunityModel.get(LocalContext.current)
    val signedIn by model.signedIn.collectAsState()
    val maker by model.maker.collectAsState()
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf(if (signedIn) ShareStep.ASK else ShareStep.SIGN_IN) }
    var error by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf<String?>(null) }
    var anonymous by remember { mutableStateOf(false) }
    val shown = name ?: maker.orEmpty()
    val busy = step == ShareStep.SENDING
    LaunchedEffect(signedIn) { if (signedIn && step == ShareStep.SIGN_IN) step = ShareStep.ASK }
    val title = when (step) { ShareStep.SIGN_IN -> stringResource(Res.string.hub_sign_in_to_share); ShareStep.SENT -> stringResource(Res.string.hub_sent); else -> if (update) stringResource(Res.string.hub_update_the_shared_version_ca5c) else words.ask }
    val line = when (step) { ShareStep.SIGN_IN -> words.signIn; ShareStep.SENT -> words.sent; else -> if (update) stringResource(Res.string.hub_people_will_see_your_changes_once_theyre_approve) else words.line }
    HubSheet(title, onClose, line, top = { Box(Modifier.fillMaxWidth().padding(bottom = 16.dp), contentAlignment = Alignment.Center) { art() } }, canClose = !busy, footer = {
        when (step) {
            ShareStep.SIGN_IN -> {
                HubButton(stringResource(Res.string.hub_sign_in), Modifier.weight(1f), primary = true) { close { onClose(); HubHost.openAccount?.invoke() } }
                HubButton(stringResource(Res.string.hub_not_now), Modifier.weight(1f)) { close(onClose) }
            }
            ShareStep.SENT -> HubButton(stringResource(Res.string.hub_done), Modifier.weight(1f), primary = true) { close(onClose) }
            else -> {
                HubButton(if (busy) stringResource(Res.string.hub_sending) else if (update) stringResource(Res.string.hub_update) else stringResource(Res.string.hub_share), Modifier.weight(1f), primary = true, enabled = !busy) {
                    step = ShareStep.SENDING
                    error = null
                    scope.launch {
                        val by = if (anonymous) "" else shown.trim()
                        model.roads.setMakerName(by)
                        val wrong = send(by)
                        // Turned away while still signed in here: signing in again wouldn't open.
                        step = when { wrong == null -> ShareStep.SENT; wrong.isEmpty() && !signedIn -> ShareStep.SIGN_IN; else -> ShareStep.ASK }
                        error = wrong?.ifEmpty { getString(Res.string.hub_that_didnt_work_check_your_internet_connection_a) }
                    }
                }
                HubButton(stringResource(Res.string.hub_not_now), Modifier.weight(1f), enabled = !busy) { close(onClose) }
            }
        }
    }) {
        if (step == ShareStep.ASK || busy) {
            if (notice != null) HubInfo(notice)
            HubField(stringResource(Res.string.hub_shown_as), if (anonymous) "" else shown, RoadShareJson.MAX_BY, hint = stringResource(Res.string.hub_anonymous), enabled = !anonymous && !busy) { name = it }
            HubGroup(inSheet = true) { HubSwitchItem(stringResource(Res.string.hub_stay_anonymous), anonymous) { if (!busy) anonymous = !anonymous } }
            error?.let { HubInfo(it) }
        }
    }
}

@Composable
internal fun ShareChannelSheet(def: CustomChannelDef, /** It was only just saved. */ saved: Boolean = false, onClose: () -> Unit) {
    val model = CommunityModel.get(LocalContext.current)
    val (pack, left) = remember(def) { ChannelPack.of(def) }
    if (pack == null) {
        HubSheet(def.name, onClose, stringResource(Res.string.hub_other_people_couldnt_look_up_any_of_its_titles_s), footer = { HubButton(stringResource(Res.string.hub_close), Modifier.weight(1f)) { close(onClose) } }) {}
        return
    }
    val update = remember(def) { model.isShared(def) }
    ShareSheet(
        ShareWords(
            stringResource(Res.string.hub_share_this_channel_with_others), stringResource(Res.string.hub_theyll_see_its_name_titles_order_and_set_times_y),
            stringResource(Res.string.hub_your_channel_is_saved_on_this_phone_to_share_it),
            stringResource(Res.string.hub_itll_appear_in_the_community_once_its_approved_y)
        ), update,
        if (left.isEmpty()) null else pluralStringResource(Res.plurals.hub_cant_be_looked_up_by_other_people_so_theyre_left, left.size, left.size, left.take(5).joinToString(", ") + if (left.size > 5) "\u2026" else ""),
        { HubFour(def.pictures(), Modifier.width(240.dp).clip(RoundedCornerShape(14.dp))) }, { by -> model.send(def, by) }, onClose
    )
}

@Composable
internal fun ShareRoadSheet(map: RoadMap, onClose: () -> Unit) {
    val model = CommunityModel.get(LocalContext.current)
    val roads = model.roads
    val update = remember { map.share?.let { it.account == model.account && it.status != ShareStatus.DENIED } == true }
    ShareSheet(
        ShareWords(
            stringResource(Res.string.hub_share_this_road_map_with_others), stringResource(Res.string.hub_theyll_see_its_name_look_and_titles_nothing_abou),
            stringResource(Res.string.hub_your_road_map_is_saved_on_this_phone_to_share_it),
            stringResource(Res.string.hub_itll_appear_in_the_community_once_its_approved_y_652b)
        ), update, null, { map.pack()?.let { RoadCover(it, Modifier.width(126.dp)) } },
        { by ->
            model.sending {
                val names = withTimeoutOrNull(10_000) { roads.introducing(map) }.orEmpty()
                roads.setShare(map.id, roads.share.send(map, by.ifBlank { CommunityModel.ANONYMOUS }, names))
            }
        }, onClose
    )
}

/** Liking needs an account. */
@Composable
internal fun SignInSheet(onClose: () -> Unit) = HubSheet(stringResource(Res.string.hub_sign_in_to_like_things), onClose, stringResource(Res.string.hub_likes_are_tied_to_your_nuvio_account_so_each_per), footer = {
    HubButton(stringResource(Res.string.hub_sign_in), Modifier.weight(1f), primary = true) { close { onClose(); HubHost.openAccount?.invoke() } }
    HubButton(stringResource(Res.string.hub_not_now), Modifier.weight(1f)) { close(onClose) }
}) {}

@Composable
internal fun ReportSheet(id: String, map: Boolean, onClose: () -> Unit) {
    val model = CommunityModel.get(LocalContext.current)
    val signedIn by model.signedIn.collectAsState()
    if (!signedIn) {
        HubSheet(stringResource(Res.string.hub_sign_in_to_report_it), onClose, stringResource(Res.string.hub_reports_are_tied_to_your_nuvio_account), footer = {
            HubButton(stringResource(Res.string.hub_sign_in), Modifier.weight(1f), primary = true) { close { onClose(); HubHost.openAccount?.invoke() } }
            HubButton(stringResource(Res.string.hub_not_now), Modifier.weight(1f)) { close(onClose) }
        }) {}
        return
    }
    HubSheet(stringResource(Res.string.hub_whats_wrong_with_it), onClose) {
        HubGroup(inSheet = true) {
            listOf(stringResource(Res.string.hub_rude_or_offensive_name), if (map) stringResource(Res.string.hub_wrong_order_or_titles) else stringResource(Res.string.hub_the_shows_dont_match_the_name), stringResource(Res.string.hub_spam_or_advertising)).forEachIndexed { i, reason ->
                if (i > 0) HubLine()
                HubItem(reason) { close { model.report(id, map, i); onClose() } }
            }
        }
    }
}
