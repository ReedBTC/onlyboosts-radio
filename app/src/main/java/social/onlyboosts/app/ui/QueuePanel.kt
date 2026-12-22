package social.onlyboosts.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import social.onlyboosts.app.data.Pins
import social.onlyboosts.app.data.Song
import social.onlyboosts.app.playback.PlayQueue
import social.onlyboosts.app.radio.PlaylistQueue
import kotlin.math.roundToInt

/** The part of the queue panel that stays at the foot of the player while the panel is closed. */
internal val QueueHandleHeight: Dp = 60.dp

/** A step lighter than the player behind it, so the panel reads as its own sheet. */
private val QueuePanelColor = Color(0xFF222A32)

/**
 * The player's queue panel (Reed, 2026-12-20: "Sometimes I want to know, where am I in this playlist?"). Closed, it
 * is a handle at the foot of the player that says what is playing from and the place in it. Slid up, or tapped, it
 * covers the player: the player shrinks to a strip at its top, and under it the whole playlist is listed in the
 * order it is playing, the songs behind dimmed, the one playing marked. A tap on a song goes to it.
 *
 * Only a playlist or a favorited album has one. The radio has no fixed order to show; it keeps Recently Played.
 */
@Composable
internal fun QueuePanel(
    np: NowPlaying,
    ui: PlayerUi,
    playlist: PlayingPlaylist,
    queue: PlayQueue.State,
    open: Boolean,
    onOpen: (Boolean) -> Unit,
    onToggle: () -> Unit,
    onJump: (Int) -> Unit,
) {
    BackHandler(enabled = open) { onOpen(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        // Open, the panel stops under the status bar; closed, only its handle is on the screen.
        val openY = WindowInsets.statusBars.getTop(density).toFloat()
        // The player covers the whole screen, so the handle sits above the system's navigation bar.
        val navBottom = WindowInsets.navigationBars.getBottom(density)
        val closedY = (constraints.maxHeight - navBottom - with(density) { QueueHandleHeight.toPx() }).coerceAtLeast(openY + 1f)
        val y = remember { Animatable(closedY) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(open, openY, closedY) {
            y.animateTo(if (open) openY else closedY, spring(stiffness = Spring.StiffnessMediumLow))
        }
        // How far open, 0 to 1: read only while drawing, so a drag redraws the panel without rebuilding it.
        val fraction = { ((closedY - y.value) / (closedY - openY)).coerceIn(0f, 1f) }
        val showing by remember(closedY) { derivedStateOf { y.value < closedY - 1f } }
        val fullyOpen by remember(openY) { derivedStateOf { y.value <= openY + 1f } }
        val dragState = rememberDraggableState { delta ->
            scope.launch { y.snapTo((y.value + delta).coerceIn(openY, closedY)) }
        }
        val place = when {
            queue.playing -> "%,d of %,d".format(queue.index + 1, queue.entries.size)
            else -> songCount(queue.entries.size)
        }
        // The favorites' own name follows, so the label does not say it twice.
        val from = when (playlist.kind) { Pins.ALBUM -> "Playing From Album"; PlaylistQueue.FAVORITES, PlaylistQueue.SONGS -> "Playing From"; else -> "Playing From Playlist" }

        Surface(
            Modifier.fillMaxWidth()
                .height(with(density) { (constraints.maxHeight - openY).toDp() })
                .offset { IntOffset(0, y.value.roundToInt()) },
            color = QueuePanelColor,
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        ) {
            Column(Modifier.fillMaxSize()) {
                // The handle, which follows the finger; let go, it settles open or closed, whichever is nearer or
                // the way it was flicked.
                Box(
                    Modifier.fillMaxWidth().height(QueueHandleHeight).draggable(
                        dragState, Orientation.Vertical,
                        onDragStopped = { velocity ->
                            val target = when {
                                velocity < -1200f -> true
                                velocity > 1200f -> false
                                else -> y.value < (openY + closedY) / 2
                            }
                            if (target == open) y.animateTo(if (target) openY else closedY) else onOpen(target)
                        },
                    ),
                ) {
                    if (!fullyOpen) {
                        // Closed: what it is playing from, and the place in it.
                        Row(
                            Modifier.fillMaxSize().graphicsLayer { alpha = (1f - fraction() * 2f).coerceIn(0f, 1f) }
                                .clickable(enabled = !open, onClickLabel = "Show the songs") { onOpen(true) }
                                .padding(start = 20.dp, end = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(from, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                Text(playlist.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(place, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
                        }
                    }
                    if (showing) {
                        // Open: the player, shrunk to a strip. A tap on it goes back to the full player.
                        Row(
                            Modifier.fillMaxSize().graphicsLayer { alpha = (fraction() * 2f - 1f).coerceIn(0f, 1f) }
                                .clickable(enabled = open, onClickLabel = "Back to the player") { onOpen(false) }
                                .padding(start = 16.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Artwork(np.artUrl, Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(np.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(np.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            val active = ui.isPlaying || ui.buffering
                            IconButton(onClick = onToggle, enabled = open) {
                                Icon(if (active) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = if (active) "Pause" else "Play")
                            }
                            IconButton(onClick = { onOpen(false) }, enabled = open) {
                                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Back To The Player")
                            }
                        }
                    }
                }
                if (showing) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(from, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(playlist.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(place, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    // It opens on the song playing, with the one before it in view: where you were, where you are.
                    val list = rememberLazyListState(initialFirstVisibleItemIndex = (queue.index - 1).coerceAtLeast(0))
                    // A new order (shuffle turned on or off, another lap): back to the song playing.
                    LaunchedEffect(queue.entries) { list.scrollToItem((queue.index - 1).coerceAtLeast(0)) }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(bottom = 16.dp + with(density) { navBottom.toDp() })) {
                        itemsIndexed(queue.entries) { i, entry ->
                            val now = queue.playing && i == queue.index
                            QueueRow(
                                entry.song,
                                now = now, playing = ui.isPlaying,
                                behind = queue.index >= 0 && i < queue.index,
                                next = !queue.playing && i == queue.index,
                                // The song playing: a tap plays it if it is paused. Any other: on to that song.
                                onClick = { if (!now) onJump(entry.position) else if (!ui.isPlaying && !ui.buffering) onToggle() },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** One song in the queue panel. [behind]: it has gone by. [next]: the playlist carries on with it after a song the listener picked. */
@Composable
private fun QueueRow(song: Song, now: Boolean, playing: Boolean, behind: Boolean, next: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClickLabel = if (now) "Play" else "Play ${song.title}", onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .graphicsLayer { alpha = if (behind) 0.55f else 1f },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(6.dp))) {
            Artwork(song.artUrl, Modifier.fillMaxSize())
            if (now) {
                Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.5f)))
                PlayingBars(playing, Color.White, Modifier.align(Alignment.Center).size(18.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                song.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (now) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (now) FontWeight.SemiBold else null,
            )
            Text(song.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (now || next) {
            Spacer(Modifier.width(12.dp))
            Text(if (now) "Now" else "Next", style = MaterialTheme.typography.labelMedium, color = if (now) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
