package social.onlyboosts.app.ui

import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import social.onlyboosts.app.radio.RemovedSong
import social.onlyboosts.app.radio.StationItem
import social.onlyboosts.app.radio.without
import social.onlyboosts.app.data.Song
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import social.onlyboosts.app.radio.Often
import social.onlyboosts.app.radio.RadioSettings
import social.onlyboosts.app.radio.Station
import social.onlyboosts.app.radio.StationInputs
import social.onlyboosts.app.radio.StationPool
import social.onlyboosts.app.radio.StationSource
import kotlin.math.roundToInt

/** Each source's color, in the station's order: the pie and its rows share them. */
private val SourceColors = listOf(
    Brand, Color(0xFFF5A524), Color(0xFF9B7BFF), Color(0xFF4CC38A), Color(0xFFEF6F8E), Color(0xFF7C8B99),
    Color(0xFF3FB6C9), Color(0xFFC9A23F),
)

internal fun sourceColor(i: Int): Color = SourceColors[i % SourceColors.size]

/** The steps the How Many Songs slider moves in (Reed, 2026-12-21: a song count, never a percentage). */
private val CountSteps = listOf(10, 20, 30, 40, 50, 75, 100, 150, StationSource.CHART_MAX)

/** A playlist's steps go on to its whole length. */
private val PlaylistSteps = CountSteps + listOf(300, 500, 1000, StationSource.ALL)

/** A ranked source's steps: For You stops at what the site returns, the chart at what the app reads of it. */
private fun stepsFor(kind: StationSource.Kind): List<Int> = when (kind) {
    StationSource.Kind.FOR_YOU -> CountSteps.filter { it <= StationSource.FOR_YOU_MAX }
    StationSource.Kind.PLAYLIST -> PlaylistSteps
    else -> CountSteps
}

/** A kind of source as the listener reads it. */
internal fun kindName(kind: StationSource.Kind): String = when (kind) {
    StationSource.Kind.CHART -> "OnlyBoosts Chart"
    StationSource.Kind.FAVORITES -> "Your Favorite Songs"
    StationSource.Kind.FAVORITE_ALBUMS -> "Your Favorite Albums"
    StationSource.Kind.FOR_YOU -> "For You"
    StationSource.Kind.PLAYLIST -> "A Playlist"
    StationSource.Kind.ALBUM -> "An Album"
    StationSource.Kind.SONGS -> "Songs You Added"
}

/** A source as the listener reads it: a playlist or an album by its own name (feed text, shown as written). */
internal fun sourceName(source: StationSource): String = when (source.kind) {
    StationSource.Kind.PLAYLIST, StationSource.Kind.ALBUM -> source.title?.takeIf { it.isNotBlank() } ?: kindName(source.kind)
    else -> kindName(source.kind)
}

internal fun sourceIcon(kind: StationSource.Kind): ImageVector = when (kind) {
    StationSource.Kind.CHART -> Icons.Outlined.BarChart
    StationSource.Kind.FAVORITES -> Icons.Outlined.FavoriteBorder
    StationSource.Kind.FAVORITE_ALBUMS -> Icons.Outlined.Album
    StationSource.Kind.FOR_YOU -> Icons.Outlined.Explore
    StationSource.Kind.PLAYLIST -> Icons.AutoMirrored.Outlined.QueueMusic
    StationSource.Kind.ALBUM -> Icons.Outlined.Album
    StationSource.Kind.SONGS -> Icons.Outlined.MusicNote
}

private fun periodOf(range: String?): RadioSettings.Start =
    RadioSettings.Start.entries.firstOrNull { it.range != null && it.range == range } ?: RadioSettings.Start.YEAR

/** A chart period in words: "past year", "past month", "all time". */
private fun periodWords(range: String?): String = when (periodOf(range)) {
    RadioSettings.Start.MONTH -> "past month"
    RadioSettings.Start.ALL_TIME -> "all time"
    else -> "past year"
}

/** About how long [plays] songs take, at four minutes a song. */
internal fun listeningTime(plays: Double): String {
    val hours = plays * 4 / 60
    return when {
        hours < 1 -> "${(hours * 60).roundToInt().coerceAtLeast(1)} minutes"
        hours < 36 -> hours.roundToInt().let { if (it == 1) "1 hour" else "$it hours" }
        else -> "${(hours / 24).roundToInt()} days"
    }
}

/**
 * A station's editor (Reed, 2026-12-21, the condensed layout he approved): the pie of what plays at the top, then one
 * row per source with its How Many Songs slider; a tap on a row opens How Often, the chart's period, what decides
 * which songs it brings and how soon a song comes back. A change is saved when a slider is let go or a choice is
 * made, and the radio hears it from the next song.
 */
@OptIn(UnstableApi::class)
@Composable
fun StationEditorScreen(
    vm: PlayerViewModel,
    station: Station,
    loggedIn: Boolean,
    /** The listener's Don't Recommend list and whether it could be read. */
    dontRecommend: PrivateLists,
    /** Opens the Don't Recommend list. */
    onDontRecommend: () -> Unit,
    /** Reads the list again, where it couldn't be read. */
    onRetryDontRecommend: () -> Unit,
    onBack: () -> Unit,
) {
    var adding by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    // What the sliders show while they move; saved when they are let go.
    var draft by remember(station.id) { mutableStateOf(station) }
    LaunchedEffect(station) { draft = station }
    var open by rememberSaveable(station.id) { mutableStateOf(-1) }
    // The songs the sources draw from, read again only when the sources (or a chart's period) change.
    val shape = draft.sources.map { it.key } + draft.demuOnly.toString()
    val loaded by produceState<StationInputs.Loaded?>(null, shape) { value = vm.stationInputs(draft) }
    val built = remember(draft, loaded) { loaded?.let { StationPool.build(draft, it.inputs, it.excluded) } }
    fun save(s: Station) { draft = s; vm.updateStation(s) }
    fun change(i: Int, saveNow: Boolean, f: (StationSource) -> StationSource) {
        val s = draft.copy(sources = draft.sources.mapIndexed { j, src -> if (j == i) f(src) else src })
        if (saveNow) save(s) else draft = s
    }

    // It opens over Home or Stations, so it keeps clear of the status bar itself.
    // A Surface, not a background: it opens outside the app's Scaffold, and without one its text is black on the
    // dark theme's near-black (Reed, 2026-12-21).
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            // The name and color are changed where the name is shown (Reed, 2026-12-21).
            Row(
                Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { renaming = true }
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    draft.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Outlined.Edit, contentDescription = "Edit Name and Color", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
            // Every station, the OnlyBoosts Radio included, can be renamed, pinned and deleted (Reed, 2026-12-21).
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(if (draft.pinned) "Unpin From Home" else "Pin to Home") },
                        leadingIcon = { Icon(Icons.Outlined.PushPin, contentDescription = null) },
                        onClick = { menu = false; save(draft.copy(pinned = !draft.pinned)) },
                    )
                    DropdownMenuItem(
                        text = { Text("Delete Station") },
                        leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                        onClick = { menu = false; deleting = true },
                    )
                }
            }
        }
        if (renaming) {
            StationNameDialog("Edit Station", draft.name, CardColor.of(draft.color), "Save", onDismiss = { renaming = false }) { name, color ->
                renaming = false
                save(draft.copy(name = name, color = color.name))
            }
        }
        if (deleting) {
            AlertDialog(
                onDismissRequest = { deleting = false },
                title = { Text("Delete ${draft.name}?") },
                text = { Text("It stays in Recently Deleted on the Stations tab for 30 days, in case you want it back.") },
                confirmButton = { TextButton(onClick = { deleting = false; vm.deleteStation(draft.id); onBack() }) { Text("Delete") } },
                dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
            )
        }
        if (adding) {
            AddSourceDialog(draft, onDismiss = { adding = false }) { source ->
                adding = false
                save(draft.copy(sources = draft.sources + source))
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 24.dp)) {
            MixHeader(draft, built)
            if (draft.sources.isEmpty()) {
                Text(
                    "Add a source to start: the chart, your favorites, a playlist or an album.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                )
            }
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
                Text("Sources", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("Tap one for more", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                draft.sources.forEachIndexed { i, source ->
                    SourceRow(
                        source = source,
                        color = sourceColor(i),
                        songs = built?.counts?.getOrNull(i),
                        listedTwice = built?.listedTwice?.getOrNull(i) ?: 0,
                        share = built?.shares()?.getOrNull(i),
                        playsPerRound = built?.playsPerRound() ?: 0.0,
                        loggedIn = loggedIn,
                        open = open == i,
                        // Any station can be emptied and refilled, the OnlyBoosts Radio included.
                        canRemove = true,
                        onToggle = { open = if (open == i) -1 else i },
                        onCount = { n, done -> change(i, done) { it.copy(count = n) } },
                        onDone = { save(draft) },
                        onOften = { o -> change(i, false) { it.copy(often = o) } },
                        onPeriod = { r -> change(i, true) { it.copy(range = r) } },
                        onRepeats = { on -> change(i, true) { it.copy(duplicates = on) } },
                        onRemove = {
                            open = -1
                            save(draft.copy(sources = draft.sources.filterIndexed { j, _ -> j != i }))
                        },
                        onRemoveSong = { song ->
                            val next = draft.without(StationItem.Track(song))
                            // The last song out takes Songs You Added with it.
                            if (next.sources.size != draft.sources.size) open = -1
                            save(next)
                        },
                    )
                }
            }
            OutlinedButton(
                onClick = { adding = true }, shape = RoundedCornerShape(14.dp),
                modifier = Modifier.padding(top = 10.dp).fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Add a Source")
            }
            LeftOut(
                draft, dontRecommend, onDontRecommend, onRetryDontRecommend,
                onDeMu = { on -> save(draft.copy(demuOnly = on)) },
                onPutBack = { r -> save(draft.copy(removed = draft.removed - r)) },
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "Changes save as you make them and play from the next song.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            PhoneOnlyNote(onLogIn = null, modifier = Modifier.padding(horizontal = 4.dp))
        }
        // Every change is saved as it is made; Done says so and closes (Reed, 2026-12-21: "a nice big blue done").
        Button(
            onClick = onBack, shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Brand, contentColor = Color.White),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp).height(52.dp),
        ) { Text("Done", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
    }
    }
}

/**
 * What a station leaves out (Reed, 2026-12-21: "help people make sense out of what's in their station"): the
 * listener's Don't Recommend list, which no station plays, and the songs removed from this one, each to be put back.
 * Don't Recommend is always listed, with why when it can't be shown (Reed, 2026-12-30: "I don't want it disappearing
 * randomly").
 */
@Composable
private fun LeftOut(
    station: Station,
    dontRecommend: PrivateLists,
    onDontRecommend: () -> Unit,
    onRetryDontRecommend: () -> Unit,
    onDeMu: (Boolean) -> Unit,
    onPutBack: (RemovedSong) -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        "Left Out of This Station", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 22.dp, bottom = 6.dp),
    )
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 4.dp)) {
            val count = dontRecommend.dontRecommend?.entries?.size
            val failed = count == null && dontRecommend.read == ListRead.FAILED
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onDontRecommend).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Block, contentDescription = null, tint = muted)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Don't Recommend", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        dontRecommendLine(count, dontRecommend.read),
                        style = MaterialTheme.typography.bodySmall, color = muted,
                    )
                }
                if (failed) TextButton(onClick = onRetryDontRecommend) { Text("Try Again") }
                else Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = muted)
            }
            // DeMu Only, for the whole station, every source (Reed, 2026-12-22: "it's kind of removing content").
            Row(
                Modifier.fillMaxWidth().clickable { onDeMu(!station.demuOnly) }.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.FilterAlt, contentDescription = null, tint = muted)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("DeMu Only", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Leaves out what isn't on the DeMu list of decentralized music",
                        style = MaterialTheme.typography.bodySmall, color = muted,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = station.demuOnly, onCheckedChange = onDeMu)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.RemoveCircleOutline, contentDescription = null, tint = muted)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Removed From This Station", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        if (station.removed.isEmpty()) "Nothing yet. Tap Remove From Station on the player."
                        else "%,d %s".format(station.removed.size, if (station.removed.size == 1) "song" else "songs"),
                        style = MaterialTheme.typography.bodySmall, color = muted,
                    )
                }
            }
            station.removed.forEach { r ->
                Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Artwork(r.artUrl, Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(r.artist, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = { onPutBack(r) }) { Text("Put Back") }
                }
            }
        }
    }
}

/** The pie of what plays, the station's song count, how long a round lasts, and a word when one source dominates. */
@Composable
private fun MixHeader(station: Station, built: StationPool.Built?) {
    val shares = built?.shares().orEmpty()
    val names = station.sources.map(::sourceName)
    val pieLabel = names.zip(shares).joinToString(", ") { (n, s) -> "$n ${(s * 100).roundToInt()}%" }
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val track = MaterialTheme.colorScheme.surfaceVariant
        Canvas(Modifier.size(96.dp).semantics { contentDescription = "Station mix: $pieLabel" }) {
            val stroke = 18.dp.toPx()
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
            var start = -90f
            shares.forEachIndexed { i, share ->
                val sweep = (share * 360).toFloat()
                if (sweep > 0f) drawArc(sourceColor(i), start, sweep, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
                start += sweep
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            if (built == null) {
                Text("Counting songs…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val n = built.songs.size
                Text("%,d %s".format(n, if (n == 1) "song" else "songs"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (n > 0) {
                    Text(
                        "About ${listeningTime(built.playsPerRound())} of listening before it starts over",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // Reed, 2026-12-21: the limit is never shown, only said when a station reaches it.
                if (built.overLimit) {
                    Text(
                        "Sorry, ${"%,d".format(StationPool.MAX_SONGS)} songs is the most a station can hold, so some were left out.",
                        style = MaterialTheme.typography.bodyMedium, color = Color(0xFFD98A00),
                    )
                }
                val top = shares.withIndex().maxByOrNull { it.value }
                if (top != null && top.value >= 0.7 && shares.count { it > 0 } > 1) {
                    Text(
                        "Mostly ${names[top.index]} (${(top.value * 100).roundToInt()}%)",
                        style = MaterialTheme.typography.bodyMedium, color = Color(0xFFD98A00),
                    )
                }
            }
        }
    }
}

@Composable
private fun SourceRow(
    source: StationSource,
    color: Color,
    songs: Int?,
    /** How many of its songs a playlist lists more than once. */
    listedTwice: Int,
    share: Double?,
    playsPerRound: Double,
    loggedIn: Boolean,
    open: Boolean,
    canRemove: Boolean,
    onToggle: () -> Unit,
    onCount: (Int, Boolean) -> Unit,
    onDone: () -> Unit,
    /** Moves How Often on the screen; [onDone] saves it when the slider is let go. */
    onOften: (Often) -> Unit,
    onPeriod: (String) -> Unit,
    onRepeats: (Boolean) -> Unit,
    onRemove: () -> Unit,
    /** Takes one song out of Songs You Added. */
    onRemoveSong: (Song) -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onToggle),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (source.artUrl != null) {
                    Artwork(source.artUrl, Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)))
                } else {
                    Box(Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(color), contentAlignment = Alignment.Center) {
                        Icon(sourceIcon(source.kind), contentDescription = null, tint = Color(0xFF0F2733), modifier = Modifier.size(20.dp))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(sourceName(source), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(subLine(source, songs, loggedIn), style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    share?.let { if (it > 0 && it < 0.01) "<1%" else "${(it * 100).roundToInt()}%" } ?: "",
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = color,
                )
                Icon(
                    if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (open) "Show less" else "Show more", tint = muted,
                )
            }
            if (source.kind.ranked) {
                val steps = stepsFor(source.kind)
                val at = steps.indexOfFirst { it >= source.count }.let { if (it < 0) steps.lastIndex else it }
                Slider(
                    value = at.toFloat(),
                    onValueChange = { onCount(steps[it.roundToInt().coerceIn(0, steps.lastIndex)], false) },
                    onValueChangeFinished = onDone,
                    valueRange = 0f..steps.lastIndex.toFloat(),
                    steps = (steps.size - 2).coerceAtLeast(0),
                    colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color, activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "How many songs from ${sourceName(source)}" },
                )
            }
            if (open) {
                Column(Modifier.padding(top = 4.dp)) {
                    Row(Modifier.fillMaxWidth()) {
                        Text("How Often Each Song Plays", style = MaterialTheme.typography.bodyMedium, color = muted, modifier = Modifier.weight(1f))
                        Text(source.often.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = source.often.ordinal.toFloat(),
                        onValueChange = { v -> Often.entries[v.roundToInt().coerceIn(0, Often.entries.lastIndex)].let { if (it != source.often) onOften(it) } },
                        onValueChangeFinished = onDone,
                        valueRange = 0f..Often.entries.lastIndex.toFloat(),
                        steps = Often.entries.size - 2,
                        colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "How often each song from ${sourceName(source)} plays" },
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        listOf("Half", "Normal", "Twice", "3 Times").forEach { Text(it, style = MaterialTheme.typography.labelSmall, color = muted) }
                    }
                    if (source.kind == StationSource.Kind.CHART) {
                        Spacer(Modifier.height(10.dp))
                        Text("Period", style = MaterialTheme.typography.bodyMedium, color = muted)
                        val period = periodOf(source.range)
                        RadioSettings.Start.entries.filter { it.range != null }.forEach { p ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onPeriod(p.range!!) },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = p == period, onClick = { onPeriod(p.range!!) })
                                Text(p.label, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                    // Reed, 2026-12-21: a playlist's repeats are its own choice, offered only where there are some.
                    if (source.kind == StationSource.Kind.PLAYLIST && listedTwice > 0) {
                        Row(
                            Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                .clickable { onRepeats(!source.duplicates) }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Play Repeats", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "%,d %s in this playlist more than once".format(listedTwice, if (listedTwice == 1) "song is" else "songs are"),
                                    style = MaterialTheme.typography.bodySmall, color = muted,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Switch(checked = source.duplicates, onCheckedChange = onRepeats)
                        }
                    }
                    // The songs added one at a time from the player, each to be taken out again.
                    if (source.kind == StationSource.Kind.SONGS) {
                        source.songs.forEach { song ->
                            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Artwork(song.artUrl, Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)))
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(song.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(song.artist, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                TextButton(onClick = { onRemoveSong(song) }) { Text("Remove") }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(rankLine(source.kind), style = MaterialTheme.typography.bodySmall, color = muted)
                    if ((songs ?: 0) > 0 && playsPerRound > 0) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Each song plays about once every ${listeningTime(playsPerRound / source.often.weight)} of listening.",
                            style = MaterialTheme.typography.bodySmall, color = muted,
                        )
                    }
                    // Reed, 2026-12-21: removing a source has to be easy to find.
                    if (canRemove) {
                        OutlinedButton(
                            onClick = onRemove, shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.padding(top = 10.dp).fillMaxWidth(),
                        ) {
                            Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Remove From Station")
                        }
                    }
                }
            }
        }
    }
}

/** The line under a source's name: how many songs it brings, and how often they play when not normally. */
private fun subLine(source: StationSource, songs: Int?, loggedIn: Boolean): String {
    val count = when (source.kind) {
        StationSource.Kind.FAVORITES -> when {
            !loggedIn -> "Log in to add your favorites"
            songs == null -> "Your favorites"
            songs == 0 -> "None yet"
            else -> "All %,d".format(songs)
        }
        StationSource.Kind.FOR_YOU -> when {
            !loggedIn -> "Log in for recommendations"
            songs == 0 -> "None yet"
            songs != null && songs < source.count -> "Top ${source.count} · $songs so far"
            else -> "Top ${source.count}"
        }
        StationSource.Kind.CHART -> {
            val period = periodWords(source.range)
            if (songs != null && songs < source.count) "Top ${source.count}, $period · $songs songs" else "Top ${source.count}, $period"
        }
        StationSource.Kind.FAVORITE_ALBUMS -> when {
            !loggedIn -> "Log in to add your favorites"
            songs == null -> "Your favorite albums"
            songs == 0 -> "None yet"
            else -> "All %,d %s".format(songs, if (songs == 1) "song" else "songs")
        }
        StationSource.Kind.PLAYLIST -> when {
            source.count == StationSource.ALL -> songs?.let { "All %,d songs".format(it) } ?: "All of it"
            songs != null && songs < source.count -> "Top ${source.count} by boosts · %,d songs".format(songs)
            else -> "Top ${source.count} by boosts"
        }
        StationSource.Kind.ALBUM ->
            listOfNotNull(source.subtitle?.takeIf { it.isNotBlank() }, songs?.let { "%,d %s".format(it, if (it == 1) "song" else "songs") })
                .joinToString(" · ").ifEmpty { "An album" }
        StationSource.Kind.SONGS -> (songs ?: source.songs.size).let { "%,d %s".format(it, if (it == 1) "song" else "songs") }
    }
    val often = if (source.often == Often.NORMAL) count else "$count · ${source.often.label.lowercase()}"
    return if (source.duplicates && source.kind == StationSource.Kind.PLAYLIST) "$often · repeats" else often
}

private fun rankLine(kind: StationSource.Kind): String = when (kind) {
    // Reed, 2026-12-21: short; nobody reads a book here.
    StationSource.Kind.CHART -> "The most boosted songs. Don't Recommend skips a song; the next one fills in."
    StationSource.Kind.FOR_YOU -> "Picked from your favorites and boosts. It grows as you use the app."
    StationSource.Kind.FAVORITES -> "The songs you favorited. It follows your favorites."
    StationSource.Kind.FAVORITE_ALBUMS -> "Every song on the albums you favorited."
    StationSource.Kind.PLAYLIST -> "Most boosted first. It follows the playlist as it changes. Don't Recommend skips a song."
    StationSource.Kind.ALBUM -> "Every song on the album. Don't Recommend skips a song."
    StationSource.Kind.SONGS -> "Add a song from the player's menu: Add to Station."
}

/** The line under Don't Recommend: how many it holds, or why that can't be shown. */
internal fun dontRecommendLine(count: Int?, read: ListRead): String = when {
    count == 0 -> "Nothing yet. No station plays what you add."
    count != null -> "%,d %s, never played on any station".format(count, if (count == 1) "song or album" else "songs and albums")
    read == ListRead.LOGGED_OUT -> "Log in to keep this list. No station plays what you add."
    read == ListRead.VIEW_ONLY -> "A view-only login can't open this list."
    read == ListRead.FAILED -> "Couldn't read your list just now."
    else -> "Reading your list\u2026"
}
