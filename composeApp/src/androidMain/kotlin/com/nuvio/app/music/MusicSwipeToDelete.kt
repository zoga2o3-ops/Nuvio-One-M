package com.nuvio.app.music

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_delete
import org.jetbrains.compose.resources.stringResource

internal enum class MusicSwipeEnd { CLOSED, OPEN, DELETE }

/** Where a swipe to the left ends, for a row [width] wide with a button of [button]: [offset] is 0 or less. */
internal fun musicSwipeEnd(offset: Float, width: Float, button: Float): MusicSwipeEnd = when {
    width > 0f && -offset > width * 0.55f -> MusicSwipeEnd.DELETE
    -offset > button / 2f -> MusicSwipeEnd.OPEN
    else -> MusicSwipeEnd.CLOSED
}

/**
 * A row that is swiped to the left to delete it: a short swipe shows a Delete button, all the way deletes. With
 * [open] only one row of a list shows its button. Screen readers get Delete as an action of the row.
 */
@Composable
internal fun MusicSwipeToDelete(
    open: Boolean,
    onOpen: (Boolean) -> Unit,
    onDelete: () -> Unit,
    shape: Shape,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    var width by remember { mutableIntStateOf(0) }
    val button = with(LocalDensity.current) { 92.dp.toPx() }
    val spec = motionSpring<Float>(dampingRatio = 1f, stiffness = 500f)
    val delete = stringResource(Res.string.action_delete)
    LaunchedEffect(open) { offset.animateTo(if (open) -button else 0f, spec) }
    Box(
        modifier
            .fillMaxWidth()
            .onSizeChanged { width = it.width }
            .clip(shape)
            .semantics { customActions = listOf(CustomAccessibilityAction(delete) { onDelete(); true }) }
            .draggable(
                orientation = Orientation.Horizontal,
                state = rememberDraggableState { delta ->
                    scope.launch { offset.snapTo((offset.value + delta).coerceIn(-width.toFloat(), 0f)) }
                },
                onDragStopped = {
                    when (musicSwipeEnd(offset.value, width.toFloat(), button)) {
                        MusicSwipeEnd.DELETE -> { offset.animateTo(-width.toFloat(), spec); onDelete() }
                        MusicSwipeEnd.OPEN -> { onOpen(true); offset.animateTo(-button, spec) }
                        MusicSwipeEnd.CLOSED -> { onOpen(false); offset.animateTo(0f, spec) }
                    }
                },
            ),
    ) {
        if (offset.value < 0f) {
            Box(Modifier.matchParentSize().background(MusicPalette.error), contentAlignment = AbsoluteAlignment.CenterRight) {
                Column(
                    Modifier.width(92.dp).fillMaxHeight().clickable(role = Role.Button, onClick = onDelete),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, tint = Color.Black, modifier = Modifier.size(20.dp))
                    Text(delete, color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
        Box(Modifier.absoluteOffset { IntOffset(offset.value.roundToInt(), 0) }.background(MusicPalette.surface)) { content() }
    }
}
