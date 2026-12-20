package social.onlyboosts.app.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import social.onlyboosts.app.data.AlbumRef
import social.onlyboosts.app.data.Albums
import social.onlyboosts.app.data.Pin
import social.onlyboosts.app.data.Pins
import social.onlyboosts.app.data.Song
import social.onlyboosts.app.favorites.FavoritesRepository
import social.onlyboosts.app.radio.PlaylistQueue

/** An album's songs as its screen knows them. */
sealed interface AlbumSongsState {
    data object Loading : AlbumSongsState
    data class Ready(val songs: List<Song>) : AlbumSongsState
    data object Failed : AlbumSongsState
}

/** Reads albums' songs for their screens (PLAN.md Albums). Each read is the album's own feed, never OnlyBoosts. */
class AlbumsViewModel(app: Application) : AndroidViewModel(app) {
    private val _songs = MutableStateFlow<Map<String, AlbumSongsState>>(emptyMap())
    val songs: StateFlow<Map<String, AlbumSongsState>> = _songs

    /** Reads the album's songs: [favorite] when it is a favorite whose songs the phone has, otherwise its feed. */
    fun open(ref: AlbumRef, favorite: List<Song>?) {
        val now = _songs.value[ref.guid]
        if (now == AlbumSongsState.Loading) return
        if (now !is AlbumSongsState.Ready) _songs.update { it + (ref.guid to AlbumSongsState.Loading) }
        viewModelScope.launch {
            val got = Albums.songs(getApplication(), ref, favorite)
            _songs.update { m ->
                // A read that failed keeps what was shown before.
                m + (ref.guid to (got?.let { AlbumSongsState.Ready(it) } ?: (now as? AlbumSongsState.Ready) ?: AlbumSongsState.Failed))
            }
        }
    }
}

/** Where the listener is inside the Albums tab: an album carries what its screen needs to open. */
internal object AlbumRoutes {
    private const val ALBUM = "a:"
    private val json = Json { ignoreUnknownKeys = true }
    fun album(ref: AlbumRef) = ALBUM + json.encodeToString(AlbumRef.serializer(), ref)
    fun refOf(route: String): AlbumRef? =
        route.takeIf { it.startsWith(ALBUM) }?.let { try { json.decodeFromString(AlbumRef.serializer(), it.removePrefix(ALBUM)) } catch (e: Exception) { null } }
}

/** "The Doerfels · 9 songs": the artist and the size. */
internal fun albumLine(artist: String?, songs: Int?): String =
    listOfNotNull(artist?.takeIf { it.isNotBlank() }, songs?.takeIf { it > 0 }?.let(::songCount)).joinToString(" · ")

/** A favorite album's songs, from the member's favorites as read; null while they are still being read. */
internal fun favoriteAlbumSongs(snap: FavoritesRepository.Snapshot?, guid: String): List<Song>? {
    val ids = snap?.albumSongs?.get(guid) ?: return null
    val byId = snap.playable.associateBy { it.id }
    return ids.mapNotNull { byId[it] }
}

/**
 * The Albums tab (Reed, 2026-12-20, PLAN.md Albums): the member's favorite albums, the way the Playlists tab lists
 * playlists. A tap opens the album. [stack] is where the listener is inside the tab, newest last; empty is its front page.
 */
@Composable
internal fun AlbumsTab(
    vm: AlbumsViewModel,
    accountVm: AccountViewModel,
    ui: PlayerUi,
    stack: List<String>,
    onNavigate: (List<String>) -> Unit,
    onPlay: (AlbumRef, List<String>, Boolean, Int?) -> Unit,
    onToggle: () -> Unit,
    onPin: (Pin, Boolean) -> Unit,
    onAccount: () -> Unit,
    onBoost: (NowPlaying) -> Unit,
) {
    val favorites by accountVm.favorites.collectAsStateWithLifecycle()
    val snap = (favorites as? FavoritesState.Loaded)?.snapshot
    val pins by Pins.pins.collectAsStateWithLifecycle()
    val pinned = remember(pins) { pins.filter { it.kind == Pins.ALBUM }.mapTo(HashSet()) { it.guid } }
    val open: (AlbumRef) -> Unit = { ref -> onNavigate(stack + AlbumRoutes.album(ref)) }
    val ref = stack.lastOrNull()?.let(AlbumRoutes::refOf)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (ref != null) {
            AlbumScreen(
                vm, accountVm, ref, favoriteSongs = favoriteAlbumSongs(snap, ref.guid), ui = ui,
                pinned = ref.guid in pinned, onPin = onPin, onBack = { onNavigate(stack.dropLast(1)) },
                onPlay = onPlay, onToggle = onToggle, onBoost = onBoost,
            )
        } else {
            FavoriteAlbums(
                snap?.albums.orEmpty(), snap, accountVm,
                loading = favorites is FavoritesState.Loading, loggedOut = favorites is FavoritesState.LoggedOut,
                pinned = pinned, onPin = onPin, onOpen = open, onAccount = onAccount,
            )
        }
    }
}

/** The tab's front page: the member's favorite albums, or how an album gets there. */
@Composable
private fun FavoriteAlbums(
    albums: List<FavoritesRepository.Row>,
    snap: FavoritesRepository.Snapshot?,
    accountVm: AccountViewModel,
    loading: Boolean,
    loggedOut: Boolean,
    pinned: Set<String>,
    onPin: (Pin, Boolean) -> Unit,
    onOpen: (AlbumRef) -> Unit,
    onAccount: () -> Unit,
) {
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "title") {
            Text("Albums", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            Text("Favorite Albums", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            val note: @Composable (String) -> Unit = { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            when {
                loading -> note("Reading your favorites from the relays")
                loggedOut -> {
                    note("Log in and the albums you favorite are kept here.")
                    TextButton(onClick = onAccount, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("Log In") }
                }
                albums.isEmpty() -> note("None yet. Tap the heart on an album and it is kept here.")
            }
        }
        items(albums, key = { "fav" + it.key }) { row ->
            val songs = favoriteAlbumSongs(snap, row.key)
            val ref = albumRef(row, songs)
            PlaylistRow(
                title = row.title,
                subtitle = albumLine(row.subtitle, songs?.size),
                art = ref.artUrl,
                dimmed = false,
                onClick = { onOpen(ref) },
                // Any album can be pinned (PLAN.md Albums); one whose songs are not read yet is pinned from its screen.
                pin = songs?.takeIf { it.isNotEmpty() }?.let { s -> PinChoice(row.key in pinned) { on -> onPin(Pins.ofAlbum(ref, s), on) } },
                heart = albumHeart(accountVm, row.key),
            )
        }
    }
}

/** The heart on a whole album: always offered, the website's album favorite (PLAN.md Albums, The Heart On An Album). */
@Composable
internal fun albumHeart(vm: AccountViewModel, guid: String): HeartChoice? =
    feedHeart(vm, offered = true, isOn = { vm.isAlbumFavorite(guid) }, toggle = { vm.toggleAlbumFavorite(guid) })

/**
 * One album (PLAN.md Albums): what it is, one row of Play, Shuffle, Favorite and Pin To Home, then its songs in the
 * album's order, each with its own heart and Boost. It plays as a list: through once and stop, unless Repeat is on.
 * A tap on a song plays the album from that song on. A single's heart is its song's (the website's single rule).
 */
@Composable
internal fun AlbumScreen(
    vm: AlbumsViewModel,
    accountVm: AccountViewModel,
    ref: AlbumRef,
    /** Its songs from the member's favorites, when it is one; null otherwise. */
    favoriteSongs: List<Song>?,
    ui: PlayerUi,
    pinned: Boolean,
    onPin: (Pin, Boolean) -> Unit,
    onBack: () -> Unit,
    /** The album, its song ids in its order, shuffled or not, and the place of a tapped song. */
    onPlay: (AlbumRef, List<String>, Boolean, Int?) -> Unit,
    onToggle: () -> Unit,
    onBoost: (NowPlaying) -> Unit,
) {
    val all by vm.songs.collectAsStateWithLifecycle()
    val state = all[ref.guid] ?: AlbumSongsState.Loading
    LaunchedEffect(ref.guid, favoriteSongs?.size) { vm.open(ref, favoriteSongs) }
    val songs = (state as? AlbumSongsState.Ready)?.songs
    // Numbered as the player numbers them, so the song playing is marked and a tap starts the right one.
    val entries = remember(songs) { songs?.let { s -> PlaylistQueue.albumEntries(s.map { it.id }, s.associateBy { it.id }) } }
    val ids = remember(songs) { songs?.map { it.id }.orEmpty() }
    val current = ui.playlist?.let { it.guid == ref.guid && it.kind == Pins.ALBUM } == true
    val active = current && (ui.isPlaying || ui.buffering)
    val starting = ui.startingPlaylist == ref.guid
    val canPlay = !entries.isNullOrEmpty()
    val playing = ui.nowPlaying?.takeIf { it.playlistGuid == ref.guid && it.playlistKind == Pins.ALBUM }
    val hearts = songHearts(accountVm)
    // A single is its song (the website's rule): the heart at the top is the song's own.
    val single = songs?.singleOrNull()
    val albumHeart = albumHeart(accountVm, ref.guid)
    val heart = if (single != null) {
        HeartChoice(hearts.isFavorite(single.id), enabled = true) { hearts.press(single.id) }
    } else {
        albumHeart.takeIf { songs != null || accountVm.isAlbumFavorite(ref.guid) }
    }
    val pinChoice = when {
        !songs.isNullOrEmpty() -> PinChoice(pinned) { on -> onPin(Pins.ofAlbum(ref, songs), on) }
        pinned -> PinChoice(true) { onPin(Pin(Pins.ALBUM, ref.guid, ref.title), false) }
        else -> null
    }

    LazyColumn(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp),
    ) {
        item(key = "top") {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Artwork(ref.artUrl ?: songs?.firstOrNull()?.artUrl, Modifier.size(120.dp).clip(RoundedCornerShape(12.dp)))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(ref.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    (ref.artist ?: songs?.firstOrNull()?.artist)?.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.height(2.dp))
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    entries?.size?.takeIf { it > 0 }?.let {
                        Spacer(Modifier.height(2.dp))
                        Text(songCount(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            // One row: Play, Shuffle, Favorite, Pin To Home, as on a playlist's screen.
            Row(verticalAlignment = Alignment.CenterVertically) {
                val tight = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                Button(onClick = { if (current) onToggle() else onPlay(ref, ids, false, null) }, enabled = (canPlay || current) && !starting, contentPadding = tight) {
                    if (starting) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(if (active) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(if (active) "Pause" else "Play", maxLines = 1)
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { onPlay(ref, ids, true, null) }, enabled = canPlay && !starting, contentPadding = tight) {
                    Icon(Icons.Filled.Shuffle, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Shuffle", maxLines = 1)
                }
                Spacer(Modifier.weight(1f))
                heart?.let { HeartButton(it) }
                pinChoice?.let { PinButton(it) }
            }
            Spacer(Modifier.height(4.dp))
            Text(endLine(ui.playlist?.takeIf { current }?.repeat), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
        }
        when {
            state is AlbumSongsState.Failed -> item(key = "failed") {
                Column(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Couldn't read this album's songs from its feed. Check your connection and try again.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { vm.open(ref, favoriteSongs) }) { Text("Try Again") }
                }
            }
            entries == null -> item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            entries.isEmpty() -> item(key = "empty") {
                Text("There are no songs to play on this album.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> items(entries, key = { "t" + it.position }) { e ->
                val now = playing?.playlistPosition == e.position
                val song = e.song
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable(onClickLabel = "Play from ${song.title}") { onPlay(ref, ids, false, e.position) }
                        .padding(vertical = 4.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(36.dp), contentAlignment = Alignment.Center) {
                        if (now) PlayingBars(ui.isPlaying, MaterialTheme.colorScheme.primary, Modifier.size(16.dp))
                        else Text(e.position.toString(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        song.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (now) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    val fav = hearts.isFavorite(song.id)
                    IconButton(onClick = { hearts.press(song.id) }, modifier = Modifier.size(44.dp)) {
                        Icon(
                            if (fav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = if (fav) "Remove ${song.title} from Favorites" else "Favorite ${song.title}",
                            tint = if (fav) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    // The song's own boost: the one playing is boosted as the player boosts it.
                    IconButton(onClick = { onBoost(playing?.takeIf { now && it.id == song.id } ?: song.toNowPlaying()) }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Outlined.Bolt, contentDescription = "Boost ${song.title}")
                    }
                }
            }
        }
    }
}
