package social.onlyboosts.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import social.onlyboosts.app.data.Pin
import social.onlyboosts.app.data.Pins

/** What Home knows about one pin beyond its record. */
internal class PinStatus(
    /** Why it cannot be played ("No longer on OnlyBoosts"); null when it can. */
    val unavailable: String? = null,
)

/**
 * Home's pins (Reed, 2026-12-20): the playlists and favorite albums the listener pinned, each with its own play
 * button. Drawn from the pins' own records, so Home asks no one for anything. With nothing pinned there is one line
 * saying playlists can be pinned here, which leads to the Playlists tab and goes away with the first pin.
 */
@Composable
internal fun PinnedSection(
    pins: List<Pin>,
    ui: PlayerUi,
    status: (Pin) -> PinStatus,
    onOpen: (Pin) -> Unit,
    onPlay: (Pin) -> Unit,
    onToggle: () -> Unit,
    onUnpin: (Pin) -> Unit,
    onGoToPlaylists: () -> Unit,
) {
    if (pins.isEmpty()) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Open the Playlists tab", onClick = onGoToPlaylists)
                .padding(vertical = 10.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.PushPin, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Pin Playlists Here", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    "Open a playlist on the Playlists tab and choose Pin To Home.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    Text("Pinned", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(4.dp))
    for (pin in pins) {
        PinRow(pin, ui, status(pin), onOpen = { onOpen(pin) }, onPlay = { onPlay(pin) }, onToggle = onToggle, onUnpin = { onUnpin(pin) })
    }
}

/** "Playlist · 141 songs", "Album · The Doerfels": what kind of thing the pin is, then the fact that tells them apart. */
internal fun pinLine(pin: Pin): String = when (pin.kind) {
    Pins.ALBUM -> listOfNotNull("Album", pin.subtitle?.takeIf { it.isNotBlank() }).joinToString(" · ")
    else -> listOfNotNull("Playlist", pin.songs?.takeIf { it > 0 }?.let(::songCount)).joinToString(" · ")
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PinRow(
    pin: Pin,
    ui: PlayerUi,
    status: PinStatus,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onToggle: () -> Unit,
    onUnpin: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val gone = status.unavailable != null
    val current = ui.playlist?.let { it.guid == pin.guid && it.kind == pin.kind } == true
    val active = current && (ui.isPlaying || ui.buffering)
    val starting = ui.startingPlaylist == pin.guid
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onOpen, onLongClick = { menu = true }, onLongClickLabel = "More for ${pin.title}")
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(pin.artUrl, Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).alpha(if (gone) 0.5f else 1f))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).alpha(if (gone) 0.6f else 1f)) {
            Text(
                pin.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                status.unavailable ?: pinLine(pin),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (!gone) {
            // Play and pause for the one that is playing; for any other, play starts it from its top.
            FilledTonalIconButton(onClick = { if (current) onToggle() else onPlay() }, enabled = !starting) {
                if (starting) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(if (active) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = if (active) "Pause ${pin.title}" else "Play ${pin.title}")
            }
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More for ${pin.title}") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Unpin From Home") },
                    leadingIcon = { Icon(Icons.Outlined.PushPin, contentDescription = null) },
                    onClick = { menu = false; onUnpin() },
                )
            }
        }
    }
}
