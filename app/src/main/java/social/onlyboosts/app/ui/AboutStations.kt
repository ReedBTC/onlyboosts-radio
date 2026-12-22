package social.onlyboosts.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("About Stations") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "A station is a radio you assemble from sources: the OnlyBoosts chart, your favorite songs and albums, " +
                        "recommendations drawn from your favorites, and any playlist or album. It shuffles them together and " +
                        "plays without end.",
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "A station changes as you use it. The chart moves as people boost, and the recommendations follow your " +
                        "favorites. You can add a single song or a whole source, remove a song or a source you are done with, " +
                        "play a song less often, or keep the station to decentralized music with DeMu Only.",
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "Tune a station with the sliders button on its card. When you are logged in, your stations are backed up " +
                        "to Nostr, readable only by you.",
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Got It") } },
    )
}
