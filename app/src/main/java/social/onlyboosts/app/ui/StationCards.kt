package social.onlyboosts.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import social.onlyboosts.app.data.AlbumRef
import social.onlyboosts.app.data.Albums
import social.onlyboosts.app.data.Pins
import social.onlyboosts.app.data.Playlist
import social.onlyboosts.app.data.PlaylistRepository
import social.onlyboosts.app.favorites.FavoritesRepository
import social.onlyboosts.app.radio.RadioSettings
import social.onlyboosts.app.radio.Station
import social.onlyboosts.app.radio.StationSource

/**
 * A station of the listener's own, as a card (PLAN.md Stations): its name, what it is made of, what plays on it now,
 * a Tune button and a Play button, the way the OnlyBoosts Radio's card has them. Swiped to the left it shows Pin,
 * Tune and Delete; a long press offers the same (Reed, 2026-12-21).
 */
@Composable
fun StationCard(
    ui: PlayerUi,
    station: Station,
    onPlay: () -> Unit,
    onTune: () -> Unit,
    /** Pins it to Home, or takes it off. */
    onPin: () -> Unit,
    /** Deletes it, once the listener has said yes. */
    onDelete: () -> Unit,
) {
    val on = ui.stationOn(station.id)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val scope = rememberCoroutineScope()
    val shape = RoundedCornerShape(20.dp)
    val actionsWidth = 210.dp
    val openPx = with(LocalDensity.current) { actionsWidth.toPx() }
    val offset = remember { Animatable(0f) }
    var menu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    fun close() { scope.launch { offset.animateTo(0f) } }
    val pinLabel = if (station.pinned) "Unpin" else "Pin"

    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete ${station.name}?") },
            text = { Text("This can't be undone.") },
            confirmButton = { TextButton(onClick = { deleting = false; onDelete() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
    Box(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(shape)) {
        // Behind the card, uncovered as it slides to the left.
        Row(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(actionsWidth)) {
            SwipeAction(if (station.pinned) Icons.Outlined.PushPin else Icons.Filled.PushPin, pinLabel, MaterialTheme.colorScheme.secondary) { close(); onPin() }
            SwipeAction(Icons.Outlined.Tune, "Tune", MaterialTheme.colorScheme.primary) { close(); onTune() }
            SwipeAction(Icons.Outlined.Delete, "Delete", MaterialTheme.colorScheme.error) { close(); deleting = true }
        }
        Surface(
            shape = shape, color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { d -> scope.launch { offset.snapTo((offset.value + d).coerceIn(-openPx, 0f)) } },
                    onDragStopped = { v -> offset.animateTo(if (offset.value < -openPx / 2 || v < -1500f) -openPx else 0f) },
                )
                .clip(shape)
                .combinedClickable(
                    // A tap on a card swiped open closes it.
                    onClick = { if (offset.value < 0f) close() else onPlay() },
                    onLongClick = { menu = true },
                    onLongClickLabel = "More for ${station.name}",
                ),
        ) {
            Row(Modifier.padding(start = 16.dp, end = 14.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(station.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        station.sources.joinToString(", ") { sourceName(it) }.ifEmpty { "Nothing in it yet" },
                        style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (on) ui.nowPlaying?.let { np ->
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PlayingBars(ui.isPlaying, MaterialTheme.colorScheme.primary, Modifier.size(12.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("${np.title} · ${np.artist}", style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Surface(onClick = onTune, shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surface) {
                        Row(Modifier.padding(start = 10.dp, end = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Tune This Station", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                Spacer(Modifier.width(12.dp))
                Box(
                    Modifier.size(52.dp).clip(CircleShape).background(Brand).clickable(enabled = ui.connected && !ui.starting, onClick = onPlay),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        ui.startingStation == station.id -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 3.dp, color = Color.White)
                        on -> PlayingBars(ui.isPlaying, Color.White, Modifier.size(20.dp))
                        else -> Icon(Icons.Filled.PlayArrow, contentDescription = "Play ${station.name}", tint = Color.White, modifier = Modifier.size(32.dp))
                    }
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text("Tune This Station") },
                leadingIcon = { Icon(Icons.Outlined.Tune, contentDescription = null) },
                onClick = { menu = false; onTune() },
            )
            DropdownMenuItem(
                text = { Text(if (station.pinned) "Unpin From Home" else "Pin to Home") },
                leadingIcon = { Icon(Icons.Outlined.PushPin, contentDescription = null) },
                onClick = { menu = false; onPin() },
            )
            DropdownMenuItem(
                text = { Text("Delete Station") },
                leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                onClick = { menu = false; deleting = true },
            )
        }
    }
}

/** One of the buttons a swiped station card uncovers: an icon over a word, on its own color. */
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

/** A row that starts a new station: on the Stations tab, and under Pinned Stations on Home (Reed, 2026-12-21). */
@Composable
fun NewStationRow(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(12.dp))
        Text("Create New Station", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
    }
}

/** Asks for a station's name: for a new station and for Rename. */
@Composable
fun StationNameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    val focus = remember { FocusRequester() }
    val ok = name.text.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { if (it.text.length <= MAX_NAME) name = it },
                singleLine = true,
                label = { Text("Name") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (ok) onConfirm(name.text.trim()) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onConfirm(name.text.trim()) }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    LaunchedEffect(Unit) { focus.requestFocus() }
}

private const val MAX_NAME = 60

/**
 * Add a Source (PLAN.md Stations): the OnlyBoosts chart and For You, the favorites, a playlist from OnlyBoosts' list,
 * or one of the listener's favorite or pinned albums. A kind a station already has (the chart, For You, the
 * favorites) is offered once; any number of playlists and albums can be added.
 */
@Composable
fun AddSourceDialog(station: Station, onDismiss: () -> Unit, onPick: (StationSource) -> Unit) {
    val context = LocalContext.current
    val has = station.sources.mapTo(HashSet()) { it.key }
    val kinds = station.sources.mapTo(HashSet()) { it.kind }
    // The phone's copy of OnlyBoosts' playlists first, then a fresh one if it is older than six hours.
    val directory by produceState<PlaylistRepository.Directory?>(null) {
        val repo = PlaylistRepository(context)
        value = withContext(Dispatchers.IO) { repo.cachedDirectory() }
        value = repo.directory() ?: value
    }
    // The listener's favorite albums and the albums pinned to Home, read from the phone.
    val albums by produceState(emptyList<AlbumRef>()) {
        value = withContext(Dispatchers.IO) {
            val favorite = FavoritesRepository.favoriteAlbumGuids(context)
            val fromFavorites = FavoritesRepository.savedSongs(context).filter { it.albumGuid in favorite }.groupBy { it.albumGuid }
                .map { (guid, songs) ->
                    val first = songs.first()
                    AlbumRef(guid, first.album, first.artist, first.artUrl, songs.firstNotNullOfOrNull { it.feedUrl })
                }
            Pins.load(context)
            val pinned = Pins.pins.value.filter { it.kind == Pins.ALBUM }.map { AlbumRef(it.guid, it.title, it.subtitle, it.artUrl, it.feedUrl) }
            (fromFavorites + pinned).distinctBy { it.guid }.filterNot { Albums.excluded(context, it.guid) }.sortedBy { it.title.lowercase() }
        }
    }
    val playlists = directory?.let { d -> d.playlists.filter { it.musicSongs > 0 && it.guid !in d.noMusic } }.orEmpty()

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column {
                Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "Close") }
                    Text("Add a Source", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                    val fixed = listOf(
                        Triple(StationSource.Kind.CHART, "The most boosted songs of the past month, the past year or all time", StationSource(StationSource.Kind.CHART, count = StationSource.DEFAULT_COUNT, range = RadioSettings.Start.YEAR.range)),
                        Triple(StationSource.Kind.FOR_YOU, "Recommended from your favorites and boosts", StationSource(StationSource.Kind.FOR_YOU, count = StationSource.FOR_YOU_MAX)),
                        Triple(StationSource.Kind.FAVORITES, "Every song you favorited by itself", StationSource(StationSource.Kind.FAVORITES)),
                        Triple(StationSource.Kind.FAVORITE_ALBUMS, "Every song of your favorite albums", StationSource(StationSource.Kind.FAVORITE_ALBUMS)),
                    ).filter { it.first !in kinds }
                    if (fixed.isNotEmpty()) {
                        item { SectionTitle("OnlyBoosts and Your Favorites") }
                        items(fixed, key = { it.first.name }) { (kind, line, source) ->
                            PickRow(icon = sourceIcon(kind), art = null, title = kindName(kind), subtitle = line) { onPick(source) }
                        }
                    }
                    item { SectionTitle("Playlists") }
                    if (directory == null) item { Note("Reading OnlyBoosts' playlists…") }
                    items(playlists.filter { "${StationSource.Kind.PLAYLIST}:${it.guid}" !in has }, key = { "p:" + it.guid }) { p ->
                        PickRow(icon = sourceIcon(StationSource.Kind.PLAYLIST), art = p.artUrl, title = p.title, subtitle = sizeAndMaker(p)) {
                            onPick(playlistSource(p))
                        }
                    }
                    item { SectionTitle("Albums") }
                    val open = albums.filter { "${StationSource.Kind.ALBUM}:${it.guid}" !in has }
                    if (open.isEmpty()) item { Note("Your favorite albums and the albums pinned to Home show here.") }
                    items(open, key = { "a:" + it.guid }) { a ->
                        PickRow(icon = sourceIcon(StationSource.Kind.ALBUM), art = a.artUrl, title = a.title, subtitle = a.artist.orEmpty()) {
                            onPick(StationSource(StationSource.Kind.ALBUM, ref = a.guid, title = a.title, subtitle = a.artist, artUrl = a.artUrl, feedUrl = a.feedUrl))
                        }
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }
}

/** A playlist as a station's source: all of it to start with, tuned down from there. */
internal fun playlistSource(p: Playlist) =
    StationSource(StationSource.Kind.PLAYLIST, count = StationSource.ALL, ref = p.guid, title = p.title, subtitle = p.credit, artUrl = p.artUrl)

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp, top = 18.dp, bottom = 6.dp))
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
}

@Composable
private fun PickRow(icon: ImageVector, art: String?, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (art != null) {
            Artwork(art, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)))
        } else {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Icon(Icons.Filled.Add, contentDescription = "Add", tint = MaterialTheme.colorScheme.primary)
    }
}
