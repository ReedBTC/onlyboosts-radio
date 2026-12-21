package social.onlyboosts.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import social.onlyboosts.app.data.Pin
import social.onlyboosts.app.data.Pins
import social.onlyboosts.app.radio.Station
import social.onlyboosts.app.radio.StationSource
import social.onlyboosts.app.radio.StationItem
import social.onlyboosts.app.radio.holds

/** Opens Add to Station for an item. AppRoot provides it; where it is missing, no entry for it is shown. */
internal val LocalAddToStation = staticCompositionLocalOf<((StationItem) -> Unit)?> { null }

/** Add to Station in a long-press or ⋮ menu. */
@Composable
internal fun AddToStationMenuItem(item: StationItem, onDone: () -> Unit) {
    val open = LocalAddToStation.current ?: return
    DropdownMenuItem(
        text = { Text("Add to Station") },
        leadingIcon = { Icon(Icons.Outlined.AddCircleOutline, contentDescription = null) },
        onClick = { onDone(); open(item) },
    )
}

/** What Add to Station puts in for a pin on Home: its playlist or its album, as the editor's Add a Source makes it. */
internal fun stationItemOf(pin: Pin): StationItem? = when (pin.kind) {
    Pins.PLAYLIST -> StationItem.Source(
        StationSource(StationSource.Kind.PLAYLIST, count = StationSource.ALL, ref = pin.guid, title = pin.title, subtitle = pin.subtitle, artUrl = pin.artUrl),
    )
    Pins.ALBUM -> StationItem.album(pin.albumRef())
    else -> null
}

/** Add to Station as a button, beside a playlist's or an album's heart and pin. */
@Composable
internal fun AddToStationButton(
    /** Null while there is nothing to add: the button stays in its place, dimmed, so nothing beside it moves. */
    item: StationItem?,
    modifier: Modifier = Modifier,
    tint: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val open = LocalAddToStation.current ?: return
    IconButton(onClick = { item?.let(open) }, enabled = item != null, modifier = modifier) {
        // A circle with a plus: "add to", the same sign the picker uses for a station without it (Reed, 2026-12-21).
        Icon(Icons.Outlined.AddCircleOutline, contentDescription = "Add to Station", tint = if (item != null) tint else tint.copy(alpha = 0.38f))
    }
}

/**
 * Add to Station (PLAN.md Stations): every station, a check on those [item] is in already; a tap puts it in or takes
 * it out, and the list stays open for another. New Station From This makes a station of it alone.
 */
@Composable
internal fun AddToStationDialog(
    item: StationItem,
    stations: List<Station>,
    onToggle: (Station) -> Unit,
    onNew: () -> Unit,
    onDismiss: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to Station") },
        text = {
            Column {
                Text("“${item.title}”", style = MaterialTheme.typography.bodyMedium, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.padding(top = 8.dp))
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    if (stations.isEmpty()) {
                        Text("You don't have any stations yet.", style = MaterialTheme.typography.bodyMedium, color = muted, modifier = Modifier.padding(vertical = 8.dp))
                    }
                    stations.forEach { st ->
                        val inIt = st.holds(item)
                        val color = CardColor.of(st.color)
                        // A playlist or an album already in a station is only marked: taking it out would lose how it
                        // was tuned, so that is done in the station's editor. A song can be taken out again here.
                        val tappable = !inIt || item is StationItem.Track
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = tappable, onClickLabel = if (inIt) "Take out of ${st.name}" else "Add to ${st.name}") { onToggle(st) }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(28.dp).clip(CircleShape).background(Brush.linearGradient(listOf(color.light, color.dark))))
                            Spacer(Modifier.width(14.dp))
                            Text(st.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp))
                            if (inIt) Icon(Icons.Filled.CheckCircle, contentDescription = "In ${st.name}", tint = MaterialTheme.colorScheme.primary)
                            else Icon(Icons.Outlined.AddCircleOutline, contentDescription = null, tint = muted)
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onNew).padding(vertical = 10.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Start,
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(14.dp))
                    Text("New Station From This", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
                }
                PhoneOnlyNote(onLogIn = null)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}
