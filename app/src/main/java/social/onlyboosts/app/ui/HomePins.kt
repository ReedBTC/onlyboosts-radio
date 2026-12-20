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
 * Home's Favorites section (Reed, 2026-12-20): one row, under the stations and above the pins, that plays the
 * member's favorites in one tap, shuffled or in order, as a list with the player's shuffle, repeat and queue panel.
 * A tap on the row itself opens the Favorites tab. It is not a pin: it is always there and has no menu. [count] is
 * what Home already knows of the favorites; nothing is read for it.
 */
@Composable
internal fun FavoritesHomeSection(
    ui: PlayerUi,
    count: Int,
    loggedIn: Boolean,
    onOpen: () -> Unit,
    /** Play them in the Favorites tab's order, or shuffled. */
    onPlay: (shuffle: Boolean) -> Unit,
    onToggle: () -> Unit,
) {
    val current = ui.playlist?.kind == PlaylistQueue.FAVORITES
    val active = current && (ui.isPlaying || ui.buffering)
    val starting = ui.startingPlaylist == PlaylistQueue.FAVORITES_GUID
    Text("Favorites", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(4.dp))
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Open the Favorites tab", onClick = onOpen)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Favorite, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                FAVORITES_TITLE, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                when {
                    count > 0 -> songCount(count)
                    loggedIn -> "The songs you favorite are kept here."
                    else -> "Log in to keep the songs you favorite."
                },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        if (count > 0) {
            // The same two buttons a pinned playlist has, the same size, so the rows line up.
            IconButton(onClick = { onPlay(true) }, enabled = !starting, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.Shuffle, contentDescription = "Shuffle $FAVORITES_TITLE", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // Play and pause while the favorites are what is playing; otherwise play starts them from the top.
            FilledTonalIconButton(onClick = { if (current) onToggle() else onPlay(false) }, enabled = !starting, modifier = Modifier.size(40.dp)) {
                if (starting) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(if (active) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = if (active) "Pause $FAVORITES_TITLE" else "Play $FAVORITES_TITLE")
            }
        }
        // Where a pin's menu button is, so the two buttons sit in the same columns as the pins' below: the row leads on.
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Spacer(Modifier.height(16.dp))
}

/**
 * Home's pins (Reed, 2026-12-20): the playlists the listener pinned under Pinned Playlists, each with its own
 * Shuffle and Play. Favorite albums pinned from the Favorites tab sit under their own heading, which is there only
 * while one is pinned. Drawn from the pins' own records, so Home asks no one for anything. With nothing pinned there
 * is one line saying playlists can be pinned here, which leads to the Playlists tab and goes away with the first pin.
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
    val playlists = pins.filter { it.kind != Pins.ALBUM }
    val albums = pins.filter { it.kind == Pins.ALBUM }
    for ((heading, group) in listOf("Pinned Playlists" to playlists, "Pinned Albums" to albums)) {
        if (group.isEmpty()) continue
        if (group === albums && playlists.isNotEmpty()) Spacer(Modifier.height(16.dp))
        Text(heading, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        for (pin in group) {
            PinRow(pin, ui, status(pin), onOpen = { onOpen(pin) }, onPlay = { shuffle -> onPlay(pin, shuffle) }, onToggle = onToggle, onUnpin = { onUnpin(pin) })
        }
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
            }
        }
    }
}

/**
 * Why a pinned album cannot be played, or null when it can: it plays from the member's favorites, so one taken off
 * the list (here or in another app) has nothing to play. Said only on a list the relays answered for.
 */
internal fun albumUnavailable(pin: Pin, favorites: FavoritesState): String? {
    val snap = (favorites as? FavoritesState.Loaded)?.snapshot?.takeIf { it.trusted } ?: return null
    return "No longer in your favorites".takeIf { snap.albums.none { it.key == pin.guid } }
}

/**
 * A pinned favorite album, opened from Home (Reed, 2026-12-20): the playlist's screen for an album. Play and Shuffle
 * play it through once; a tap on a song plays the album from that song on. Its songs are the ones the phone kept
 * from the member's favorites, so the screen asks no one for anything.
 */
@Composable
internal fun PinnedAlbumScreen(
    pin: Pin,
    ui: PlayerUi,
    unavailable: String?,
    onUnpin: () -> Unit,
    onBack: () -> Unit,
    /** Shuffled or not, and the place of a tapped song. */
    onPlay: (Boolean, Int?) -> Unit,
    onToggle: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val entries by produceState<List<PlaylistQueue.Entry>?>(null, pin.songIds) {
        value = withContext(Dispatchers.IO) {
            PlaylistQueue.albumEntries(pin.songIds, FavoritesRepository.savedSongs(context).associateBy { it.id })
        }
    }
    val current = ui.playlist?.let { it.guid == pin.guid && it.kind == Pins.ALBUM } == true
    val active = current && (ui.isPlaying || ui.buffering)
    val starting = ui.startingPlaylist == pin.guid
    val canPlay = unavailable == null && !entries.isNullOrEmpty()
    val playingPosition = ui.nowPlaying?.takeIf { it.playlistGuid == pin.guid && it.playlistKind == Pins.ALBUM }?.playlistPosition
    var menu by remember { mutableStateOf(false) }
    LazyColumn(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp),
    ) {
        item(key = "top") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                Spacer(Modifier.weight(1f))
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Unpin From Home") },
                            leadingIcon = { Icon(Icons.Outlined.PushPin, contentDescription = null) },
                            onClick = { menu = false; onUnpin() },
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Artwork(pin.artUrl, Modifier.size(120.dp).clip(RoundedCornerShape(12.dp)))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(pin.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    pin.subtitle?.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.height(2.dp))
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    (entries?.size ?: pin.songs)?.takeIf { it > 0 }?.let {
                        Spacer(Modifier.height(2.dp))
                        Text(songCount(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            if (unavailable == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { if (current) onToggle() else onPlay(false, null) }, enabled = (canPlay || current) && !starting) {
                        if (starting) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Icon(if (active) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (active) "Pause" else "Play")
                    }
                    Spacer(Modifier.width(12.dp))
                    OutlinedButton(onClick = { onPlay(true, null) }, enabled = canPlay && !starting) {
                        Icon(Icons.Filled.Shuffle, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Shuffle")
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(endLine(ui.playlist?.takeIf { current }?.repeat), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
            }
        }
        val list = entries
        when {
            unavailable != null || (list != null && list.isEmpty()) -> item(key = "gone") {
                Text(
                    "This album is no longer in your favorites, so it can't be played from here.",
                    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            list == null -> item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            else -> items(list, key = { "t" + it.position }) { e ->
                val now = playingPosition == e.position
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable(onClickLabel = "Play from ${e.song.title}") { onPlay(false, e.position) }
                        .padding(vertical = 12.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(36.dp), contentAlignment = Alignment.Center) {
                        if (now) PlayingBars(ui.isPlaying, MaterialTheme.colorScheme.primary, Modifier.size(16.dp))
                        else Text(e.position.toString(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        e.song.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (now) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}
