package social.onlyboosts.app.ui

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import social.onlyboosts.app.boost.Boostagram
import social.onlyboosts.app.boost.OkHttpGet
import social.onlyboosts.app.boost.Recipient
import social.onlyboosts.app.boost.ValueApi
import social.onlyboosts.app.data.AlbumRef
import social.onlyboosts.app.data.Albums
import social.onlyboosts.app.data.FeedReader
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** What the feed says about the song, as Song Info loads it. */
sealed interface DetailsState {
    data object Loading : DetailsState
    /** [feedUrl] is the album's address as found, kept so the album opened from here need not look for it again. */
    data class Ready(val details: FeedReader.Details, val feedUrl: String) : DetailsState
    /** No feed address, or the feed could not be read. */
    data object Missing : DetailsState
}

/**
 * Song Info (Reed, 2026-12-16): the song, what its feed says about it, and who a boost pays. Everything loads when the
 * sheet opens, for that one song, and the sheet keeps showing that song if the radio moves on while it is open.
 * The splits come from `/api/value`, the same answer the Boost window gets (OB-web's OK, 2026-12-16).
 */
class SongInfoViewModel(app: Application) : AndroidViewModel(app) {
    private val _song = MutableStateFlow<NowPlaying?>(null)
    val song: StateFlow<NowPlaying?> = _song
    private val _details = MutableStateFlow<DetailsState>(DetailsState.Loading)
    val details: StateFlow<DetailsState> = _details
    private val _splits = MutableStateFlow<SplitsState>(SplitsState.Loading)
    val splits: StateFlow<SplitsState> = _splits
    private val feeds = FeedReader(app)
    private var jobs: List<Job> = emptyList()

    fun open(np: NowPlaying) {
        jobs.forEach { it.cancel() }
        _song.value = np
        val guids = np.id.split('\n')
        if (guids.size != 2) {
            _details.value = DetailsState.Missing
            _splits.value = SplitsState.None(null)
            return
        }
        _details.value = DetailsState.Loading
        jobs = listOf(
            viewModelScope.launch {
                // Only the description reads this; the splits below keep the song's own (possibly empty) address.
                val url = np.feedUrl ?: try { Albums.feedUrlFor(getApplication(), guids[0]) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                val got = if (url == null) null else try { feeds.details(url, guids[1]) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                _details.value = if (got != null && url != null) DetailsState.Ready(got, url) else DetailsState.Missing
            },
            loadSplits(np),
        )
    }

    fun retrySplits() { _song.value?.let { np -> jobs = jobs + loadSplits(np) } }

    private fun loadSplits(np: NowPlaying): Job {
        _splits.value = SplitsState.Loading
        val guids = np.id.split('\n')
        return viewModelScope.launch {
            _splits.value = try {
                val got = ValueApi.fetch(OkHttpGet, guids[0], guids[1], np.feedUrl)
                if (got.splits == null) SplitsState.None(got.reason) else SplitsState.Ready(got.splits)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SplitsState.Failed("Couldn’t load who a boost pays.")
            }
        }
    }

    fun close() {
        jobs.forEach { it.cancel() }
        jobs = emptyList()
        _song.value = null
    }
}

/**
 * Song Info's links to the song's album and artist (Reed, 2026-12-25: "if you click on the album, it will bring you to
 * the album and show you the other tracks on that album. Same with the artist"), kept apart so they can be tested.
 */
internal object SongInfoLinks {
    /** A feed's guid, as an artist's address on OnlyBoosts carries it; anything else in the feed is not followed. */
    private val GUID = Regex("^[A-Za-z0-9-]{1,64}$")

    /** The album, when the song names one: its own guid and a name to show. */
    fun album(np: NowPlaying, feedUrl: String?): AlbumRef? {
        val guids = np.id.split('\n')
        if (guids.size != 2 || guids[0].isBlank()) return null
        val title = np.album.trim().ifEmpty { return null }
        return AlbumRef(guids[0], title, np.artist.trim().ifEmpty { null }, np.artUrl, feedUrl ?: np.feedUrl)
    }

    /** The artist, when the album's feed names their publisher feed; never a guess from the name alone. */
    fun artist(np: NowPlaying, details: FeedReader.Details?): Artists.Artist? {
        val guid = details?.publisherGuid?.trim()?.takeIf { GUID.matches(it) } ?: return null
        return Artists.Artist(guid, details.publisherTitle ?: np.artist.trim().ifEmpty { null })
    }
}

/** The words Song Info uses for a split, kept apart so they can be tested. */
internal object SongInfoText {
    private val HEX = Regex("^(?:0[23])?[0-9a-fA-F]{64}$")

    /**
     * A leg's share, as a boost pays it: its weight over the sum of every leg's, fee legs included (OB-web,
     * 2026-12-16; `distributeSats`). Whole percents; a sliver reads "<1%", and a leg short of all of it never "100%".
     */
    fun share(weight: Double, total: Double): String {
        if (total <= 0 || weight <= 0) return ""
        val pct = weight / total * 100
        return when {
            pct < 1 -> "<1%"
            weight < total && pct >= 99.5 -> "99%"
            else -> "${Math.round(pct)}%"
        }
    }

    /** Who a leg pays: its name, else a Lightning address, else a plain label. Never a node's pubkey. */
    fun payee(r: Recipient): String {
        val name = r.name.trim().takeUnless { HEX.matches(it) }.orEmpty()
        return when {
            name.isNotEmpty() -> name
            r.type == "lnaddress" -> r.address
            else -> "Lightning node"
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SongInfoSheet(
    vm: SongInfoViewModel,
    onDismiss: () -> Unit,
    /** The song's album, opened over the screen the player was opened from. */
    onOpenAlbum: (AlbumRef) -> Unit,
    onOpenArtist: (Artists.Artist) -> Unit,
) {
    val np = vm.song.collectAsStateWithLifecycle().value ?: return
    val details by vm.details.collectAsStateWithLifecycle()
    val splits by vm.splits.collectAsStateWithLifecycle()
    val uri = LocalUriHandler.current
    fun open(url: String) { if (url.startsWith("https://") || url.startsWith("http://")) runCatching { uri.openUri(url) } }
    val ready = (details as? DetailsState.Ready)?.details
    val guids = np.id.split('\n')
    val album = SongInfoLinks.album(np, (details as? DetailsState.Ready)?.feedUrl)
    val artist = SongInfoLinks.artist(np, ready)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Artwork(np.artUrl, Modifier.size(84.dp).clip(RoundedCornerShape(12.dp)))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(np.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    // The artist and the album open their pages, once Song Info knows where they are.
                    if (np.artist.isNotBlank()) {
                        if (artist != null) PageLink(np.artist, MaterialTheme.typography.titleMedium, "Open the artist") { onOpenArtist(artist) }
                        else Text(np.artist, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    // A title track's album is named too, since it is a link to the rest of the album.
                    if (album != null) PageLink(album.title, MaterialTheme.typography.bodyMedium, "Open the album") { onOpenAlbum(album) }
                }
            }
            Spacer(Modifier.height(12.dp))
            figuresLine(np)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.SemiBold) }
            ready?.released?.let {
                Text("Released ${it.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG))}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            InfoSection(if (ready?.aboutAlbum == true) "About the Album" else "About This Song") {
                when (val d = details) {
                    DetailsState.Loading -> Loading()
                    is DetailsState.Ready -> d.details.description?.let { MoreText(it) } ?: Muted("The artist didn’t write a description.")
                    DetailsState.Missing -> Muted("The artist’s feed couldn’t be read just now.")
                }
            }

            InfoSection("Who Gets Paid") {
                when (val s = splits) {
                    SplitsState.Loading -> Loading()
                    is SplitsState.Ready -> {
                        Muted("A boost to this song is split like this.")
                        Spacer(Modifier.height(4.dp))
                        for (r in s.splits.recipients) {
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(SongInfoText.payee(r), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(SongInfoText.share(r.splitWeight, s.splits.totalWeight), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    is SplitsState.None -> Muted("This song has no splits, so it can’t be boosted.")
                    is SplitsState.Failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Muted(s.message, Modifier.weight(1f))
                        TextButton(onClick = vm::retrySplits) { Text("Try Again") }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))
            if (guids.size == 2) Boostagram.episodeLink(guids[1], np.title)?.let { link -> LinkRow("Open on OnlyBoosts") { open(link) } }
            ready?.website?.let { site -> LinkRow("Artist’s Website") { open(site) } }
        }
    }
}

/** A name that opens its page: the theme's link color and an arrow, so it reads as a way in. */
@Composable
private fun PageLink(text: String, style: androidx.compose.ui.text.TextStyle, label: String, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = label, onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = style, color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun InfoSection(title: String, content: @Composable () -> Unit) {
    Spacer(Modifier.height(20.dp))
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(6.dp))
    content()
}

@Composable
private fun Muted(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)

@Composable
private fun Loading() = CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)

/** A description: a few lines, with More to read the rest. Plain text only. */
@Composable
private fun MoreText(text: String) {
    var expanded by remember(text) { mutableStateOf(false) }
    var overflows by remember(text) { mutableStateOf(false) }
    Text(
        text, style = MaterialTheme.typography.bodyMedium,
        maxLines = if (expanded) Int.MAX_VALUE else 5, overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow },
    )
    if (overflows || expanded) {
        TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text(if (expanded) "Less" else "More") }
    }
}

@Composable
private fun LinkRow(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 0.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, Modifier.size(18.dp))
            Text(label)
        }
    }
}
