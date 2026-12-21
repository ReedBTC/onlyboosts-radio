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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FavoriteBorder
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
private val SourceColors = listOf(Brand, Color(0xFFF5A524), Color(0xFF9B7BFF), Color(0xFF7C8B99))

/** The steps the How Many Songs slider moves in (Reed, 2026-12-21: a song count, never a percentage). */
private val CountSteps = listOf(10, 20, 30, 40, 50, 75, 100, 150, 200)

/** A ranked source's steps: For You stops at what the site returns, the chart at what the app reads of it. */
private fun stepsFor(kind: StationSource.Kind): List<Int> = when (kind) {
    StationSource.Kind.FOR_YOU -> CountSteps.filter { it <= StationSource.FOR_YOU_MAX }
    else -> CountSteps
}

/** A station's sources as the listener reads them. */
internal fun sourceName(kind: StationSource.Kind): String = when (kind) {
    StationSource.Kind.CHART -> "OnlyBoosts Chart"
    StationSource.Kind.FAVORITES -> "Your Favorite Songs"
    StationSource.Kind.FOR_YOU -> "For You"
}

private fun sourceIcon(kind: StationSource.Kind): ImageVector = when (kind) {
    StationSource.Kind.CHART -> Icons.Outlined.BarChart
    StationSource.Kind.FAVORITES -> Icons.Outlined.FavoriteBorder
    StationSource.Kind.FOR_YOU -> Icons.Outlined.Explore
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
    onBack: () -> Unit,
) {
    // What the sliders show while they move; saved when they are let go.
    var draft by remember(station.id) { mutableStateOf(station) }
    LaunchedEffect(station) { draft = station }
    var open by rememberSaveable(station.id) { mutableStateOf(-1) }
    // The songs the sources draw from, read again only when the sources (or a chart's period) change.
    val shape = draft.sources.map { it.kind to it.range }
    val loaded by produceState<StationInputs.Loaded?>(null, shape) { value = vm.stationInputs(draft) }
    val built = remember(draft, loaded) { loaded?.let { StationPool.build(draft, it.inputs, it.excluded) } }
    fun save(s: Station) { draft = s; vm.updateStation(s) }
    fun change(i: Int, saveNow: Boolean, f: (StationSource) -> StationSource) {
        val s = draft.copy(sources = draft.sources.mapIndexed { j, src -> if (j == i) f(src) else src })
        if (saveNow) save(s) else draft = s
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text(
                draft.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 24.dp)) {
            MixHeader(draft, built)
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
                Text("Sources", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("Tap one for more", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                draft.sources.forEachIndexed { i, source ->
                    SourceRow(
                        source = source,
                        color = SourceColors[i % SourceColors.size],
                        songs = built?.counts?.getOrNull(i),
                        share = built?.shares()?.getOrNull(i),
                        playsPerRound = built?.playsPerRound() ?: 0.0,
                        loggedIn = loggedIn,
                        open = open == i,
                        canRemove = draft.sources.size > 1,
                        onToggle = { open = if (open == i) -1 else i },
                        onCount = { n, done -> change(i, done) { it.copy(count = n) } },
                        onDone = { save(draft) },
                        onOften = { o -> change(i, false) { it.copy(often = o) } },
                        onPeriod = { r -> change(i, true) { it.copy(range = r) } },
                        onRemove = {
                            open = -1
                            save(draft.copy(sources = draft.sources.filterIndexed { j, _ -> j != i }))
                        },
                    )
                }
            }
            AddSource(draft) { kind ->
                val source = when (kind) {
                    StationSource.Kind.CHART -> StationSource(kind, count = StationSource.DEFAULT_COUNT, range = RadioSettings.Start.YEAR.range)
                    StationSource.Kind.FOR_YOU -> StationSource(kind, count = StationSource.FOR_YOU_MAX)
                    StationSource.Kind.FAVORITES -> StationSource(kind)
                }
                save(draft.copy(sources = draft.sources + source))
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "A change is heard from the next song. Play Less Often's settings are on the Settings tab.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}

/** The pie of what plays, the station's song count, how long a round lasts, and a word when one source dominates. */
@Composable
private fun MixHeader(station: Station, built: StationPool.Built?) {
    val shares = built?.shares().orEmpty()
    val names = station.sources.map { sourceName(it.kind) }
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
                if (sweep > 0f) drawArc(SourceColors[i % SourceColors.size], start, sweep, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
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
    onRemove: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onToggle),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(color), contentAlignment = Alignment.Center) {
                    Icon(sourceIcon(source.kind), contentDescription = null, tint = Color(0xFF0F2733), modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(sourceName(source.kind), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(subLine(source, songs, loggedIn), style = MaterialTheme.typography.bodySmall, color = muted)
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
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "How many songs from ${sourceName(source.kind)}" },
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
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "How often each song from ${sourceName(source.kind)} plays" },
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
                    Spacer(Modifier.height(8.dp))
                    Text(rankLine(source.kind), style = MaterialTheme.typography.bodySmall, color = muted)
                    if ((songs ?: 0) > 0 && playsPerRound > 0) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Each song comes back about every ${listeningTime(playsPerRound / source.often.weight)} of listening.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (canRemove) {
                        TextButton(onClick = onRemove, modifier = Modifier.padding(top = 2.dp)) { Text("Remove From Station") }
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
    }
    return if (source.often == Often.NORMAL) count else "$count · ${source.often.label.lowercase()}"
}

private fun rankLine(kind: StationSource.Kind): String = when (kind) {
    StationSource.Kind.CHART ->
        "The top songs on the OnlyBoosts chart for the period you choose. A song you mark Don't Recommend is replaced by the next one down, and a song that is also a favorite or For You counts there."
    StationSource.Kind.FOR_YOU ->
        "Recommended from your favorites and boosts, strongest first. It fills in as you favorite and boost songs."
    StationSource.Kind.FAVORITES ->
        "Every favorite song. It follows your favorites as you add and remove them."
}

/** Adds back a source the station doesn't have: for now the chart, the favorites and For You. */
@Composable
private fun AddSource(station: Station, onAdd: (StationSource.Kind) -> Unit) {
    val missing = StationSource.Kind.entries.filter { k -> station.sources.none { it.kind == k } }
    if (missing.isEmpty()) return
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.padding(top = 10.dp)) {
        OutlinedButton(onClick = { menu = true }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Add a Source")
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            missing.forEach { kind ->
                DropdownMenuItem(
                    text = { Text(sourceName(kind)) },
                    leadingIcon = { Icon(sourceIcon(kind), contentDescription = null) },
                    onClick = { menu = false; onAdd(kind) },
                )
            }
        }
    }
}

/**
 * What a station plays, in a line for its card: its sources in words. With favorites only and none yet, the OnlyBoosts
 * Radio plays a new listener's radio, and says so.
 */
internal fun stationLine(station: Station, favoritesCount: Int): String {
    val parts = station.sources.mapNotNull { s ->
        when (s.kind) {
            StationSource.Kind.FAVORITES -> if (favoritesCount > 0) "your %,d favorite %s".format(favoritesCount, if (favoritesCount == 1) "song" else "songs") else null
            StationSource.Kind.FOR_YOU -> if (favoritesCount > 0) "songs recommended for you" else null
            StationSource.Kind.CHART -> "the top ${s.count} songs of " + periodWords(s.range).let { if (it == "all time") it else "the $it" }
        }
    }
    if (parts.isEmpty()) {
        return if (station.id == Station.RADIO_ID) "The top 100 songs of the past year, shuffled, until you have favorites."
        else "Nothing to play yet."
    }
    val joined = if (parts.size == 1) parts[0] else parts.dropLast(1).joinToString(", ") + " and " + parts.last()
    return joined.replaceFirstChar { it.uppercase() } + ", shuffled."
}
