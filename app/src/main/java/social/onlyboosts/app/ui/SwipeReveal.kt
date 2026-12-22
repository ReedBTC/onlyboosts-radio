package social.onlyboosts.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** One button behind a row that slides open: an icon over a word, on its own color. */
internal class SwipeItem(val icon: ImageVector, val label: String, val color: Color, val onClick: () -> Unit)

/** Where a sliding row stands: shut, or pulled to the left to show its buttons. */
@Stable
internal class SwipeState(internal val offset: Animatable<Float, AnimationVector1D>, private val scope: CoroutineScope) {
    /** Whether the row is pulled open at all; a tap on an open row closes it instead of acting. */
    val isOpen: Boolean get() = offset.value < 0f
    fun close() { scope.launch { offset.animateTo(0f) } }
}

@Composable
internal fun rememberSwipeState(): SwipeState {
    val scope = rememberCoroutineScope()
    return remember { SwipeState(Animatable(0f), scope) }
}

/**
 * A row that slides to the left to uncover [actions] (Reed, 2026-12-21: one way to act on rows across the app, as the
 * station cards first had it). [content] draws the row with the modifier given, which moves it and takes the swipe; it
 * must cover the actions when shut, so it needs a background of its own. A long press stays the row's own.
 */
@Composable
internal fun SwipeReveal(
    state: SwipeState,
    actions: List<SwipeItem>,
    shape: Shape,
    modifier: Modifier = Modifier,
    content: @Composable (Modifier) -> Unit,
) {
    val width = ACTION_WIDTH * actions.size
    val openPx = with(LocalDensity.current) { width.toPx() }
    val scope = rememberCoroutineScope()
    Box(modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(shape)) {
        if (actions.isNotEmpty()) {
            // Drawn only while the row is pulled, so nothing of their color shows at a shut row's rounded corners.
            Row(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(width).graphicsLayer { alpha = if (state.offset.value < 0f) 1f else 0f }) {
                for (a in actions) SwipeAction(a.icon, a.label, a.color) { state.close(); a.onClick() }
            }
        }
        content(
            Modifier
                .offset { IntOffset(state.offset.value.roundToInt(), 0) }
                .draggable(
                    orientation = Orientation.Horizontal,
                    enabled = actions.isNotEmpty(),
                    state = rememberDraggableState { d -> scope.launch { state.offset.snapTo((state.offset.value + d).coerceIn(-openPx, 0f)) } },
                    onDragStopped = { v -> state.offset.animateTo(if (state.offset.value < -openPx / 2 || v < -1500f) -openPx else 0f) },
                ),
        )
    }
}

private val ACTION_WIDTH = 70.dp

@Composable
private fun RowScope.SwipeAction(icon: ImageVector, label: String, color: Color, onClick: () -> Unit) {
    Column(
        Modifier.weight(1f).fillMaxHeight().background(color).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White)
        Spacer(Modifier.height(4.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = Color.White)
    }
}
