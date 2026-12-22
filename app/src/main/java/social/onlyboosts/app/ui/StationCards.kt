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
import androidx.compose.material.icons.outlined.CloudOff
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.filled.Check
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
    val scope = rememberCoroutineScope()
    val shape = RoundedCornerShape(16.dp)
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
            text = { Text("It stays in Recently Deleted on the Stations tab for 30 days, in case you want it back.") },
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
        // The OnlyBoosts Radio's card, in the station's own color (Reed, 2026-12-21).
        StationFace(
            name = station.name,
            line = StationLine.full(station),
            shortLine = StationLine.short(station),
            color = CardColor.of(station.color), stationId = station.id, ui = ui,
            playLabel = "Play ${station.name}", onPlay = onPlay, onTune = onTune,
            modifier = Modifier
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
        )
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

/**
 * A station card's colors (Reed, 2026-12-21): a gradient from [light] to [dark] under white type and rings. The
 * OnlyBoosts Radio is [BLUE].
 */
enum class CardColor(val label: String, val light: Color, val dark: Color) {
    BLUE("Blue", Brand, BrandDd),
    GREEN("Green", Color(0xFF22B573), Color(0xFF0B6E48)),
    PURPLE("Purple", Color(0xFF8B5CF6), Color(0xFF5426B8)),
    ORANGE("Orange", Color(0xFFF59E0B), Color(0xFFC2410C)),
    RED("Red", Color(0xFFEF4444), Color(0xFFA51D1D)),
    PINK("Pink", Color(0xFFEC4899), Color(0xFF9D1B5B)),
    TEAL("Teal", Color(0xFF14B8A6), Color(0xFF0B6A61)),
    SLATE("Slate", Color(0xFF64748B), Color(0xFF283445)),
    ;

    companion object {
        fun of(name: String?): CardColor = entries.firstOrNull { it.name == name } ?: BLUE

        /** A new station's color: the first after blue that no station has, then round again. */
        fun next(used: List<String?>): CardColor {
            val others = entries.drop(1)
            return others.firstOrNull { c -> c.name !in used } ?: others[used.size % others.size]
        }
    }
}

/**
 * The face of a station's card: its name on its color, what it is made of or what is playing on it, Tune, and a white
 * play button inside rings that move while it plays. As tall as the Favorites rows, so a few stations leave room on
 * Home for the rest; the color and the rings are what set a station apart (Reed, 2026-12-21). [modifier] carries the
 * card's shape and taps.
 */
@Composable
internal fun StationFace(
    name: String,
    /** The line under the name while the station isn't playing: what it is made of. */
    line: String?,
    /** What it is made of in brief, shown when [line] doesn't fit on the card (Reed, 2026-12-22). */
    shortLine: String? = null,
    color: CardColor,
    stationId: String,
    ui: PlayerUi,
    playLabel: String,
    onPlay: () -> Unit,
    onTune: () -> Unit,
    modifier: Modifier,
) {
    val on = ui.stationOn(stationId)
    Box(modifier.fillMaxWidth().heightIn(min = 76.dp).background(Brush.linearGradient(listOf(color.light, color.dark)))) {
        // Centered on the play button: the card's padding and half the button.
        RadioWaves(moving = on && ui.isPlaying, buttonInset = 36.dp, first = 28.dp, step = 17.dp, modifier = Modifier.matchParentSize())
        Row(
            Modifier.fillMaxWidth().align(Alignment.CenterStart).padding(start = 16.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val np = ui.nowPlaying?.takeIf { on }
                if (np != null) {
                    Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        PlayingBars(ui.isPlaying, Color.White, Modifier.size(12.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "${np.title} · ${np.artist}", style = MaterialTheme.typography.bodySmall, color = Color.White,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else line?.let {
                    // The sources by name when they fit on the card; a summary when they don't.
                    var fits by remember(it, shortLine) { mutableStateOf(true) }
                    Text(
                        if (fits || shortLine == null) it else shortLine,
                        Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.85f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        onTextLayout = { r -> if (fits && r.hasVisualOverflow) fits = false },
                    )
                }
            }
            IconButton(onClick = onTune, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Outlined.Tune, contentDescription = "Tune $name", tint = Color.White)
            }
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(Color.White)
                    .clickable(enabled = ui.connected && !ui.starting, onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    ui.startingStation == stationId -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp, color = color.dark)
                    on -> PlayingBars(ui.isPlaying, color.dark, Modifier.size(18.dp))
                    else -> Icon(Icons.Filled.PlayArrow, contentDescription = playLabel, tint = color.dark, modifier = Modifier.size(28.dp))
                }
            }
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

/**
 * Says the stations and pins are on this phone only, while nothing is backed up (Reed, 2026-12-21: "just so you
 * know, this isn't backed up anywhere"), with a way to log in when [onLogIn] is given. Nothing when they are.
 */
@Composable
fun PhoneOnlyNote(onLogIn: (() -> Unit)?, modifier: Modifier = Modifier) {
    val account by social.onlyboosts.app.account.AccountStore.account.collectAsStateWithLifecycle()
    account // read so the note follows a login
    val note = social.onlyboosts.app.backup.Backup.phoneOnlyNote() ?: return
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .then(if (onLogIn != null) Modifier.clickable(onClickLabel = "Log in", onClick = onLogIn) else Modifier)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.CloudOff, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            "$note.", style = MaterialTheme.typography.bodySmall,
            color = if (onLogIn != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Asks for a station's name: for a new station and for Rename. */
@Composable
fun StationNameDialog(
    title: String,
    initial: String,
    initialColor: CardColor,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: (String, CardColor) -> Unit,
) {
    var name by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    // The card's color is chosen with its name (Reed, 2026-12-21), here and when the pencil reopens this.
    var color by remember { mutableStateOf(initialColor) }
    val focus = remember { FocusRequester() }
    val ok = name.text.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.text.length <= MAX_NAME) name = it },
                    singleLine = true,
                    label = { Text("Name") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (ok) onConfirm(name.text.trim(), color) }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                Text("Color", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 18.dp, bottom = 10.dp))
                CardColor.entries.chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        row.forEach { c ->
                            Box(
                                Modifier.size(44.dp).clip(CircleShape).background(Brush.linearGradient(listOf(c.light, c.dark)))
                                    .clickable { color = c }
                                    .semantics { contentDescription = c.label + if (c == color) ", chosen" else "" },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (c == color) Icon(Icons.Filled.Check, contentDescription = null, tint = Color.White)
                            }
                        }
                    }
                }
                PhoneOnlyNote(onLogIn = null, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onConfirm(name.text.trim(), color) }) { Text(confirm) } },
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

/**
 * What a station is made of, for its card (Reed, 2026-12-22: the list of sources was cut off and said too little).
 * [full] names every source; [short] counts them by kind, in the station's order, for when the names don't fit. DeMu
 * Only leads both, so the filter shows however short the card is.
 */
internal object StationLine {
    fun full(station: Station): String =
        if (station.sources.isEmpty()) "Nothing in it yet"
        else demu(station) + station.sources.joinToString(", ") { sourceName(it) }

    /** Null where the full line is already the short one (a single source, cut off at the card's end). */
    fun short(station: Station): String? {
        if (station.sources.size < 2) return null
        val kinds = station.sources.map { it.kind }
        val favorites = StationSource.Kind.FAVORITES in kinds && StationSource.Kind.FAVORITE_ALBUMS in kinds
        val parts = LinkedHashSet<String>()
        for (s in station.sources) {
            parts += when (s.kind) {
                StationSource.Kind.CHART -> "Chart"
                StationSource.Kind.FOR_YOU -> "For You"
                StationSource.Kind.FAVORITES -> if (favorites) "Favorites" else "Favorite songs"
                StationSource.Kind.FAVORITE_ALBUMS -> if (favorites) "Favorites" else "Favorite albums"
                StationSource.Kind.PLAYLIST -> count(kinds.count { it == StationSource.Kind.PLAYLIST }, "playlist", "playlists")
                StationSource.Kind.ALBUM -> count(kinds.count { it == StationSource.Kind.ALBUM }, "album", "albums")
                StationSource.Kind.SONGS -> count(station.sources.filter { it.kind == StationSource.Kind.SONGS }.sumOf { it.songs.size }, "song added", "songs added")
            }
        }
        return demu(station) + parts.joinToString(" · ")
    }

    private fun demu(station: Station) = if (station.demuOnly) "DeMu only · " else ""

    private fun count(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"
}

