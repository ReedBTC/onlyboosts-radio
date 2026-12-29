package social.onlyboosts.app.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import social.onlyboosts.app.data.AlbumRef
import social.onlyboosts.app.data.Albums
import social.onlyboosts.app.data.ChartRepository
import social.onlyboosts.app.data.DiscoverAlbum
import social.onlyboosts.app.data.DiscoverRails
import social.onlyboosts.app.data.ForYouRepository
import social.onlyboosts.app.data.Pins
import social.onlyboosts.app.data.Playlist
import social.onlyboosts.app.data.PlaylistRepository
import social.onlyboosts.app.data.Song
import social.onlyboosts.app.data.TopAlbums
import social.onlyboosts.app.radio.RadioSettings
import social.onlyboosts.app.radio.StationItem
import social.onlyboosts.app.radio.StationSource

/*
 * The Discover tab (PLAN.md, Library and Discover; approved by Reed, 2026-12-23, ordered 2026-12-24): rails of square
 * cards and nothing else, as the website's home page. Charts, Discover Playlists, Recommended Songs, Albums and
 * Artists, Top Songs From Your Nostr Follows, and New and Noteworthy Music (shown once OB-web's address answers).
 */

/** What a chart ranks. */
internal enum class ChartKind(val plural: String) { SONG("Songs"), ALBUM("Albums"), ARTIST("Artists") }

/**
 * A chart's period. Each is a rolling window (the API's `range`), so the labels say "Past Week", never "Weekly Chart":
 * the website's weekly board runs Monday to Sunday and can have another number one (OB-web, 2026-12-23).
 */
/** Each period's card color (Reed, 2026-12-24: the charts get their own cards), so a period's three cards go together. */
internal enum class ChartPeriod(val start: RadioSettings.Start, val color: CardColor) {
    WEEK(RadioSettings.Start.WEEK, CardColor.BLUE), MONTH(RadioSettings.Start.MONTH, CardColor.PURPLE), YEAR(RadioSettings.Start.YEAR, CardColor.ORANGE);
    val range: String get() = start.range!!
    val label: String get() = start.label
}

internal data class ChartId(val kind: ChartKind, val period: ChartPeriod) {
    /** "Top Songs", under it "Past Week". */
    val title: String get() = "Top ${kind.plural}"
}

/** The Charts rail, in Reed's order (2026-12-24): song, album and artist, for the week, then the month, then the year. */
internal val DISCOVER_CHARTS = ChartPeriod.entries.flatMap { p -> ChartKind.entries.map { ChartId(it, p) } }

internal object DiscoverRoutes {
    private const val CHART = "chart:"
    /** The whole of Top Songs From Your Nostr Follows, and of New and Noteworthy Music (Reed, 2026-12-24). */
    const val FOLLOWS = "follows"
    const val NEW_MUSIC = "new-music"
    const val MOST_FAVORITED = "most-favorited"
    /** Search, opened from the bar at the top (Reed, 2026-12-24: moved here from Home). */
    const val SEARCH = "search"
    fun chart(c: ChartId) = "$CHART${c.kind.name}:${c.period.name}"
    fun chartOf(route: String): ChartId? {
        val parts = route.takeIf { it.startsWith(CHART) }?.removePrefix(CHART)?.split(':') ?: return null
        if (parts.size != 2) return null
        val kind = ChartKind.entries.firstOrNull { it.name == parts[0] } ?: return null
        val period = ChartPeriod.entries.firstOrNull { it.name == parts[1] } ?: return null
        return ChartId(kind, period)
    }
}

/** How many songs a song chart lists and plays. */
private const val CHART_SONGS = 100

/**
 * The charts' rows. Each read is the address the site's own rails use, kept six hours on the phone, so a card's
 * number one and the chart it opens are one answer (OB-web, 2026-12-23).
 */
internal object DiscoverCharts {
    suspend fun songs(context: Context, period: ChartPeriod): List<Song>? {
        val r = ChartRepository(context, period.range).chart() as? ChartRepository.Result.Ok ?: return null
        val keep = DiscoverSongLists.keep(context)
        return r.songs.filter(keep).take(CHART_SONGS)
    }

    /** The album chart, a page of fifty, less the albums the site excludes. */
    suspend fun albums(context: Context, period: ChartPeriod, offset: Int): TopAlbums.Page? {
        val page = TopAlbums(context, period.range).page(offset) ?: return null
        val excluded = PlaylistRepository(context.applicationContext).excludes().shows
        return page.copy(albums = page.albums.filter { it.guid !in excluded })
    }

    /** A chart's number one, for its card: its picture in the card's middle, its name under the card. */
    suspend fun numberOne(context: Context, c: ChartId): NumberOne? = when (c.kind) {
        ChartKind.SONG -> songs(context, c.period)?.firstOrNull()?.let { NumberOne(it.artUrl, it.title, it.artist) }
        ChartKind.ARTIST -> Artists.top(context, 0, c.period.range)?.artists?.firstOrNull()?.let { NumberOne(it.art, it.title ?: "Unknown artist", null) }
        ChartKind.ALBUM -> albums(context, c.period, 0)?.albums?.firstOrNull()?.let { NumberOne(it.artUrl, it.title, it.artist.ifBlank { null }) }
    }
}

internal data class NumberOne(val art: String?, val name: String, val by: String?)

/**
 * A chart's own card (Reed, 2026-12-24: the number one's picture alone made a period's three cards look alike, "it's
 * all because of that song"): the period's color, OnlyBoosts and the chart's name on it, and the number one's picture
 * small in its middle. Under it, the number one by name; the chart's name until that is known.
 */
@Composable
private fun ChartCard(c: ChartId, one: NumberOne?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val white = Color.White
    Column(Modifier.width(CARD).clip(shape).clickable(onClickLabel = "Open ${c.title}, ${c.period.label}", onClick = onClick)) {
        Column(Modifier.size(CARD).clip(shape).background(Brush.linearGradient(listOf(c.period.color.light, c.period.color.dark))).padding(12.dp)) {
            Text("OnlyBoosts", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = white.copy(alpha = 0.85f), maxLines = 1)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val inset = if (c.kind == ChartKind.ARTIST) CircleShape else RoundedCornerShape(8.dp)
                Box(Modifier.size(56.dp).shadow(6.dp, inset).clip(inset).background(white.copy(alpha = 0.2f))) {
                    one?.art?.let { Artwork(it, Modifier.fillMaxSize()) }
                }
            }
            Text(c.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = white, maxLines = 1)
            Text(c.period.label, style = MaterialTheme.typography.labelMedium, color = white.copy(alpha = 0.85f), maxLines = 1)
        }
        Spacer(Modifier.height(8.dp))
        CardCaption(one?.let { "No. 1: ${it.name}" } ?: "${c.title}, ${c.period.label}", one?.by, highlight = false)
    }
}

/** The Discover tab: its front page of rails, or what was opened from it, each with Back to the page before. */
@Composable
internal fun DiscoverTab(
    playlistsVm: PlaylistsViewModel,
    albumsVm: AlbumsViewModel,
    accountVm: AccountViewModel,
    ui: PlayerUi,
    stack: List<String>,
    onNavigate: (List<String>) -> Unit,
    onPlayList: (String, List<Song>, Song) -> Unit,
    onShuffleList: (String, List<Song>) -> Unit,
    onBoost: (Song) -> Unit,
    onAccount: () -> Unit,
    /** A rail's heading: its page in the Library (Discover Songs, Albums or Artists). */
    onLibrary: (LibraryView) -> Unit,
    /** A playlist opened from Discover: its screen, with Back to Discover. */
    playlistScreen: @Composable (route: String, onBack: () -> Unit) -> Unit,
    albumScreen: @Composable (AlbumRef, onBack: () -> Unit) -> Unit,
    /** A single tapped in New and Noteworthy: its one song, played as its album plays. */
    onPlaySingle: (AlbumRef, List<String>) -> Unit,
    /** Where the front page was scrolled to, kept while other pages and tabs are shown. */
    scroll: DiscoverScroll,
    /** Search, with Back to the page it was opened from. */
    searchScreen: @Composable (onBack: () -> Unit) -> Unit,
) {
    val top = stack.lastOrNull()
    val back = { onNavigate(stack.dropLast(1)) }
    val push: (String) -> Unit = { onNavigate(stack + it) }
    val singles = rememberSinglePlay(onPlaySingle) { push(AlbumRoutes.album(it)) }
    when {
        top == null -> DiscoverFront(playlistsVm, albumsVm, accountVm, ui, push, onPlayList, onAccount, onLibrary, singles, scroll)
        top == DiscoverRoutes.SEARCH -> searchScreen(back)
        top == DiscoverRoutes.FOLLOWS -> FollowsPage(accountVm, ui, back, onPlayList, onShuffleList, onBoost)
        top == DiscoverRoutes.NEW_MUSIC -> NewMusicPage(accountVm, ui, back, singles)
        top == DiscoverRoutes.MOST_FAVORITED -> MostFavoritedPage(accountVm, ui, back, onPlayList, onShuffleList, onBoost)
        PlaylistRoutes.guidOf(top) != null -> playlistScreen(top, back)
        AlbumRoutes.refOf(top) != null -> albumScreen(AlbumRoutes.refOf(top)!!, back)
        ArtistRoutes.artistOf(top) != null ->
            ArtistScreen(accountVm, ArtistRoutes.artistOf(top)!!, onBack = back, onOpenAlbum = { push(AlbumRoutes.album(it)) })
        DiscoverRoutes.chartOf(top) != null -> {
            val c = DiscoverRoutes.chartOf(top)!!
            when (c.kind) {
                ChartKind.SONG -> SongChart(accountVm, ui, c, back, onPlayList, onShuffleList, onBoost)
                ChartKind.ARTIST -> ArtistChart(accountVm, c, back) { push(ArtistRoutes.artist(it)) }
                ChartKind.ALBUM -> AlbumChart(accountVm, c, back) { push(AlbumRoutes.album(it)) }
            }
        }
        else -> LaunchedEffect(top) { back() }
    }
}

/** The front page: one rail after another, each a row of square cards that scrolls sideways. */
@Composable
private fun DiscoverFront(
    playlistsVm: PlaylistsViewModel,
    albumsVm: AlbumsViewModel,
    accountVm: AccountViewModel,
    ui: PlayerUi,
    open: (String) -> Unit,
    onPlayList: (String, List<Song>, Song) -> Unit,
    onAccount: () -> Unit,
    onLibrary: (LibraryView) -> Unit,
    singles: SinglePlay,
    scroll: DiscoverScroll,
) {
    val context = LocalContext.current
    val favorites by accountVm.favorites.collectAsStateWithLifecycle()
    val loggedIn = favorites !is FavoritesState.LoggedOut
    val forYou by produceState(scroll.forYou.takeIf { loggedIn }, loggedIn) {
        val keep = DiscoverSongLists.keep(context)
        value = if (!loggedIn) emptyList() else
            ForYouRepository.savedSongs(context).filter { it.because?.kind != Song.Because.POPULAR && keep(it) }
        scroll.forYou = value
    }
    val numberOnes by produceState(emptyMap<ChartId, NumberOne?>()) {
        value = coroutineScope { DISCOVER_CHARTS.map { c -> async { c to DiscoverCharts.numberOne(context, c) } }.awaitAll().toMap() }
    }
    val directory by playlistsVm.directory.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { playlistsVm.loadDirectory() }
    val playlists = (directory as? DirectoryState.Ready)?.let { d -> d.playlists.filterNot { it.guid in d.noMusic } }
    // Loading, then its albums; null once read means it couldn't be, and the rail stays away.
    var newMusicRead by remember { mutableStateOf(scroll.newMusic != null) }
    val newMusic by produceState(scroll.newMusic) { value = DiscoverRails.newMusic(context); newMusicRead = true; scroll.newMusic = value }
    var mostFavoritedRead by remember { mutableStateOf(scroll.mostFavorited != null) }
    val mostFavorited by produceState(scroll.mostFavorited) {
        val keep = DiscoverSongLists.keep(context)
        value = DiscoverRails.mostFavorited(context)?.filter(keep); mostFavoritedRead = true; scroll.mostFavorited = value
    }
    // Recommended Albums: Discover Albums' first two sections (albums of your favorite songs, then Albums For You).
    val albumsSt by albumsVm.discover.collectAsStateWithLifecycle()
    LaunchedEffect(loggedIn) { if (loggedIn) albumsVm.openDiscover() }
    val snap = (favorites as? FavoritesState.Loaded)?.snapshot
    LaunchedEffect(snap?.songAlbums) { albumsVm.setFavoriteSongAlbums(snap?.songAlbums.orEmpty()) }
    // Recommended Artists: Discover Artists' first section, the artists behind the favorite albums and songs.
    val behind = snap?.favoriteArtists.orEmpty()
    val artistNames by produceState(emptyMap<String, Artists.Artist>(), behind.map { it.guid }) {
        value = Artists.named(context, behind.map { it.guid })
    }
    val account by accountVm.account.collectAsStateWithLifecycle()
    var followsAttempt by remember { mutableIntStateOf(0) }
    var followsTried by remember { mutableStateOf(false) }
    val followsSongs by produceState(scroll.follows.takeIf { scroll.followsOf == account?.pubkey }, account?.pubkey, followsAttempt) {
        // Another account's list, or Try Again: start from the spinner. Otherwise the last list shows while it's read.
        if (scroll.followsOf != account?.pubkey || followsAttempt > 0) { value = null; followsTried = false }
        val pk = account?.pubkey ?: return@produceState
        val keep = DiscoverSongLists.keep(context)
        value = DiscoverRails.followsSongs(context, pk)?.filter(keep)
        followsTried = true
        scroll.follows = value; scroll.followsOf = pk
    }

    // A rail shows the first 20; its heading opens the whole list (Reed, 2026-12-24).
    val songs = forYou?.take(RAIL_MAX)
    val albums = albumsSt.let { st -> (st.fromFavorites + st.forYou).distinctBy { it.guid } }.take(RAIL_MAX)
    val follows = followsSongs?.take(RAIL_MAX)
    val fresh = newMusic?.take(RAIL_MAX)
    val favorited = mostFavorited?.take(RAIL_MAX)
    val artists = behind.take(RAIL_MAX).map { b ->
        val n = artistNames[b.guid]
        Artists.Artist(b.guid, n?.title ?: b.title, n?.img) to b.favorites
    }
    val note: @Composable (String) -> Unit = {
        Text(it, modifier = Modifier.width(240.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    // Reed's order (2026-12-24): Charts, Discover Playlists, New and Noteworthy Music, then Most Favorited Songs (my
    // placement, his to move), Recommended Songs, Albums and Artists (each heading opens its page in the Library), then
    // Top Songs From Your Nostr Follows. New and Noteworthy, Most Favorited and the follows' heading open their list.
    LazyColumn(state = scroll.column, contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp)) {
        item(key = "title") {
            Text(
                "Discover", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }
        // The search bar, moved here from Home (Reed, 2026-12-24).
        item(key = "search") {
            Surface(
                onClick = { open(DiscoverRoutes.SEARCH) }, shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp).fillMaxWidth().height(52.dp),
            ) {
                Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(12.dp))
                    Text("Search songs, artists and albums", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        rail(scroll, "charts", "Charts") {
            items(DISCOVER_CHARTS, key = { "c" + it.kind.name + it.period.name }) { c ->
                ChartCard(c, numberOnes[c]) { open(DiscoverRoutes.chart(c)) }
            }
        }
        rail(scroll, "playlists", "Discover Playlists") {
            when {
                directory is DirectoryState.Failed -> item(key = "failed") {
                    Column(Modifier.width(240.dp)) {
                        Text("Couldn't read the playlists.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { playlistsVm.loadDirectory() }) { Text("Try Again") }
                    }
                }
                playlists == null -> item(key = "loading") { CardSpinner() }
                else -> items(playlists, key = { "p" + it.guid }) { p: Playlist ->
                    SquareCard(p.title, p.credit, p.artUrl) { open(PlaylistRoutes.playlist(p.guid)) }
                }
            }
        }
        // Shown while it loads and once it has music; a read that failed, or found none, leaves it out.
        if (!newMusicRead || !fresh.isNullOrEmpty()) {
            rail(scroll, "newMusic", "New and Noteworthy Music", onMore = { open(DiscoverRoutes.NEW_MUSIC) }.takeIf { !fresh.isNullOrEmpty() }) {
                if (fresh == null) item(key = "loading") { CardSpinner() }
                else items(fresh, key = { "n" + it.guid }) { a ->
                    SquareCard(a.title, a.artist, a.artUrl, highlight = playingAlbum(ui, a.guid), busy = singles.busy == a.guid) { singles.play(a) }
                }
            }
        }
        // Most Favorited Songs (Reed, 2026-12-24), after New and Noteworthy; shown while it loads and once it has songs.
        if (!mostFavoritedRead || !favorited.isNullOrEmpty()) {
            rail(scroll, "mostFavorited", MOST_FAVORITED_TITLE, onMore = { open(DiscoverRoutes.MOST_FAVORITED) }.takeIf { !favorited.isNullOrEmpty() }) {
                if (favorited == null) item(key = "loading") { CardSpinner() }
                else items(favorited, key = { "m" + it.id }) { s ->
                    SquareCard(s.title, s.artist, s.artUrl, highlight = ui.nowPlaying?.id == s.id) { onPlayList(MOST_FAVORITED_TITLE, favorited, s) }
                }
            }
        }
        rail(scroll, "songs", "Recommended Songs", onMore = { onLibrary(LibraryView.Songs) }, recommended = true) {
            when {
                // Logged out, one note says what logging in brings; the album and artist rails wait for it.
                !loggedIn -> item(key = "out") {
                    Column(Modifier.width(240.dp)) {
                        Text(
                            "Log in and the songs, albums and artists picked for you from your favorites are here.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = onAccount) { Text("Log In") }
                    }
                }
                songs == null -> item(key = "loading") { CardSpinner() }
                songs.isEmpty() -> item(key = "none") { note("Favorite a few songs and the songs picked for you appear here.") }
                else -> items(songs, key = { "s" + it.id }) { s ->
                    SquareCard(s.title, s.artist, s.artUrl, highlight = ui.nowPlaying?.id == s.id) { onPlayList("Recommended Songs", songs, s) }
                }
            }
        }
        if (loggedIn) {
            rail(scroll, "albums", "Recommended Albums", onMore = { onLibrary(LibraryView.Albums) }, recommended = true) {
                if (albums.isEmpty()) item(key = "none") { note("Favorite a few songs and the albums picked for you appear here.") }
                else items(albums, key = { "a" + it.guid }) { a ->
                    SquareCard(a.title, a.artist, a.artUrl) { open(AlbumRoutes.album(a.ref())) }
                }
            }
            rail(scroll, "artists", "Recommended Artists", onMore = { onLibrary(LibraryView.Artists) }, info = { AboutRecommendedArtistsButton() }) {
                if (artists.isEmpty()) item(key = "none") { note("Favorite some music and the artists behind it appear here.") }
                else items(artists, key = { "r" + it.first.guid }) { (a, n) ->
                    SquareCard(a.title ?: "Unknown artist", if (n == 1) "1 of your favorites" else "$n of your favorites", a.art, round = true) {
                        open(ArtistRoutes.artist(a))
                    }
                }
            }
        }
        val fromFollows = follows
        rail(scroll, "follows", "Top Songs From Your Nostr Follows", onMore = { open(DiscoverRoutes.FOLLOWS) }.takeIf { !fromFollows.isNullOrEmpty() }) {
            when {
                account == null -> item(key = "out") {
                    Column(Modifier.width(240.dp)) {
                        Text(
                            "Log in and the songs the people you follow on Nostr boost most are here.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = onAccount) { Text("Log In") }
                    }
                }
                fromFollows == null && followsTried -> item(key = "failed") {
                    Column(Modifier.width(240.dp)) {
                        Text("Couldn't read your Nostr follows.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { followsAttempt++ }) { Text("Try Again") }
                    }
                }
                fromFollows == null -> item(key = "loading") { CardSpinner() }
                fromFollows.isEmpty() -> item(key = "none") { note("Nobody you follow on Nostr has boosted a song yet.") }
                else -> items(fromFollows, key = { "f" + it.id }) { s ->
                    SquareCard(s.title, s.artist, s.artUrl, highlight = ui.nowPlaying?.id == s.id) {
                        onPlayList(FOLLOWS_TITLE, fromFollows, s)
                    }
                }
            }
        }
    }
}

private const val FOLLOWS_TITLE = "Top Songs From Your Nostr Follows"
private const val NEW_MUSIC_TITLE = "New and Noteworthy Music"
private const val MOST_FAVORITED_TITLE = "Most Favorited Songs"

/** Whether this album (a single among them) is what is playing now. */
private fun playingAlbum(ui: PlayerUi, guid: String) = ui.nowPlaying?.let { it.playlistKind == Pins.ALBUM && it.playlistGuid == guid } == true

/**
 * Where Discover's front page was scrolled to, down the page and along each rail, kept by the app's root so Back to
 * Discover, from another tab or a page opened from it, finds it where the listener left it (Reed, 2026-12-24: "back
 * should take you back to where you came from").
 */
internal class DiscoverScroll(val column: LazyListState) {
    private val rails = HashMap<String, LazyListState>()
    fun rail(key: String) = rails.getOrPut(key) { LazyListState() }
    // The last lists the rails that load showed, so on return a rail has its cards at once (a rail showing only its
    // spinner would lose its place along them).
    var forYou: List<Song>? = null
    var newMusic: List<DiscoverAlbum>? = null
    var follows: List<Song>? = null
    var followsOf: String? = null
    var mostFavorited: List<Song>? = null
}

/**
 * A New and Noteworthy album tapped: an album opens its page; a single plays its song (Reed, 2026-12-24: "a single
 * should open up the song directly"). The single's feed is read at the tap, never for the whole rail; while it is
 * read, its card shows it and other taps wait. A feed that can't be read, or holds more than one song, opens instead.
 */
internal class SinglePlay(val busy: String?, val play: (DiscoverAlbum) -> Unit)

@Composable
private fun rememberSinglePlay(onPlay: (AlbumRef, List<String>) -> Unit, onOpen: (AlbumRef) -> Unit): SinglePlay {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    return SinglePlay(busy) play@{ a ->
        val ref = a.ref()
        if (!a.single) { onOpen(ref); return@play }
        if (busy != null) return@play
        busy = a.guid
        scope.launch {
            val songs = try { Albums.songs(context, ref) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            busy = null
            val one = songs?.singleOrNull()
            if (one != null) onPlay(ref, listOf(one.id)) else onOpen(ref)
        }
    }
}

/**
 * One rail: its heading (a link, with an arrow, where [onMore] is given), then its cards in a row that scrolls sideways.
 * A [recommended] rail carries the ⓘ that says how recommendations are made; [info] is another ⓘ of its own.
 */
private fun LazyListScope.rail(
    scroll: DiscoverScroll, key: String, title: String, onMore: (() -> Unit)? = null, recommended: Boolean = false,
    info: (@Composable () -> Unit)? = null,
    cards: LazyListScope.() -> Unit,
) {
    val hasInfo = recommended || info != null
    item(key = "rail-$key") {
        Column(Modifier.padding(top = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.padding(start = 12.dp, end = if (hasInfo) 0.dp else 12.dp).clip(RoundedCornerShape(8.dp))
                        .then(if (onMore != null) Modifier.clickable(onClickLabel = "Open $title", onClick = onMore) else Modifier)
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    if (onMore != null) {
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }
                }
                // Its own tap, beside the heading's: the heading opens the list, the ⓘ says how it was made.
                if (recommended) AboutRecommendationsButton()
                info?.invoke()
            }
            LazyRow(state = scroll.rail(key), contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { cards() }
        }
    }
}

/** A square card: the picture, then its name and the line under it. An artist's picture is round, as elsewhere. */
@Composable
private fun SquareCard(
    title: String, subtitle: String?, art: String?, round: Boolean = false, highlight: Boolean = false, busy: Boolean = false,
    onClick: () -> Unit,
) {
    Column(Modifier.width(CARD).clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Open $title", onClick = onClick)) {
        Box(contentAlignment = Alignment.Center) {
            Artwork(art, Modifier.size(CARD).clip(if (round) CircleShape else RoundedCornerShape(12.dp)))
            if (busy) {
                Box(Modifier.size(CARD).clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp, color = Color.White)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        CardCaption(title, subtitle, highlight)
    }
}

/**
 * A card's name and the line under it. Every card keeps room for two lines of name and one under it, so a rail stays
 * one height as it scrolls (Reed, 2026-12-24: the rows below moved up and down with each longer name). The line under
 * sits right under the name; what room is left over falls below it.
 */
@Composable
private fun CardCaption(title: String, subtitle: String?, highlight: Boolean) {
    val name = MaterialTheme.typography.bodyLarge
    val under = MaterialTheme.typography.bodySmall
    val room = with(LocalDensity.current) { (name.lineHeight * 2).toDp() + under.lineHeight.toDp() }
    Column(Modifier.height(room)) {
        Text(
            title, style = name, maxLines = 2, overflow = TextOverflow.Ellipsis,
            color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        subtitle?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = under, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private val CARD = 148.dp

/** The most cards a rail shows; its heading opens the rest. */
private const val RAIL_MAX = 20

@Composable
private fun CardSpinner() = Box(Modifier.size(CARD), contentAlignment = Alignment.Center) {
    CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
}

/** A chart's heading: Back, its name, and the period under it. */
@Composable
private fun ChartHeader(c: ChartId, onBack: () -> Unit) = PageHeader(c.title, "The OnlyBoosts chart, ${c.period.label.lowercase()}", onBack)

/** A page's heading: Back, its name, and a line under it saying what it lists. */
@Composable
private fun PageHeader(title: String, line: String, onBack: () -> Unit) {
    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
    Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
    Text(line, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ChartFailed(what: String = "the chart", onRetry: () -> Unit) = Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Text("Couldn't read $what. Check your connection.", modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
    TextButton(onClick = onRetry) { Text("Try Again") }
}

/**
 * A song chart, as a playlist looks: Play, Shuffle and Add to Station, then the songs by rank. It plays as a list,
 * through once; added to a station, it is the station's chart source for that period.
 */
@Composable
private fun SongChart(
    accountVm: AccountViewModel,
    ui: PlayerUi,
    c: ChartId,
    onBack: () -> Unit,
    onPlayList: (String, List<Song>, Song) -> Unit,
    onShuffleList: (String, List<Song>) -> Unit,
    onBoost: (Song) -> Unit,
) {
    val context = LocalContext.current
    val name = "${c.title}, ${c.period.label}"
    val station = StationItem.Source(StationSource(StationSource.Kind.CHART, count = StationSource.DEFAULT_COUNT, range = c.period.range, title = name))
    SongListPage(
        accountVm, ui, name, header = { ChartHeader(c, onBack) }, station = station, empty = "No song is on this chart yet.", failed = "the chart",
        read = { DiscoverCharts.songs(context, c.period) }, readKey = c, onPlayList = onPlayList, onShuffleList = onShuffleList, onBoost = onBoost,
    )
}

/**
 * Top Songs From Your Nostr Follows in full (Reed, 2026-12-24: a page "so you're not stuck with only the rails"): the
 * rail's one read, every song it brought, to play or shuffle as a list. No Add to Station for now (Reed, the same day).
 */
@Composable
private fun FollowsPage(
    accountVm: AccountViewModel,
    ui: PlayerUi,
    onBack: () -> Unit,
    onPlayList: (String, List<Song>, Song) -> Unit,
    onShuffleList: (String, List<Song>) -> Unit,
    onBoost: (Song) -> Unit,
) {
    val context = LocalContext.current
    val account by accountVm.account.collectAsStateWithLifecycle()
    val pk = account?.pubkey
    SongListPage(
        accountVm, ui, FOLLOWS_TITLE,
        header = { PageHeader(FOLLOWS_TITLE, "What the people you follow on Nostr have boosted most", onBack) },
        station = null, empty = "Nobody you follow on Nostr has boosted a song yet.", failed = "your Nostr follows",
        read = { pk?.let { DiscoverRails.followsSongs(context, it)?.filter(DiscoverSongLists.keep(context)) } }, readKey = pk,
        onPlayList = onPlayList, onShuffleList = onShuffleList, onBoost = onBoost,
    )
}

/** Most Favorited Songs in full: the rail's one read, to play or shuffle as a list. */
@Composable
private fun MostFavoritedPage(
    accountVm: AccountViewModel,
    ui: PlayerUi,
    onBack: () -> Unit,
    onPlayList: (String, List<Song>, Song) -> Unit,
    onShuffleList: (String, List<Song>) -> Unit,
    onBoost: (Song) -> Unit,
) {
    val context = LocalContext.current
    SongListPage(
        accountVm, ui, MOST_FAVORITED_TITLE,
        header = { PageHeader(MOST_FAVORITED_TITLE, "The songs on the most boosters' favorites lists", onBack) },
        station = null, empty = "No song is on two favorites lists yet.", failed = MOST_FAVORITED_TITLE,
        read = { DiscoverRails.mostFavorited(context)?.filter(DiscoverSongLists.keep(context)) }, readKey = Unit,
        onPlayList = onPlayList, onShuffleList = onShuffleList, onBoost = onBoost,
    )
}

/**
 * A list of songs as a playlist looks: Play, Shuffle and, where it can be one, Add to Station; then the songs by rank.
 * It plays as a list, through once.
 */
@Composable
private fun SongListPage(
    accountVm: AccountViewModel,
    ui: PlayerUi,
    name: String,
    header: @Composable () -> Unit,
    station: StationItem?,
    empty: String,
    /** What a failed read couldn't read, for its line. */
    failed: String,
    read: suspend () -> List<Song>?,
    readKey: Any?,
    onPlayList: (String, List<Song>, Song) -> Unit,
    onShuffleList: (String, List<Song>) -> Unit,
    onBoost: (Song) -> Unit,
) {
    var attempt by rememberSaveable { mutableIntStateOf(0) }
    var readFailed by remember { mutableStateOf(false) }
    val songs by produceState<List<Song>?>(null, readKey, attempt) {
        value = null
        val got = read()
        readFailed = got == null
        value = got.orEmpty()
    }
    val hearts = songHearts(accountVm)
    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "top") {
            header()
            Spacer(Modifier.height(16.dp))
            val list = songs.orEmpty()
            Row(verticalAlignment = Alignment.CenterVertically) {
                val tight = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                Button(onClick = { list.firstOrNull()?.let { onPlayList(name, list, it) } }, enabled = list.isNotEmpty(), contentPadding = tight) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Play", maxLines = 1)
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { onShuffleList(name, list) }, enabled = list.isNotEmpty(), contentPadding = tight) {
                    Icon(Icons.Filled.Shuffle, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Shuffle", maxLines = 1)
                }
                Spacer(Modifier.weight(1f))
                station?.let { AddToStationButton(it) }
            }
            Spacer(Modifier.height(4.dp))
            Text("Plays through once and stops.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
        }
        val list = songs
        when {
            list == null -> item(key = "loading") { Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            readFailed -> item(key = "failed") { ChartFailed(failed) { attempt++ } }
            list.isEmpty() -> item(key = "none") {
                Text(empty, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> itemsIndexed(list, key = { _, s -> "s" + s.id }) { i, s ->
                SongRow(
                    title = s.title, artist = s.artist, art = s.artUrl,
                    now = ui.nowPlaying?.id == s.id, isPlaying = ui.isPlaying,
                    favorite = hearts.isFavorite(s.id), onHeart = { hearts.press(s.id) },
                    onClick = { onPlayList(name, list, s) }, onBoost = { onBoost(s) },
                    rank = s.rank ?: (i + 1),
                )
            }
        }
    }
}

/**
 * New and Noteworthy Music in full (Reed, 2026-12-24): every album and single the site lists, the rail's one read. An
 * album opens; a single plays its song.
 */
@Composable
private fun NewMusicPage(accountVm: AccountViewModel, ui: PlayerUi, onBack: () -> Unit, singles: SinglePlay) {
    val context = LocalContext.current
    var attempt by rememberSaveable { mutableIntStateOf(0) }
    var read by remember { mutableStateOf(false) }
    val albums by produceState<List<DiscoverAlbum>?>(null, attempt) { value = null; read = false; value = DiscoverRails.newMusic(context); read = true }
    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "top") {
            PageHeader(NEW_MUSIC_TITLE, "Music first boosted in the past 90 days, the most boosters first", onBack)
            Spacer(Modifier.height(12.dp))
        }
        val list = albums
        when {
            list == null && read -> item(key = "failed") { ChartFailed(NEW_MUSIC_TITLE) { attempt++ } }
            list == null -> item(key = "loading") { Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            list.isEmpty() -> item(key = "none") {
                Text("No music had its first boost in the past 90 days.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> items(list, key = { "n" + it.guid }) { a ->
                val ref = a.ref()
                PlaylistRow(
                    title = ref.title, subtitle = ref.artist, art = ref.artUrl, dimmed = false,
                    onClick = { singles.play(a) }, heart = albumHeart(accountVm, ref.guid), station = StationItem.album(ref),
                    trailing = {
                        when {
                            singles.busy == a.guid -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            playingAlbum(ui, a.guid) -> Icon(Icons.Filled.PlayArrow, contentDescription = "Playing", tint = MaterialTheme.colorScheme.primary)
                        }
                    },
                )
            }
        }
    }
}

/** An artist chart: the artists by rank, fifty more each time its end is reached, each opening their page. */
@Composable
private fun ArtistChart(accountVm: AccountViewModel, c: ChartId, onBack: () -> Unit, onOpen: (Artists.Artist) -> Unit) {
    val context = LocalContext.current
    val paged = rememberPaged { offset -> Artists.top(context, offset, c.period.range)?.let { it.artists to it.next } }
    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "top") { ChartHeader(c, onBack); Spacer(Modifier.height(12.dp)) }
        itemsIndexed(paged.rows, key = { _, a -> "a" + a.guid }) { i, a ->
            ArtistRow(a.title ?: "Unknown artist", albumsLine(a.albums), a.art, artistHeart(accountVm, a.guid), rank = a.rank ?: (i + 1)) { onOpen(a) }
        }
        item(key = "foot") { PagedFoot(paged, empty = "Nobody is on this chart yet.") }
    }
}

/** An album chart: the albums by rank, fifty more each time its end is reached, each opening its album. */
@Composable
private fun AlbumChart(accountVm: AccountViewModel, c: ChartId, onBack: () -> Unit, onOpen: (AlbumRef) -> Unit) {
    val context = LocalContext.current
    val paged = rememberPaged { offset -> DiscoverCharts.albums(context, c.period, offset)?.let { it.albums to it.next } }
    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "top") { ChartHeader(c, onBack); Spacer(Modifier.height(12.dp)) }
        itemsIndexed(paged.rows, key = { _, a -> "al" + a.guid }) { i, a: DiscoverAlbum ->
            val ref = a.ref()
            Row(verticalAlignment = Alignment.CenterVertically) {
                RankNumber(i + 1)
                Box(Modifier.weight(1f)) {
                    PlaylistRow(
                        title = ref.title, subtitle = ref.artist, art = ref.artUrl, dimmed = false,
                        onClick = { onOpen(ref) }, heart = albumHeart(accountVm, ref.guid), station = StationItem.album(ref),
                    )
                }
            }
        }
        item(key = "foot") { PagedFoot(paged, empty = "No album is on this chart yet.") }
    }
}

/** A list read a page at a time: what is shown, where the next page starts, and whether the last read failed. */
private class Paged<T>(val rows: List<T>, val loading: Boolean, val failed: Boolean, val done: Boolean, val more: () -> Unit)

@Composable
private fun <T : Any> rememberPaged(read: suspend (Int) -> Pair<List<T>, Int?>?): Paged<T> {
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf(emptyList<T>()) }
    var next by remember { mutableStateOf<Int?>(0) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val more: () -> Unit = more@{
        val at = next ?: return@more
        if (loading) return@more
        loading = true; failed = false
        scope.launch {
            val got = read(at)
            loading = false
            if (got == null) { failed = true; return@launch }
            rows = (rows + got.first).distinct()
            next = got.second?.takeIf { it > at }
        }
    }
    LaunchedEffect(Unit) { if (rows.isEmpty()) more() }
    return Paged(rows, loading, failed, done = next == null, more = more)
}

@Composable
private fun <T> PagedFoot(p: Paged<T>, empty: String) {
    when {
        p.loading -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
        p.failed -> ChartFailed(onRetry = p.more)
        !p.done -> LaunchedEffect(p.rows.size) { p.more() }
        p.rows.isEmpty() -> Text(empty, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
