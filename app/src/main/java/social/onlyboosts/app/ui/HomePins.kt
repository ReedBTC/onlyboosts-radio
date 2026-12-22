package social.onlyboosts.app.ui

import androidx.compose.material.icons.outlined.AddCircleOutline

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
import androidx.compose.material.icons.filled.Favorite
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.Album
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import social.onlyboosts.app.data.Pin
import social.onlyboosts.app.data.Pins
import social.onlyboosts.app.favorites.FavoritesRepository
import social.onlyboosts.app.radio.PlaylistQueue

/** What Home knows about one pin beyond its record. */
internal class PinStatus(
    /** Why it cannot be played ("No longer on OnlyBoosts"); null when it can. */
    val unavailable: String? = null,
)

/**
 * Home's Favorites section (Reed, 2026-12-20): under the stations and above the pins, two rows. Your Favorite Songs
 * plays the songs favorited one by one, and Your Favorite Albums the albums favorited whole, each in one tap, in
 * order or shuffled, as a list with the player's shuffle, repeat and queue panel ("songs, though, I just shuffle them
 * all up"; albums "play full through in order"). The albums row is there only when there are favorite albums. A tap
 * on a row opens the Favorites screen, or the Albums tab. Neither is a pin: always there, no menu. The counts are what
 * Home already knows of the favorites; nothing is read for them.
 */
@Composable
internal fun FavoritesHomeSection(
    ui: PlayerUi,
    songs: Int,
    albums: Int,
    loggedIn: Boolean,
    onOpenSongs: () -> Unit,
    onOpenAlbums: () -> Unit,
    /** Play them in order, or shuffled. */
    onPlaySongs: (shuffle: Boolean) -> Unit,
    onPlayAlbums: (shuffle: Boolean) -> Unit,
    onToggle: () -> Unit,
) {
    Text("Favorites", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(4.dp))
    FavoritesRow(
        ui, PlaylistQueue.FAVORITE_SONGS_GUID, FAVORITE_SONGS_TITLE, Icons.Filled.Favorite,
        subtitle = when {
            songs > 0 -> songCount(songs)
            loggedIn -> "The songs you favorite are kept here."
            else -> "Log in to keep the songs you favorite."
        },
        playable = songs > 0, openLabel = "Open your favorites", onOpen = onOpenSongs, onPlay = onPlaySongs, onToggle = onToggle,
    )
    if (albums > 0) {
        Spacer(Modifier.height(8.dp))
        FavoritesRow(
            ui, PlaylistQueue.FAVORITE_ALBUMS_GUID, FAVORITE_ALBUMS_TITLE, Icons.Filled.Album,
            subtitle = if (albums == 1) "1 album" else "%,d albums".format(albums),
            playable = true, openLabel = "Open your albums", onOpen = onOpenAlbums, onPlay = onPlayAlbums, onToggle = onToggle,
        )
    }
    Spacer(Modifier.height(16.dp))
}

/** One of the Favorites rows: a ring in the brand's color sets it apart from the pins under it (Reed, 2026-12-20). */
@Composable
private fun FavoritesRow(
    ui: PlayerUi,
    guid: String,
    title: String,
    icon: ImageVector,
    subtitle: String,
    playable: Boolean,
    openLabel: String,
    onOpen: () -> Unit,
    onPlay: (shuffle: Boolean) -> Unit,
    onToggle: () -> Unit,
) {
    val current = ui.playlist?.kind == PlaylistQueue.FAVORITES && ui.playlist.guid == guid
    val active = current && (ui.isPlaying || ui.buffering)
    val starting = ui.startingPlaylist == guid
    val ring = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().clip(ring)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.06f))
            .border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), ring)
            .clickable(onClickLabel = openLabel, onClick = onOpen)
            .padding(vertical = 10.dp, horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        if (playable) {
            IconButton(onClick = { onPlay(true) }, enabled = !starting, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.Shuffle, contentDescription = "Shuffle $title", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // Play and pause while this list is what is playing; otherwise play starts it from the top.
            FilledTonalIconButton(onClick = { if (current) onToggle() else onPlay(false) }, enabled = !starting, modifier = Modifier.size(40.dp)) {
                if (starting) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(if (active) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = if (active) "Pause $title" else "Play $title")
            }
        }
        // Where a pin's menu button is: the row leads on.
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Home's pins (Reed, 2026-12-20): Pinned Playlists, then Pinned Albums, each pin with its own Shuffle and Play. Drawn
 * from the pins' own records, so Home asks no one for anything. A section with nothing pinned is one line saying what
 * can be pinned there, which leads to its tab and goes away with the first pin (PLAN.md Albums, Home).
 */
@Composable
internal fun PinnedSection(
    pins: List<Pin>,
    ui: PlayerUi,
    status: (Pin) -> PinStatus,
    onOpen: (Pin) -> Unit,
    /** Play it from its top, or shuffled. */
    onPlay: (Pin, Boolean) -> Unit,
    onToggle: () -> Unit,
    onUnpin: (Pin) -> Unit,
    /** One group dragged into a new order: its pins' keys, in it (Reed, 2026-12-22). */
    onReorder: (List<String>) -> Unit,
    onGoToPlaylists: () -> Unit,
    onGoToAlbums: () -> Unit,
) {
    val playlists = pins.filter { it.kind != Pins.ALBUM }
    val albums = pins.filter { it.kind == Pins.ALBUM }
    if (playlists.isEmpty()) {
        PinHint("Pin Playlists Here", "Open a playlist on the Playlists tab and choose Pin To Home.", "Open the Playlists tab", onGoToPlaylists)
    } else {
        PinGroup("Pinned Playlists", playlists, ui, status, onOpen, onPlay, onToggle, onUnpin, onReorder)
    }
    Spacer(Modifier.height(16.dp))
    if (albums.isEmpty()) {
        PinHint("Pin Albums Here", "Open an album on the Albums tab and choose Pin To Home.", "Open the Albums tab", onGoToAlbums)
    } else {
        PinGroup("Pinned Albums", albums, ui, status, onOpen, onPlay, onToggle, onUnpin, onReorder)
    }
}

@Composable
private fun PinGroup(
    heading: String,
    group: List<Pin>,
    ui: PlayerUi,
    status: (Pin) -> PinStatus,
    onOpen: (Pin) -> Unit,
    onPlay: (Pin, Boolean) -> Unit,
    onToggle: () -> Unit,
    onUnpin: (Pin) -> Unit,
    onReorder: (List<String>) -> Unit,
) {
    Text(heading, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    ReorderableColumn(group, key = { it.key }, onMove = onReorder, gap = 0.dp, firstGap = 4.dp, label = { it.title }) { pin, handle ->
        WithHandle(handle) {
            PinRow(pin, ui, status(pin), onOpen = { onOpen(pin) }, onPlay = { shuffle -> onPlay(pin, shuffle) }, onToggle = onToggle, onUnpin = { onUnpin(pin) })
        }
    }
}

/** The line a section shows with nothing pinned: what can be pinned there, leading to its tab. */
@Composable
internal fun PinHint(title: String, line: String, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = label, onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.PushPin, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** "141 songs · Curated by ChadF", "The Doerfels · 9 songs": its size and who made it; the heading says what it is. */
internal fun pinLine(pin: Pin): String {
    val size = pin.songs?.takeIf { it > 0 }?.let(::songCount)
    val who = pin.subtitle?.takeIf { it.isNotBlank() }
    return (if (pin.kind == Pins.ALBUM) listOfNotNull(who, size) else listOfNotNull(size, who)).joinToString(" · ")
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PinRow(
    pin: Pin,
    ui: PlayerUi,
    status: PinStatus,
    onOpen: () -> Unit,
    onPlay: (shuffle: Boolean) -> Unit,
    onToggle: () -> Unit,
    onUnpin: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val gone = status.unavailable != null
    val current = ui.playlist?.let { it.guid == pin.guid && it.kind == pin.kind } == true
    val active = current && (ui.isPlaying || ui.buffering)
    val starting = ui.startingPlaylist == pin.guid
    val shape = RoundedCornerShape(12.dp)
    val swipe = rememberSwipeState()
    // Swiped to the left it shows Unpin and Add to Station, as a station card shows its own (Reed, 2026-12-22).
    val addToStation = LocalAddToStation.current
    val item = stationItemOf(pin)
    val actions = listOfNotNull(
        SwipeItem(Icons.Outlined.PushPin, "Unpin", MaterialTheme.colorScheme.secondary) { onUnpin() },
        if (addToStation != null && item != null && !gone) SwipeItem(Icons.Outlined.AddCircleOutline, "Station", MaterialTheme.colorScheme.primary) { addToStation(item) } else null,
    )
    SwipeReveal(swipe, actions, shape) { slide ->
    Row(
        slide.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.background)
            .combinedClickable(onClick = { if (swipe.isOpen) swipe.close() else onOpen() }, onLongClick = { menu = true }, onLongClickLabel = "More for ${pin.title}")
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
            // Shuffle and Play on every pin (Reed, 2026-12-20). The three buttons are kept narrow so the name keeps its room.
            IconButton(onClick = { onPlay(true) }, enabled = !starting, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.Shuffle, contentDescription = "Shuffle ${pin.title}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // Play and pause for the one that is playing; for any other, play starts it from its top.
            FilledTonalIconButton(onClick = { if (current) onToggle() else onPlay(false) }, enabled = !starting, modifier = Modifier.size(40.dp)) {
                if (starting) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(if (active) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = if (active) "Pause ${pin.title}" else "Play ${pin.title}")
            }
        }
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.size(40.dp)) { Icon(Icons.Filled.MoreVert, contentDescription = "More for ${pin.title}") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Unpin From Home") },
                    leadingIcon = { Icon(Icons.Outlined.PushPin, contentDescription = null) },
                    onClick = { menu = false; onUnpin() },
                )
                stationItemOf(pin)?.let { AddToStationMenuItem(it) { menu = false } }
            }
        }
    }
    }
}
