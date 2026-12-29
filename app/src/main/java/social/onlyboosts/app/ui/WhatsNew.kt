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
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.AlternateEmail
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
    const val NOTES_FOR = 30

    private const val PREFS = "whats_new"
    private const val KEY_SEEN = "seen"

    /** The three a tester should hear about, each with its icon. */
    internal val HIGHLIGHTS = listOf(
        "Auto Boost" to "Sends a few sats to a song's artists each time one plays to its end. Auto boosts aren't shared to Nostr. Turn it on in Account, under Auto Boost.",
        "At Least One Sat Per Split" to "Every split on a boost gets at least 1 sat, as on the site.",
        "@Mentions In Boost Messages" to "Type @ and part of a name in a boost message to mention someone on Nostr.",
    )

    /** Everything else in the release, behind Everything Else. */
    internal val SMALLER = listOf(
        "Song Info's album and artist names open their pages.",
        "An album's artist name opens the artist's page.",
        "Song Info's Who Gets Paid is now called Splits.",
        "An ⓘ beside recommended songs, albums and artists says how each list is made.",
        "A song tapped in search plays now, and what was playing carries on after it.",
        "The player's buttons fit narrow screens and large text sizes.",
        "Boost notes on Nostr use the new standard format, the same as the site and the Boostbot.",
        "When a split fails, the app's log says why.",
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
        ImageVector.vectorResource(R.drawable.ic_auto_boost),
        Icons.AutoMirrored.Outlined.CallSplit,
        Icons.Outlined.AlternateEmail,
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
