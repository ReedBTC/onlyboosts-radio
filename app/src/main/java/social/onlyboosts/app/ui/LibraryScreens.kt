package social.onlyboosts.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * The Library tab's four kinds (Reed, 2026-12-23): Playlists and Albums were tabs of their own; Songs is Your
 * Favorite Songs; Artists waits for artist pages. The same four the website has.
 */
enum class LibraryView(val label: String) {
    Playlists("Playlists"),
    Albums("Albums"),
    Artists("Artists"),
    Songs("Songs"),
}

/** The Library's heading and, under it, a button for each kind, as YouTube Music's library has (Reed, 2026-12-23). */
@Composable
internal fun LibraryHeader(view: LibraryView, onSelect: (LibraryView) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, top = 20.dp, end = 20.dp)) {
        Text("Library", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LibraryView.entries.forEach { v ->
                FilterChip(selected = v == view, onClick = { onSelect(v) }, label = { Text(v.label) })
            }
        }
    }
}

/** A screen still to come: what it will hold, in a line or two. */
@Composable
internal fun ComingSoon(icon: ImageVector, title: String, line: String, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.secondary)
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text("Coming Soon", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text(line, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The Discover tab, for now (Reed, 2026-12-23: the Library first, Discover next). */
@Composable
internal fun DiscoverScreen() = ComingSoon(
    Icons.Outlined.Explore, "Discover",
    "The OnlyBoosts charts as lists you can play: the top songs and top artists of the week, the month and the year, " +
        "and more ways to find new music.",
)

/** The Library's Artists, for now. */
@Composable
internal fun LibraryArtists() = ComingSoon(
    Icons.Outlined.Person, "Artists",
    "The artists you favorite, each with a page of their songs and albums.",
)
