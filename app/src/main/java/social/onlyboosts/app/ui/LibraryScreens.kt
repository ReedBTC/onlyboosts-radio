package social.onlyboosts.app.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.viewmodel.compose.viewModel
import social.onlyboosts.app.data.MusicSearch
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import social.onlyboosts.app.data.ChartRepository
import social.onlyboosts.app.data.ForYouRepository
import social.onlyboosts.app.data.Song
import social.onlyboosts.app.favorites.FavoritesRepository
import social.onlyboosts.app.dontrecommend.ListsCache
import social.onlyboosts.app.playback.NotSongs
import social.onlyboosts.app.radio.RadioSettings
import social.onlyboosts.app.radio.SongRules

/**
 * The Library tab's four kinds (Reed, 2026-12-23): Playlists and Albums were tabs of their own; Songs is Your
 * Favorite Songs; Artists waits for artist pages. The same four the website has.
 */
enum class LibraryView(val label: String) {
    // Reed's order (2026-12-24): Playlists, Songs, Albums, Artists.
    Playlists("Playlists"),
    Songs("Songs"),
    Albums("Albums"),
    Artists("Artists"),
}

/** The Library's heading and, under it, a button for each kind, as YouTube Music's library has (Reed, 2026-12-23). */
@Composable
internal fun LibraryHeader(view: LibraryView, onSelect: (LibraryView) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, top = 20.dp, end = 20.dp)) {
        Text("Library", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LibraryView.entries.forEach { v ->
                FilterChip(selected = v == view, onClick = { onSelect(v) }, label = { Text(v.label) })
            }
        }
    }
}

/** A screen still to come: what it will hold, in a line or two. */
@Composable
internal fun ComingSoon(icon: ImageVector, title: String, line: String, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.secondary)
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text("Coming Soon", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text(line, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}



/** The Library's Songs: Discover Songs, then the songs favorited one by one, each with its heart (Reed, 2026-12-23). */
@Composable
internal fun LibrarySongs(
    accountVm: AccountViewModel,
    ui: PlayerUi,
    stack: List<String>,
    onNavigate: (List<String>) -> Unit,
    /** A favorite song tapped: Your Favorite Songs from that song on. */
    onPlayFavorite: (String) -> Unit,
    /** A song tapped in Discover Songs: that list from that song on. */
    onPlayList: (String, List<Song>, Song) -> Unit,
    onBoost: (Song) -> Unit,
    onAccount: () -> Unit,
) {
    val favorites by accountVm.favorites.collectAsStateWithLifecycle()
    val hearts = songHearts(accountVm)
    val search: SongSearchViewModel = viewModel()
    // The favorite songs as the last read saved them, whole, so a row's ⋮ can add one to a station.
    val context = LocalContext.current
    val savedFavorites by produceState(emptyMap<String, Song>(), favorites) {
        value = withContext(Dispatchers.IO) { FavoritesRepository.savedSongs(context).associateBy { it.id } }
    }
    if (stack.lastOrNull() == DISCOVER_SONGS) {
        DiscoverSongs(
            ui, hearts, search, loggedIn = favorites !is FavoritesState.LoggedOut,
            onBack = { onNavigate(stack.dropLast(1)) }, onPlayList = onPlayList, onBoost = onBoost,
        )
        return
    }
    val note: @Composable (String) -> Unit = {
        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    LazyColumn(contentPadding = PaddingValues(20.dp, 8.dp, 20.dp, 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "top") {
            // Discover Songs at the top, where Discover Albums is on Albums.
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { search.setQuery(""); onNavigate(stack + DISCOVER_SONGS) }
                    .padding(vertical = 10.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Explore, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Discover Songs", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Songs picked for you, then the top songs of the past year",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(16.dp))
            Text("Favorite Songs", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
        }
        when (val f = favorites) {
            FavoritesState.LoggedOut -> item(key = "out") {
                note("Log in and the songs you favorite are kept here.")
                TextButton(onClick = onAccount) { Text("Log In") }
            }
            FavoritesState.Loading -> item(key = "loading") { note("Reading your favorites from the relays") }
            is FavoritesState.Failed -> item(key = "failed") {
                note(f.message)
                TextButton(onClick = { accountVm.refreshFavorites() }) { Text("Try Again") }
            }
            is FavoritesState.Loaded -> {
                val rows = f.snapshot.songs
                if (rows.isEmpty()) item(key = "none") { note("Tap the heart on any song and it is kept here.") }
                items(rows, key = { "f" + it.key }) { row ->
                    val id = row.key.replace('|', '\n')
                    SongRow(
                        title = row.title, artist = row.subtitle, art = row.image,
                        now = ui.nowPlaying?.id == id, isPlaying = ui.isPlaying,
                        favorite = hearts.isFavorite(id), onHeart = { hearts.press(id) },
                        onClick = { onPlayFavorite(id) },
                        menu = savedFavorites[id]?.forMenu()
                            ?: NowPlaying(id, row.title, row.subtitle.orEmpty(), "", row.image, null, null, null, null),
                    )
                }
            }
        }
    }
}

internal const val DISCOVER_SONGS = "discover-songs"

/** How many of the chart's songs Discover Songs lists. */
private const val TOP_SONGS = 100

/**
 * Discover Songs, built like Discover Albums: the songs For You picked from what the listener favorites and boosts, then
 * the chart's top songs of the past year. Don't Recommend and anything that is not a song are left out of both.
 */
@Composable
private fun DiscoverSongs(
    ui: PlayerUi,
    hearts: SongHearts,
    search: SongSearchViewModel,
    loggedIn: Boolean,
    onBack: () -> Unit,
    onPlayList: (String, List<Song>, Song) -> Unit,
    onBoost: (Song) -> Unit,
) {
    val context = LocalContext.current
    var attempt by rememberSaveable { mutableIntStateOf(0) }
    val lists by produceState<DiscoverSongLists?>(null, loggedIn, attempt) {
        value = withContext(Dispatchers.IO) { DiscoverSongLists.load(context, loggedIn) }
    }
    val heading: @Composable (String) -> Unit = {
        Text(it, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
    }
    val note: @Composable (String) -> Unit = {
        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
    }
    val query by search.query.collectAsStateWithLifecycle()
    val boosted by search.boosted.collectAsStateWithLifecycle()
    val indexed by search.indexed.collectAsStateWithLifecycle()
    val searchingNow = MusicSearch.normalize(query).length >= MusicSearch.MIN_CHARS
    val rows: LazyListScope.(String, String, List<Song>, Map<String, String>) -> Unit = { prefix, title, list, publishers ->
        items(list, key = { prefix + it.id }) { song ->
            SongRow(
                // A Music Index copy names its publisher (e.g. Wavlake), which tells copies of one song apart.
                title = song.title, artist = listOfNotNull(song.artist.takeIf { it.isNotBlank() }, publishers[song.id]).joinToString(" \u00b7 "),
                art = song.artUrl,
                now = ui.nowPlaying?.id == song.id, isPlaying = ui.isPlaying,
                favorite = hearts.isFavorite(song.id), onHeart = { hearts.press(song.id) },
                onClick = { onPlayList(title, list, song) }, onBoost = { onBoost(song) },
                menu = song.forMenu(),
            )
        }
    }
    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "top") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                Spacer(Modifier.width(4.dp))
                Text("Discover Songs", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = query, onValueChange = search::setQuery,
                placeholder = { Text("Search songs") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true, shape = RoundedCornerShape(28.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search.submit() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (searchingNow) {
            // Songs only, from the two indexes that list songs: OnlyBoosts' (boosted songs), then Music Index's.
            val q = MusicSearch.normalize(query)
            item(key = "obHeading") { heading("Songs Matching \u201c$q\u201d") }
            val shown = (boosted as? SongSearchViewModel.Lane.Ready)?.songs.orEmpty()
            when (val b = boosted) {
                is SongSearchViewModel.Lane.Failed -> item(key = "obFailed") {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Couldn't search just now.", modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = search::submit) { Text("Try Again") }
                    }
                }
                is SongSearchViewModel.Lane.Ready -> {
                    if (b.songs.isEmpty()) item(key = "obNone") { note("Nothing boosted on OnlyBoosts matches that.") }
                    rows("q", "Songs Matching \u201c${b.query}\u201d", b.songs, emptyMap())
                }
                else -> item(key = "obLoading") {
                    Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
            }
            if (q.length >= MusicSearch.OUTSIDE_MIN_CHARS) {
                item(key = "miHeading") { heading("From Music Index") }
                when (val m = indexed) {
                    is SongSearchViewModel.Lane.Failed -> item(key = "miFailed") {
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Music Index didn't answer.", modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = search::retryIndex) { Text("Try Again") }
                        }
                    }
                    is SongSearchViewModel.Lane.Ready -> {
                        val more = MusicSearch.notListed(shown, m.songs)
                        if (more.isEmpty()) item(key = "miNone") { note("Music Index has no other songs for \u201c${m.query}\u201d.") }
                        rows("m", "Music Index: ${m.query}", more, m.publishers)
                    }
                    else -> item(key = "miLoading") {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
                    }
                }
            }
            return@LazyColumn
        }
        val l = lists
        if (l == null) {
            item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            return@LazyColumn
        }
        item(key = "forYouHeading") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f, fill = false)) { heading(FOR_YOU_TITLE) }
                AboutRecommendationsButton(Modifier.padding(top = 12.dp))
            }
        }
        when {
            !loggedIn -> item(key = "forYouOut") { note("Log in, and songs picked from what you favorite and boost are shown here first.") }
            l.forYou.isEmpty() -> item(key = "forYouNone") { note("Favorite or boost a few songs, and songs picked for you show up here.") }
            else -> rows("y", FOR_YOU_TITLE, l.forYou, emptyMap())
        }
        item(key = "topHeading") { heading(TOP_TITLE) }
        if (l.failed && l.top.isEmpty()) {
            item(key = "topFailed") {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Couldn't reach OnlyBoosts. Check your connection.", modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { attempt++ }) { Text("Try Again") }
                }
            }
        } else {
            rows("c", TOP_TITLE, l.top, emptyMap())
        }
    }
}

private const val FOR_YOU_TITLE = "Songs For You"
private const val TOP_TITLE = "Top Songs Of The Past Year"

/** Discover Songs' two lists, from the phone's copies (For You as last fetched; the chart's six-hour copy). */
internal data class DiscoverSongLists(val forYou: List<Song>, val top: List<Song>, val failed: Boolean) {
    companion object {
        /** What a Discover list may show: no streams, nothing that isn't a song, nothing the member said Don't Recommend. */
        suspend fun keep(context: Context): (Song) -> Boolean {
            val skip = NotSongs(context).all()
            val lists = ListsCache.load(context)
            return { s: Song -> s.id !in skip && !SongRules.isStream(s.audioUrl) && !lists.excludes(s) }
        }

        suspend fun load(context: Context, loggedIn: Boolean): DiscoverSongLists {
            val ok = keep(context)
            // The site fills a short For You with the most boosted songs; those are the chart's, listed below it.
            val forYou = if (loggedIn) ForYouRepository.savedSongs(context).filter { it.because?.kind != Song.Because.POPULAR && ok(it) } else emptyList()
            val chart = ChartRepository(context, RadioSettings.Start.YEAR.range!!).chart()
            val top = (chart as? ChartRepository.Result.Ok)?.songs.orEmpty().filter(ok).take(TOP_SONGS)
            return DiscoverSongLists(forYou, top, chart is ChartRepository.Result.Failed)
        }
    }
}

/** A song in a Library list: its art (with the moving bars while it plays), name and artist, its heart and, where offered, Boost. */
@Composable
internal fun SongRow(
    title: String,
    artist: String?,
    art: String?,
    now: Boolean,
    isPlaying: Boolean,
    favorite: Boolean,
    onHeart: () -> Unit,
    onClick: () -> Unit,
    onBoost: (() -> Unit)? = null,
    /** Its place on a chart, shown before it. */
    rank: Int? = null,
    /** The song for its ⋮ menu, which a long press on the row opens too; no ⋮ without it. */
    menu: NowPlaying? = null,
) {
    val menuOpen = remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClickLabel = "Play from $title", onClick = onClick,
                onLongClickLabel = menu?.let { "More for $title" }, onLongClick = menu?.let { { menuOpen.value = true } },
            )
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        rank?.let { RankNumber(it) }
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp))) {
            Artwork(art, Modifier.fillMaxSize())
            if (now) {
                Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.45f)))
                PlayingBars(isPlaying, Color.White, Modifier.align(Alignment.Center).size(20.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (now) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            artist?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(onClick = onHeart, modifier = Modifier.size(44.dp)) {
            Icon(
                if (favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                contentDescription = if (favorite) "Remove $title from Favorites" else "Favorite $title",
                tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        }
        onBoost?.let {
            IconButton(onClick = it, modifier = Modifier.size(44.dp)) { Icon(Icons.Outlined.Bolt, contentDescription = "Boost $title") }
        }
        menu?.let { SongMenuButton(it, menuOpen) }
    }
}

/** A place on a chart, before its row's picture. */
@Composable
internal fun RankNumber(rank: Int) = Text(
    "$rank", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1,
    modifier = Modifier.width(36.dp).padding(end = 8.dp),
)
