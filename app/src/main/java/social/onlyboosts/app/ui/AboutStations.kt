package social.onlyboosts.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.AllInclusive
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Radio
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * What a station is, beside the Stations heading and Home's Pinned Stations (Reed, 2026-12-22: "the big new concept
 * that we're introducing... nobody else has anything like this"). An ⓘ that opens a short explanation.
 */
@Composable
fun AboutStationsButton(modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = modifier) {
        Icon(Icons.Outlined.Info, contentDescription = "About Stations", tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (open) AboutStationsDialog(onDismiss = { open = false })
}

@Composable
private fun AboutStationsDialog(onDismiss: () -> Unit) {
    // Short lines with icons, not paragraphs (Reed, 2026-12-22: "it reads kind of like a book report").
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("About Stations") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("A station is a radio you build yourself.", style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(16.dp))
                AboutPoint(Icons.Outlined.Radio, "Built From Sources", "The OnlyBoosts chart, your favorites, recommendations, and any playlist or album.")
                AboutPoint(Icons.Outlined.AllInclusive, "Never Stops", "Everything is shuffled together and keeps playing.")
                AboutPoint(Icons.AutoMirrored.Outlined.TrendingUp, "Changes As You Listen", "The chart moves as people boost; recommendations follow your favorites.")
                AboutPoint(Icons.Outlined.Tune, "Yours To Tune", "Add or remove songs and whole sources, and set how much of each plays.")
                AboutPoint(
                    Icons.Outlined.FilterAlt, "Filters Out Unwanted Songs",
                    "Songs on your Don't Recommend list stay off every station, and any song can be removed from just one. " +
                        "DeMu Only keeps a station to decentralized music.",
                )
                AboutPoint(Icons.Outlined.Lock, "Private To You", "Nobody else sees your stations. When you are logged in they back up to Nostr, encrypted so only you can read them.", last = true)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Got It") } },
    )
}

@Composable
internal fun AboutPoint(icon: ImageVector, title: String, detail: String, last: Boolean = false) {
    Row(Modifier.padding(bottom = if (last) 0.dp else 14.dp)) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp).size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
