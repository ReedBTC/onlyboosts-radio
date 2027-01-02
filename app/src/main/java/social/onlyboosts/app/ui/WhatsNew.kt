package social.onlyboosts.app.ui

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import social.onlyboosts.app.BuildConfig
import social.onlyboosts.app.R

/**
 * New In This Release: shown once after an update, never on a fresh install (Reed, 2026-12-29, so testers learn auto
 * boost is there: "they might not even see it"). The notes belong to one release, [NOTES_FOR]; a later release that
 * brings no notes of its own shows nothing, so nothing is announced twice. The flag is this phone's own: Log Out leaves
 * it and the Nostr backup does not carry it.
 */
object WhatsNew {
    /** The release these notes are for: its versionCode. */
    const val NOTES_FOR = 31

    private const val PREFS = "whats_new"
    private const val KEY_SEEN = "seen"

    /**
     * The three a tester should hear about, each with its icon (rc31, Reed 2027-01-02). The third also says what auto
     * boost is: a phone updated straight from rc29 never saw rc30's notes, which introduced it.
     */
    internal val HIGHLIGHTS = listOf(
        "Songs Like This" to "Tap a song in search with nothing playing: it plays, then more songs like it keep coming, as a station does.",
        "A Menu On Every Song" to "The ⋮ beside any song in a list, or a long press on it: Add to Station, Don't Recommend, Song Info and Share, without playing it first.",
        "More Auto Boost Options" to "Auto boost sends a few sats to a song's artists each time one plays to its end. Hold Boost for its switch and its settings. " +
            "New in the settings: Only My Favorites, and Auto Boosts on Nostr, which saves each one on Nostr in public (off until you turn it on).",
    )

    /** Everything else in the release, behind Everything Else. */
    internal val SMALLER = listOf(
        "The boost window opens at once; only its Boost button waits while the app finds who the boost pays.",
        "Closing the boost window no longer asks about a payment still processing. A line on the player shows how the boost is going; tap it to open the boost.",
        "Auto Boost Settings is in the player's ⋮ menu too.",
        "Android Auto lists your stations, your favorites, and the playlists and albums pinned on Home. It shows apps from outside Google Play only with Unknown Sources turned on in its developer settings.",
        "Songs you've marked Don't Recommend always show in a station's Left Out list.",
        "Scan, in the wallet window, no longer closes the app.",
        "On short screens the player's art is bigger.",
    )

    /**
     * Whether the notes are due: they are this release's ([notesFor] is [versionCode]), the phone has not seen them
     * ([seen], the last release it was shown or skipped, null when it has never been asked), and the app was updated
     * rather than installed fresh.
     */
    internal fun due(notesFor: Int, versionCode: Int, seen: Int?, freshInstall: Boolean): Boolean =
        notesFor == versionCode && !freshInstall && (seen ?: 0) < notesFor

    /** Whether to show the notes now. A phone that is not shown them is marked as past this release. */
    fun take(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val seen = if (prefs.contains(KEY_SEEN)) prefs.getInt(KEY_SEEN, 0) else null
        // No flag yet: a phone updated from rc29 or earlier, or one installed fresh. Android says which.
        val fresh = seen == null && runCatching {
            val info = if (Build.VERSION.SDK_INT >= 33) {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION") context.packageManager.getPackageInfo(context.packageName, 0)
            }
            info.firstInstallTime == info.lastUpdateTime
        }.getOrDefault(true)
        val show = due(NOTES_FOR, BuildConfig.VERSION_CODE, seen, fresh)
        if (!show && (seen ?: 0) < BuildConfig.VERSION_CODE) prefs.edit { putInt(KEY_SEEN, BuildConfig.VERSION_CODE) }
        return show
    }

    /** The notes were read: they do not come back. */
    fun seen(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putInt(KEY_SEEN, NOTES_FOR) }
    }
}

/**
 * The release's three highlights, then Everything Else, which opens the rest of the list. With auto boost off it
 * offers its setup sheet.
 */
@Composable
fun WhatsNewDialog(autoBoostOn: Boolean, onSetUpAutoBoost: () -> Unit, onDismiss: () -> Unit) {
    var more by rememberSaveable { mutableStateOf(false) }
    val icons = listOf(
        Icons.AutoMirrored.Outlined.QueueMusic,
        Icons.Filled.MoreVert,
        ImageVector.vectorResource(R.drawable.ic_auto_boost),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New In This Release") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                WhatsNew.HIGHLIGHTS.forEachIndexed { i, (title, detail) ->
                    AboutPoint(icons[i], title, detail, last = i == WhatsNew.HIGHLIGHTS.lastIndex)
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .clickable(onClickLabel = if (more) "Hide the rest" else "Show the rest") { more = !more }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Everything Else", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        if (more) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp),
                    )
                }
                if (more) {
                    WhatsNew.SMALLER.forEach { line ->
                        Row(Modifier.padding(top = 6.dp)) {
                            Text("•", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(8.dp))
                            Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Got It") } },
        dismissButton = if (autoBoostOn) null else ({ TextButton(onClick = onSetUpAutoBoost) { Text("Set Up Auto Boost") } }),
    )
}
