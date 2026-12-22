package social.onlyboosts.app.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.OutlinedButton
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

sealed interface MoreState {
    data object NotAsked : MoreState
    data object Loading : MoreState
    data class Ready(val albums: List<MusicSearch.Album>) : MoreState
    data object Failed : MoreState
}

/** Music Index's songs for the search shown (Reed, 2026-12-22), asked alongside OnlyBoosts' own. */
sealed interface IndexState {
    data object Idle : IndexState
    data class Loading(val query: String) : IndexState
    data class Ready(val query: String, val songs: List<Song>, val publishers: Map<String, String>) : IndexState
    data class Failed(val query: String) : IndexState
}

/**
 * Search on Home (Reed, 2026-12-18): it searches once typing pauses for half a second with at least two letters, or
 * at once on the keyboard's Search key; Podcast Index only when the listener asks for more albums (OB-web's ask).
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
        asking?.cancel(); _more.value = MoreState.NotAsked
        searching?.cancel(); indexing?.cancel()
        if (q.length < MusicSearch.MIN_CHARS) { _state.value = SearchState.Idle; _index.value = IndexState.Idle; return }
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
        if (q.length < MusicSearch.MIN_CHARS) return
        indexing?.cancel()
        indexing = viewModelScope.launch { runIndex(q) }
    }

    private suspend fun runIndex(q: String) {
        if ((_index.value as? IndexState.Ready)?.query != q) _index.value = IndexState.Loading(q)
        val got = try { MusicSearch.musicIndex(OkHttpGet, q) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        if (MusicSearch.normalize(_query.value) != q) return
        _index.value = if (got == null || !got.ok) IndexState.Failed(q) else IndexState.Ready(q, got.songs, got.publishers)
    }

    private suspend fun run(q: String) {
        // Music Index is asked at the same moment and shows when it answers; a newer search cancels both.
        indexing?.cancel()
        indexing = viewModelScope.launch { runIndex(q) }
        if ((_state.value as? SearchState.Ready)?.query != q) _state.value = SearchState.Loading
        val got = try { MusicSearch.search(OkHttpGet, q) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        if (MusicSearch.normalize(_query.value) != q) return
        _state.value = if (got == null) SearchState.Failed(q) else SearchState.Ready(q, got.songs, got.albums)
    }

    /** More albums, from Podcast Index; asked only when the listener taps for them. */
    fun askMore() {
        val ready = _state.value as? SearchState.Ready ?: return
        asking?.cancel()
        _more.value = MoreState.Loading
        asking = viewModelScope.launch {
            val shown = ready.albums.map { it.guid } + ready.songs.map { it.albumGuid }
            val got = try { MusicSearch.more(OkHttpGet, ready.query, shown) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            if ((_state.value as? SearchState.Ready)?.query != ready.query) return@launch
            _more.value = if (got == null || !got.ok) MoreState.Failed else MoreState.Ready(got.albums)
        }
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
    }
}

@Composable
internal fun SearchScreen(
    vm: SearchViewModel,
    accountVm: AccountViewModel,
    playingId: String?,
    isPlaying: Boolean,
    /** A found song, tapped: the songs found, as a list from that song (Reed, 2026-12-21). */
    onPlayList: (title: String, songs: List<Song>, start: Song) -> Unit,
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
        // An album found plays as an album: from the top, or from the song tapped, and stops at its end.
        val playAlbumSong: (Song) -> Unit = { song ->
            albumSongs[song.albumGuid]?.let { songs -> onPlayAlbum(song.albumGuid, song.album, songs.map { it.id }, song.id) }
        }
        val playWholeAlbum: (String) -> Unit = { guid ->
            vm.playAlbum(guid) { songs -> onPlayAlbum(guid, songs.first().album, songs.map { it.id }, null) }
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp), modifier = Modifier.fillMaxSize()) {
            when (val s = state) {
                SearchState.Idle -> item { Hint("Find songs and albums that have been boosted on OnlyBoosts. Music Index finds more songs, and Podcast Index more albums.") }
                SearchState.Loading -> item { Spinner() }
                is SearchState.Failed -> item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Hint("The search didn't answer.", Modifier.weight(1f))
                        TextButton(onClick = vm::submit) { Text("Try Again") }
                    }
                }
                is SearchState.Ready -> {
                    // Music Index's songs for this same search, less any OnlyBoosts already listed.
                    val ix = index
                    val indexed = if (ix is IndexState.Ready && ix.query == s.query) MusicSearch.notListed(s.songs, ix.songs) else emptyList()
                    // A song tapped plays every song found, OnlyBoosts' first, from that song.
                    val everySong = s.songs + indexed
                    if (s.songs.isEmpty() && s.albums.isEmpty()) {
                        item { Hint("Nothing boosted on OnlyBoosts matches “${s.query}”.") }
                    }
                    if (s.songs.isNotEmpty()) {
                        item(key = "SongsHeading") {
                            Spacer(Modifier.height(8.dp))
                            Text("Songs", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                        }
                        val allSongs = allSongsFor == s.query || s.songs.size <= FIRST_SONGS + 1
                        items(if (allSongs) s.songs else s.songs.take(FIRST_SONGS), key = { "Song" + it.id }) { song ->
                            SongResultRow(
                                song, now = song.id == playingId, isPlaying = isPlaying, fav = accountVm.isFavorite(song.id),
                                onPlay = { keyboard?.hide(); onPlayList("Songs Matching \u201c${s.query}\u201d", everySong, song) },
                                onFavorite = { accountVm.toggleFavorite(song.id) },
                                onBoost = { keyboard?.hide(); onBoost(song) },
                            )
                        }
                    }
                    if (allSongsFor != s.query && s.songs.size > FIRST_SONGS + 1) {
                        item(key = "AllSongs") {
                            TextButton(onClick = { allSongsFor = s.query }) { Text("Show All ${s.songs.size} Songs") }
                        }
                    }
                    // Songs nobody has boosted yet, named by their source as Podcast Index's albums are (Reed, 2026-12-22).
                    when {
                        ix is IndexState.Loading && ix.query == s.query -> item(key = "IndexLoading") {
                            Spacer(Modifier.height(16.dp))
                            Text("From Music Index", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Spinner()
                        }
                        ix is IndexState.Failed && ix.query == s.query -> item(key = "IndexFailed") {
                            Spacer(Modifier.height(16.dp))
                            Text("From Music Index", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Hint("Music Index didn't answer.", Modifier.weight(1f))
                                TextButton(onClick = vm::retryIndex) { Text("Try Again") }
                            }
                        }
                        ix is IndexState.Ready && indexed.isNotEmpty() -> {
                            item(key = "IndexHeading") {
                                Spacer(Modifier.height(16.dp))
                                Text("From Music Index", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(4.dp))
                            }
                            val allIndexed = allIndexedFor == s.query || indexed.size <= FIRST_SONGS + 1
                            items(if (allIndexed) indexed else indexed.take(FIRST_SONGS), key = { "Indexed" + it.id }) { song ->
                                SongResultRow(
                                    song, now = song.id == playingId, isPlaying = isPlaying, fav = accountVm.isFavorite(song.id),
                                    onPlay = { keyboard?.hide(); onPlayList("Songs Matching \u201c${s.query}\u201d", everySong, song) },
                                    onFavorite = { accountVm.toggleFavorite(song.id) },
                                    onBoost = { keyboard?.hide(); onBoost(song) },
                                    publisher = ix.publishers[song.id],
                                )
                            }
                            if (!allIndexed) item(key = "AllIndexed") {
                                TextButton(onClick = { allIndexedFor = s.query }) { Text("Show All ${indexed.size} Songs") }
                            }
                        }
                    }
                    if (s.albums.isEmpty() && (s.songs.isNotEmpty() || indexed.isNotEmpty())) {
                        item(key = "NoAlbums") {
                            Spacer(Modifier.height(16.dp))
                            Text("Albums", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            Hint("No albums on OnlyBoosts match “${s.query}”. Podcast Index may have one.")
                        }
                    }
                    albumSection(
                        "Albums", "D1", s.albums.map { it.toRow() },
                        songsOf = { albumSongs[it] }, open = open, onToggle = vm::toggleAlbum,
                        playingId = playingId, isPlaying = isPlaying,
                        onPlaySong = playAlbumSong,
                        onPlayAlbum = playWholeAlbum,
                    )
                    when (val m = more) {
                        MoreState.NotAsked -> item(key = "More") {
                            Spacer(Modifier.height(16.dp))
                            OutlinedButton(onClick = vm::askMore) { Text("More Albums From Podcast Index") }
                        }
                        MoreState.Loading -> item(key = "MoreLoading") { Spinner() }
                        MoreState.Failed -> item(key = "MoreFailed") {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Hint("Podcast Index didn't answer.", Modifier.weight(1f))
                                TextButton(onClick = vm::askMore) { Text("Try Again") }
                            }
                        }
                        is MoreState.Ready -> if (m.albums.isEmpty()) {
                            item(key = "MoreNone") { Spacer(Modifier.height(16.dp)); Hint("Podcast Index has no other albums for “${s.query}”.") }
                        } else {
                            albumSection(
                                "From Podcast Index", "PI", m.albums.map { it.toRow() },
                                songsOf = { albumSongs[it] }, open = open, onToggle = vm::toggleAlbum,
                                playingId = playingId, isPlaying = isPlaying,
                                onPlaySong = playAlbumSong,
                                onPlayAlbum = playWholeAlbum,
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
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Play ${song.title}", onClick = onPlay)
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
    }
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
