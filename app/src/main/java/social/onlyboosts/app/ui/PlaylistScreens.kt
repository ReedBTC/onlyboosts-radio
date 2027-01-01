package social.onlyboosts.app.ui

import social.onlyboosts.app.radio.StationItem
import android.app.Application
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin as PushPinFilled
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import social.onlyboosts.app.data.Song
import social.onlyboosts.app.data.Pin
import social.onlyboosts.app.data.Pins
import social.onlyboosts.app.data.Playlist
import social.onlyboosts.app.data.madeBy
import social.onlyboosts.app.data.PlaylistRepository
import social.onlyboosts.app.data.PlaylistTrack
import social.onlyboosts.app.favorites.FavoritesRepository
import social.onlyboosts.app.radio.PlaylistQueue

/** The list of playlists, as the screens see it. */
sealed interface DirectoryState {
    data object Loading : DirectoryState
    /** [noMusic]: playlists left out for holding no music, to leave out of favorites and pins too (music only). */
    data class Ready(val playlists: List<Playlist>, val noMusic: Set<String> = emptySet()) : DirectoryState
    data object Failed : DirectoryState
}

/** One playlist's songs, as its screen sees them. */
sealed interface PlaylistSongsState {
    data object Loading : PlaylistSongsState
    /** [complete] is false while later pages have not been read; [moreFailed] when reading them did not work. */
    data class Ready(
        val tracks: List<PlaylistTrack>,
        val complete: Boolean,
        val loadingMore: Boolean = false,
        val moreFailed: Boolean = false,
    ) : PlaylistSongsState
    /** OnlyBoosts does not list it: not playable here. */
    data object Gone : PlaylistSongsState
    data object Failed : PlaylistSongsState
}

/**
 * The screens' side of playlists (PLAN.md, Playlists). Everything comes through [PlaylistRepository], which keeps
 * copies on the phone and asks OnlyBoosts only when a copy is old or the playlist changed; nothing here runs on a timer.
 */
class PlaylistsViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = PlaylistRepository(app)

    private val _directory = MutableStateFlow<DirectoryState>(DirectoryState.Loading)
    val directory: StateFlow<DirectoryState> = _directory
    private var loadingDirectory: Job? = null

    private val _songs = MutableStateFlow<Map<String, PlaylistSongsState>>(emptyMap())
    val songs: StateFlow<Map<String, PlaylistSongsState>> = _songs

    /**
     * Called when a screen that lists playlists comes up. The phone's copy shows at once; OnlyBoosts is asked only
     * when that copy is more than six hours old.
     */
    fun loadDirectory() {
        if (loadingDirectory?.isActive == true) return
        loadingDirectory = viewModelScope.launch {
            if (_directory.value !is DirectoryState.Ready) {
                withContext(Dispatchers.IO) { repo.cachedDirectory() }?.let { _directory.value = DirectoryState.Ready(it.playlists, it.noMusic) }
            }
            val d = try { repo.directory() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            if (d != null) {
                _directory.value = DirectoryState.Ready(d.playlists, d.noMusic)
                // Pinned playlists take the directory's current names, pictures and sizes.
                withContext(Dispatchers.IO) { Pins.refreshPlaylists(getApplication(), d.playlists) }
            } else if (_directory.value !is DirectoryState.Ready) _directory.value = DirectoryState.Failed
        }
    }

    /**
     * For Home, which draws its pins with no request: the phone's copy of the directory, when it has one, so a pin
     * OnlyBoosts no longer lists can say so. OnlyBoosts is not asked.
     */
    fun loadCachedDirectory() {
        if (_directory.value is DirectoryState.Ready) return
        viewModelScope.launch {
            val d = withContext(Dispatchers.IO) { repo.cachedDirectory() } ?: return@launch
            if (_directory.value !is DirectoryState.Ready) _directory.value = DirectoryState.Ready(d.playlists, d.noMusic)
        }
    }

    /** Pin To Home, or Unpin From Home. Kept on this phone and backed up with the stations; logged out, it says so. */
    fun setPinned(pin: Pin, pinned: Boolean) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val said = withContext(Dispatchers.IO) {
                if (!pinned) { Pins.unpin(app, pin.kind, pin.guid); "Unpinned from Home" }
                else if (Pins.pin(app, pin)) "Pinned to Home"
                else "Home is full. Unpin something first."
            }
            // Logged out, every pin says it is on this phone only (a toast shows two lines, so it is said short).
            if (social.onlyboosts.app.backup.Backup.phoneOnlyNote() != null && said != "Home is full. Unpin something first.") {
                val done = if (pinned) "Pinned" else "Unpinned"
                android.widget.Toast.makeText(app, "$done on this phone only. Log in to back it up.", android.widget.Toast.LENGTH_LONG).show()
            } else {
                android.widget.Toast.makeText(app, said, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun retryDirectory() {
        if (_directory.value is DirectoryState.Failed) _directory.value = DirectoryState.Loading
        loadDirectory()
    }

    /** A playlist's screen came up: its first page, from the phone when the phone's copy still stands. */
    fun open(guid: String) {
        if (_songs.value[guid] == null || _songs.value[guid] is PlaylistSongsState.Failed) set(guid, PlaylistSongsState.Loading)
        viewModelScope.launch {
            val got = try { repo.songs(guid, all = false) } catch (e: CancellationException) { throw e } catch (e: Exception) { PlaylistRepository.Songs.Failed }
            when (got) {
                is PlaylistRepository.Songs.Ok -> set(guid, PlaylistSongsState.Ready(got.tracks, got.complete))
                PlaylistRepository.Songs.Gone -> set(guid, PlaylistSongsState.Gone)
                // A list already on screen stays there.
                PlaylistRepository.Songs.Failed -> if (_songs.value[guid] !is PlaylistSongsState.Ready) set(guid, PlaylistSongsState.Failed)
            }
        }
    }

    /** The listener scrolled to the end of the pages read so far: read the rest. */
    fun loadRest(guid: String) {
        val now = _songs.value[guid] as? PlaylistSongsState.Ready ?: return
        if (now.complete || now.loadingMore) return
        set(guid, now.copy(loadingMore = true, moreFailed = false))
        viewModelScope.launch {
            val got = try { repo.songs(guid, all = true) } catch (e: CancellationException) { throw e } catch (e: Exception) { PlaylistRepository.Songs.Failed }
            val ok = got as? PlaylistRepository.Songs.Ok
            if (ok != null && ok.complete) set(guid, PlaylistSongsState.Ready(ok.tracks, true))
            else if (got == PlaylistRepository.Songs.Gone) set(guid, PlaylistSongsState.Gone)
            else (_songs.value[guid] as? PlaylistSongsState.Ready)?.let { set(guid, it.copy(loadingMore = false, moreFailed = true)) }
        }
    }

    /** The player read the whole playlist to play it: show what the phone now holds, with no request. */
    fun showPhoneCopy(guid: String) {
        viewModelScope.launch {
            val got = withContext(Dispatchers.IO) { repo.cachedSongs(guid) } ?: return@launch
            val shown = _songs.value[guid] as? PlaylistSongsState.Ready
            if (shown == null || !shown.complete) set(guid, PlaylistSongsState.Ready(got.tracks, got.complete))
        }
    }

    private fun set(guid: String, state: PlaylistSongsState) = _songs.update { it + (guid to state) }
}

/** What the tab shows: its own front page, the whole list to browse, or one playlist. */
internal object PlaylistRoutes {
    const val BROWSE = "browse"
    private const val PLAYLIST = "p:"
    fun playlist(guid: String) = PLAYLIST + guid
    fun guidOf(route: String): String? = route.takeIf { it.startsWith(PLAYLIST) }?.removePrefix(PLAYLIST)
}

/**
 * The Playlists tab (Reed, 2026-12-20): Browse Playlists at the top, then the playlists the member made (Reed,
 * 2026-12-24: "browse playlist and then My Playlists and then favorite playlist below that"), then the ones favorited.
 * The front page is the same for everyone, so the way to the favorites is always in one place: with none favorited,
 * or logged out, it says how they get there (Reed, after trying it logged out: "I don't know how to get back to my
 * favorite playlists"). [stack] is where the listener is inside the tab, newest last; empty is the front page.
 */
@Composable
internal fun PlaylistsTab(
    vm: PlaylistsViewModel,
    accountVm: AccountViewModel,
    ui: PlayerUi,
    stack: List<String>,
    onNavigate: (List<String>) -> Unit,
    /** Play a playlist: guid, its name, shuffled or not, and the position of a tapped song. */
    onPlay: (String, String, Boolean, Int?) -> Unit,
    onToggle: () -> Unit,
    /** To the Account tab, where logging in is. */
    onAccount: () -> Unit,
    /** Boost a song from its row on a playlist's screen. */
    onBoost: (NowPlaying) -> Unit,
    /** False in the Library, whose own heading and buttons stand over it. */
    showTitle: Boolean = true,
) {
    val directory by vm.directory.collectAsStateWithLifecycle()
    val favorites by accountVm.favorites.collectAsStateWithLifecycle()
    val pins by Pins.pins.collectAsStateWithLifecycle()
    val pinned = remember(pins) { pins.filter { it.kind == Pins.PLAYLIST }.mapTo(HashSet()) { it.guid } }
    LaunchedEffect(Unit) { vm.loadDirectory() }
    // A favorite that turned out to hold no music is not shown: the app is music only (Reed, 2026-12-20).
    val noMusic = (directory as? DirectoryState.Ready)?.noMusic.orEmpty()
    val mine = (favorites as? FavoritesState.Loaded)?.snapshot?.playlists.orEmpty().filterNot { it.key in noMusic }
    val open: (String) -> Unit = { guid -> onNavigate(stack + PlaylistRoutes.playlist(guid)) }
    val back: () -> Unit = { onNavigate(stack.dropLast(1)) }
    val top = stack.lastOrNull()
    val guid = top?.let(PlaylistRoutes::guidOf)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        when {
            guid != null -> PlaylistScreen(
                vm, guid,
                listed = (directory as? DirectoryState.Ready)?.playlists?.firstOrNull { it.guid == guid },
                directoryKnown = directory is DirectoryState.Ready,
                fallback = mine.firstOrNull { it.key == guid },
                ui = ui,
                heart = playlistHeart(accountVm, guid, inPi = (directory as? DirectoryState.Ready)?.playlists?.firstOrNull { it.guid == guid }?.inPi == true),
                songHearts = songHearts(accountVm),
                pinned = guid in pinned, onPin = vm::setPinned, onBack = back, onPlay = onPlay, onToggle = onToggle,
                onBoost = onBoost,
            )
            top == PlaylistRoutes.BROWSE -> PlaylistDirectory(
                "Browse Playlists", directory, accountVm, note = null, pinned = pinned, onPin = vm::setPinned, onBack = back, onRetry = vm::retryDirectory, onOpen = open,
            )
            else -> YourPlaylists(
                mine, accountVm, loading = favorites is FavoritesState.Loading, loggedOut = favorites is FavoritesState.LoggedOut,
                directory = directory, pinned = pinned, onPin = vm::setPinned,
                onBrowse = { onNavigate(stack + PlaylistRoutes.BROWSE) }, onOpen = open, onAccount = onAccount,
                onRetry = vm::retryDirectory,
                showTitle = showTitle,
            )
        }
    }
}

/** The tab's front page: Browse Playlists, then the member's own playlists and favorite playlists, or how they get there. */
@Composable
private fun YourPlaylists(
    mine: List<FavoritesRepository.Row>,
    accountVm: AccountViewModel,
    loading: Boolean,
    loggedOut: Boolean,
    directory: DirectoryState,
    pinned: Set<String>,
    onPin: (Pin, Boolean) -> Unit,
    onBrowse: () -> Unit,
    onOpen: (String) -> Unit,
    onAccount: () -> Unit,
    onRetry: () -> Unit,
    showTitle: Boolean,
) {
    val listed = (directory as? DirectoryState.Ready)?.playlists?.associateBy { it.guid }
    val account by accountVm.account.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    // My Playlists: the ones OnlyBoosts names this member as the maker of, the site's rule for a member's page. Read
    // from the directory the tab already holds, so they cost no request of their own.
    val made = remember(directory, account?.pubkey) { (directory as? DirectoryState.Ready)?.playlists.orEmpty().madeBy(account?.pubkey) }
    val note: @Composable (String) -> Unit = {
        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    LazyColumn(contentPadding = PaddingValues(20.dp, if (showTitle) 20.dp else 8.dp, 20.dp, 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "title") {
            if (showTitle) {
                Text("Playlists", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onBrowse).padding(vertical = 10.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Explore, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Browse Playlists", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        listed?.let { "All ${it.size} playlists on OnlyBoosts" } ?: "Every playlist on OnlyBoosts",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item(key = "made-head") {
            Spacer(Modifier.height(16.dp))
            // Create Playlist on the heading's row, as New Station is on Home's; making one is not built yet, so it says
            // so (Reed, 2026-12-24: "when you click it, it just says coming soon").
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("My Playlists", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { android.widget.Toast.makeText(context, "Making playlists in the app is coming soon.", android.widget.Toast.LENGTH_SHORT).show() },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Create Playlist")
                }
            }
            when {
                account == null -> note("Log in and the playlists you make are listed here.")
                directory is DirectoryState.Loading -> note("Reading the playlists on OnlyBoosts")
                directory is DirectoryState.Failed -> {
                    note("Couldn't reach OnlyBoosts.")
                    TextButton(onClick = onRetry, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("Try Again") }
                }
                made.isEmpty() -> note("None yet. A playlist you make on Boost Me Bitch is listed here once OnlyBoosts carries it.")
            }
        }
        items(made, key = { "made" + it.guid }) { p ->
            PlaylistRow(
                p.title, sizeAndMaker(p), p.artUrl, dimmed = false, onClick = { onOpen(p.guid) },
                pin = PinChoice(p.guid in pinned) { on -> onPin(Pins.of(p), on) },
                heart = playlistHeart(accountVm, p.guid, inPi = p.inPi),
                station = StationItem.Source(playlistSource(p)),
            )
        }
        item(key = "fav-head") {
            Spacer(Modifier.height(16.dp))
            Text("Favorite Playlists", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            when {
                loading -> Text("Reading your favorites from the relays", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                loggedOut -> {
                    Text(
                        "Log in and the playlists you favorite are kept here.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = onAccount, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("Log In") }
                }
                mine.isEmpty() -> Text(
                    "None yet. Tap the heart on a playlist and it is kept here.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(mine, key = { "mine" + it.key }) { row ->
            val p = listed?.get(row.key)
            // A favorite OnlyBoosts does not list stays on the member's list; it just cannot be played here.
            val unlisted = listed != null && p == null
            PlaylistRow(
                title = p?.title ?: row.title,
                subtitle = when {
                    unlisted -> "Not on OnlyBoosts, so it can't be played here"
                    p != null -> sizeAndMaker(p)
                    else -> row.subtitle
                },
                art = p?.artUrl ?: row.image,
                dimmed = unlisted,
                onClick = { onOpen(row.key) },
                // Any playlist OnlyBoosts lists can be pinned, favorited or not (Reed, 2026-12-20).
                pin = p?.let { PinChoice(it.guid in pinned) { on -> onPin(Pins.of(it), on) } },
                heart = playlistHeart(accountVm, row.key, inPi = p?.inPi == true),
                station = p?.let { StationItem.Source(playlistSource(it)) },
            )
        }
    }
}

/** Every playlist OnlyBoosts lists, in the site's chart order, with a box that filters by name. */
@Composable
private fun PlaylistDirectory(
    title: String,
    directory: DirectoryState,
    accountVm: AccountViewModel,
    note: String?,
    pinned: Set<String>,
    onPin: (Pin, Boolean) -> Unit,
    onBack: (() -> Unit)?,
    onRetry: () -> Unit,
    onOpen: (String) -> Unit,
) {
    var filter by rememberSaveable { mutableStateOf("") }
    val all = (directory as? DirectoryState.Ready)?.playlists.orEmpty()
    val q = filter.trim()
    val shown = remember(all, q) {
        if (q.isEmpty()) all else all.filter { it.title.contains(q, ignoreCase = true) || it.credit?.contains(q, ignoreCase = true) == true }
    }
    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = if (onBack != null) 8.dp else 20.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "title") {
            if (onBack != null) {
                IconButton(onClick = onBack, modifier = Modifier.padding(start = 0.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            }
            Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            note?.let {
                Spacer(Modifier.height(4.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(12.dp))
            if (all.isNotEmpty()) {
                OutlinedTextField(
                    value = filter, onValueChange = { filter = it.take(80) },
                    placeholder = { Text("Filter by name") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true, shape = RoundedCornerShape(28.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
            }
        }
        when {
            directory is DirectoryState.Loading -> item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(top = 32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            directory is DirectoryState.Failed -> item(key = "failed") {
                Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Couldn't reach OnlyBoosts. Check your connection and try again.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onRetry) { Text("Try Again") }
                }
            }
            shown.isEmpty() -> item(key = "none") {
                Text(
                    if (q.isEmpty()) "No playlists yet." else "No playlist matches “$q”.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp),
                )
            }
            else -> items(shown, key = { "p" + it.guid }) { p ->
                PlaylistRow(
                    p.title, sizeAndMaker(p), p.artUrl, dimmed = false, onClick = { onOpen(p.guid) },
                    pin = PinChoice(p.guid in pinned) { on -> onPin(Pins.of(p), on) },
                    // A heart on each one that can be favorited (Reed, 2026-12-20).
                    heart = playlistHeart(accountVm, p.guid, inPi = p.inPi),
                    station = StationItem.Source(playlistSource(p)),
                )
            }
        }
    }
}

/** "141 songs · Curated by ChadF": the feed's own song count, then who made it. Feed text, shown as text. */
internal fun sizeAndMaker(p: Playlist): String = listOfNotNull(songCount(p.musicSongs), p.credit).joinToString(" · ")

internal fun songCount(n: Int): String = if (n == 1) "1 song" else "%,d songs".format(n)

/**
 * What a playlist or an album does at its end, under its Play and Shuffle. [repeat] is the repeat chosen on the
 * player when this is what is playing; any other time it plays through once and stops.
 */
internal fun endLine(repeat: PlaylistQueue.Repeat?): String = when (repeat) {
    PlaylistQueue.Repeat.ALL -> "Repeat is on: it starts over at its end."
    PlaylistQueue.Repeat.ONE -> "Repeat One is on: the song playing repeats."
    else -> "Plays through once and stops."
}

/** A playlist's heart: whether it is on the member's favorites, and the press that changes it. */
internal class HeartChoice(val on: Boolean, val enabled: Boolean, val toggle: () -> Unit)

/**
 * The heart for a playlist, or null where there is none to show (the site's rule, docs/favorites.md "A Playlist
 * Favorite"). It is offered only where Podcast Index holds the playlist ([inPi]), because another app can resolve only
 * a feed Podcast Index knows; one already on the member's list can always be taken off. Like the song's heart on
 * the player it is there whether or not the listener can save yet: logged out, or with saving off, a press says what
 * is needed (Reed, 2026-12-20, logged out: "I don't know where the favorite button is").
 */
@Composable
internal fun playlistHeart(vm: AccountViewModel, guid: String, inPi: Boolean): HeartChoice? =
    feedHeart(vm, offered = inPi, isOn = { vm.isPlaylistFavorite(guid) }, toggle = { vm.togglePlaylistFavorite(guid) })

/**
 * A heart on a whole feed, a playlist or an album, or null where there is none to show: one not [offered] has a heart
 * only while it is on the list, so it can be taken off.
 */
@Composable
internal fun feedHeart(vm: AccountViewModel, offered: Boolean, isOn: () -> Boolean, toggle: () -> Unit): HeartChoice? {
    val account by vm.account.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val writing by vm.writing.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    favorites; pending; account; writing // read so the heart follows the list, the login and a press still saving
    val on = isOn()
    if (!offered && !on) return null
    val context = androidx.compose.ui.platform.LocalContext.current
    val message by vm.message.collectAsStateWithLifecycle()
    var pressed by remember { mutableStateOf(false) }
    fun say(text: String) = android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
    // What the save said ("Added to your favorites.", or why nothing was saved), once, for a press made on this
    // screen: a later message belongs to some other button.
    LaunchedEffect(message) {
        val said = message
        if (pressed && said != null) { pressed = false; sayOnce(context, said) }
    }
    // Which way the press goes is read off the list, so a heart that can save waits for the list to be read. One
    // that cannot (logged out, saving off, a view-only login) says why on every press. It never waits for another
    // save: saves queue, and the heart shows the press at once, as the song hearts do. (It used to wait, and a
    // tester's hearts on several albums in a row did nothing after the first, 2026-12-22.)
    val why = vm.whyNot()
    return HeartChoice(on, enabled = why != null || favorites is FavoritesState.Loaded) {
        val now = vm.whyNot()
        if (now != null) say(now) else { pressed = true; toggle() }
    }
}

/**
 * A save's result, said once: hearts pressed together are saved together (Reed, 2026-12-22), and each would otherwise
 * say the same thing over again.
 */
private var lastSaid: Pair<String, Long>? = null
private fun sayOnce(context: android.content.Context, text: String) {
    val now = android.os.SystemClock.elapsedRealtime()
    lastSaid?.let { (t, at) -> if (t == text && now - at < 4_000) return }
    lastSaid = text to now
    android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
}

/** The hearts on a playlist's songs: whether a song is on the member's favorites, and the press that changes it. */
internal class SongHearts(val isFavorite: (String) -> Boolean, val press: (String) -> Unit)

/**
 * The hearts for the songs listed on a playlist's screen. They are the song heart the player, Search and Recently
 * Played have, with the same rule behind it ([AccountViewModel.toggleFavorite]). What a press did is said once, the
 * way the playlist's own heart says it; a listener who cannot save yet (logged out, saving off, a view-only login)
 * is told why on every press.
 */
@Composable
internal fun songHearts(vm: AccountViewModel): SongHearts {
    val account by vm.account.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val writing by vm.writing.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    favorites; pending; account; writing // read so the hearts follow the list, the login and a press still saving
    val context = androidx.compose.ui.platform.LocalContext.current
    val message by vm.message.collectAsStateWithLifecycle()
    var pressed by remember { mutableStateOf(false) }
    fun say(text: String) = android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
    LaunchedEffect(message) {
        val said = message
        if (pressed && said != null) { pressed = false; sayOnce(context, said) }
    }
    return SongHearts(
        isFavorite = { id -> vm.isFavorite(id) },
        press = { id ->
            val why = vm.whyNot()
            if (why != null) say(why) else { pressed = true; vm.toggleFavorite(id) }
        },
    )
}

/** The heart as a button: on a playlist's screen, and at the end of its row in a list. */
@Composable
internal fun HeartButton(choice: HeartChoice, modifier: Modifier = Modifier) {
    IconButton(onClick = choice.toggle, enabled = choice.enabled, modifier = modifier) {
        Icon(
            if (choice.on) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = if (choice.on) "Remove From Favorites" else "Favorite",
            tint = if (choice.on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The heart as a menu entry (a long press on a playlist's row). It says Favorite, never Follow (the site's rule). */
@Composable
internal fun HeartMenuItem(choice: HeartChoice, onDone: () -> Unit) {
    DropdownMenuItem(
        text = { Text(if (choice.on) "Remove From Favorites" else "Favorite") },
        leadingIcon = { Icon(if (choice.on) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, contentDescription = null) },
        enabled = choice.enabled,
        onClick = { onDone(); choice.toggle() },
    )
}

/** Pin To Home as a button on a playlist's screen: filled once it is pinned. */
@Composable
internal fun PinButton(choice: PinChoice, modifier: Modifier = Modifier) {
    IconButton(onClick = { choice.set(!choice.pinned) }, modifier = modifier) {
        Icon(
            if (choice.pinned) Icons.Filled.PushPinFilled else Icons.Outlined.PushPin,
            contentDescription = if (choice.pinned) "Unpin From Home" else "Pin To Home",
            tint = if (choice.pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Whether a row's playlist is pinned to Home, and how to change that. */
internal class PinChoice(val pinned: Boolean, val set: (Boolean) -> Unit)

/** The one entry of a playlist's menu: Pin To Home, or Unpin From Home once it is pinned. */
@Composable
internal fun PinMenuItem(choice: PinChoice, onDone: () -> Unit) {
    DropdownMenuItem(
        text = { Text(if (choice.pinned) "Unpin From Home" else "Pin To Home") },
        leadingIcon = { Icon(Icons.Outlined.PushPin, contentDescription = null) },
        onClick = { onDone(); choice.set(!choice.pinned) },
    )
}

/**
 * One playlist in a list. Its pin is at the end of every row, since every playlist can be pinned to Home, with its
 * heart before that where it has one (Reed, 2026-12-20). A long press opens the same two as a menu.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PlaylistRow(
    title: String,
    subtitle: String?,
    art: String?,
    dimmed: Boolean,
    onClick: () -> Unit,
    pin: PinChoice? = null,
    heart: HeartChoice? = null,
    /** What Add to Station puts in, offered in the long-press menu (PLAN.md Stations). */
    station: StationItem? = null,
    trailing: @Composable () -> Unit = {},
) {
    var menu by remember { mutableStateOf(false) }
    val hasMenu = pin != null || heart != null || (station != null && LocalAddToStation.current != null)
    Box {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .combinedClickable(onClick = onClick, onLongClick = if (hasMenu) ({ menu = true }) else null, onLongClickLabel = if (hasMenu) "More for $title" else null)
                .padding(vertical = 6.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(art, Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).alpha(if (dimmed) 0.5f else 1f))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).alpha(if (dimmed) 0.6f else 1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                subtitle?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            heart?.let { HeartButton(it, Modifier.size(44.dp)) }
            pin?.let { PinButton(it, Modifier.size(44.dp)) }
            trailing()
        }
        if (hasMenu) {
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                heart?.let { h -> HeartMenuItem(h) { menu = false } }
                pin?.let { c -> PinMenuItem(c) { menu = false } }
                station?.let { st -> AddToStationMenuItem(st) { menu = false } }
            }
        }
    }
}

/**
 * One playlist (PLAN.md, A Playlist's Screen): what it is, Play and Shuffle, then its songs in the curator's order
 * under the curator's own section headings. A tap on a song plays the playlist from that song on. A song that cannot
 * be played here is dimmed; an entry that is not music never reaches this screen. Favorite and Pin To Home sit in
 * the row with Play and Shuffle.
 */
@Composable
internal fun PlaylistScreen(
    vm: PlaylistsViewModel,
    guid: String,
    /** The directory's row for it; null while the directory is loading, or when OnlyBoosts does not list it. */
    listed: Playlist?,
    directoryKnown: Boolean,
    /** Its name and picture from elsewhere (the member's favorites, a pin), for one the directory does not give. */
    fallback: FavoritesRepository.Row?,
    ui: PlayerUi,
    /** The playlist's heart, where it has one ([playlistHeart]). */
    heart: HeartChoice?,
    /** The hearts on its songs ([songHearts]). */
    songHearts: SongHearts,
    pinned: Boolean,
    onPin: (Pin, Boolean) -> Unit,
    onBack: () -> Unit,
    onPlay: (String, String, Boolean, Int?) -> Unit,
    onToggle: () -> Unit,
    /** Boost a song from its row. The song carries this playlist, so the boost names it, as on the website's playlist page. */
    onBoost: (NowPlaying) -> Unit,
) {
    val all by vm.songs.collectAsStateWithLifecycle()
    val state = all[guid] ?: PlaylistSongsState.Loading
    LaunchedEffect(guid) { vm.open(guid) }
    val current = ui.playlist?.let { it.guid == guid && it.kind == Pins.PLAYLIST } == true
    // The player reads every page to play it; the screen then shows the whole list too.
    LaunchedEffect(current, ui.startingPlaylist) { if (current && ui.startingPlaylist == null) vm.showPhoneCopy(guid) }

    val title = listed?.title ?: fallback?.title ?: "Playlist"
    val ready = state as? PlaylistSongsState.Ready
    // Each entry as a song the player can take; null where it cannot be played here.
    val songs = remember(ready?.tracks) { ready?.tracks.orEmpty().associate { it.position to PlaylistQueue.songOf(it) } }
    val playable = remember(songs) { songs.mapValues { it.value != null } }
    val canPlay = playable.values.any { it }
    val starting = ui.startingPlaylist == guid
    val active = current && (ui.isPlaying || ui.buffering)
    val unlisted = state is PlaylistSongsState.Gone || (directoryKnown && listed == null)

    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp)) {
        item(key = "top") {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Artwork(listed?.artUrl ?: fallback?.image, Modifier.size(120.dp).clip(RoundedCornerShape(12.dp)))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    listed?.credit?.let {
                        Spacer(Modifier.height(2.dp))
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    listed?.let {
                        Spacer(Modifier.height(2.dp))
                        Text(songCount(it.musicSongs), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            // Any playlist OnlyBoosts lists can be pinned to Home. One already pinned can always be unpinned.
            val pinChoice = when {
                listed != null -> PinChoice(pinned) { on -> onPin(Pins.of(listed), on) }
                pinned -> PinChoice(true) { onPin(Pin(Pins.PLAYLIST, guid, title), false) }
                else -> null
            }
            // One row: Play, Shuffle, Favorite, Pin To Home (Reed, 2026-12-20). The two words stay short and the two
            // marks are icons, so the four fit across a phone.
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!unlisted) {
                    val tight = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                    // Play and pause for the playlist that is playing; for any other, Play starts it from the top.
                    Button(onClick = { if (current) onToggle() else onPlay(guid, title, false, null) }, enabled = (canPlay || current) && !starting, contentPadding = tight) {
                        if (starting) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Icon(if (active) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (active) "Pause" else "Play", maxLines = 1)
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { onPlay(guid, title, true, null) }, enabled = canPlay && !starting, contentPadding = tight) {
                        Icon(Icons.Filled.Shuffle, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Shuffle", maxLines = 1)
                    }
                }
                Spacer(Modifier.weight(1f))
                heart?.let { HeartButton(it) }
                pinChoice?.let { PinButton(it) }
                listed?.let { AddToStationButton(StationItem.Source(playlistSource(it))) }
            }
            if (!unlisted) {
                Spacer(Modifier.height(4.dp))
                Text(
                    endLine(ui.playlist?.takeIf { current }?.repeat),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
            }
        }
        when {
            unlisted -> item(key = "gone") {
                Text(
                    "OnlyBoosts doesn't list this playlist, so it can't be played here.",
                    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state is PlaylistSongsState.Loading -> item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            state is PlaylistSongsState.Failed -> item(key = "failed") {
                Column(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Couldn't read this playlist. Check your connection and try again.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { vm.open(guid) }) { Text("Try Again") }
                }
            }
            ready != null -> {
                val playing = ui.nowPlaying?.takeIf { it.playlistGuid == guid && it.playlistKind == Pins.PLAYLIST }
                playlistSongs(
                    ready.tracks, songs,
                    playingPosition = playing?.playlistPosition,
                    isPlaying = ui.isPlaying,
                    onTap = { t -> onPlay(guid, title, false, t.position) },
                    hearts = songHearts,
                    onBoost = { t, song ->
                        // The song playing is boosted as the player boosts it. Any other row is the same song seen
                        // from this playlist's page: the website's rule names the playlist on that boost too.
                        onBoost(
                            playing?.takeIf { it.playlistPosition == t.position && it.id == song.id }
                                ?: song.toNowPlayingFrom(guid, title, t.position),
                        )
                    },
                )
                item(key = "foot") {
                    val dim = playable.values.count { !it }
                    when {
                        ready.loadingMore -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
                        ready.moreFailed -> Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Couldn't read the rest of this playlist.", modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = { vm.loadRest(guid) }) { Text("Try Again") }
                        }
                        // Reaching the end of the pages read so far reads the rest.
                        !ready.complete -> LaunchedEffect(ready.tracks.size) { vm.loadRest(guid) }
                        ready.tracks.isEmpty() -> Text(
                            "There are no songs to play in this playlist.",
                            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 16.dp),
                        )
                        dim > 0 -> Text(
                            "${if (dim == 1) "1 dimmed song" else "%,d dimmed songs".format(dim)} can't be played here: OnlyBoosts doesn't have the audio yet.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 16.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * The songs, keyed by position (a playlist may list a song twice), with a heading wherever the curator's section
 * changes. A song that can be played has its heart and Boost at the end of its row (Reed, 2026-12-20: "so you could
 * favorite or boost songs right from a playlist"), as a song has in Search and Recently Played. [songs] is each
 * entry as a song, null where it cannot be played here: that row is dimmed and has neither.
 */
private fun LazyListScope.playlistSongs(
    tracks: List<PlaylistTrack>,
    songs: Map<Int, Song?>,
    playingPosition: Int?,
    isPlaying: Boolean,
    onTap: (PlaylistTrack) -> Unit,
    hearts: SongHearts,
    onBoost: (PlaylistTrack, Song) -> Unit,
) {
    var section: String? = null
    for (t in tracks) {
        if (t.section != null && t.section != section) {
            val label = t.section
            item(key = "s${t.position}") {
                Text(
                    label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp, start = 4.dp),
                )
            }
        }
        section = t.section
        item(key = "t${t.position}") {
            val song = songs[t.position]
            val can = song != null
            val now = playingPosition == t.position
            val menuOpen = remember { mutableStateOf(false) }
            val tap = if (can) {
                Modifier.clip(RoundedCornerShape(12.dp)).combinedClickable(
                    onClickLabel = "Play from ${t.title}", onClick = { onTap(t) },
                    onLongClickLabel = "More for ${t.title}", onLongClick = { menuOpen.value = true },
                )
            } else Modifier
            Row(Modifier.fillMaxWidth().then(tap).padding(vertical = 6.dp, horizontal = 4.dp).alpha(if (can) 1f else 0.38f), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp))) {
                    Artwork(t.artUrl, Modifier.fillMaxSize())
                    if (now) {
                        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.45f)))
                        PlayingBars(isPlaying, Color.White, Modifier.align(Alignment.Center).size(20.dp))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        t.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (now) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                    t.artist.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (song != null) {
                    val fav = hearts.isFavorite(song.id)
                    IconButton(onClick = { hearts.press(song.id) }, modifier = Modifier.size(44.dp)) {
                        Icon(
                            if (fav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = if (fav) "Remove ${t.title} from Favorites" else "Favorite ${t.title}",
                            tint = if (fav) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    IconButton(onClick = { onBoost(t, song) }, modifier = Modifier.size(44.dp)) {
                        Icon(Icons.Outlined.Bolt, contentDescription = "Boost ${t.title}")
                    }
                    SongMenuButton(song.forMenu(), menuOpen)
                }
            }
        }
    }
}
