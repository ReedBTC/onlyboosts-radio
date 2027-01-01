package social.onlyboosts.app.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import social.onlyboosts.app.boost.OkHttpGet
import social.onlyboosts.app.data.AlbumRef
import social.onlyboosts.app.data.Albums
import social.onlyboosts.app.data.MusicSearch
import social.onlyboosts.app.data.Song
import social.onlyboosts.app.favorites.FavoritesRepository

sealed interface SearchState {
    data object Idle : SearchState
    data object Loading : SearchState
    data class Ready(val query: String, val songs: List<Song>, val albums: List<MusicSearch.Album>) : SearchState
    data class Failed(val query: String) : SearchState
}

/** Podcast Index's albums for the search shown, asked automatically from three characters (Reed, 2026-12-22). */
sealed interface MoreState {
    data object NotAsked : MoreState
    data class Loading(val query: String) : MoreState
    data class Ready(val query: String, val albums: List<MusicSearch.Album>) : MoreState
    data class Failed(val query: String) : MoreState
}

/** Music Index's songs for the search shown (Reed, 2026-12-22), asked alongside OnlyBoosts' own from three characters. */
sealed interface IndexState {
    data object Idle : IndexState
    data class Loading(val query: String) : IndexState
    data class Ready(val query: String, val songs: List<Song>, val publishers: Map<String, String>) : IndexState
    data class Failed(val query: String) : IndexState
}

/**
 * Search on Home (Reed, 2026-12-18): it searches once typing pauses for half a second with at least two letters, or
 * at once on the keyboard's Search key. Since 2026-12-22 (Reed) the two outside indexes are asked at the same moment,
 * from three letters (OB-web: at two they mostly answer noise), and the results are grouped by where they come from:
 * OnlyBoosts' index, then Music Index, then Podcast Index. An outside index that didn't answer is asked once more by
 * itself, then offers Try Again (OB-web: never more than one automatic retry per query).
 */
class SearchViewModel(app: Application) : AndroidViewModel(app) {
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query
    private val _state = MutableStateFlow<SearchState>(SearchState.Idle)
    val state: StateFlow<SearchState> = _state
    private val _more = MutableStateFlow<MoreState>(MoreState.NotAsked)
    val more: StateFlow<MoreState> = _more
    private val _index = MutableStateFlow<IndexState>(IndexState.Idle)
    val index: StateFlow<IndexState> = _index
    private var indexing: Job? = null
    /** Each opened album's songs; null while being read. */
    private val _albumSongs = MutableStateFlow<Map<String, List<Song>?>>(emptyMap())
    val albumSongs: StateFlow<Map<String, List<Song>?>> = _albumSongs
    private val _open = MutableStateFlow<List<String>>(emptyList())
    val open: StateFlow<List<String>> = _open
    private var searching: Job? = null
    private var asking: Job? = null

    fun setQuery(text: String) {
        val before = MusicSearch.normalize(_query.value)
        _query.value = text
        val q = MusicSearch.normalize(text)
        if (q == before) return
        searching?.cancel(); indexing?.cancel(); asking?.cancel()
        if (q.length < MusicSearch.OUTSIDE_MIN_CHARS) { _index.value = IndexState.Idle; _more.value = MoreState.NotAsked }
        if (q.length < MusicSearch.MIN_CHARS) { _state.value = SearchState.Idle; return }
        searching = viewModelScope.launch { delay(DEBOUNCE_MS); run(q) }
    }

    /** The keyboard's Search key, or Try Again: search now. */
    fun submit() {
        val q = MusicSearch.normalize(_query.value)
        if (q.length < MusicSearch.MIN_CHARS) return
        searching?.cancel()
        searching = viewModelScope.launch { run(q) }
    }

    /** Music Index alone, again: its Try Again. */
    fun retryIndex() {
        val q = MusicSearch.normalize(_query.value)
        if (q.length < MusicSearch.OUTSIDE_MIN_CHARS) return
        indexing?.cancel()
        indexing = viewModelScope.launch { runIndex(q, retry = false) }
    }

    /** Podcast Index alone, again: its Try Again. */
    fun retryMore() {
        val q = MusicSearch.normalize(_query.value)
        if (q.length < MusicSearch.OUTSIDE_MIN_CHARS) return
        asking?.cancel()
        asking = viewModelScope.launch { runMore(q, retry = false) }
    }

    private suspend fun runIndex(q: String, retry: Boolean) {
        if ((_index.value as? IndexState.Ready)?.query != q) _index.value = IndexState.Loading(q)
        suspend fun ask() = try { MusicSearch.musicIndex(OkHttpGet, q) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        var got = ask()
        if ((got == null || !got.ok) && retry) { delay(RETRY_MS); got = ask() }
        if (MusicSearch.normalize(_query.value) != q) return
        _index.value = if (got == null || !got.ok) IndexState.Failed(q) else IndexState.Ready(q, got.songs, got.publishers)
    }

    private suspend fun runMore(q: String, retry: Boolean) {
        if ((_more.value as? MoreState.Ready)?.query != q) _more.value = MoreState.Loading(q)
        suspend fun ask() = try { MusicSearch.more(OkHttpGet, q, emptyList()) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        var got = ask()
        if ((got == null || !got.ok) && retry) { delay(RETRY_MS); got = ask() }
        if (MusicSearch.normalize(_query.value) != q) return
        _more.value = if (got == null || !got.ok) MoreState.Failed(q) else MoreState.Ready(q, got.albums)
    }

    private suspend fun run(q: String) {
        // The outside indexes are asked at the same moment and show when they answer; a newer search cancels them.
        if (q.length >= MusicSearch.OUTSIDE_MIN_CHARS) {
            indexing?.cancel(); asking?.cancel()
            indexing = viewModelScope.launch { runIndex(q, retry = true) }
            asking = viewModelScope.launch { runMore(q, retry = true) }
        }
        if ((_state.value as? SearchState.Ready)?.query != q) _state.value = SearchState.Loading
        val got = try { MusicSearch.search(OkHttpGet, q) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        if (MusicSearch.normalize(_query.value) != q) return
        _state.value = if (got == null) SearchState.Failed(q) else SearchState.Ready(q, got.songs, got.albums)
    }

    fun toggleAlbum(guid: String) {
        _open.value = if (guid in _open.value) _open.value - guid else _open.value + guid
        if (guid in _open.value && guid !in _albumSongs.value) viewModelScope.launch { load(guid) }
    }

    /** Play Album: the album's songs in order, read first if they haven't been. */
    fun playAlbum(guid: String, play: (List<Song>) -> Unit) {
        viewModelScope.launch {
            val songs = _albumSongs.value[guid] ?: load(guid)
            if (songs.isNotEmpty()) play(songs)
        }
    }

    private fun albumOf(guid: String): MusicSearch.Album? =
        (_state.value as? SearchState.Ready)?.albums?.firstOrNull { it.guid == guid }
            ?: (_more.value as? MoreState.Ready)?.albums?.firstOrNull { it.guid == guid }

    /** An album's songs from its own feed (the artist's host, not OnlyBoosts), in the feed's order. */
    private suspend fun load(guid: String): List<Song> {
        val album = albumOf(guid) ?: return emptyList()
        _albumSongs.value = _albumSongs.value + (guid to null)
        // Read through Albums, which keeps the phone's copy an album plays from (and honors the site's exclusions).
        val songs = try {
            Albums.songs(getApplication(), AlbumRef(album.guid, album.title, album.artist.ifBlank { null }, album.artUrl, album.feedUrl)).orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        _albumSongs.value = _albumSongs.value + (guid to songs)
        return songs
    }

    companion object {
        const val DEBOUNCE_MS = 500L
        /** The one automatic retry of an outside index waits this long. */
        const val RETRY_MS = 1_500L
    }
}

@Composable
internal fun SearchScreen(
    vm: SearchViewModel,
    accountVm: AccountViewModel,
    playingId: String?,
    isPlaying: Boolean,
    /**
     * A found song, tapped: that song now, never the search's results as a list (Reed, 2026-12-29, in place of
     * 2026-12-21's list from that song).
     */
    onPlaySong: (Song) -> Unit,
    /** Play Album, or a tap on one of its songs: the album as a list, from the top or from that song. */
    onPlayAlbum: (guid: String, title: String, songIds: List<String>, startSongId: String?) -> Unit,
    onBoost: (Song) -> Unit,
    onAccount: () -> Unit,
    onClose: () -> Unit,
) {
    val query by vm.query.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val more by vm.more.collectAsStateWithLifecycle()
    val index by vm.index.collectAsStateWithLifecycle()
    val albumSongs by vm.albumSongs.collectAsStateWithLifecycle()
    val open by vm.open.collectAsStateWithLifecycle()
    val message by accountVm.message.collectAsStateWithLifecycle()
    val lists by accountVm.lists.collectAsStateWithLifecycle()
    val pending by accountVm.pending.collectAsStateWithLifecycle()
    val favorites by accountVm.favorites.collectAsStateWithLifecycle()
    lists; pending; favorites // read so the hearts follow the list and the taps still saving
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
    // The keyboard covers the screen from the window's foot, but this screen ends higher, above the tab bar and the
    // mini player, so only the part of the keyboard that reaches above this screen's foot is kept clear. imePadding()
    // counted the whole keyboard and left a blank band over it (Reed, 2026-12-22).
    val density = LocalDensity.current
    val keyboardHeight = WindowInsets.ime.getBottom(density)
    var belowThis by remember { mutableIntStateOf(0) }
    val keyboardOverlap = with(density) { (keyboardHeight - belowThis).coerceAtLeast(0).toDp() }

    Column(
        Modifier.fillMaxSize()
            .onGloballyPositioned { c -> belowThis = (c.findRootCoordinates().size.height - c.boundsInWindow().bottom).toInt().coerceAtLeast(0) }
            .background(MaterialTheme.colorScheme.background)
            .padding(bottom = keyboardOverlap),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close Search") }
            TextField(
                value = query, onValueChange = vm::setQuery, singleLine = true,
                placeholder = { Text("Songs, artists or albums") },
                trailingIcon = if (query.isEmpty()) null else {
                    { IconButton(onClick = { vm.setQuery(""); focus.requestFocus() }) { Icon(Icons.Filled.Close, contentDescription = "Clear") } }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.submit(); keyboard?.hide() }),
                shape = RoundedCornerShape(28.dp),
                colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                modifier = Modifier.weight(1f).focusRequester(focus),
            )
        }
        message?.let {
            val toAccount = when (it) {
                AccountViewModel.NEEDS_LOGIN -> "Log In"
                AccountViewModel.NEEDS_WRITING -> "Open Account"
                else -> null
            }
            Row(Modifier.padding(horizontal = 24.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f, fill = false))
                if (toAccount != null) TextButton(onClick = onAccount) { Text(toAccount) }
            }
        }
        // A few songs first, so the albums show under them without a long scroll (Reed, 2026-12-20: "here's your song
        // search results, and here's your album search results"); the rest of the songs on a tap.
        var allSongsFor by rememberSaveable { mutableStateOf<String?>(null) }
        var allIndexedFor by rememberSaveable { mutableStateOf<String?>(null) }
        var allAlbumsFor by rememberSaveable { mutableStateOf<String?>(null) }
        // An album found plays as an album: from the top, or from the song tapped, and stops at its end.
        val playAlbumSong: (Song) -> Unit = { song ->
            albumSongs[song.albumGuid]?.let { songs -> onPlayAlbum(song.albumGuid, song.album, songs.map { it.id }, song.id) }
        }
        val playWholeAlbum: (String) -> Unit = { guid ->
            vm.playAlbum(guid) { songs -> onPlayAlbum(guid, songs.first().album, songs.map { it.id }, null) }
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp), modifier = Modifier.fillMaxSize()) {
            when (val s = state) {
                SearchState.Idle -> item { Hint("Find songs and albums boosted on OnlyBoosts, plus songs from Music Index and albums from Podcast Index.") }
                SearchState.Loading -> item { Spinner() }
                is SearchState.Failed -> item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Hint("The search didn't answer.", Modifier.weight(1f))
                        TextButton(onClick = vm::submit) { Text("Try Again") }
                    }
                }
                is SearchState.Ready -> {
                    // Grouped by where results come from (Reed, 2026-12-22): OnlyBoosts' index, then Music Index, then
                    // Podcast Index, as the site groups them. Music Index's songs and Podcast Index's albums leave out
                    // what OnlyBoosts already lists; the boosted row, with its figures, is the one kept.
                    val ix = index
                    val indexed = if (ix is IndexState.Ready && ix.query == s.query) MusicSearch.notListed(s.songs, ix.songs) else emptyList()
                    val m = more
                    val listedAlbums = (s.albums.map { it.guid } + s.songs.map { it.albumGuid }).toSet()
                    val fromPodcastIndex = if (m is MoreState.Ready && m.query == s.query) m.albums.filter { it.guid !in listedAlbums } else emptyList()
                    val outside = s.query.length >= MusicSearch.OUTSIDE_MIN_CHARS
                    val songRow: @Composable (Song, String?) -> Unit = { song, publisher ->
                        SongResultRow(
                            song, now = song.id == playingId, isPlaying = isPlaying, fav = accountVm.isFavorite(song.id),
                            onPlay = { keyboard?.hide(); onPlaySong(song) },
                            onFavorite = { accountVm.toggleFavorite(song.id) },
                            onBoost = { keyboard?.hide(); onBoost(song) },
                            publisher = publisher,
                        )
                    }

                    item(key = "ObHeading") { SourceHeading("OnlyBoosts Index", first = true) }
                    if (s.songs.isEmpty() && s.albums.isEmpty()) {
                        item(key = "ObNone") { Hint("Nothing boosted on OnlyBoosts matches \u201c${s.query}\u201d.") }
                    }
                    if (s.songs.isNotEmpty()) {
                        item(key = "SongsHeading") { KindHeading("Songs") }
                        val allSongs = allSongsFor == s.query || s.songs.size <= FIRST_SONGS + 1
                        items(if (allSongs) s.songs else s.songs.take(FIRST_SONGS), key = { "Song" + it.id }) { songRow(it, null) }
                        if (!allSongs) item(key = "AllSongs") {
                            TextButton(onClick = { allSongsFor = s.query }) { Text("Show All ${s.songs.size} Songs") }
                        }
                    }
                    val allAlbums = allAlbumsFor == s.query || s.albums.size <= FIRST_SONGS + 1
                    albumSection(
                        "Albums", "D1", (if (allAlbums) s.albums else s.albums.take(FIRST_SONGS)).map { it.toRow() },
                        songsOf = { albumSongs[it] }, open = open, onToggle = vm::toggleAlbum,
                        playingId = playingId, isPlaying = isPlaying,
                        onPlaySong = playAlbumSong,
                        onPlayAlbum = playWholeAlbum,
                        heartOf = { albumHeart(accountVm, it) },
                    )
                    if (!allAlbums) item(key = "AllAlbums") {
                        TextButton(onClick = { allAlbumsFor = s.query }) { Text("Show All ${s.albums.size} Albums") }
                    }

                    if (outside) {
                        item(key = "MiHeading") { SourceHeading("Music Index") }
                        when {
                            ix is IndexState.Failed && ix.query == s.query -> item(key = "MiFailed") {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Hint("Music Index didn't answer.", Modifier.weight(1f))
                                    TextButton(onClick = vm::retryIndex) { Text("Try Again") }
                                }
                            }
                            ix !is IndexState.Ready || ix.query != s.query -> item(key = "MiLoading") { Spinner() }
                            indexed.isEmpty() -> item(key = "MiNone") { Hint("Music Index has no other songs for \u201c${s.query}\u201d.") }
                            else -> {
                                item(key = "MiSongs") { KindHeading("Songs") }
                                val allIndexed = allIndexedFor == s.query || indexed.size <= FIRST_SONGS + 1
                                items(if (allIndexed) indexed else indexed.take(FIRST_SONGS), key = { "Indexed" + it.id }) { songRow(it, ix.publishers[it.id]) }
                                if (!allIndexed) item(key = "AllIndexed") {
                                    TextButton(onClick = { allIndexedFor = s.query }) { Text("Show All ${indexed.size} Songs") }
                                }
                            }
                        }

                        item(key = "PiHeading") { SourceHeading("Podcast Index") }
                        when {
                            m is MoreState.Failed && m.query == s.query -> item(key = "PiFailed") {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Hint("Podcast Index didn't answer.", Modifier.weight(1f))
                                    TextButton(onClick = vm::retryMore) { Text("Try Again") }
                                }
                            }
                            m !is MoreState.Ready || m.query != s.query -> item(key = "PiLoading") { Spinner() }
                            fromPodcastIndex.isEmpty() -> item(key = "PiNone") { Hint("Podcast Index has no other albums for \u201c${s.query}\u201d.") }
                            else -> albumSection(
                                "Albums", "PI", fromPodcastIndex.map { it.toRow() },
                                songsOf = { albumSongs[it] }, open = open, onToggle = vm::toggleAlbum,
                                playingId = playingId, isPlaying = isPlaying,
                                onPlaySong = playAlbumSong,
                                onPlayAlbum = playWholeAlbum,
                                heartOf = { albumHeart(accountVm, it) },
                            )
                        }
                    }
                    item(key = "End") { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }
}

private fun MusicSearch.Album.toRow() = FavoritesRepository.Row(guid, title, artist.ifBlank { null }, artUrl)

/** A found song: a tap plays it; Favorite and Boost as in Recently Played. */
@Composable
private fun SongResultRow(
    song: Song, now: Boolean, isPlaying: Boolean, fav: Boolean, onPlay: () -> Unit, onFavorite: () -> Unit, onBoost: () -> Unit,
    /** Where a Music Index copy is published (Wavlake, the artist's own feed): one song can be in several. */
    publisher: String? = null,
) {
    val menuOpen = remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClickLabel = "Play ${song.title}", onClick = onPlay,
                onLongClickLabel = "More for ${song.title}", onLongClick = { menuOpen.value = true },
            )
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp))) {
            Artwork(song.artUrl, Modifier.matchParentSize())
            if (now) {
                Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.45f)))
                PlayingBars(isPlaying, Color.White, Modifier.align(Alignment.Center).size(20.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                song.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (now) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            val by = listOf(
                song.artist, song.album.takeIf { it.isNotBlank() && !it.equals(song.title, ignoreCase = true) },
                publisher?.takeIf { !it.equals(song.artist, ignoreCase = true) && !it.equals(song.album, ignoreCase = true) },
            ).filter { !it.isNullOrBlank() }.distinct().joinToString(" · ")
            if (by.isNotEmpty()) {
                Text(by, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(onClick = onFavorite) {
            Icon(
                if (fav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                contentDescription = if (fav) "Remove ${song.title} from Favorites" else "Favorite ${song.title}",
                tint = if (fav) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        }
        IconButton(onClick = onBoost) { Icon(Icons.Outlined.Bolt, contentDescription = "Boost ${song.title}") }
        SongMenuButton(song.forMenu(), menuOpen)
    }
}

/** Where a group of results comes from, in small capitals above what it holds, as the site shows it. */
@Composable
private fun SourceHeading(source: String, first: Boolean = false) {
    Spacer(Modifier.height(if (first) 8.dp else 28.dp))
    Text(
        source.uppercase(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp,
    )
}

/** Songs or Albums, under a source's heading. */
@Composable
private fun KindHeading(kind: String) {
    Spacer(Modifier.height(8.dp))
    Text(kind, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier.padding(vertical = 8.dp))

@Composable
private fun Spinner() = Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
    CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
}

/** How many songs a search shows before Show All. */
private const val FIRST_SONGS = 5
