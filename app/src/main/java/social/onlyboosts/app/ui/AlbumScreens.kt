package social.onlyboosts.app.ui

import social.onlyboosts.app.radio.StationItem
import android.app.Application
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.ImeAction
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import social.onlyboosts.app.data.AlbumRef
import social.onlyboosts.app.data.Albums
import social.onlyboosts.app.data.DiscoverAlbum
import social.onlyboosts.app.data.ForYouRepository
import social.onlyboosts.app.data.MusicSearch
import social.onlyboosts.app.data.PlaylistRepository
import social.onlyboosts.app.data.TopAlbums
import social.onlyboosts.app.boost.OkHttpGet
import social.onlyboosts.app.dontrecommend.ListsCache
import social.onlyboosts.app.data.Pin
import social.onlyboosts.app.data.Pins
import social.onlyboosts.app.data.FeedReader
import social.onlyboosts.app.data.Song
import social.onlyboosts.app.favorites.FavoritesRepository
import social.onlyboosts.app.radio.PlaylistQueue

/** An album's songs as its screen knows them. */
sealed interface AlbumSongsState {
    data object Loading : AlbumSongsState
    data class Ready(val songs: List<Song>) : AlbumSongsState
    data object Failed : AlbumSongsState
    /** The site excludes it (excludes.json): it is not played here. */
    data object Excluded : AlbumSongsState
}

/**
 * Discover Albums as shown: the albums recommended for the member, then the top albums of the past 365 days, each
 * album once. [next] is the chart's next page; null once the chart is read to its end.
 */
data class DiscoverState(
    /** Albums the member's favorite songs come from (Reed, 2026-12-20), above Albums For You. */
    val fromFavorites: List<DiscoverAlbum> = emptyList(),
    val forYou: List<DiscoverAlbum> = emptyList(),
    val top: List<DiscoverAlbum> = emptyList(),
    val next: Int? = 0,
    val loading: Boolean = false,
    val failed: Boolean = false,
)

/** Discover's search box: albums by name, from OnlyBoosts. */
sealed interface AlbumSearchState {
    data object Idle : AlbumSearchState
    data object Loading : AlbumSearchState
    data class Ready(val query: String, val albums: List<DiscoverAlbum>, val pi: PiSearch = PiSearch.NotAsked) : AlbumSearchState
    data object Failed : AlbumSearchState
}

/** Podcast Index's albums for the same search, asked only when the listener taps for them (OB-web's ask). */
sealed interface PiSearch {
    data object NotAsked : PiSearch
    data object Loading : PiSearch
    data object Failed : PiSearch
    data class Ready(val albums: List<DiscoverAlbum>) : PiSearch
}

/**
 * Albums' songs for their screens (PLAN.md Albums), each read from the album's own feed, never OnlyBoosts; and
 * Discover Albums, whose chart pages are read only as the listener scrolls to them.
 */
class AlbumsViewModel(app: Application) : AndroidViewModel(app) {
    private val _songs = MutableStateFlow<Map<String, AlbumSongsState>>(emptyMap())
    val songs: StateFlow<Map<String, AlbumSongsState>> = _songs

    // Each album's artist page, by album guid, once its feed is read; null when the feed names none.
    private val _artists = MutableStateFlow<Map<String, Artists.Artist?>>(emptyMap())
    val artists: StateFlow<Map<String, Artists.Artist?>> = _artists
    private val lookingForArtist = mutableSetOf<String>()

    /**
     * The artist's page for the link on an album's screen (Reed, 2026-12-27), from the publisher its feed names. The
     * feed is read from the address the phone already has: the feed reader keeps it a day, so an album just read from
     * its feed costs nothing more, and a favorite album's feed comes from the artist's host. OnlyBoosts is never asked
     * just for a link; with no address the artist stays plain text. A feed that couldn't be read is tried again the
     * next time the album opens.
     */
    fun findArtist(ref: AlbumRef, songs: List<Song>) {
        if (ref.guid in _artists.value || !lookingForArtist.add(ref.guid)) return
        val url = ref.feedUrl ?: songs.firstNotNullOfOrNull { it.feedUrl }
        if (url == null) { lookingForArtist.remove(ref.guid); return }
        viewModelScope.launch {
            try {
                val feed = withContext(Dispatchers.IO) {
                    try { FeedReader(getApplication()).read(url) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                }
                if (feed != null) {
                    val artist = ArtistLinks.of(feed.publisherGuid, feed.publisherTitle, ref.artist ?: songs.firstOrNull()?.artist)
                    _artists.update { it + (ref.guid to artist) }
                }
            } finally {
                lookingForArtist.remove(ref.guid)
            }
        }
    }

    companion object {
        private const val SEARCH_PAUSE_MS = 500L
    }

    private val _discover = MutableStateFlow(DiscoverState())
    val discover: StateFlow<DiscoverState> = _discover
    private var forYouRaw = emptyList<DiscoverAlbum>()
    private val topRaw = mutableListOf<DiscoverAlbum>()
    private var hidden: (DiscoverAlbum) -> Boolean = { false }
    private var discoverStarted = false
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query
    private val _search = MutableStateFlow<AlbumSearchState>(AlbumSearchState.Idle)
    val search: StateFlow<AlbumSearchState> = _search
    private var searching: Job? = null

    /**
     * Opens Discover: the recommended albums as the phone last kept them (the For You request brings them once a
     * day), then the chart's first page. The site's exclusions and the member's Don't Recommend albums and artists are
     * left out of both. Opened again, it keeps the pages already read and only takes up a newer recommended list.
     */
    fun openDiscover() {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val dontRecommend = withContext(Dispatchers.IO) { ForYouRepository.excludeOf(ListsCache.load(ctx).dontRecommend) }
            val excluded = PlaylistRepository(ctx).freshExcludes().shows
            hidden = TopAlbums.hiddenBy(excluded, dontRecommend.feeds, dontRecommend.publishers)
            forYouRaw = withContext(Dispatchers.IO) { ForYouRepository.savedAlbums(ctx) }
            publish()
            if (!discoverStarted) { discoverStarted = true; loadMore() }
        }
    }

    /** The chart's next 50, once the listener reaches the end of what is shown. */
    fun loadMore() {
        val st = _discover.value
        val offset = st.next ?: return
        if (st.loading) return
        _discover.update { it.copy(loading = true, failed = false) }
        viewModelScope.launch {
            val page = TopAlbums(getApplication<Application>()).page(offset)
            if (page != null) {
                topRaw += page.albums
                _discover.update { it.copy(next = page.next?.takeIf { n -> n > offset }) }
            }
            _discover.update { it.copy(loading = false, failed = page == null) }
            publish()
        }
    }

    private var fromFavoritesRaw: List<DiscoverAlbum> = emptyList()

    /** The albums the favorite songs come from, as the favorites last loaded them. */
    fun setFavoriteSongAlbums(albums: List<FavoritesRepository.SongAlbum>) {
        fromFavoritesRaw = albums.map { DiscoverAlbum(it.guid, it.title, it.artist, it.artUrl, it.feedUrl, favoriteSongs = it.favorites) }
        publish()
    }

    /** Each album once, in the first section it belongs to; what the member asked not to see, nowhere. */
    private fun publish() {
        val first = fromFavoritesRaw.filter { !hidden(it) }.distinctBy { it.guid }
        val firstGuids = first.mapTo(HashSet()) { it.guid }
        val (mine, rest) = TopAlbums.merge(forYouRaw, topRaw) { hidden(it) || it.guid in firstGuids }
        _discover.update { it.copy(fromFavorites = first, forYou = mine, top = rest) }
    }

    fun setQuery(text: String) {
        _query.value = text
        val q = MusicSearch.normalize(text)
        searching?.cancel()
        if (q.length < MusicSearch.MIN_CHARS) { _search.value = AlbumSearchState.Idle; return }
        searching = viewModelScope.launch { delay(SEARCH_PAUSE_MS); runSearch(q) }
    }

    fun submitSearch() {
        val q = MusicSearch.normalize(_query.value)
        if (q.length < MusicSearch.MIN_CHARS) return
        searching?.cancel()
        searching = viewModelScope.launch { runSearch(q) }
    }

    private suspend fun runSearch(q: String) {
        if ((_search.value as? AlbumSearchState.Ready)?.query != q) _search.value = AlbumSearchState.Loading
        val got = try { MusicSearch.albums(OkHttpGet, q) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        if (MusicSearch.normalize(_query.value) != q) return
        // The same search sent again keeps what Podcast Index already found for it.
        val pi = (_search.value as? AlbumSearchState.Ready)?.takeIf { it.query == q }?.pi?.takeIf { it is PiSearch.Ready } ?: PiSearch.NotAsked
        _search.value = got?.let { list -> AlbumSearchState.Ready(q, list.map { DiscoverAlbum(it.guid, it.title, it.artist, it.artUrl, it.feedUrl) }, pi) } ?: AlbumSearchState.Failed
    }

    /**
     * Podcast Index's albums for the search shown (Reed, 2026-12-20: offered when OnlyBoosts has none, "search Podcast
     * Index"), less those OnlyBoosts already listed. One request, on the listener's tap; a failure can be tried again.
     */
    fun searchPodcastIndex() {
        val ready = _search.value as? AlbumSearchState.Ready ?: return
        if (ready.pi == PiSearch.Loading) return
        _search.value = ready.copy(pi = PiSearch.Loading)
        viewModelScope.launch {
            val got = try { MusicSearch.more(OkHttpGet, ready.query, ready.albums.map { it.guid }) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            val now = _search.value as? AlbumSearchState.Ready ?: return@launch
            if (now.query != ready.query) return@launch
            _search.value = now.copy(
                pi = if (got == null || !got.ok) PiSearch.Failed
                else PiSearch.Ready(got.albums.map { DiscoverAlbum(it.guid, it.title, it.artist, it.artUrl, it.feedUrl) }),
            )
        }
    }

    /** Reads the album's songs: [favorite] when it is a favorite whose songs the phone has, otherwise its feed. */
    fun open(ref: AlbumRef, favorite: List<Song>?) {
        val now = _songs.value[ref.guid]
        if (now == AlbumSongsState.Loading) return
        if (now !is AlbumSongsState.Ready) _songs.update { it + (ref.guid to AlbumSongsState.Loading) }
        viewModelScope.launch {
            val got = Albums.songs(getApplication(), ref, favorite)
            if (withContext(Dispatchers.IO) { Albums.excluded(getApplication(), ref.guid) }) {
                _songs.update { it + (ref.guid to AlbumSongsState.Excluded) }
                return@launch
            }
            _songs.update { m ->
                // A read that failed keeps what was shown before.
                m + (ref.guid to (got?.let { AlbumSongsState.Ready(it) } ?: (now as? AlbumSongsState.Ready) ?: AlbumSongsState.Failed))
            }
        }
    }
}

/** Where the listener is inside the Albums tab: an album carries what its screen needs to open. */
internal object AlbumRoutes {
    const val DISCOVER = "discover"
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
    /** False in the Library, whose own heading and buttons stand over it. */
    showTitle: Boolean = true,
    /** An album's artist, opened from its name. */
    onOpenArtist: ((Artists.Artist) -> Unit)? = null,
) {
    val favorites by accountVm.favorites.collectAsStateWithLifecycle()
    val snap = (favorites as? FavoritesState.Loaded)?.snapshot
    val pins by Pins.pins.collectAsStateWithLifecycle()
    val pinned = remember(pins) { pins.filter { it.kind == Pins.ALBUM }.mapTo(HashSet()) { it.guid } }
    val open: (AlbumRef) -> Unit = { ref -> onNavigate(stack + AlbumRoutes.album(ref)) }
    val top = stack.lastOrNull()
    val ref = top?.let(AlbumRoutes::refOf)
    // Kept here, outside Discover, so Back from an album returns to the same place in a long list. Opening Discover
    // from the tab's front page starts it at the top again.
    var discoverVisit by rememberSaveable { mutableIntStateOf(0) }
    val discoverList = rememberSaveable(discoverVisit, saver = LazyListState.Saver) { LazyListState() }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (top == AlbumRoutes.DISCOVER) {
            DiscoverAlbums(vm, accountVm, discoverList, loggedIn = favorites !is FavoritesState.LoggedOut, onBack = { onNavigate(stack.dropLast(1)) }, onOpen = open)
        } else if (ref != null) {
            AlbumScreen(
                vm, accountVm, ref, favoriteSongs = favoriteAlbumSongs(snap, ref.guid), ui = ui,
                pinned = ref.guid in pinned, onPin = onPin, onBack = { onNavigate(stack.dropLast(1)) },
                onPlay = onPlay, onToggle = onToggle, onBoost = onBoost, onOpenArtist = onOpenArtist,
            )
        } else {
            FavoriteAlbums(
                snap?.albums.orEmpty(), snap, accountVm,
                loading = favorites is FavoritesState.Loading, loggedOut = favorites is FavoritesState.LoggedOut,
                pinned = pinned, onPin = onPin, onOpen = open, onAccount = onAccount,
                // Opened afresh: at the top, with the search box empty.
                onDiscover = { discoverVisit++; vm.setQuery(""); onNavigate(stack + AlbumRoutes.DISCOVER) },
                showTitle = showTitle,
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
    onDiscover: () -> Unit,
    showTitle: Boolean,
) {
    LazyColumn(contentPadding = PaddingValues(20.dp, if (showTitle) 20.dp else 8.dp, 20.dp, 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "title") {
            if (showTitle) {
                Text("Albums", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
            }
            // Discover Albums at the top, where Browse Playlists is on the Playlists tab (Reed: "discover" over "browse").
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onDiscover).padding(vertical = 10.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Explore, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Discover Albums", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Albums picked for you, then the top albums of the past year",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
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
                station = StationItem.album(ref),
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
    /** The artist's page, opened from their name (Reed, 2026-12-27); null leaves the name as plain text. */
    onOpenArtist: ((Artists.Artist) -> Unit)? = null,
) {
    val all by vm.songs.collectAsStateWithLifecycle()
    val state = all[ref.guid] ?: AlbumSongsState.Loading
    LaunchedEffect(ref.guid, favoriteSongs?.size) { vm.open(ref, favoriteSongs) }
    val songs = (state as? AlbumSongsState.Ready)?.songs
    val artists by vm.artists.collectAsStateWithLifecycle()
    LaunchedEffect(ref.guid, songs != null) { if (onOpenArtist != null && songs != null) vm.findArtist(ref, songs) }
    val artistPage = artists[ref.guid]?.takeIf { onOpenArtist != null }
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
                    (ref.artist?.takeIf { it.isNotBlank() } ?: songs?.firstOrNull()?.artist?.takeIf { it.isNotBlank() } ?: artistPage?.title)?.let { name ->
                        Spacer(Modifier.height(2.dp))
                        // The artist's name opens their page, as in Song Info, when the album's feed names it.
                        if (artistPage != null && onOpenArtist != null) {
                            PageLink(name, MaterialTheme.typography.bodyMedium, "Open the artist") { onOpenArtist(artistPage) }
                        } else {
                            Text(name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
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
                AddToStationButton(StationItem.album(ref))
            }
            Spacer(Modifier.height(4.dp))
            Text(endLine(ui.playlist?.takeIf { current }?.repeat), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
        }
        when {
            state is AlbumSongsState.Excluded -> item(key = "excluded") {
                Text("OnlyBoosts no longer lists this album, so it can't be played here.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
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
                val menuOpen = remember { mutableStateOf(false) }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .combinedClickable(
                            onClickLabel = "Play from ${song.title}", onClick = { onPlay(ref, ids, false, e.position) },
                            onLongClickLabel = "More for ${song.title}", onLongClick = { menuOpen.value = true },
                        )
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
                    SongMenuButton(song.forMenu(), menuOpen)
                }
            }
        }
    }
}

/**
 * Discover Albums (Reed, 2026-12-20, PLAN.md Albums): a search box for albums by name, then the albums recommended for
 * the member from what they and others favorite and boost, then the top albums of the past 365 days, 50 more at a
 * time as the listener scrolls, as far as the chart goes. No singles anywhere here (Reed: "the album discovery should
 * not include singles"). A tap opens the album.
 */
@Composable
private fun DiscoverAlbums(
    vm: AlbumsViewModel,
    accountVm: AccountViewModel,
    listState: LazyListState,
    loggedIn: Boolean,
    onBack: () -> Unit,
    onOpen: (AlbumRef) -> Unit,
) {
    val st by vm.discover.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val search by vm.search.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.openDiscover() }
    val favorites by accountVm.favorites.collectAsStateWithLifecycle()
    val songAlbums = (favorites as? FavoritesState.Loaded)?.snapshot?.songAlbums
    LaunchedEffect(songAlbums) { vm.setFavoriteSongAlbums(songAlbums.orEmpty()) }
    val searchingNow = MusicSearch.normalize(query).length >= MusicSearch.MIN_CHARS
    val heading: @Composable (String) -> Unit = {
        Text(it, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
    }
    val note: @Composable (String) -> Unit = {
        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
    }
    LazyColumn(state = listState, contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "top") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                Spacer(Modifier.width(4.dp))
                Text("Discover Albums", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = query, onValueChange = vm::setQuery,
                placeholder = { Text("Search albums") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true, shape = RoundedCornerShape(28.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.submitSearch() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        val row: LazyListScope.(String, List<DiscoverAlbum>) -> Unit = { prefix, list ->
            items(list, key = { prefix + it.guid }) { a ->
                val count = when (a.favoriteSongs) { 0 -> null; 1 -> "1 favorite song"; else -> "${a.favoriteSongs} favorite songs" }
                PlaylistRow(
                    title = a.title, subtitle = listOfNotNull(a.artist.takeIf { it.isNotBlank() }, count).joinToString(" \u00b7 ").ifEmpty { null },
                    art = a.artUrl, dimmed = false,
                    onClick = { onOpen(a.ref()) }, heart = albumHeart(accountVm, a.guid),
                    station = StationItem.album(a.ref()),
                )
            }
        }
        if (searchingNow) {
            when (val s = search) {
                AlbumSearchState.Idle, AlbumSearchState.Loading -> item(key = "searching") {
                    Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
                AlbumSearchState.Failed -> item(key = "searchFailed") {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Couldn't search just now.", modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = vm::submitSearch) { Text("Try Again") }
                    }
                }
                is AlbumSearchState.Ready -> {
                    item(key = "searchHeading") { heading("Albums Matching \u201c${s.query}\u201d") }
                    if (s.albums.isEmpty()) item(key = "searchNone") { note("No albums on OnlyBoosts match that. Podcast Index may have it.") }
                    row("q", s.albums)
                    when (val pi = s.pi) {
                        PiSearch.NotAsked -> item(key = "piAsk") {
                            OutlinedButton(onClick = vm::searchPodcastIndex, modifier = Modifier.padding(top = 12.dp)) {
                                Text(if (s.albums.isEmpty()) "Search Podcast Index" else "More Albums From Podcast Index")
                            }
                        }
                        PiSearch.Loading -> item(key = "piLoading") {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
                        }
                        PiSearch.Failed -> item(key = "piFailed") {
                            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Podcast Index didn't answer.", modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                TextButton(onClick = vm::searchPodcastIndex) { Text("Try Again") }
                            }
                        }
                        is PiSearch.Ready -> {
                            item(key = "piHeading") { heading("From Podcast Index") }
                            if (pi.albums.isEmpty()) item(key = "piNone") { note("Podcast Index has no other albums for \u201c${s.query}\u201d.") }
                            row("pi", pi.albums)
                        }
                    }
                }
            }
            return@LazyColumn
        }
        if (st.fromFavorites.isNotEmpty()) {
            item(key = "fromFavoritesHeading") { heading("Albums From Your Favorite Songs") }
            row("f", st.fromFavorites)
        }
        if (st.forYou.isNotEmpty()) {
            item(key = "forYouHeading") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f, fill = false)) { heading("Albums For You") }
                    AboutRecommendationsButton(Modifier.padding(top = 12.dp))
                }
            }
            row("y", st.forYou)
        } else if (!loggedIn) {
            item(key = "forYouNote") { note("Log in, and albums picked from what you favorite and boost are shown first.") }
        }
        item(key = "topHeading") { heading("Top Albums Of The Past Year") }
        row("c", st.top)
        item(key = "foot") {
            when {
                st.loading -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
                st.failed -> Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Couldn't read more albums. Check your connection.", modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = vm::loadMore) { Text("Try Again") }
                }
                // Reaching the end of what is shown reads the chart's next 50.
                st.next != null -> LaunchedEffect(st.next) { vm.loadMore() }
                else -> note("That's every album on the chart for the past year.")
            }
        }
    }
}
