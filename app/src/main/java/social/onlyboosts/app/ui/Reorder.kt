package social.onlyboosts.app.ui

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay

/**
 * A short list put in order by hand (Reed, 2026-12-22: "I want to move this one up to the top because this is mine"):
 * each row has a handle of two lines at its left; a long press on the handle picks the row up, and it is dragged to
 * its place among the others. Long presses elsewhere on a row stay the row's own (its menu). With one row there is
 * nothing to order, so no handle is shown.
 *
 * [onMove] gets every key in the new order once the row is let go, and only when the order changed. The rows sit
 * [gap] apart, the first [firstGap] below whatever is above.
 */
@Composable
internal fun <T> ReorderableColumn(
    items: List<T>,
    key: (T) -> String,
    onMove: (List<String>) -> Unit,
    gap: Dp,
    firstGap: Dp = gap,
    /** The name read out for a row's handle, and in its Move Up and Move Down actions. */
    label: (T) -> String,
    /** Draws a row; [handle], in the color given, goes where the row wants it, or is null with nothing to order. */
    row: @Composable (item: T, handle: (@Composable (tint: Color) -> Unit)?) -> Unit,
) {
    val keys = items.map(key)
    val byKey = items.associateBy(key)
    val currentKeys by rememberUpdatedState(keys)
    val currentOnMove by rememberUpdatedState(onMove)
    // The order while a row is held; null otherwise, when the list's own order shows.
    var held by remember { mutableStateOf<List<String>?>(null) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<String, Int>() }
    val gapPx = with(LocalDensity.current) { gap.toPx() }
    val haptics = LocalHapticFeedback.current
    val shown = held?.filter { it in byKey } ?: keys

    fun letGo() {
        val order = held
        dragging = null; dragY = 0f
        if (order != null && order != currentKeys) currentOnMove(order) else held = null
    }
    // After a drop the new order shows until the list itself has it, so nothing jumps back for a frame; should the
    // list never take it, its own order shows again a moment later.
    LaunchedEffect(keys, dragging) {
        val order = held
        if (dragging == null && order != null) {
            if (order != keys) delay(600)
            held = null
        }
    }

    fun moveBy(k: String, step: Int) {
        val list = currentKeys.toMutableList()
        val i = list.indexOf(k)
        val j = i + step
        if (i < 0 || j !in list.indices) return
        list[i] = list[j].also { list[j] = list[i] }
        currentOnMove(list)
    }

    Column {
        shown.forEachIndexed { i, k ->
            val item = byKey[k] ?: return@forEachIndexed
            key(k) {
                Spacer(Modifier.height(if (i == 0) firstGap else gap))
                val lifted = k == dragging
                Box(
                    Modifier
                        .onSizeChanged { heights[k] = it.height }
                        .zIndex(if (lifted) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (lifted) dragY else 0f
                            if (lifted) { scaleX = 1.02f; scaleY = 1.02f; shadowElevation = 12.dp.toPx() }
                        },
                ) {
                    val handle: (@Composable (Color) -> Unit)? = if (keys.size < 2) null else {
                        { tint ->
                            Box(
                                Modifier.width(32.dp).height(48.dp)
                                    .semantics {
                                        customActions = listOf(
                                            CustomAccessibilityAction("Move ${label(item)} Up") { moveBy(k, -1); true },
                                            CustomAccessibilityAction("Move ${label(item)} Down") { moveBy(k, 1); true },
                                        )
                                    }
                                    .pointerInput(k) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                held = currentKeys; dragging = k; dragY = 0f
                                            },
                                            onDrag = { change, amount ->
                                                change.consume()
                                                dragY += amount.y
                                                val list = (held ?: return@detectDragGesturesAfterLongPress).toMutableList()
                                                var at = list.indexOf(k)
                                                // Past half of the next row's height, the two change places.
                                                while (at < list.lastIndex) {
                                                    val step = (heights[list[at + 1]] ?: break) + gapPx
                                                    if (dragY <= step / 2) break
                                                    list[at] = list[at + 1]; list[at + 1] = k; at++; dragY -= step
                                                }
                                                while (at > 0) {
                                                    val step = (heights[list[at - 1]] ?: break) + gapPx
                                                    if (dragY >= -step / 2) break
                                                    list[at] = list[at - 1]; list[at - 1] = k; at--; dragY += step
                                                }
                                                held = list
                                            },
                                            onDragEnd = { letGo() },
                                            onDragCancel = { letGo() },
                                        )
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Filled.DragHandle, contentDescription = "Reorder ${label(item)}",
                                    tint = tint, modifier = Modifier.size(24.dp),
                                )
                            }
                        }
                    }
                    row(item, handle)
                }
            }
        }
    }
}

/** A row with its handle at the left, where [ReorderableColumn] gives one. */
@Composable
internal fun WithHandle(handle: (@Composable (Color) -> Unit)?, content: @Composable () -> Unit) {
    if (handle == null) { content(); return }
    Row(verticalAlignment = Alignment.CenterVertically) {
        handle(MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.weight(1f)) { content() }
    }
}
