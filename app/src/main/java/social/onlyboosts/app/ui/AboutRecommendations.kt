package social.onlyboosts.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.automirrored.outlined.Sort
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp

/**
 * How recommendations are made, beside every recommended rail and list (Reed, 2026-12-26: "show people that this is
 * not an AI recommendation, that it's just math ... these recommendations don't come from us ... they come from the
 * people actually boosting"). Short and stated as the site states it: seeds are the member's favorites and boosts,
 * the overlap is public boosts alone (onlyboosts-web docs/about-and-faq-source.md, the floor of two).
 */
@Composable
fun AboutRecommendationsButton(modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = modifier.size(36.dp)) {
        Icon(
            Icons.Outlined.Info, contentDescription = "How recommendations work",
            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp),
        )
    }
    if (open) AboutRecommendationsDialog(onDismiss = { open = false })
}

@Composable
private fun AboutRecommendationsDialog(onDismiss: () -> Unit) {
    val uri = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("How Recommendations Work") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                // The plain-English line first, since it is the one people read (Reed, 2026-12-26).
                Text("OnlyBoosts doesn't choose what you hear; the people boosting do.", style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(16.dp))
                AboutPoint(Icons.Outlined.FavoriteBorder, "Starts With You", "The songs and albums you favorite or boost.")
                AboutPoint(Icons.Outlined.Groups, "Who Else Boosted Them", "Every boost is published on Nostr, so anyone can see who boosted what.")
                AboutPoint(
                    Icons.Outlined.Calculate, "What Else They Boosted",
                    "Music that shares more of those listeners ranks higher. One listener in common is one person's taste, so it takes two.",
                    last = true,
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    "No AI, no editors and no paid placements. Just math based on public boosts.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Got It") } },
        dismissButton = {
            TextButton(onClick = { runCatching { uri.openUri(RULES_URL) }; onDismiss() }) { Text("Full Rules") }
        },
    )
}

/**
 * How Recommended Artists is made (Reed, 2026-12-29: an ⓘ for it too). It is not an overlap of boosts like the other
 * recommended rails: it is the artists behind the member's own favorites, counted (FavoritesRepository.favoriteArtistsOf),
 * so it says that and nothing more.
 */
@Composable
fun AboutRecommendedArtistsButton(modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = modifier.size(36.dp)) {
        Icon(
            Icons.Outlined.Info, contentDescription = "How recommended artists work",
            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp),
        )
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("How Recommended Artists Work") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("These are the artists behind the music you favorite.", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(16.dp))
                    AboutPoint(Icons.Outlined.FavoriteBorder, "Starts With Your Favorites", "Every song and album you favorite.")
                    AboutPoint(Icons.Outlined.Person, "Who Made Them", "The artist each album's own feed names. An album that names no artist isn't counted.")
                    AboutPoint(Icons.AutoMirrored.Outlined.Sort, "Most Favorites First", "An artist with more of your favorites comes first.", last = true)
                    Spacer(Modifier.height(16.dp))
                    Text(
                        "No AI, no editors and no paid placements. Just your own favorites.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Got It") } },
        )
    }
}

/** The site's statement of every rule (about.html#for-you). */
private const val RULES_URL = "https://onlyboosts.social/about#for-you"
