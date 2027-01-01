package social.onlyboosts.app.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.RadioButton
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke

import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.filled.DownloadDone
import social.onlyboosts.app.downloads.Downloads
import social.onlyboosts.app.boost.AutoBoostStore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import social.onlyboosts.app.playback.PlayHistory
import social.onlyboosts.app.playback.Played
import androidx.compose.material.icons.outlined.Snooze
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.filled.Block
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import kotlin.math.roundToInt
import kotlinx.coroutines.withContext
import androidx.compose.runtime.produceState
import social.onlyboosts.app.data.PlaylistRepository
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import coil3.toBitmap
import coil3.request.SuccessResult
import coil3.SingletonImageLoader
import social.onlyboosts.app.data.ArtCache
import social.onlyboosts.app.data.AlbumRef
import social.onlyboosts.app.data.Pins
import social.onlyboosts.app.favorites.FavoritesRepository
import social.onlyboosts.app.radio.PickReason
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Leaderboard
import androidx.palette.graphics.Palette
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.animateColorAsState
import androidx.compose.material3.TextButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.outlined.RestoreFromTrash
import social.onlyboosts.app.radio.Stations
import androidx.compose.material.icons.filled.Favorite
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.platform.LocalConfiguration
import android.content.res.Configuration
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.filled.RemoveCircle
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Radio
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import social.onlyboosts.app.radio.RadioSettings
import social.onlyboosts.app.radio.Station
import social.onlyboosts.app.radio.StationItem
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Home
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import coil3.compose.AsyncImage
import social.onlyboosts.app.R
import social.onlyboosts.app.playback.PlayQueue
import social.onlyboosts.app.radio.PlaylistQueue
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle

// Home, Stations, Discover, Library, Account (Reed, 2026-12-23): Playlists and Albums moved into the Library, which
// leaves room for Discover. Favorites left the bar on 2026-12-20: Home's Favorites row opens it.
private enum class Tab(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Filled.Home),
    Stations("Stations", Icons.Outlined.Radio),
    Discover("Discover", Icons.Outlined.Explore),
    Library("Library", Icons.Outlined.LibraryMusic),
    // Account (Reed, 2026-12-21): who is logged in, or Log In, the listener's lists and every setting. The tab
    // shows the listener's picture once logged in (see TabBar).
    Account("Account", Icons.Outlined.AccountCircle),
}

@OptIn(UnstableApi::class)
@Composable
fun AppRoot(
    vm: PlayerViewModel = viewModel(), accountVm: AccountViewModel = viewModel(), boostVm: BoostViewModel = viewModel(),
    infoVm: SongInfoViewModel = viewModel(),
    searchVm: SearchViewModel = viewModel(),
    playlistsVm: PlaylistsViewModel = viewModel(),
    albumsVm: AlbumsViewModel = viewModel(),
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var libraryView by rememberSaveable { mutableStateOf(LibraryView.Playlists) }
    // The Library's Songs: empty on its front page, or Discover Songs opened from it.
    var songsStack by rememberSaveable { mutableStateOf(emptyList<String>()) }
    // The Library's Artists: Discover Artists, an artist, or an album opened from an artist.
    var artistsStack by rememberSaveable { mutableStateOf(emptyList<String>()) }
    // The Discover tab: a chart, a playlist, an album or an artist opened from it.
    var discoverStack by rememberSaveable { mutableStateOf(emptyList<String>()) }
    // An album or an artist opened from Song Info (Reed, 2026-12-25), and what was opened from it, newest last. It
    // shows over the tab that was under the player ([infoTab]), and Back walks back through it to that tab as it was
    // left. A jump to another tab (Log In, say) keeps it, so Back from there returns to it; the tab bar drops it.
    var infoStack by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var infoTab by rememberSaveable { mutableStateOf<Tab?>(null) }
    var nowPlayingOpen by rememberSaveable { mutableStateOf(false) }
    // Your Favorites opened from the Account tab: Back goes back there.
    var favoritesFromAccount by rememberSaveable { mutableStateOf(false) }
    // Where the listener is inside the Playlists tab, newest last; empty is its front page.
    var playlistStack by rememberSaveable { mutableStateOf(emptyList<String>()) }
    // Where the listener is inside the Albums tab, newest last; empty is its front page.
    var albumStack by rememberSaveable { mutableStateOf(emptyList<String>()) }
    // A pin opened from Home (its key): it shows on the Home tab, and back returns to Home.
    var homePin by rememberSaveable { mutableStateOf<String?>(null) }
    // The Favorites screen, opened from Home (it left the bottom bar, Reed 2026-12-20); back returns to Home.
    var favoritesOpen by rememberSaveable { mutableStateOf(false) }
    /** The station whose editor is open, over Home or Stations, if one is. */
    var editingStation by rememberSaveable { mutableStateOf<String?>(null) }
    /** Asking a new station's name. */
    var namingStation by rememberSaveable { mutableStateOf(false) }
    // New Station from Home's Pinned Stations starts pinned there (Reed, 2026-12-22).
    var namingFromHome by rememberSaveable { mutableStateOf(false) }
    // Add to Station, opened from a menu anywhere, and New Station From This, which it leads to.
    var addingToStation by remember { mutableStateOf<StationItem?>(null) }
    var namingFrom by remember { mutableStateOf<StationItem?>(null) }
    /** The Don't Recommend list, open over a station's editor. */
    var showingDontRecommend by rememberSaveable { mutableStateOf(false) }
    // Back goes where the listener came from, not one level up (Reed, 2026-12-24). A jump to another tab (a Log In
    // button, say) remembers the tab it left, and Back from the new tab's front page returns there, not Home.
    var cameFrom by rememberSaveable { mutableStateOf<String?>(null) }
    fun goTo(t: Tab) { if (t != tab) { cameFrom = tab.name; tab = t } }
    // A Library page opened from a Discover heading: which kind (null if none), and the Library as it was before, so
    // Back from that page returns to Discover and leaves the Library as the listener had it.
    var fromDiscover by rememberSaveable { mutableStateOf<String?>(null) }
    var libraryBeforeView by rememberSaveable { mutableStateOf(LibraryView.Playlists.name) }
    var libraryBeforeStack by rememberSaveable { mutableStateOf(emptyList<String>()) }
    fun stackOf(v: LibraryView) = when (v) {
        LibraryView.Playlists -> playlistStack
        LibraryView.Albums -> albumStack
        LibraryView.Songs -> songsStack
        LibraryView.Artists -> artistsStack
    }
    fun setStack(v: LibraryView, next: List<String>) {
        when (v) {
            LibraryView.Playlists -> playlistStack = next
            LibraryView.Albums -> albumStack = next
            LibraryView.Songs -> songsStack = next
            LibraryView.Artists -> artistsStack = next
        }
    }
    // Every move inside a Library kind, by its own Back arrow or the system's: leaving the page Discover opened goes
    // back to Discover.
    fun libraryMove(v: LibraryView, next: List<String>) {
        if (next.isEmpty() && fromDiscover == v.name) {
            setStack(v, libraryBeforeStack)
            libraryView = LibraryView.entries.firstOrNull { it.name == libraryBeforeView } ?: LibraryView.Playlists
            fromDiscover = null
            tab = Tab.Discover
        } else {
            setStack(v, next)
        }
    }
    // An album or an artist over the current tab, after what was opened over it before (Song Info's links, and an
    // album's link to its artist, Reed 2026-12-27). Back walks back through them to the tab as it was left.
    fun openOver(route: String) {
        infoStack = if (infoTab == tab) infoStack + route else listOf(route)
        infoTab = tab
    }
    // Song Info's album or artist: over the tab under the player.
    fun openFromInfo(route: String) {
        infoVm.close()
        nowPlayingOpen = false
        openOver(route)
    }
    // An album's link to its artist: Back, when the album was opened from that artist's page; otherwise their page,
    // over the tab.
    fun albumArtist(under: List<String>, back: () -> Unit): (Artists.Artist) -> Unit = { a ->
        if (ArtistRoutes.artistUnderTop(under) == a.guid) back() else openOver(ArtistRoutes.artist(a))
    }
    // Where Discover's front page was scrolled to, kept while other pages and tabs show.
    // The page's own place survives a turn of the phone, as a list's does.
    val discoverColumn = rememberLazyListState()
    val discoverScroll = remember(discoverColumn) { DiscoverScroll(discoverColumn) }
    val stations by vm.stations.collectAsStateWithLifecycle()
    val deletedStations by Stations.deleted.collectAsStateWithLifecycle()
    // A card's play. A station with nothing in it yet opens its editor instead, where a source is added. While a
    // playlist, an album, the favorites or another station plays, it switches to this one.
    val playStation = { id: String ->
        if (stations.find { it.id == id }?.sources?.isEmpty() == true) {
            editingStation = id
        } else {
            if (!ui.stationOn(id)) vm.playRadio(id)
            nowPlayingOpen = true
        }
    }
    // A station that couldn't start: the player closes, so the reason, on Home or Stations, can be read.
    LaunchedEffect(ui.message) { if (ui.message != null && (tab == Tab.Home || tab == Tab.Stations)) nowPlayingOpen = false }
    val pins by Pins.pins.collectAsStateWithLifecycle()
    // The Library's own searches, cleared when a Discover heading opens their page fresh.
    val songSearch: SongSearchViewModel = viewModel()
    val artistSearch: ArtistSearchViewModel = viewModel()
    // An album opened from an artist or a chart: the same screen as the Library's Albums, with Back to where it was opened.
    // [under] is the stack the album is on top of, so its artist link knows the artist page it was opened from.
    @Composable
    fun LibraryAlbumScreen(ref: AlbumRef, back: () -> Unit, under: List<String>) {
        val favState by accountVm.favorites.collectAsStateWithLifecycle()
        AlbumScreen(
            albumsVm, accountVm, ref,
            favoriteSongs = favoriteAlbumSongs((favState as? FavoritesState.Loaded)?.snapshot, ref.guid),
            ui = ui, pinned = pins.any { it.kind == Pins.ALBUM && it.guid == ref.guid },
            onPin = playlistsVm::setPinned, onBack = back,
            onPlay = { r, ids, shuffle, position -> vm.playAlbum(r.guid, r.title, ids, shuffle, position) },
            onToggle = vm::togglePlay, onBoost = boostVm::open,
            onOpenArtist = albumArtist(under, back),
        )
    }
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Pins.load(appContext) } }
    // The member's favorites arrived: pinned albums take their current names, pictures and songs.
    val favoritesForPins by accountVm.favorites.collectAsStateWithLifecycle()
    val albumPins = pins.count { it.kind == Pins.ALBUM }
    LaunchedEffect(favoritesForPins, albumPins) {
        val snap = (favoritesForPins as? FavoritesState.Loaded)?.snapshot ?: return@LaunchedEffect
        if (albumPins == 0) return@LaunchedEffect
        val byId = snap.playable.associateBy { it.id }
        val fresh = snap.albums.mapNotNull { row ->
            snap.albumSongs[row.key]?.mapNotNull { byId[it] }?.takeIf { it.isNotEmpty() }?.let { albumPin(row, it) }
        }
        withContext(Dispatchers.IO) { Pins.refreshAlbums(appContext, fresh) }
    }
    // Unpinned while its screen was open: back to Home, and no stale screen if it is pinned again later.
    LaunchedEffect(pins, homePin) { if (homePin != null && pins.none { it.key == homePin }) homePin = null }

    FavoriteCards(accountVm)
    // The first time the app opens, a listener who is not logged in is asked once (Reed, 2026-12-20). Not Now leaves
    // everything that needs no login working, and the question never comes back; Log In is always on the Account tab.
    var loginPrompt by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (accountVm.takeLoginPrompt()) loginPrompt = true }
    if (loginPrompt) {
        AlertDialog(
            onDismissRequest = { loginPrompt = false },
            title = { Text("Log In With Nostr") },
            text = {
                Text(
                    "Log in to bring your favorite songs and playlists with you, get recommendations and boost under your own name. " +
                        "You can listen without logging in.",
                )
            },
            confirmButton = { TextButton(onClick = { loginPrompt = false; nowPlayingOpen = false; goTo(Tab.Account) }) { Text("Log In") } },
            dismissButton = { TextButton(onClick = { loginPrompt = false }) { Text("Not Now") } },
        )
    }
    // New In This Release, once after an update (Reed, 2026-12-29). Never over the login question, which is a fresh
    // install's; a fresh install skips the notes anyway.
    var whatsNew by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (withContext(Dispatchers.IO) { AutoBoostStore.load(appContext); WhatsNew.take(appContext) }) whatsNew = true }
    if (whatsNew && !loginPrompt) {
        val autoNow by AutoBoostStore.settings.collectAsStateWithLifecycle()
        WhatsNewDialog(
            autoBoostOn = autoNow.enabled,
            onSetUpAutoBoost = { whatsNew = false; WhatsNew.seen(appContext); nowPlayingOpen = false; AutoBoostStore.setupOpen.value = true },
            onDismiss = { whatsNew = false; WhatsNew.seen(appContext) },
        )
    }
    LaunchedEffect(accountVm, vm) { accountVm.onListsChanged = { skip -> vm.listsChanged(skip) } }
    // The tabs sit under the small player; the full player covers them (Reed, 2026-12-22; from 2026-12-15 to then
    // they stayed under it). Everything above the tabs lives in the clipped box.
    val openAddToStation: (StationItem) -> Unit = { addingToStation = it }
    // A song row's ⋮ (Reed, 2027-01-01): Song Info opens over the list, or over the player for Recently Played.
    val songMenuScope = rememberCoroutineScope()
    val songMenu = remember(accountVm, infoVm, vm) {
        SongMenuActions(accountVm, songInfo = { np -> infoVm.open(np) }, playingId = { vm.ui.value.nowPlaying?.id }, scope = songMenuScope)
    }
    CompositionLocalProvider(LocalAddToStation provides openAddToStation, LocalSongMenu provides songMenu) {
    Box(Modifier.fillMaxSize()) {
    val boostStatus = rememberBoostStatus(boostVm)
    Column(Modifier.fillMaxSize()) {
      Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
        Scaffold(
            // The tab bar below takes the system navigation bar's inset; this part only needs the top.
            contentWindowInsets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            bottomBar = {
                Column {
                    // Over the tabs, the boost still going (or ended, not yet looked at) after its window was closed.
                    boostStatus?.let {
                        Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                            BoostStatusPill(it, boostVm::showActive)
                        }
                    }
                    ui.nowPlaying?.let { np ->
                        MiniPlayer(np, ui, onOpen = { nowPlayingOpen = true }, onToggle = vm::togglePlay, onSkip = vm::skip, onClose = vm::close)
                    }
                }
            },
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                when (tab) {
                    // Play Radio opens the full player straight away (Reed, 2026-12-12).
                    Tab.Home -> if (favoritesOpen) {
                        FavoritesScreen(
                            accountVm,
                            // The favorites play as a list, with the player's shuffle, repeat and queue panel (Reed, 2026-12-20).
                            // Your Favorite Songs, shuffled: only the songs favorited one by one (Reed, 2026-12-21).
                            onPlay = { vm.playFavoriteSongs(shuffle = true); nowPlayingOpen = true },
                            onGoToAccount = { favoritesOpen = false; goTo(Tab.Account) },
                            playingId = ui.nowPlaying?.id,
                            isPlaying = ui.isPlaying,
                            onPlaySong = { id -> vm.playFavoriteSongsFrom(id) },
                            onPlayAlbum = { guid, title, ids, start -> vm.playAlbum(guid, title, ids, shuffle = false, startSongId = start) },
                            pinnedAlbums = remember(pins) { pins.filter { it.kind == Pins.ALBUM }.mapTo(HashSet()) { it.guid } },
                            onPin = playlistsVm::setPinned,
                            onBack = { favoritesOpen = false; if (favoritesFromAccount) { favoritesFromAccount = false; goTo(Tab.Account) } },
                        )
                    } else if (pins.firstOrNull { it.key == homePin }?.kind == Pins.ALBUM) {
                        val pin = pins.first { it.key == homePin }
                        val favState by accountVm.favorites.collectAsStateWithLifecycle()
                        AlbumScreen(
                            albumsVm, accountVm, pin.albumRef(),
                            favoriteSongs = favoriteAlbumSongs((favState as? FavoritesState.Loaded)?.snapshot, pin.guid),
                            ui = ui, pinned = true, onPin = playlistsVm::setPinned,
                            onBack = { homePin = null },
                            onPlay = { ref, ids, shuffle, position -> vm.playAlbum(ref.guid, ref.title, ids, shuffle, position) },
                            onToggle = vm::togglePlay, onBoost = boostVm::open,
                            onOpenArtist = { a -> openOver(ArtistRoutes.artist(a)) },
                        )
                    } else if (pins.firstOrNull { it.key == homePin }?.kind == Pins.PLAYLIST) {
                        val pin = pins.first { it.key == homePin }
                        val directory by playlistsVm.directory.collectAsStateWithLifecycle()
                        // The same copy of the directory the playlist's own read uses: asked for only when it is old.
                        LaunchedEffect(Unit) { playlistsVm.loadDirectory() }
                        PlaylistScreen(
                            playlistsVm, pin.guid,
                            listed = (directory as? DirectoryState.Ready)?.playlists?.firstOrNull { it.guid == pin.guid },
                            directoryKnown = directory is DirectoryState.Ready,
                            fallback = FavoritesRepository.Row(pin.guid, pin.title, pin.subtitle, pin.artUrl),
                            ui = ui,
                            heart = playlistHeart(accountVm, pin.guid, inPi = (directory as? DirectoryState.Ready)?.playlists?.firstOrNull { it.guid == pin.guid }?.inPi == true),
                            songHearts = songHearts(accountVm),
                            pinned = true, onPin = playlistsVm::setPinned,
                            onBack = { homePin = null }, onPlay = vm::playPlaylist, onToggle = vm::togglePlay,
                            onBoost = boostVm::open,
                        )
                    } else {
                        val favState by accountVm.favorites.collectAsStateWithLifecycle()
                        val acct by accountVm.account.collectAsStateWithLifecycle()
                        LaunchedEffect(acct) { vm.loadSavedFavorites() }
                        HomeScreen(
                            ui, stations.filter { it.pinned },
                            onPlay = playStation,
                            onTune = { id -> editingStation = id },
                            onNewStation = { namingFromHome = true; namingStation = true },
                            onPin = { st -> vm.updateStation(st.copy(pinned = !st.pinned)) },
                            onDelete = vm::deleteStation,
                            onGoToStations = { goTo(Tab.Stations) },
                            onReorder = { ids -> Stations.reorderPinned(appContext, ids) },
                        ) {
                            val directory by playlistsVm.directory.collectAsStateWithLifecycle()
                            // The phone's copy only, so a pin OnlyBoosts no longer lists can say so. Home asks no one.
                            LaunchedEffect(pins.isNotEmpty()) { if (pins.isNotEmpty()) playlistsVm.loadCachedDirectory() }
                            val listed = remember(directory) { (directory as? DirectoryState.Ready)?.playlists?.mapTo(HashSet()) { it.guid } }
                            // The phone's copy of the site's exclusion list, for album pins. Read from the phone only.
                            val excludedShows by produceState(emptySet<String>(), pins, directory) {
                                value = withContext(Dispatchers.IO) { PlaylistRepository(appContext).excludes().shows }
                            }
                            // A pinned playlist that turned out to hold no music is not shown (music only).
                            val noMusic = (directory as? DirectoryState.Ready)?.noMusic.orEmpty()
                            val savedSplit by vm.savedSplit.collectAsStateWithLifecycle()
                            val favSnap = (favState as? FavoritesState.Loaded)?.snapshot
                            FavoritesHomeSection(
                                ui,
                                songs = if (acct == null) 0 else favSnap?.songs?.size ?: savedSplit.first,
                                albums = if (acct == null) 0 else favSnap?.albums?.size ?: savedSplit.second,
                                loggedIn = acct != null,
                                onOpenSongs = { favoritesOpen = true },
                                onOpenAlbums = { fromDiscover = null; albumStack = emptyList(); libraryView = LibraryView.Albums; tab = Tab.Library },
                                onPlaySongs = vm::playFavoriteSongs,
                                onPlayAlbums = vm::playFavoriteAlbums,
                                onToggle = vm::togglePlay,
                            )
                            PinnedSection(
                                if (noMusic.isEmpty()) pins else pins.filterNot { it.kind == Pins.PLAYLIST && it.guid in noMusic }, ui,
                                status = { pin ->
                                    PinStatus(
                                        // An album plays from the phone's copy of its songs, favorite or not,
                                        // unless the site excludes it.
                                        unavailable = if (pin.kind == Pins.ALBUM) "No longer on OnlyBoosts".takeIf { pin.guid in excludedShows }
                                        else "No longer on OnlyBoosts".takeIf { listed != null && pin.guid !in listed },
                                    )
                                },
                                onOpen = { pin -> homePin = pin.key },
                                onPlay = { pin, shuffle ->
                                    if (pin.kind == Pins.ALBUM) vm.playAlbum(pin.guid, pin.title, pin.songIds, shuffle)
                                    else vm.playPlaylist(pin.guid, pin.title, shuffle)
                                },
                                onToggle = vm::togglePlay,
                                onUnpin = { pin -> playlistsVm.setPinned(pin, false) },
                                onReorder = { keys -> Pins.reorder(appContext, keys) },
                                onGoToPlaylists = { fromDiscover = null; playlistStack = emptyList(); libraryView = LibraryView.Playlists; tab = Tab.Library },
                                onGoToAlbums = { fromDiscover = null; albumStack = emptyList(); libraryView = LibraryView.Albums; tab = Tab.Library },
                            )
                        }
                    }
                    Tab.Stations -> StationsScreen(
                        ui, stations,
                        onPlay = playStation,
                        onTune = { id -> editingStation = id },
                        onNewStation = { namingFromHome = false; namingStation = true },
                        onPin = { st -> vm.updateStation(st.copy(pinned = !st.pinned)) },
                        onDelete = vm::deleteStation,
                        onLogIn = { goTo(Tab.Account) },
                        deleted = deletedStations,
                        onRestore = vm::restoreStation,
                    )
                    Tab.Discover -> DiscoverTab(
                        playlistsVm, albumsVm, accountVm, ui,
                        stack = discoverStack, onNavigate = { discoverStack = it },
                        onPlayList = vm::playSongList, onShuffleList = vm::shuffleSongList,
                        onBoost = { boostVm.open(it.toNowPlaying()) },
                        onAccount = { goTo(Tab.Account) },
                        onLibrary = { view ->
                            // The Library's Discover page for that kind. Back from it comes back here, and the Library
                            // is left as it was (Reed, 2026-12-24: "it should take me back to the Discover tab where I
                            // came from").
                            fromDiscover = view.name.takeIf { view != LibraryView.Playlists }
                            libraryBeforeView = libraryView.name
                            libraryBeforeStack = stackOf(view)
                            when (view) {
                                LibraryView.Songs -> { songSearch.setQuery(""); songsStack = listOf(DISCOVER_SONGS) }
                                LibraryView.Albums -> albumStack = listOf(AlbumRoutes.DISCOVER)
                                LibraryView.Artists -> { artistSearch.setQuery(""); artistsStack = listOf(ArtistRoutes.DISCOVER) }
                                LibraryView.Playlists -> playlistStack = emptyList()
                            }
                            libraryView = view
                            tab = Tab.Library
                        },
                        playlistScreen = { route, back ->
                            PlaylistsTab(
                                playlistsVm, accountVm, ui,
                                stack = listOf(route), onNavigate = { if (it.isEmpty()) back() else discoverStack = discoverStack.dropLast(1) + it },
                                onPlay = vm::playPlaylist, onToggle = vm::togglePlay,
                                onAccount = { goTo(Tab.Account) },
                                onBoost = boostVm::open,
                                showTitle = false,
                            )
                        },
                        albumScreen = { ref, back -> LibraryAlbumScreen(ref, back, discoverStack) },
                        onPlaySingle = { ref, ids -> vm.playAlbum(ref.guid, ref.title, ids, shuffle = false, startSongId = ids.first()) },
                        scroll = discoverScroll,
                        // Search, moved here from Home (Reed, 2026-12-24). Back from the Account tab returns to it.
                        searchScreen = { back ->
                            SearchScreen(
                                searchVm, accountVm, playingId = ui.nowPlaying?.id, isPlaying = ui.isPlaying,
                                onPlaySong = vm::playSongNow,
                                onPlayAlbum = { guid, title, ids, start -> vm.playAlbum(guid, title, ids, shuffle = false, startSongId = start) },
                                onBoost = { song -> boostVm.open(song.toNowPlaying()) },
                                onAccount = { goTo(Tab.Account) },
                                onClose = back,
                            )
                        },
                    )
                    // The Library: its heading and the four kinds over the kind chosen. A playlist or an album opened
                    // from it takes the whole screen, with its own Back.
                    Tab.Library -> Column(Modifier.fillMaxSize()) {
                        val inside = (libraryView == LibraryView.Playlists && playlistStack.isNotEmpty()) ||
                            (libraryView == LibraryView.Albums && albumStack.isNotEmpty()) ||
                            (libraryView == LibraryView.Songs && songsStack.isNotEmpty()) ||
                            (libraryView == LibraryView.Artists && artistsStack.isNotEmpty())
                        if (!inside) LibraryHeader(libraryView) { libraryView = it }
                        Box(Modifier.weight(1f)) {
                            when (libraryView) {
                                LibraryView.Playlists -> PlaylistsTab(
                                    playlistsVm, accountVm, ui,
                                    stack = playlistStack, onNavigate = { libraryMove(LibraryView.Playlists, it) },
                                    onPlay = vm::playPlaylist, onToggle = vm::togglePlay,
                                    onAccount = { goTo(Tab.Account) },
                                    onBoost = boostVm::open,
                                    showTitle = false,
                                )
                                LibraryView.Albums -> AlbumsTab(
                                    albumsVm, accountVm, ui,
                                    stack = albumStack, onNavigate = { libraryMove(LibraryView.Albums, it) },
                                    onPlay = { ref, ids, shuffle, position -> vm.playAlbum(ref.guid, ref.title, ids, shuffle, position) },
                                    onToggle = vm::togglePlay,
                                    onPin = playlistsVm::setPinned,
                                    onAccount = { goTo(Tab.Account) },
                                    onBoost = boostVm::open,
                                    showTitle = false,
                                    onOpenArtist = { a -> openOver(ArtistRoutes.artist(a)) },
                                )
                                LibraryView.Artists -> LibraryArtists(
                                    accountVm,
                                    stack = artistsStack, onNavigate = { libraryMove(LibraryView.Artists, it) },
                                    albumScreen = { ref, back -> LibraryAlbumScreen(ref, back, artistsStack) },
                                    onAccount = { goTo(Tab.Account) },
                                )
                                // Discover Songs, then the songs favorited one by one (Reed, 2026-12-23).
                                LibraryView.Songs -> LibrarySongs(
                                    accountVm, ui,
                                    stack = songsStack, onNavigate = { libraryMove(LibraryView.Songs, it) },
                                    onPlayFavorite = { id -> vm.playFavoriteSongsFrom(id) },
                                    onPlayList = vm::playSongList,
                                    onBoost = { song -> boostVm.open(song.toNowPlaying()) },
                                    onAccount = { goTo(Tab.Account) },
                                )
                            }
                        }
                    }
                    Tab.Account -> {
                        val w by boostVm.wallet.collectAsStateWithLifecycle()
                        val balance by boostVm.walletBalance.collectAsStateWithLifecycle()
                        AccountScreen(
                            accountVm, w, balance,
                            onWallet = { boostVm.walletSheet.value = true },
                            onRefreshWallet = boostVm::refreshWallet,
                            // Your Favorites is Home's screen; Back from it comes here.
                            onFavorites = { favoritesFromAccount = true; favoritesOpen = true; homePin = null; tab = Tab.Home },
                        )
                    }
                }
                // Song Info's album or artist, over the tab, which stays as it was underneath. Its Back is composed
                // with it, so it comes before the tab's own; the open player's Back still comes first.
                infoStack.lastOrNull()?.takeIf { infoTab == tab }?.let { top ->
                    val back = { infoStack = infoStack.dropLast(1) }
                    // A station's editor, opened over it from Add to Station, takes Back first.
                    BackHandler(enabled = !nowPlayingOpen && editingStation == null, onBack = back)
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        val ref = AlbumRoutes.refOf(top)
                        val artist = ArtistRoutes.artistOf(top)
                        when {
                            ref != null -> LibraryAlbumScreen(ref, back, infoStack)
                            artist != null -> ArtistScreen(accountVm, artist, onBack = back, onOpenAlbum = { infoStack = infoStack + AlbumRoutes.album(it) })
                            else -> LaunchedEffect(top) { back() }
                        }
                    }
                }
            }
        }

        if (namingStation) {
            // It offers a color no other station has, so a new card stands apart.
            StationNameDialog(
                "New Station", "", CardColor.next(stations.map { it.color }), "Create", onDismiss = { namingStation = false },
            ) { name, color ->
                namingStation = false
                // Its editor opens over the tab where Done will show it: Home for one made from Pinned Stations,
                // which starts pinned (Reed, 2026-12-22); otherwise the Stations tab (Reed, 2026-12-21).
                if (!namingFromHome) tab = Tab.Stations
                editingStation = vm.newStation(name, color, pinned = namingFromHome)
            }
        }
        // A station's editor opens over the tab its card is on (Home or Stations), and Back returns there.
        if (editingStation != null) {
            val acct by accountVm.account.collectAsStateWithLifecycle()
            stations.firstOrNull { it.id == editingStation }?.let { editing ->
                val lists by accountVm.lists.collectAsStateWithLifecycle()
                StationEditorScreen(
                    vm, editing, loggedIn = acct != null,
                    dontRecommend = lists,
                    onDontRecommend = { showingDontRecommend = true },
                    onRetryDontRecommend = accountVm::retryLists,
                    onBack = { editingStation = null },
                )
            }
            // The Don't Recommend list, opened from a station's Left Out section; Back returns to the station.
            if (showingDontRecommend) {
                BackHandler { showingDontRecommend = false }
                // A Surface, so its text takes the theme's colors outside the Scaffold.
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.statusBarsPadding()) {
                        PrivateListScreen(accountVm, social.onlyboosts.app.dontrecommend.PrivateListWriter.DONT_RECOMMEND, onBack = { showingDontRecommend = false })
                    }
                }
            }
        }
      }
      TabBar(
          tab,
          loggedIn = accountVm.account.collectAsStateWithLifecycle().value != null,
          picture = accountVm.profile.collectAsStateWithLifecycle().value?.picture,
          onSelect = { t ->
              if (t == Tab.Home && tab == Tab.Home) { homePin = null; favoritesOpen = false }
              favoritesFromAccount = false
              // A tab chosen from the bar starts a new path: Back from it goes Home, as before.
              cameFrom = null; fromDiscover = null; infoStack = emptyList(); infoTab = null
              // The tab's own button, pressed while on it, goes back to its front page.
              if (t == Tab.Library && tab == Tab.Library) {
                  if (libraryView == LibraryView.Playlists) playlistStack = emptyList()
                  if (libraryView == LibraryView.Albums) albumStack = emptyList()
                  if (libraryView == LibraryView.Songs) songsStack = emptyList()
                  if (libraryView == LibraryView.Artists) artistsStack = emptyList()
              }
              if (t == Tab.Discover && tab == Tab.Discover) discoverStack = emptyList()
              tab = t; nowPlayingOpen = false; editingStation = null; showingDontRecommend = false
          },
      )
    }
    // Over everything, the tabs included: open, the player is the whole screen, as other music apps' are (Reed,
    // 2026-12-22). The down arrow, a swipe down or Back closes it; closed, its small bar sits above the tabs.
    // Qualified: the bare name would pick a scope's own version.
    androidx.compose.animation.AnimatedVisibility(
        visible = nowPlayingOpen && ui.nowPlaying != null,
        enter = slideInVertically { it },
        exit = slideOutVertically { it },
    ) {
        ui.nowPlaying?.let { np ->
            val played by vm.history.collectAsStateWithLifecycle()
            val downloaded by Downloads.done.collectAsStateWithLifecycle()
            val autoPending by accountVm.pending.collectAsStateWithLifecycle()
            val autoFavorites by accountVm.favorites.collectAsStateWithLifecycle()
            autoPending; autoFavorites // read so Only My Favorites follows a heart as it is tapped
            NowPlayingScreen(
                np, ui,
                downloaded = np.id in downloaded,
                favorite = favoriteState(accountVm, np.id),
                autoFavorite = accountVm.favoriteForAutoBoost(np.id),
                boostStatus = boostStatus,
                onOpenBoost = boostVm::showActive,
                actions = {
                    SongActions(
                        accountVm, np, favoriteState(accountVm, np.id), listKind = ui.playlist?.kind,
                        removed = stations.firstOrNull { it.id == ui.stationId }?.removed?.any { it.id == np.id } == true,
                        onRemove = {
                            val out = stations.firstOrNull { it.id == ui.stationId }?.removed?.any { it.id == np.id } == true
                            vm.removeFromStation(np)
                            accountVm.notice(if (out) "Back on ${ui.stationName}." else "Removed from ${ui.stationName}. Put it back from Tune This Station.")
                        },
                        onBoost = { boostVm.open(np) },
                    )
                },
                history = { close ->
                    HistorySheet(
                        accountVm, current = np.toPlayed(), playing = ui.isPlaying, songs = PlayHistory.past(played, np.id),
                        // The song playing now keeps what it is playing from (a playlist is named on its boost).
                        onBoost = { p -> close(); boostVm.open(if (p.id == np.id) np else p.toNowPlaying()) },
                        onPlay = { p -> close(); vm.playFromHistory(p.id) },
                        onAccount = { close(); nowPlayingOpen = false; goTo(Tab.Account) },
                        onDismiss = close,
                    )
                },
                onSongInfo = { infoVm.open(np) },
                info = {
                    SongInfoSheet(
                        infoVm, onDismiss = infoVm::close,
                        onOpenAlbum = { ref -> openFromInfo(AlbumRoutes.album(ref)) },
                        onOpenArtist = { a -> openFromInfo(ArtistRoutes.artist(a)) },
                    )
                },
                onClose = { nowPlayingOpen = false },
                onAccount = { nowPlayingOpen = false; goTo(Tab.Account) },
                onToggle = vm::togglePlay,
                onSkip = vm::skip,
                onPrevious = vm::previous,
                onSeek = vm::seekTo,
                queue = vm.queue.collectAsStateWithLifecycle().value,
                onShuffle = vm::setPlaylistShuffle,
                onRepeat = vm::setPlaylistRepeat,
                onJump = vm::jumpInPlaylist,
            )
        }
    }
    }
    }
    // The system's Back on another tab's own page goes Home, not out of the app (Reed, 2026-12-20). Placed first, so
    // a tab's deeper pages (an album, a playlist) still take Back for themselves.
    BackHandler(enabled = tab != Tab.Home && !nowPlayingOpen) {
        val back = cameFrom?.let { n -> Tab.entries.firstOrNull { it.name == n } }
        cameFrom = null
        tab = back ?: Tab.Home
    }
    BackHandler(enabled = homePin != null && tab == Tab.Home && !nowPlayingOpen) { homePin = null }
    BackHandler(enabled = favoritesOpen && homePin == null && tab == Tab.Home && !nowPlayingOpen) {
        favoritesOpen = false
        if (favoritesFromAccount) { favoritesFromAccount = false; goTo(Tab.Account) }
    }
    BackHandler(enabled = albumStack.isNotEmpty() && tab == Tab.Library && libraryView == LibraryView.Albums && !nowPlayingOpen) { libraryMove(LibraryView.Albums, albumStack.dropLast(1)) }
    BackHandler(enabled = playlistStack.isNotEmpty() && tab == Tab.Library && libraryView == LibraryView.Playlists && !nowPlayingOpen) { libraryMove(LibraryView.Playlists, playlistStack.dropLast(1)) }
    BackHandler(enabled = songsStack.isNotEmpty() && tab == Tab.Library && libraryView == LibraryView.Songs && !nowPlayingOpen) { libraryMove(LibraryView.Songs, songsStack.dropLast(1)) }
    BackHandler(enabled = artistsStack.isNotEmpty() && tab == Tab.Library && libraryView == LibraryView.Artists && !nowPlayingOpen) { libraryMove(LibraryView.Artists, artistsStack.dropLast(1)) }
    BackHandler(enabled = discoverStack.isNotEmpty() && tab == Tab.Discover && !nowPlayingOpen) { discoverStack = discoverStack.dropLast(1) }
    BackHandler(enabled = editingStation != null && !nowPlayingOpen && !showingDontRecommend) { editingStation = null }
    BackHandler(enabled = nowPlayingOpen) { nowPlayingOpen = false }
    LaunchedEffect(nowPlayingOpen) { if (!nowPlayingOpen) infoVm.close() }
    // Song Info from a song row's ⋮, with the player closed; with it open, the player shows its own.
    if (!nowPlayingOpen) {
        SongInfoSheet(
            infoVm, onDismiss = infoVm::close,
            onOpenAlbum = { ref -> openFromInfo(AlbumRoutes.album(ref)) },
            onOpenArtist = { a -> openFromInfo(ArtistRoutes.artist(a)) },
        )
    }

    val acct by accountVm.account.collectAsStateWithLifecycle()
    val profile by accountVm.profile.collectAsStateWithLifecycle()
    BoostDialog(
        boostVm, signedIn = acct != null, profileName = profile?.name,
        onLogIn = { boostVm.close(); nowPlayingOpen = false; goTo(Tab.Account) },
    )
    // The wallet sheet opened from the Account tab, with no boost window behind it.
    val walletOpen by boostVm.walletSheet.collectAsStateWithLifecycle()
    val boostOpen by boostVm.target.collectAsStateWithLifecycle()
    if (walletOpen && boostOpen == null) WalletDialog(boostVm)

    // Auto boost's setup sheet, the first time it is turned on (Reed, 2026-12-29). With no wallet it offers the wallet
    // sheet, and comes back once a wallet connects.
    val autoSetup by AutoBoostStore.setupOpen.collectAsStateWithLifecycle()
    var autoSetupAfterWallet by rememberSaveable { mutableStateOf(false) }
    val walletNow by boostVm.wallet.collectAsStateWithLifecycle()
    LaunchedEffect(walletOpen, walletNow.connected) {
        if (!autoSetupAfterWallet) return@LaunchedEffect
        if (walletNow.connected) { autoSetupAfterWallet = false; AutoBoostStore.setupOpen.value = true }
        else if (!walletOpen) autoSetupAfterWallet = false
    }
    if (autoSetup) {
        AutoBoostSetupDialog(
            songTitle = ui.nowPlaying?.title, songArtist = ui.nowPlaying?.artist,
            onConnectWallet = { AutoBoostStore.setupOpen.value = false; autoSetupAfterWallet = true; boostVm.walletSheet.value = true },
            onDismiss = { AutoBoostStore.setupOpen.value = false },
        )
    }
    // Auto Boost Settings in the player's ⋮ menu (Reed, 2026-12-30): the player closes and the Account tab opens at
    // its Auto Boost section, which clears the request once it is there. Whatever was open over a tab closes, as a tab
    // pressed in the bar closes it; Back from Account returns to the tab that was under the player.
    val autoSettings by AutoBoostStore.settingsOpen.collectAsStateWithLifecycle()
    LaunchedEffect(autoSettings) {
        if (!autoSettings) return@LaunchedEffect
        nowPlayingOpen = false; editingStation = null; showingDontRecommend = false
        if (infoTab == Tab.Account) { infoStack = emptyList(); infoTab = null }
        goTo(Tab.Account)
    }

    addingToStation?.let { item ->
        AddToStationDialog(
            item, stations,
            onToggle = { st -> vm.toggleInStation(st.id, item) },
            onNew = { addingToStation = null; namingFrom = item },
            onDismiss = { addingToStation = null },
        )
    }
    namingFrom?.let { item ->
        StationNameDialog("New Station", item.title, CardColor.next(stations.map { it.color }), "Create", onDismiss = { namingFrom = null }) { name, color ->
            namingFrom = null
            // Its editor opens over the Stations tab, as a station made there does, to be tuned.
            nowPlayingOpen = false
            goTo(Tab.Stations)
            editingStation = vm.newStationFrom(name, color, item)
        }
    }
}

/**
 * Home (Reed, 2026-12-13; 2026-12-14): the radio as one short card with its own graphic, and its settings behind the
 * menu at the top. More of the app can join this tab later.
 */
@Composable
private fun HomeScreen(
    ui: PlayerUi,
    /** The stations pinned to Home, the OnlyBoosts Radio among them unless it was unpinned or deleted. */
    pinned: List<Station>,
    /** Plays the station with this id. */
    onPlay: (String) -> Unit,
    /** Opens a station's editor (Tune This Station, on its card). */
    onTune: (String) -> Unit,
    onNewStation: () -> Unit,
    /** Pins a station to Home or takes it off. */
    onPin: (Station) -> Unit,
    onDelete: (String) -> Unit,
    /** The Stations tab, from the line shown when nothing is pinned. */
    onGoToStations: () -> Unit,
    /** The pinned stations dragged into a new order: their ids, in it. */
    onReorder: (List<String>) -> Unit,
    /** What follows the radio card: the listener's pins. */
    below: @Composable () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(20.dp),
    ) {
        // The stations' place on Home (Reed, 2026-12-20): the stations pinned here, then a way to make one (Reed,
        // 2026-12-21). With none pinned, as with playlists and albums, one line leads to their tab (Reed, 2026-12-21).
        if (pinned.isEmpty()) {
            PinHint("Pin Stations Here", "Make a station or pin one on the Stations tab.", "Open the Stations tab", onGoToStations)
        } else {
            // New Station on the heading's row, where it takes no room of its own (Reed, 2026-12-21).
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Pinned Stations", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                AboutStationsButton()
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onNewStation, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                    Icon(Icons.Filled.Add, contentDescription = null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("New Station")
                }
            }
            // In the order the listener drags them to (Reed, 2026-12-22), the Stations tab's order too.
            ReorderableColumn(
                pinned, key = { it.id }, onMove = onReorder, gap = 10.dp, firstGap = 8.dp, label = { it.name },
            ) { station, handle ->
                StationCard(
                    ui, station, onPlay = { onPlay(station.id) }, onTune = { onTune(station.id) }, onPin = { onPin(station) },
                    onDelete = { onDelete(station.id) }, handle = handle,
                )
            }
        }
        ui.message?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(16.dp))
        below()
    }
}

/**
 * Recently Deleted (Reed, 2026-12-21): stations deleted on this phone or another in the last 30 days, each to be
 * brought back. One brought back comes back on every phone.
 */
@Composable
private fun RecentlyDeletedDialog(deleted: List<Stations.Deleted>, onRestore: (String) -> Unit, onDismiss: () -> Unit) {
    val fmt = remember { java.text.SimpleDateFormat("MMM d", java.util.Locale.getDefault()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Recently Deleted") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text("Kept here for 30 days after they are deleted.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                if (deleted.isEmpty()) Text("Nothing here.", style = MaterialTheme.typography.bodyMedium)
                deleted.forEach { d ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(d.station.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (d.beforeLogin) "Made before you logged in" else "Deleted " + fmt.format(java.util.Date(d.at)),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { onRestore(d.station.id) }) { Text("Restore") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

/**
 * The Stations tab (PLAN.md Stations): every station, the OnlyBoosts Radio first unless it was deleted, and a way to
 * make another.
 */
@Composable
private fun StationsScreen(
    ui: PlayerUi,
    /** Every station, in the order they were made. */
    own: List<Station>,
    onPlay: (String) -> Unit,
    onTune: (String) -> Unit,
    onNewStation: () -> Unit,
    /** Pins a station to Home or takes it off. */
    onPin: (Station) -> Unit,
    onDelete: (String) -> Unit,
    /** Opens the Account tab, where the listener logs in to back their stations up. */
    onLogIn: () -> Unit,
    /** Recently Deleted, newest first. */
    deleted: List<Stations.Deleted>,
    onRestore: (String) -> Unit,
) {
    var showDeleted by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Stations", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            AboutStationsButton()
        }
        Spacer(Modifier.height(6.dp))
        ui.message?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        own.forEach { station ->
            Spacer(Modifier.height(10.dp))
            StationCard(ui, station, onPlay = { onPlay(station.id) }, onTune = { onTune(station.id) }, onPin = { onPin(station) }, onDelete = { onDelete(station.id) })
        }
        Spacer(Modifier.height(8.dp))
        NewStationRow(onNewStation)
        PhoneOnlyNote(onLogIn)
        if (deleted.isNotEmpty()) {
            TextButton(onClick = { showDeleted = true }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)) {
                Icon(Icons.Outlined.RestoreFromTrash, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Recently Deleted (${deleted.size})")
            }
        }
        if (showDeleted) RecentlyDeletedDialog(deleted, onRestore, onDismiss = { showDeleted = false })
        if (own.isEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                "A station blends what you choose: the OnlyBoosts chart, your favorites, playlists and albums, each tuned by how many of its songs it brings and how often they play.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Rings around the play button, fading as they spread; they drift outward only while [moving]. */
@Composable
internal fun RadioWaves(
    moving: Boolean,
    buttonInset: androidx.compose.ui.unit.Dp,
    modifier: Modifier,
    /** The first ring's radius and the space between rings. */
    first: androidx.compose.ui.unit.Dp = 34.dp,
    step: androidx.compose.ui.unit.Dp = 26.dp,
) {
    val phase = if (moving) {
        rememberInfiniteTransition(label = "waves").animateFloat(
            0f, 1f, infiniteRepeatable(tween(2800, easing = LinearEasing)), label = "wave",
        )
    } else null
    Canvas(modifier) {
        val inset = buttonInset.toPx()
        val center = Offset(size.width - inset, size.height / 2)
        // A soft light in the far corner, for depth.
        drawCircle(Color.White.copy(alpha = 0.07f), radius = size.height * 0.95f, center = Offset(size.width * 0.08f, -size.height * 0.25f))
        val p = phase?.value ?: 0f
        val stepPx = step.toPx()
        val firstPx = first.toPx()
        for (k in 0 until 8) {
            val t = k + p
            val alpha = (0.30f - t * 0.036f).coerceAtLeast(0f)
            if (alpha <= 0f) continue
            drawCircle(Color.White.copy(alpha = alpha), radius = firstPx + t * stepPx, center = center, style = Stroke(width = 1.5.dp.toPx()))
        }
    }
}

/**
 * Three bars that bounce while a song plays and rest when it is paused: the mark for "this one is playing", in
 * Recently Played and on the radio card. Drawn, never a note.
 */
@Composable
internal fun PlayingBars(playing: Boolean, color: Color, modifier: Modifier) {
    val bars = if (playing) {
        val t = rememberInfiniteTransition(label = "bars")
        listOf(540, 400, 680).mapIndexed { i, ms ->
            t.animateFloat(0.25f, 1f, infiniteRepeatable(tween(ms, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "bar$i")
        }
    } else null
    Canvas(modifier) {
        val heights = bars?.map { it.value } ?: listOf(0.45f, 0.8f, 0.6f)
        val gap = size.width * 0.16f
        val w = (size.width - gap * 2) / 3
        heights.forEachIndexed { i, h ->
            val bh = size.height * h
            drawRoundRect(color, topLeft = Offset(i * (w + gap), size.height - bh), size = Size(w, bh), cornerRadius = CornerRadius(w / 3))
        }
    }
}

@Composable
private fun MiniPlayer(np: NowPlaying, ui: PlayerUi, onOpen: () -> Unit, onToggle: () -> Unit, onSkip: () -> Unit, onClose: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
      Column {
        ui.durationMs?.let { d ->
            LinearProgressIndicator(
                progress = { (ui.positionMs.toFloat() / d).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                drawStopIndicator = {},
                gapSize = 0.dp,
            )
        }
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Artwork(np.artUrl, Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(np.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    np.artist, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            PlayPauseButton(ui, onToggle, size = 40)
            IconButton(onClick = onSkip) { Icon(Icons.Filled.SkipNext, contentDescription = "Skip") }
            // Stops the music and takes the player off the screen (Reed, 2026-12-22).
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close Player") }
        }
      }
    }
}

/** The five tabs. */
@Composable
private fun TabBar(tab: Tab, loggedIn: Boolean, picture: String?, onSelect: (Tab) -> Unit) {
    val app = MaterialTheme.colorScheme
    val colors = NavigationBarItemDefaults.colors(
        selectedIconColor = app.onSecondaryContainer,
        selectedTextColor = app.onSurface,
        indicatorColor = app.secondaryContainer,
        unselectedIconColor = app.onSurfaceVariant,
        unselectedTextColor = app.onSurfaceVariant,
    )
    Column {
        // A hairline over the tabs on every screen, so the small player and the tabs read as two things.
        HorizontalDivider(thickness = 1.dp, color = app.outlineVariant)
        NavigationBar(containerColor = app.surface) {
            Tab.entries.forEach { t ->
                NavigationBarItem(
                    selected = tab == t,
                    onClick = { onSelect(t) },
                    icon = {
                        // Account shows who is logged in: their picture, once it has come (Reed, 2026-12-21).
                        if (t == Tab.Account && loggedIn && picture != null) {
                            Box(Modifier.size(24.dp).clip(androidx.compose.foundation.shape.CircleShape)) {
                                Icon(t.icon, contentDescription = null, Modifier.fillMaxSize())
                                coil3.compose.AsyncImage(picture, contentDescription = null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                            }
                        } else {
                            Icon(t.icon, contentDescription = null)
                        }
                    },
                    // "Log In" until the listener is logged in, then "Account" (Reed, 2026-12-21).
                    label = { Text(if (t == Tab.Account && !loggedIn) "Log In" else t.label) },
                    colors = colors,
                )
            }
        }
    }
}

@Composable
private fun NowPlayingScreen(
    np: NowPlaying,
    ui: PlayerUi,
    /** The song is on this phone (Downloaded Favorites). */
    downloaded: Boolean,
    favorite: HeartState,
    /** The song is a favorite (its heart or its album's), for auto boost's Only My Favorites. */
    autoFavorite: Boolean,
    /** A boost still going, or ended and not yet looked at, while its window is closed; a tap opens it. */
    boostStatus: BoostStatus?,
    onOpenBoost: () -> Unit,
    actions: @Composable () -> Unit,
    /** The Recently Played sheet; it calls its argument to close. */
    history: @Composable (close: () -> Unit) -> Unit,
    /** Opens Song Info for this song (the ⋮ menu, or a tap on its name). */
    onSongInfo: () -> Unit,
    /** The Song Info sheet, shown while it is open. */
    info: @Composable () -> Unit,
    onClose: () -> Unit,
    onAccount: () -> Unit,
    onToggle: () -> Unit,
    onSkip: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    /** The playlist playing in its play order, for the queue panel; null for the radio. */
    queue: PlayQueue.State?,
    onShuffle: (Boolean) -> Unit,
    onRepeat: (PlaylistQueue.Repeat) -> Unit,
    onJump: (Int) -> Unit,
) {
    val tint = rememberArtTint(np.artUrl)
    // A playlist or an album has a place in it to show: the queue panel, and shuffle and repeat beside the controls.
    val list = ui.playlist
    val panel = queue?.takeIf { list != null && it.guid == list.guid && it.entries.isNotEmpty() }
    var queueOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(panel == null) { if (panel == null) queueOpen = false }
    // Now Playing is always dark: light status and navigation bar icons while it is open, whatever the phone's theme.
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(view) {
        val window = (view.context as? android.app.Activity)?.window
        val bars = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        val wasLight = bars?.isAppearanceLightStatusBars
        val wasLightNav = bars?.isAppearanceLightNavigationBars
        bars?.isAppearanceLightStatusBars = false
        bars?.isAppearanceLightNavigationBars = false
        onDispose {
            wasLight?.let { bars.isAppearanceLightStatusBars = it }
            wasLightNav?.let { bars.isAppearanceLightNavigationBars = it }
        }
    }
    val top by animateColorAsState(tint ?: NowPlayingBase, tween(600), label = "tint")
    var historyOpen by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val dismissPx = with(density) { 160.dp.toPx() }
    val scope = rememberCoroutineScope()
    val drag = remember { Animatable(0f) }
    // Swipe down to close, the way every music app's full player closes.
    val dragState = rememberDraggableState { delta -> scope.launch { drag.snapTo((drag.value + delta).coerceAtLeast(0f)) } }
    MaterialTheme(colorScheme = NowPlayingColors, typography = MaterialTheme.typography) {
    Surface(
        Modifier.fillMaxSize()
            .offset { IntOffset(0, drag.value.roundToInt()) }
            .draggable(
                dragState, Orientation.Vertical,
                // With the queue panel open, a pull down belongs to the panel.
                enabled = !queueOpen,
                onDragStopped = { velocity ->
                    if (drag.value > dismissPx || velocity > 2500f) onClose() else drag.animateTo(0f)
                },
            ),
        color = NowPlayingBase,
    ) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(top, NowPlayingBase))))
        // Rotated, the art sits to the left and the rest beside it, so nothing is pushed off the screen (Reed,
        // 2026-12-21: the player was mostly unusable in landscape).
        val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        val header: @Composable () -> Unit = {
                Box(Modifier.fillMaxWidth()) {
                    IconButton(onClick = onClose, modifier = Modifier.align(Alignment.CenterStart)) {
                        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Close")
                    }
                    // What is playing: the radio, or a list (a playlist's name is on the line under the song's figures; a
                    // list of songs, such as Songs Like This, has no such line, so its name is here).
                    // From the close button to the three on the right; a station named after a long playlist ends in "…".
                    Text(when (ui.playlist?.kind) { null -> ui.stationName; Pins.ALBUM -> "Album"; PlaylistQueue.FAVORITES -> "Favorites"; PlaylistQueue.SONGS -> ui.playlist?.title?.takeIf { it.isNotBlank() } ?: "Songs"; else -> "Playlist" }, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.CenterStart).padding(start = 52.dp, end = 148.dp))
                    Row(Modifier.align(Alignment.CenterEnd)) {
                        IconButton(onClick = { historyOpen = true }) {
                            Icon(Icons.Outlined.History, contentDescription = "Recently Played")
                        }
                        // Add to Station, between Recently Played and the menu (Reed, 2026-12-21); a song with no known
                        // audio address can't be kept, so the button waits for one.
                        AddToStationButton(np.toSong()?.let { StationItem.Track(it) }, tint = androidx.compose.material3.LocalContentColor.current)
                        // A place for more later; Song Info for now (Reed, 2026-12-16).
                        Box {
                            var menu by remember { mutableStateOf(false) }
                            IconButton(onClick = { menu = true }) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "More")
                            }
                            // Share sends the song's page on OnlyBoosts (Reed, 2026-12-20).
                            val shareContext = androidx.compose.ui.platform.LocalContext.current
                            val songPage = remember(np.id, np.title) { social.onlyboosts.app.boost.Boostagram.episodeLink(np.id.substringAfter('\n', ""), np.title) }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Song Info") },
                                    leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                                    onClick = { menu = false; onSongInfo() },
                                )
                                if (songPage != null) {
                                    DropdownMenuItem(
                                        text = { Text("Share") },
                                        leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                                        onClick = { menu = false; shareSong(shareContext, np, songPage) },
                                    )
                                }
                                // Auto boost's switch, for every song from here on (Reed, 2026-12-29); its amounts are in the Account tab.
                                AutoBoostMenuItem(onDone = { menu = false })
                            }
                        }
                    }
                }
        }
        val art: @Composable (Modifier) -> Unit = { m ->
            Box(m, contentAlignment = Alignment.Center) {
                Box(Modifier.aspectRatio(1f, matchHeightConstraintsFirst = true)) {
                    Artwork(np.artUrl, Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)))
                    // On this phone: a mark on the art's corner, which takes no line of its own (Reed, 2026-12-21).
                    if (downloaded) {
                        Box(
                            Modifier.align(Alignment.BottomEnd).padding(10.dp).size(32.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape).background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.DownloadDone, contentDescription = "On this phone", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onPrimary)
                        }
                    }
                }
            }
        }
        val details: @Composable () -> Unit = {
                // Every line keeps its place whether a song has it or not, and a long name scrolls across instead of
                // taking a second line: nothing on the player grows or shrinks from one song to the next (Reed,
                // 2026-12-21). A blank line is a space, so it is as tall as the text it stands in for at any text size.
                // A tap on the song's name opens Song Info, as the ⋮ menu does.
                Column(
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Song Info", onClick = onSongInfo).padding(horizontal = 8.dp, vertical = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(np.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1,
                        modifier = Modifier.basicMarquee(initialDelayMillis = 2000))
                    Spacer(Modifier.height(4.dp))
                    Text(np.artist.ifBlank { " " }, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(np.album.takeIf { it.isNotBlank() && it != np.title } ?: " ", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                Text(figuresLine(np) ?: " ", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // Why this song: a favorite, For You, its place on the chart (Reed, 2026-12-14), or the playlist it is in.
                val reasonLine = PickReason.line(np.reason, np.rank, np.rankRange, np.because, np.playlistTitle)
                if (reasonLine == null) Text(" ", Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall)
                reasonLine?.let { line ->
                    Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        val icon = when (np.reason) {
                            PickReason.PLAYLIST -> Icons.AutoMirrored.Outlined.PlaylistPlay
                            PickReason.FAVORITE -> Icons.Filled.Favorite
                            PickReason.FOR_YOU -> Icons.Outlined.AutoAwesome
                            else -> Icons.Outlined.Leaderboard
                        }
                        Icon(icon, contentDescription = null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(4.dp))
                        Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
        }
        val controls: @Composable () -> Unit = {
                // What to do with the song sits under its name; the timeline and the play buttons, pressed most, go
                // to the foot of the screen, by the thumb (Reed, 2026-12-21).
                // A fixed slot for messages, right above the buttons that make them, so one appearing never moves anything else.
                val auto = autoBoostView(autoFavorite)
                Box(Modifier.fillMaxWidth().height(32.dp), contentAlignment = Alignment.Center) {
                    // While auto boost is on, what happens when this song ends (Reed, 2026-12-29); a message about a
                    // favorite takes the slot while it shows.
                    // A boost sending (or ended, not yet looked at) comes before auto boost's line (a tester's report,
                    // Reed 2027-01-01: no more waiting in the boost window).
                    if (favorite.message == null && boostStatus != null) BoostStatusPill(boostStatus, onOpenBoost)
                    else if (favorite.message == null && auto != null) AutoBoostPlayerLine(auto)
                    favorite.message?.let {
                        val toAccount = when (it) {
                            AccountViewModel.NEEDS_LOGIN -> "Log In"
                            AccountViewModel.NEEDS_WRITING -> "Open Account"
                            else -> null
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(it, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (toAccount != null) TextButton(onClick = onAccount, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text(toAccount) }
                        }
                    }
                }
                actions()
                Spacer(Modifier.height(8.dp))
                SeekBar(ui, onSeek)
                Spacer(Modifier.height(4.dp))
                // Shuffle and repeat sit either side of the controls while a playlist or an album plays (Reed,
                // 2026-12-20). The radio has neither: it is shuffled already and never ends.
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = if (list != null) Arrangement.SpaceBetween else Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (list != null) {
                        IconButton(onClick = { onShuffle(!list.shuffle) }, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Filled.Shuffle, contentDescription = if (list.shuffle) "Shuffle: On" else "Shuffle: Off",
                                tint = if (list.shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onPrevious, modifier = Modifier.size(56.dp)) {
                            Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", modifier = Modifier.size(36.dp))
                        }
                        Spacer(Modifier.width(if (list != null) 12.dp else 16.dp))
                        PlayPauseButton(ui, onToggle, size = if (LocalCompactPlayer.current) 60 else 72)
                        Spacer(Modifier.width(if (list != null) 12.dp else 16.dp))
                        IconButton(onClick = onSkip, modifier = Modifier.size(56.dp)) {
                            Icon(Icons.Filled.SkipNext, contentDescription = "Skip", modifier = Modifier.size(36.dp))
                        }
                    }
                    if (list != null) {
                        val repeat = list.repeat
                        IconButton(onClick = { onRepeat(repeat.next()) }, modifier = Modifier.size(48.dp)) {
                            Icon(
                                if (repeat == PlaylistQueue.Repeat.ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                                contentDescription = when (repeat) {
                                    PlaylistQueue.Repeat.OFF -> "Repeat: Off"
                                    PlaylistQueue.Repeat.ALL -> "Repeat: All"
                                    PlaylistQueue.Repeat.ONE -> "Repeat: One"
                                },
                                tint = if (repeat != PlaylistQueue.Repeat.OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                }
        }
        if (!landscape) {
          // A short screen (a small phone, or one with its display and text sizes turned up; a tester's report, Reed
          // 2027-01-01): the player's text keeps its normal size however large the phone's text setting is, and the
          // buttons are a little smaller, so the art keeps some room. Other screens are as they were.
          val compact = with(density) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp() } < COMPACT_PLAYER_HEIGHT_DP.dp
          CompositionLocalProvider(
              LocalDensity provides if (compact) androidx.compose.ui.unit.Density(density.density, density.fontScale.coerceAtMost(1f)) else density,
              LocalCompactPlayer provides compact,
          ) {
            Column(
                // The queue panel's handle sits at the foot of the player; everything else moves up to make its room.
                // The open player covers the tabs, so it keeps clear of the system's navigation bar itself. Spacing
                // tightened so the art can be bigger (Reed, 2026-12-22, from a tester).
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                    .padding(start = 24.dp, top = 8.dp, end = 24.dp, bottom = if (panel != null) QueueHandleHeight else 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                header()
                Spacer(Modifier.height(12.dp))
                // The art takes what room is left, so the controls and the buttons under them never get squeezed.
                art(Modifier.weight(1f).fillMaxWidth())
                Spacer(Modifier.height(12.dp))
                details()
                Spacer(Modifier.height(4.dp))
                controls()
                Spacer(Modifier.height(8.dp))
            }
          }
        } else {
            // The tab strip is hidden while the player is open rotated, so the player keeps clear of the system's
            // bars and the camera itself; the right side scrolls when the screen is too short for all of it.
            Column(
                Modifier.fillMaxSize().safeDrawingPadding()
                    .padding(start = 16.dp, top = 4.dp, end = 16.dp, bottom = if (panel != null) QueueHandleHeight else 8.dp),
            ) {
                header()
                Row(Modifier.weight(1f).fillMaxWidth().padding(top = 4.dp)) {
                    art(Modifier.fillMaxHeight())
                    Spacer(Modifier.width(24.dp))
                    Column(
                        Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        details()
                        Spacer(Modifier.height(8.dp))
                        controls()
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
        if (panel != null && list != null) {
            QueuePanel(np, ui, list, panel, open = queueOpen, onOpen = { queueOpen = it }, onToggle = onToggle, onJump = onJump)
        }
        if (historyOpen) history { historyOpen = false }
        info()
    }
    }
}

/** Hands the song's name and its page on OnlyBoosts to whichever app the listener picks. */
internal fun shareSong(context: android.content.Context, np: NowPlaying, link: String) {
    val name = listOf(np.title, np.artist).filter { it.isNotBlank() }.joinToString(" - ")
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(android.content.Intent.EXTRA_SUBJECT, name)
        putExtra(android.content.Intent.EXTRA_TEXT, if (name.isEmpty()) link else "$name\n$link")
    }
    try {
        context.startActivity(android.content.Intent.createChooser(send, "Share Song"))
    } catch (e: android.content.ActivityNotFoundException) {
        android.widget.Toast.makeText(context, "No app on this phone can share a link.", android.widget.Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun SeekBar(ui: PlayerUi, onSeek: (Long) -> Unit) {
    // The length is unknown for a moment between songs: the bar stays, at its start, so nothing around it moves
    // (Reed, 2026-12-21: the player jumped at every song when the bar went away).
    val duration = ui.durationMs
    // While dragging, the thumb follows the finger; the song only jumps on release.
    var dragging by remember { mutableStateOf<Float?>(null) }
    val fraction = if (duration == null) 0f else dragging ?: (ui.positionMs.toFloat() / duration).coerceIn(0f, 1f)
    Column(Modifier.fillMaxWidth()) {
        Slider(
            value = fraction,
            onValueChange = { if (duration != null) dragging = it },
            onValueChangeFinished = {
                if (duration != null) dragging?.let { onSeek((it * duration).toLong()) }
                dragging = null
            },
        )
        Row(Modifier.fillMaxWidth()) {
            val shown = if (duration == null) 0L else (fraction * duration).toLong()
            Text(formatTime(shown), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text(if (duration == null) "-:--" else "-" + formatTime(duration - shown), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun formatTime(ms: Long): String {
    val total = (ms.coerceAtLeast(0) / 1000)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

@Composable
private fun PlayPauseButton(ui: PlayerUi, onToggle: () -> Unit, size: Int) {
    val active = ui.isPlaying || ui.buffering
    IconButton(onClick = onToggle, modifier = Modifier.size(size.dp)) {
        if (ui.buffering) {
            CircularProgressIndicator(Modifier.size((size * 0.55).dp), strokeWidth = 2.dp)
        } else {
            Icon(
                if (active) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (active) "Pause" else "Play",
                modifier = Modifier.size((size * 0.6).dp),
            )
        }
    }
}

@Composable
internal fun Artwork(url: String?, modifier: Modifier) {
    Box(modifier.background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.ic_mark), contentDescription = null, modifier = Modifier.fillMaxSize(0.4f))
        if (url != null) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

/** The three figures, always in this order: sats, boosts, boosters. */
/** Below this window height (dp, portrait) the player is compact: text at its normal size at most, smaller buttons. */
private const val COMPACT_PLAYER_HEIGHT_DP = 740

/** The open player is on a short screen ([COMPACT_PLAYER_HEIGHT_DP]). */
private val LocalCompactPlayer = androidx.compose.runtime.staticCompositionLocalOf { false }

internal fun figuresLine(np: NowPlaying): String? {
    val sats = np.sats ?: return null
    fun n(v: Long, one: String, many: String) = "%,d %s".format(v, if (v == 1L) one else many)
    return listOf(
        n(sats, "sat", "sats"),
        n((np.boosts ?: 0).toLong(), "boost", "boosts"),
        n((np.boosters ?: 0).toLong(), "booster", "boosters"),
    ).joinToString("  ·  ")
}

/** The heart on Now Playing. */
data class HeartState(val visible: Boolean, val enabled: Boolean, val on: Boolean, val busy: Boolean, val message: String?)

@Composable
private fun favoriteState(vm: AccountViewModel, songId: String): HeartState {
    val account by vm.account.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val writing by vm.writing.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    // Read so this recomposes when they change, a press still waiting to be saved included.
    account; favorites; pending
    return HeartState(
        visible = writing && account != null,
        enabled = vm.canFavorite(),
        on = vm.isFavorite(songId),
        busy = busy,
        message = message,
    )
}

/** The writer's questions: nothing is saved until the member answers. */
@Composable
fun FavoriteCards(vm: AccountViewModel) {
    val also by vm.alsoUnfavorite.collectAsStateWithLifecycle()
    also?.let { a ->
        AlertDialog(
            onDismissRequest = { vm.answerAlsoUnfavorite(null) },
            title = { Text("Remove From Favorites Too?") },
            text = {
                Text(
                    "${a.what} is in your Favorites. Don't Recommend keeps it out of recommendations, but a favorite " +
                        "still plays. Remove it from your Favorites as well?",
                )
            },
            confirmButton = { TextButton(onClick = { vm.answerAlsoUnfavorite(true) }) { Text("Remove From Favorites Too") } },
            dismissButton = { TextButton(onClick = { vm.answerAlsoUnfavorite(false) }) { Text("Keep In Favorites") } },
        )
    }
    val listCard by vm.listCard.collectAsStateWithLifecycle()
    listCard?.let { c ->
        val name = "Don't Recommend"
        AlertDialog(
            onDismissRequest = { vm.answerListCard(false) },
            title = { Text("Your $name List Got Smaller") },
            text = {
                Text(
                    "Since this phone last saw it, your $name list went from ${c.from} to ${c.to} entries. If you or " +
                        "another app removed them, keep the list as it is now. If not, choose Not Now and nothing is saved.",
                )
            },
            confirmButton = { TextButton(onClick = { vm.answerListCard(true) }) { Text("Keep ${c.to}") } },
            dismissButton = { TextButton(onClick = { vm.answerListCard(false) }) { Text("Not Now") } },
        )
    }
    val card by vm.card.collectAsStateWithLifecycle()
    when (val c = card) {
        null -> {}
        is FavoriteCard.Shrunk -> AlertDialog(
            onDismissRequest = { vm.answerCard(false) },
            title = { Text("Your Favorites List Got Smaller") },
            text = {
                Text(
                    "Your list holds ${c.info.to} favorites now, down from ${c.info.from}" +
                        (if (c.info.reference == null) " (the most this phone has seen)" else "") +
                        ". Another app may have overwritten it. Nothing will be saved on top of it until you decide. " +
                        "Putting an earlier version back is coming to the app; for now it can be done on onlyboosts.social.",
                )
            },
            confirmButton = { TextButton(onClick = { vm.answerCard(true) }) { Text("Keep ${c.info.to}") } },
            dismissButton = { TextButton(onClick = { vm.answerCard(false) }) { Text("Not Now") } },
        )
        is FavoriteCard.Uncheckable -> AlertDialog(
            onDismissRequest = { vm.answerCard(false) },
            title = { Text("Your Favorites List Changed Elsewhere") },
            text = {
                Text(
                    "Your list changed in a way this phone can't check, because its private part can't be opened here. " +
                        "Nothing will be saved on top of it until you decide.",
                )
            },
            confirmButton = { TextButton(onClick = { vm.answerCard(true) }) { Text("Keep It") } },
            dismissButton = { TextButton(onClick = { vm.answerCard(false) }) { Text("Not Now") } },
        )
        is FavoriteCard.NeedsMode -> AlertDialog(
            onDismissRequest = { vm.answerCard(false) },
            title = { Text("Public Or Private") },
            text = {
                Text(
                    "Your list doesn't say whether it is public or private. Public favorites can be seen by anyone; " +
                        "private ones are encrypted so only you can read them.",
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { vm.answerCard(true, "public") }) { Text("Public") }
                    TextButton(onClick = { vm.answerCard(true, "private") }) { Text("Private") }
                }
            },
            dismissButton = { TextButton(onClick = { vm.answerCard(false) }) { Text("Not Now") } },
        )
    }
}

private val NowPlayingBase = Color(0xFF0E1114)

/** Now Playing is dark whatever the system theme, with the artwork's color behind it. */
private val NowPlayingColors = darkColorScheme(
    primary = Color(0xFF4CC9F5),
    onPrimary = Color(0xFF00283A),
    secondary = Color(0xFF8AD8F7),
    background = NowPlayingBase,
    surface = NowPlayingBase,
    onBackground = Color(0xFFF2F5F7),
    onSurface = Color(0xFFF2F5F7),
    onSurfaceVariant = Color(0xFFB5BEC7),
    surfaceVariant = Color(0xFF2A3138),
)

/** A dark color from the artwork, or null until it is known. */
@Composable
private fun rememberArtTint(url: String?): Color? {
    val context = LocalContext.current
    var color by remember(url) { mutableStateOf<Color?>(null) }
    LaunchedEffect(url) {
        if (url == null) return@LaunchedEffect
        val bitmap = (SingletonImageLoader.get(context).execute(ArtCache.tintRequest(context, url)) as? SuccessResult)?.image?.toBitmap() ?: return@LaunchedEffect
        val palette = withContext(Dispatchers.Default) { Palette.from(bitmap).generate() }
        val swatch = palette.darkVibrantSwatch ?: palette.vibrantSwatch ?: palette.darkMutedSwatch ?: palette.dominantSwatch
        color = swatch?.let { lerp(Color(it.rgb), NowPlayingBase, 0.45f) }
    }
    return color
}

/**
 * The last songs that played, newest first, each with Favorite and Boost only (Reed, 2026-12-13). Don't Recommend
 * stays on the song playing now.
 */
@kotlin.OptIn(ExperimentalMaterial3Api::class)
/**
 * Recently Played: the song playing now on top, marked with moving bars, then the ten before it, newest first
 * (Reed, 2026-12-14: the song playing shows which way the list runs).
 */
@Composable
private fun HistorySheet(
    vm: AccountViewModel,
    current: Played?,
    playing: Boolean,
    songs: List<Played>,
    onBoost: (Played) -> Unit,
    /** Back to an earlier song and on from there. */
    onPlay: (Played) -> Unit,
    onAccount: () -> Unit,
    onDismiss: () -> Unit,
) {
    val lists by vm.lists.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    lists; pending; favorites // read so the hearts follow the list and the taps still saving
    // Opens all the way: ten rows fit, and half a list would hide the older songs.
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text(
                "Recently Played", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 8.dp, bottom = 8.dp),
            )
            message?.let {
                val toAccount = when (it) {
                    AccountViewModel.NEEDS_LOGIN -> "Log In"
                    AccountViewModel.NEEDS_WRITING -> "Open Account"
                    else -> null
                }
                Row(Modifier.padding(start = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f, fill = false))
                    if (toAccount != null) TextButton(onClick = onAccount, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text(toAccount) }
                }
            }
            Column(Modifier.verticalScroll(rememberScrollState())) {
                // Each row's state (its open ⋮) goes with its song: when the next song starts every row moves down one,
                // and an open menu must stay the song's it was opened on. A song twice in the list is matched in order.
                current?.let { androidx.compose.runtime.key("now", it.id) { HistoryRow(vm, it, now = true, playing = playing, onBoost = onBoost, onPlay = null) } }
                for (p in songs) {
                    androidx.compose.runtime.key(p.id) { HistoryRow(vm, p, now = false, playing = false, onBoost = onBoost, onPlay = { onPlay(p) }) }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(vm: AccountViewModel, p: Played, now: Boolean, playing: Boolean, onBoost: (Played) -> Unit, onPlay: (() -> Unit)?) {
    val pending by vm.pending.collectAsStateWithLifecycle()
    pending // read so the heart follows a press still waiting to be saved
    val fav = vm.isFavorite(p.id)
    // A tap on an earlier song plays it again (the buttons keep their own taps); the song playing now does nothing.
    // A long press opens its ⋮ menu.
    val menuOpen = remember { mutableStateOf(false) }
    val tap = Modifier.clip(RoundedCornerShape(12.dp)).combinedClickable(
        onClickLabel = onPlay?.let { "Play ${p.title} again" }, onClick = { onPlay?.invoke() },
        onLongClickLabel = "More for ${p.title}", onLongClick = { menuOpen.value = true },
    )
    Row(Modifier.fillMaxWidth().then(tap).padding(vertical = 6.dp, horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp))) {
            Artwork(p.artUrl, Modifier.matchParentSize())
            if (now) {
                Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.45f)))
                PlayingBars(playing, Color.White, Modifier.align(Alignment.Center).size(20.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                p.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (now) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            Text(p.artist, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Its auto boost landed (Reed, 2026-12-29): the clock beside the words, never alone.
            p.autoBoosted?.let { AutoBoostedMark(it) }
        }
        IconButton(onClick = { vm.toggleFavorite(p.id) }) {
            Icon(
                if (fav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                contentDescription = if (fav) "Remove ${p.title} from Favorites" else "Favorite ${p.title}",
                tint = if (fav) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        }
        IconButton(onClick = { onBoost(p) }) {
            Icon(Icons.Outlined.Bolt, contentDescription = "Boost ${p.title}")
        }
        SongMenuButton(p.forMenu(), menuOpen)
    }
}

/**
 * The things a listener does all the time, side by side under the play controls, all the same size (Reed,
 * 2026-12-12): Don't Recommend, Remove From Station, Favorite and Boost. Songs only. Remove From Station took Play
 * Less Often's place (Reed, 2026-12-21: "it's not intuitive"; a station's How Often does its job).
 *
 * While a list plays ([listKind]: a playlist, an album, the favorites) only Favorite and Boost, since Don't Recommend
 * shapes stations (Reed, 2026-12-20); it joins them on a playlist or an album when the listener has it apply to
 * playlists. The buttons keep the size they have in a row of four.
 */
@Composable
private fun SongActions(
    vm: AccountViewModel, np: NowPlaying, heart: HeartState, listKind: String?,
    /** The song is out of the station playing. */
    removed: Boolean,
    /** Remove From Station, or put it back. */
    onRemove: () -> Unit,
    onBoost: () -> Unit,
) {
    val lists by vm.lists.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val settings by vm.radioSettings.collectAsStateWithLifecycle()
    lists; pending; favorites // read so the buttons follow the lists and the taps still saving
    val dont = vm.isDontRecommended(np.id)
    val fav = vm.isFavorite(np.id)
    val showDont = PlaylistQueue.offersDontRecommend(listKind, settings.skipDontRecommendInPlaylists)
    // Labels never change and always show: two lines each, so every button is the same size.
    val base = MaterialTheme.typography.labelMedium
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = LocalDensity.current
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val each = Modifier.width(maxWidth / 4)
        // On a narrow screen or with a large font size the longest line would run into the next button, so every
        // label shrinks by the same amount until that line fits (a tester's phone, 2026-12-29), never past its size.
        val room = with(density) { (maxWidth / 4 - 8.dp).toPx() }
        val widest = remember(base, density) {
            ACTION_LABELS.flatMap { it.split('\n') }.maxOf { measurer.measure(it, base, softWrap = false, maxLines = 1).size.width }
        }
        val fit = (room / widest).coerceAtMost(1f)
        val label = if (fit < 1f) base.copy(fontSize = base.fontSize * fit, lineHeight = base.lineHeight * fit) else base
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            if (showDont) {
                ActionButton(if (dont) Icons.Filled.Block else Icons.Outlined.Block, ACTION_LABELS[0], dont, each, label) {
                    vm.dontRecommend(np.id, np.title)
                }
            }
            // A station's own Don't Recommend (Reed, 2026-12-21), where Play Less Often was: stations only.
            if (listKind == null) {
                ActionButton(if (removed) Icons.Filled.RemoveCircle else Icons.Outlined.RemoveCircleOutline, ACTION_LABELS[1], removed, each, label, onClick = onRemove)
            }
            ActionButton(if (fav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, ACTION_LABELS[2], fav, each, label) {
                vm.toggleFavorite(np.id)
            }
            // While auto boost is on: a green ring and Helipad's clock on the Boost button (Reed, 2026-12-29). A long
            // press opens a small menu with auto boost's switch and the way to its settings, the same two rows as
            // the ⋮ menu (Reed, 2027-01-01: "if you hold down boost, you get a little menu").
            val autoFavorite = vm.favoriteForAutoBoost(np.id)
            var autoMenu by remember { mutableStateOf(false) }
            Box(each) {
                ActionButton(
                    Icons.Outlined.Bolt, ACTION_LABELS[3], false, Modifier.fillMaxWidth(), label, auto = autoBoostView(autoFavorite) != null,
                    onLongClick = { autoMenu = true },
                    onLongClickLabel = "Auto boost options",
                    onClick = onBoost,
                )
                DropdownMenu(expanded = autoMenu, onDismissRequest = { autoMenu = false }) {
                    AutoBoostMenuItem(onDone = { autoMenu = false })
                }
            }
        }
    }
}

/** The player's button labels, two lines each; all four set the labels' size, whichever buttons show. */
private val ACTION_LABELS = listOf("Don't\nRecommend", "Remove From\nStation", "Favorite\n", "Boost\n")

@Composable
private fun ActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, modifier: Modifier,
    style: androidx.compose.ui.text.TextStyle,
    /** Auto boost is on: Boost alone gets the green ring and the clock. */
    auto: Boolean = false,
    /** Boost's long press, which opens the auto boost menu; the other buttons have none. */
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    onClick: () -> Unit,
) {
    val color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    val name = label.replace('\n', ' ').trim()
    Column(
        modifier.clip(RoundedCornerShape(16.dp))
            .then(
                if (onLongClick != null) Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = onLongClickLabel)
                else Modifier.clickable(onClick = onClick),
            )
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val compact = LocalCompactPlayer.current
        Box(Modifier.size(if (compact) 46.dp else 56.dp)) {
            Box(
                Modifier.matchParentSize().clip(androidx.compose.foundation.shape.CircleShape)
                    .background(if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                    // The ring sits just outside the circle, inside the button's own padding, so nothing moves.
                    .then(if (auto) Modifier.border(2.5.dp, AutoBoostGreen, androidx.compose.foundation.shape.CircleShape) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = if (auto) "$name. Auto boost is on" else name, tint = color, modifier = Modifier.size(if (compact) 26.dp else 30.dp))
            }
            if (auto) {
                Box(
                    Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp).size(22.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape).background(NowPlayingBase),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(autoBoostIcon(), contentDescription = null, Modifier.size(16.dp), tint = AutoBoostGreen)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            label, style = style, color = color, textAlign = TextAlign.Center,
            minLines = 2, maxLines = 2, softWrap = false,
        )
    }
}
