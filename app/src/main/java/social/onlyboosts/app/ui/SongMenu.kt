package social.onlyboosts.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import social.onlyboosts.app.boost.Boostagram
import social.onlyboosts.app.data.Song
import social.onlyboosts.app.playback.Played
import social.onlyboosts.app.radio.StationItem

/**
 * What a song row's ⋮ menu acts through (Reed, 2027-01-01, for rc31: the pre-launch list's "⋮ menus on song rows").
 * AppRoot provides it; where it is missing, rows show no ⋮.
 */
internal class SongMenuActions(
    val account: AccountViewModel,
    /** Song Info for a song, over whatever is on screen. */
    val songInfo: (NowPlaying) -> Unit,
    /** The song playing now, if any: Don't Recommend skips it only when it is the row's song. */
    val playingId: () -> String?,
    /** Outlives a row that scrolls away, to say how a save from its menu ended. */
    val scope: kotlinx.coroutines.CoroutineScope,
)

internal val LocalSongMenu = staticCompositionLocalOf<SongMenuActions?> { null }

/** A song from a list, with its audio address kept, so Add to Station can keep it. */
internal fun Song.forMenu(): NowPlaying = toNowPlaying().copy(audioUrl = audioUrl)

/** A song from Recently Played; Add to Station waits on an audio address, which songs played before 2026-12-16 lack. */
internal fun Played.forMenu(): NowPlaying = toNowPlaying().copy(audioUrl = audioUrl)

/**
 * A ⋮ at a song row's end: for any song in a list, without playing it first, what the player offers for the song
 * playing. Add to Station, Don't Recommend (or taking it back off), Song Info and Share. [open] is shared with the
 * row, so a long press on the row opens the same menu.
 */
@Composable
internal fun SongMenuButton(np: NowPlaying, open: MutableState<Boolean> = remember { mutableStateOf(false) }) {
    val actions = LocalSongMenu.current ?: return
    var shown by open
    Box {
        IconButton(onClick = { shown = true }, modifier = Modifier.size(width = 36.dp, height = 44.dp)) {
            Icon(Icons.Filled.MoreVert, contentDescription = "More for ${np.title}")
        }
        DropdownMenu(expanded = shown, onDismissRequest = { shown = false }) {
            SongMenuItems(np, actions) { shown = false }
        }
    }
}

@Composable
private fun SongMenuItems(np: NowPlaying, actions: SongMenuActions, onDone: () -> Unit) {
    val context = LocalContext.current
    val vm = actions.account
    val lists by vm.lists.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    lists; pending // read so the Don't Recommend line follows the list and a tap still saving
    // A song with no known audio address can't be kept in a station, as on the player.
    np.toSong()?.let { AddToStationMenuItem(StationItem.Track(it), onDone) }
    val dont = vm.isDontRecommended(np.id)
    DropdownMenuItem(
        text = { Text(if (dont) "Remove From Don't Recommend" else "Don't Recommend") },
        leadingIcon = {
            Icon(
                if (dont) Icons.Filled.Block else Icons.Outlined.Block, contentDescription = null,
                tint = if (dont) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        onClick = {
            onDone()
            // Logged out, or a login that can't write: say why here, since a list's screen may not show the message.
            val why = vm.whyNot()
            if (why != null) android.widget.Toast.makeText(context, why, android.widget.Toast.LENGTH_LONG).show()
            else {
                vm.dontRecommend(np.id, np.title, skipPlaying = actions.playingId() == np.id)
                // Most lists show no message line, so how the save ended is said here: saved, taken off, or not saved.
                // A favorite asks first (Remove From Favorites Too?); the answer's outcome is said the same way.
                actions.scope.launch {
                    kotlinx.coroutines.withTimeoutOrNull(120_000) { vm.message.drop(1).filterNotNull().first() }
                        ?.let { android.widget.Toast.makeText(context.applicationContext, it, android.widget.Toast.LENGTH_LONG).show() }
                }
            }
        },
    )
    DropdownMenuItem(
        text = { Text("Song Info") },
        leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
        onClick = { onDone(); actions.songInfo(np) },
    )
    val page = remember(np.id, np.title) { Boostagram.episodeLink(np.id.substringAfter('\n', ""), np.title) }
    if (page != null) {
        DropdownMenuItem(
            text = { Text("Share") },
            leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
            onClick = { onDone(); shareSong(context, np, page) },
        )
    }
}
