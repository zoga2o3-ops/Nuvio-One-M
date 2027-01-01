package com.nuvio.app.livetv.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nuvio.app.hub.*
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** A message that also shows over a page or a sheet of its own, where the app's own messages stay behind it. */
internal fun tell(context: Context, text: String) = Toast.makeText(context.applicationContext, text, Toast.LENGTH_SHORT).show()

/** A page over everything else, so the same one can open from Live TV and from the app's settings. Back closes it. */
@Composable
internal fun LiveFullPage(
    title: String, onBack: () -> Unit, sub: String? = null, actions: @Composable RowScope.() -> Unit = {},
    footer: (@Composable RowScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit
) = Dialog(onBack, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
    Box(Modifier.fillMaxSize().background(Hub.page), contentAlignment = Alignment.TopCenter) {
        // Lines as long as a tablet is wide are hard to follow.
        HubPage(title, onBack, Modifier.widthIn(max = 760.dp).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)), sub, actions = actions, footer = footer, content = content)
    }
}

/** A word button at the end of a page's top line. */
@Composable
internal fun LiveTopButton(text: String, enabled: Boolean = true, onClick: () -> Unit) = Box(
    Modifier.clip(CircleShape).clickable(enabled, role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center
) { HubText(text, size = 15, weight = FontWeight.SemiBold, color = if (enabled) Hub.accent else Hub.muted, maxLines = 1) }

internal class LiveQuick(val icon: ImageVector, val label: String, val on: Boolean = false, val onClick: () -> Unit)

/** The round buttons on top of a menu, for what you do most. */
@Composable
internal fun LiveQuicks(list: List<LiveQuick>) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    list.forEach { q ->
        Column(
            Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).selectable(q.on, role = Role.Button, onClick = q.onClick).padding(vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(Modifier.size(50.dp).clip(CircleShape).background(if (q.on) Hub.accent else Hub.text.copy(alpha = .1f)), contentAlignment = Alignment.Center) {
                HubIcon(q.icon, if (q.on) Hub.onAccent else Hub.text)
            }
            HubText(q.label, size = 13, align = TextAlign.Center, maxLines = 2, lineHeight = 1.2f)
        }
    }
}

/** "Are you sure?", with the safe answer first. */
@Composable
internal fun LiveAsk(title: String, line: String, yes: String, onDismiss: () -> Unit, onYes: () -> Unit) =
    HubAsk(title, line, stringResource(Res.string.action_cancel), yes, onDismiss, onYes)

/** A few choices in a sheet, the one in use ticked. */
@Composable
internal fun <T> LiveChoices(title: String, options: List<Pair<String, T>>, picked: (T) -> Boolean, onDismiss: () -> Unit, sub: String? = null, onPick: (T) -> Unit) =
    HubSheet(title, onDismiss, sub) {
        HubGroup(inSheet = true) { options.forEach { (label, value) -> HubChoice(label, picked(value)) { close { onDismiss(); onPick(value) } } } }
    }

/** Picks one thing: a sheet for a few, a page with a search box for many. */
@Composable
internal fun LivePick(
    title: String, options: List<Pair<String, String>>, onPick: (String) -> Unit, onDismiss: () -> Unit,
    sub: String? = null, picked: String? = null, icon: ImageVector? = null, extra: Pair<String, () -> Unit>? = null
) {
    if (options.size <= 12) {
        HubSheet(title, onDismiss, sub) {
            if (options.isEmpty() && extra == null) HubText(stringResource(Res.string.live_tv_ui_nothing_to_pick), color = Hub.muted)
            else HubGroup(inSheet = true) {
                if (extra != null) HubItem(extra.first, icon = Icons.Rounded.Add) { close { extra.second() } }
                options.forEach { (id, label) ->
                    HubItem(label, icon = icon, end = if (id == picked) ({ HubIcon(Icons.Rounded.Check, Hub.accent) }) else null) { close { onPick(id) } }
                }
            }
        }
        return
    }
    var find by rememberSaveable { mutableStateOf("") }
    val shown = remember(options, find) { if (find.isBlank()) options else options.filter { it.second.contains(find.trim(), true) } }
    LiveFullPage(title, onDismiss, sub) {
        HubSearch(find, stringResource(Res.string.compose_nav_search), Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { find = it }
        LazyColumn(Modifier.weight(1f), contentPadding = hubEnd()) {
            if (extra != null) item { HubItem(extra.first, icon = Icons.Rounded.Add, onClick = extra.second); HubLine() }
            items(shown, key = { it.first }) { (id, label) ->
                HubItem(label, icon = icon, end = if (id == picked) ({ HubIcon(Icons.Rounded.Check, Hub.accent) }) else null) { onPick(id) }
                HubLine()
            }
            if (shown.isEmpty()) item { LiveNothing(stringResource(Res.string.ltv_nothing_found)) }
        }
    }
}

@Composable
internal fun LiveNothing(text: String) = HubText(text, Modifier.fillMaxWidth().padding(32.dp), color = Hub.muted, align = TextAlign.Center)

/** A switch that can be tapped by itself, inside a row that does something else. */
@Composable
internal fun LiveSwitch(on: Boolean, label: String, onChange: (Boolean) -> Unit) = Box(
    Modifier.size(58.dp, 48.dp).clip(RoundedCornerShape(12.dp)).toggleable(on, role = Role.Switch, onValueChange = onChange).semantics { this[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription] = listOf(label) },
    contentAlignment = Alignment.Center
) { HubSwitch(on) }

/** Rows in one block with a thin line between them. Rows that show nothing take no room and get no line. */
@Composable
internal fun LiveRows(modifier: Modifier = Modifier, inset: Dp = 16.dp, content: @Composable () -> Unit) {
    val line = Hub.line
    var tops by remember { mutableStateOf(emptyList<Int>()) }
    Layout(
        content, modifier.fillMaxWidth().padding(horizontal = inset).clip(RoundedCornerShape(16.dp)).background(Hub.raised)
            .drawBehind { tops.forEach { drawRect(line, Offset(0f, it.toFloat()), Size(size.width, 1.dp.toPx())) } }
    ) { parts, room ->
        val rows = parts.map { it.measure(Constraints(minWidth = room.maxWidth, maxWidth = room.maxWidth)) }.filter { it.height > 0 }
        val at = rows.runningFold(0) { y, row -> y + row.height }
        layout(room.maxWidth, at.last()) {
            rows.forEachIndexed { i, row -> row.place(0, at[i]) }
            tops = at.drop(1).dropLast(1)
        }
    }
}

/** [head] stands over [body] only while there is something in it; [none] takes their place when there isn't. */
@Composable
internal fun LiveUnlessEmpty(head: @Composable () -> Unit = {}, none: @Composable () -> Unit = {}, body: @Composable () -> Unit) =
    Layout({ Column { head() }; Column { body() }; Column { none() } }) { parts, room ->
        val free = Constraints(minWidth = room.maxWidth, maxWidth = room.maxWidth)
        val mid = parts[1].measure(free)
        if (mid.height == 0) {
            val other = parts[2].measure(free)
            layout(room.maxWidth, other.height) { other.place(0, 0) }
        } else {
            val top = parts[0].measure(free)
            layout(room.maxWidth, top.height + mid.height) { top.place(0, 0); mid.place(0, top.height) }
        }
    }

/** A list you put in order by dragging the handles. */
@Composable
internal fun <T> LiveDragList(
    items: List<T>, key: (T) -> String, onOrder: (List<T>) -> Unit, modifier: Modifier = Modifier, header: LazyListScope.() -> Unit = {}, row: @Composable RowScope.(T) -> Unit
) {
    var list by remember(items) { mutableStateOf(items) }
    val lazy = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    val moving = rememberReorderableLazyListState(lazy) { from, to ->
        val a = list.indexOfFirst { key(it) == from.key }
        val b = list.indexOfFirst { key(it) == to.key }
        if (a >= 0 && b >= 0) list = list.toMutableList().apply { add(b, removeAt(a)) }
    }
    val earlier = stringResource(Res.string.live_tv_ui_move_earlier)
    val later = stringResource(Res.string.live_tv_ui_move_later)
    fun step(item: T, by: Int): Boolean {
        val a = list.indexOf(item)
        val b = a + by
        if (a < 0 || b !in list.indices) return false
        list = list.toMutableList().apply { add(b, removeAt(a)) }
        onOrder(list)
        return true
    }
    LazyColumn(modifier.fillMaxWidth(), lazy, contentPadding = hubEnd()) {
        header()
        items(list, key = { key(it) }) { item ->
            ReorderableItem(moving, key(item)) { dragging ->
                Column(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(if (dragging) 14.dp else 0.dp)).background(if (dragging) Hub.card else Hub.raised)) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 16.dp)
                            .semantics { customActions = listOf(CustomAccessibilityAction(earlier) { step(item, -1) }, CustomAccessibilityAction(later) { step(item, 1) }) },
                        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically
                    ) {
                        row(item)
                        Box(
                            Modifier.size(52.dp, 60.dp).draggableHandle(
                                onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                                onDragStopped = { onOrder(list) }
                            ), contentAlignment = Alignment.Center
                        ) { HubIcon(Icons.Rounded.DragHandle, Hub.muted) }
                    }
                    HubLine()
                }
            }
        }
    }
}

/** Small choices that wrap onto the next line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LiveChips(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

/** The round mark in front of a group or a playlist. */
@Composable
internal fun LiveMark(icon: ImageVector, tint: Color = Hub.muted) =
    Box(Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(Hub.text.copy(alpha = .08f)), contentAlignment = Alignment.Center) { HubIcon(icon, tint, 21.dp) }

/** A page's worth of rows that scrolls. */
@Composable
internal fun ColumnScope.LiveScroll(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(hubEnd()), content = content)

@Composable
internal fun channelsText(n: Int) = if (n == 1) stringResource(Res.string.ltv_one_channel) else stringResource(Res.string.live_tv_ui_group_channel_count, n)
