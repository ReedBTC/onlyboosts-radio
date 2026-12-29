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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import social.onlyboosts.app.boost.OkHttpGet
import social.onlyboosts.app.data.AlbumRef
import social.onlyboosts.app.data.MusicSearch
import social.onlyboosts.app.data.PlaylistRepository
import social.onlyboosts.app.favorites.FavoritesRepository
import social.onlyboosts.app.radio.StationItem
import java.io.File

/**
 * Artists (Reed, 2026-12-23), built like Albums and Songs: Discover Artists, then the artists the member favorited.
 * An artist is a publisher feed (Wavlake mints one per artist, Fountain and RSS Blue one per uploader), favorited as
 * `podcast:publisher:guid:P` (docs/favorites.md). What OnlyBoosts knows of one comes from the site's artist lanes,
 * music only and boosted only, as on the website's Artists feed and /artist page.
 */
object Artists {
    @Serializable
    data class Artist(
        val guid: String,
        val title: String? = null,
        val img: String? = null,
        val art2: String? = null,
        /** How many albums of theirs OnlyBoosts lists. */
        val albums: Int = 0,
        /** Their place on the chart they were read from. */
        val rank: Int? = null,
    ) {
        val art get() = art2 ?: img
    }

    @Serializable
    data class Album(val guid: String, val title: String? = null, val img: String? = null, val art2: String? = null, val medium: String? = null)

    @Serializable
    private data class TopPage(val publishers: List<Artist> = emptyList(), val next_offset: Int? = null)

    @Serializable
    private data class Detail(val publisher: Artist? = null, val albums: List<Album> = emptyList())

    data class Top(val artists: List<Artist>, val next: Int?)
    data class Page(val artist: Artist, val albums: List<Album>)

    private val json = Json { ignoreUnknownKeys = true }
    private const val PAGE = 50
    /** Each answer is kept this long on the phone: the artist figures move slowly, and the server's reads cost. */
    private const val MAX_AGE_MS = 6 * 60 * 60 * 1000L

    /**
     * The top artists by the OnlyBoosts chart over [range] (the API's: 1w, 1m, 1y), fifty at a time; null when
     * OnlyBoosts didn't answer. The same address for a Discover card and the chart it opens, so both are one read.
     */
    suspend fun top(context: Context, offset: Int, range: String = "1y"): Top? = withContext(Dispatchers.IO) {
        val body = cached(context, "artists-top-$range-$offset.json",
            "${MusicSearch.origin}/api/v1/publishers?range=$range&sort=chart&limit=$PAGE&offset=$offset") ?: return@withContext null
        val page = try { json.decodeFromString<TopPage>(body) } catch (e: Exception) { return@withContext null }
        Top(page.publishers.filter { it.guid.isNotBlank() }, page.next_offset)
    }

    /**
     * Artists on OnlyBoosts whose name holds [query] (Reed, 2026-12-23: Discover Artists gets a search, as Songs and
     * Albums have). OnlyBoosts' own artists only: an artist page is OnlyBoosts' list of their albums, and Music Index
     * searches songs, not artists. Null when OnlyBoosts didn't answer.
     */
    suspend fun search(query: String): List<Artist>? = withContext(Dispatchers.IO) {
        val q = MusicSearch.normalize(query)
        val url = "${MusicSearch.origin}/api/v1/publishers?range=all&sort=chart&limit=50&q=${java.net.URLEncoder.encode(q, "UTF-8")}"
        val got = try { OkHttpGet.get(url, 2_000_000, 15_000) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        if (got?.status != 200 || got.body == null) return@withContext null
        try { json.decodeFromString<TopPage>(got.body).publishers.filter { it.guid.isNotBlank() } } catch (e: Exception) { null }
    }

    /**
     * One artist and their albums on OnlyBoosts, most sats first, less any the site excludes; null when unanswered.
     * An artist OnlyBoosts has not indexed (one named only by a favorite album's feed) has no albums listed.
     */
    suspend fun page(context: Context, artist: Artist): Page? = withContext(Dispatchers.IO) {
        val guid = artist.guid
        val body = cached(context, "artist-$guid.json", "${MusicSearch.origin}/api/v1/publishers/$guid") ?: return@withContext null
        if (body == NOT_FOUND) return@withContext Page(artist, emptyList())
        val d = try { json.decodeFromString<Detail>(body) } catch (e: Exception) { return@withContext null }
        val found = d.publisher ?: return@withContext null
        val excluded = PlaylistRepository(context.applicationContext).excludes().shows
        Page(found, d.albums.filter { it.guid !in excluded && (it.medium == null || it.medium.equals("music", ignoreCase = true)) })
    }

    @Serializable
    private data class Names(val fetchedAt: Long, val rows: Map<String, Artist>)

    /**
     * The names and pictures of the artists behind the favorites, from one ask of the site's favorites lookup (the
     * one the favorites themselves use), kept six hours; asked again sooner only for an artist it has not seen.
     */
    suspend fun named(context: Context, guids: List<String>): Map<String, Artist> = withContext(Dispatchers.IO) {
        if (guids.isEmpty()) return@withContext emptyMap()
        val file = File(dir(context), "favorite-artists.json")
        val kept = try { json.decodeFromString<Names>(file.readText()) } catch (e: Exception) { null }
        val fresh = kept != null && System.currentTimeMillis() - kept.fetchedAt < MAX_AGE_MS
        if (kept != null && fresh && guids.all { it in kept.rows }) return@withContext kept.rows
        val ask = guids.distinct().take(100)
        val got = try { FavoritesRepository(context.applicationContext).lookup(emptyList(), emptyList(), ask) } catch (e: Exception) { null }
            ?: return@withContext kept?.rows.orEmpty()
        // A guid the site could not name is kept as known-unnamed, so it is not asked for again until the copy ages.
        val rows = ask.associateWith { g -> got.publishers[g].let { n -> Artist(g, n?.title, n?.image) } }
        file.writeText(json.encodeToString(Names.serializer(), Names(System.currentTimeMillis(), rows)))
        rows
    }

    private const val NOT_FOUND = "\u0000not-found"

    private fun dir(context: Context) = File(context.applicationContext.cacheDir, "artists").apply { mkdirs() }

    /**
     * The phone's copy when fresh, else OnlyBoosts' answer (kept), else the last copy however old. [NOT_FOUND] when
     * OnlyBoosts does not know the artist.
     */
    private suspend fun cached(context: Context, name: String, url: String): String? {
        val file = File(dir(context), name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        if (file.isFile && System.currentTimeMillis() - file.lastModified() < MAX_AGE_MS) return file.readText()
        val got = try { OkHttpGet.get(url, 4_000_000, 15_000) } catch (e: Exception) { null }
        if (got != null && got.status == 200 && got.body != null) {
            file.writeText(got.body)
            return got.body
        }
        if (got?.status == 404) return NOT_FOUND
        return if (file.isFile) file.readText() else null
    }
}

/**
 * Discover Artists' search, kept while an artist opened from it is on screen, so Back returns to the results. A pause
 * in typing, as the other searches, then one ask; a newer query cancels the one before.
 */
class ArtistSearchViewModel : ViewModel() {
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query
    /** The query answered, and its artists; null artists when OnlyBoosts didn't answer. */
    private val _found = MutableStateFlow<Pair<String, List<Artists.Artist>?>?>(null)
    val found: StateFlow<Pair<String, List<Artists.Artist>?>?> = _found
    private var job: Job? = null

    fun setQuery(text: String) {
        val before = MusicSearch.normalize(_query.value)
        _query.value = text
        val q = MusicSearch.normalize(text)
        if (q == before) return
        job?.cancel()
        if (q.length < MusicSearch.MIN_CHARS) return
        job = viewModelScope.launch { delay(SearchViewModel.DEBOUNCE_MS); run(q) }
    }

    fun submit() {
        val q = MusicSearch.normalize(_query.value)
        if (q.length < MusicSearch.MIN_CHARS) return
        job?.cancel()
        job = viewModelScope.launch { run(q) }
    }

    private suspend fun run(q: String) {
        val got = Artists.search(q)
        if (MusicSearch.normalize(_query.value) == q) _found.value = q to got
    }
}

/** The routes inside the Library's Artists: Discover Artists, an artist, and an album opened from an artist. */
/**
 * An artist's page as an album's feed names it (`podcast:remoteItem medium="publisher"`), for the links to the artist
 * from Song Info and from an album's page (Reed, 2026-12-25 and 2026-12-27). Never a guess from the name alone.
 */
internal object ArtistLinks {
    /** A feed's guid, as an artist's address on OnlyBoosts carries it; anything else in the feed is not followed. */
    private val GUID = Regex("^[A-Za-z0-9-]{1,64}$")

    /** The artist, with the feed's name for them, else [shownName] until their page reads its own. */
    fun of(publisherGuid: String?, publisherTitle: String?, shownName: String?): Artists.Artist? {
        val guid = publisherGuid?.trim()?.takeIf { GUID.matches(it) } ?: return null
        return Artists.Artist(guid, publisherTitle ?: shownName?.trim()?.ifEmpty { null })
    }
}

internal object ArtistRoutes {
    const val DISCOVER = "discover-artists"
    private const val ARTIST = "artist:"
    private val json = Json { ignoreUnknownKeys = true }
    fun artist(a: Artists.Artist) = ARTIST + json.encodeToString(Artists.Artist.serializer(), a)
    fun artistOf(route: String): Artists.Artist? =
        route.takeIf { it.startsWith(ARTIST) }?.let { try { json.decodeFromString(Artists.Artist.serializer(), it.removePrefix(ARTIST)) } catch (e: Exception) { null } }

    /**
     * The artist whose page is just under the top of [stack], by guid (a route also carries their rank and pictures,
     * which a link read from a feed doesn't): an album opened from that artist's page links back to it with Back.
     */
    fun artistUnderTop(stack: List<String>): String? = stack.dropLast(1).lastOrNull()?.let(::artistOf)?.guid
}

/** The heart on an artist: always offered, as the site's artist hearts are. */
@Composable
internal fun artistHeart(vm: AccountViewModel, guid: String): HeartChoice? =
    feedHeart(vm, offered = true, isOn = { vm.isArtistFavorite(guid) }, toggle = { vm.toggleArtistFavorite(guid) })

/** The Library's Artists: Discover Artists, then Favorite Artists, each with its heart. */
@Composable
internal fun LibraryArtists(
    accountVm: AccountViewModel,
    stack: List<String>,
    onNavigate: (List<String>) -> Unit,
    /** An album opened from an artist's page: its screen, with Back to the artist. */
    albumScreen: @Composable (AlbumRef, onBack: () -> Unit) -> Unit,
    onAccount: () -> Unit,
) {
    val top = stack.lastOrNull()
    val back = { onNavigate(stack.dropLast(1)) }
    val open: (Artists.Artist) -> Unit = { onNavigate(stack + ArtistRoutes.artist(it)) }
    val openAlbum: (AlbumRef) -> Unit = { onNavigate(stack + AlbumRoutes.album(it)) }
    top?.let(AlbumRoutes::refOf)?.let { albumScreen(it, back); return }
    top?.let(ArtistRoutes::artistOf)?.let { ArtistScreen(accountVm, it, onBack = back, onOpenAlbum = openAlbum); return }
    val search: ArtistSearchViewModel = viewModel()
    if (top == ArtistRoutes.DISCOVER) { DiscoverArtists(accountVm, search, onBack = back, onOpen = open); return }

    val favorites by accountVm.favorites.collectAsStateWithLifecycle()
    val note: @Composable (String) -> Unit = {
        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    LazyColumn(contentPadding = PaddingValues(20.dp, 8.dp, 20.dp, 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "top") {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { search.setQuery(""); onNavigate(stack + ArtistRoutes.DISCOVER) }
                    .padding(vertical = 10.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Explore, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Discover Artists", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    Text("The top artists of the past year", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(16.dp))
            Text("Favorite Artists", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
        }
        when (val f = favorites) {
            FavoritesState.LoggedOut -> item(key = "out") {
                note("Log in and the artists you favorite are kept here.")
                TextButton(onClick = onAccount) { Text("Log In") }
            }
            FavoritesState.Loading -> item(key = "loading") { note("Reading your favorites from the relays") }
            is FavoritesState.Failed -> item(key = "failed") {
                note(f.message)
                TextButton(onClick = { accountVm.refreshFavorites() }) { Text("Try Again") }
            }
            is FavoritesState.Loaded -> {
                val rows = f.snapshot.artists
                if (rows.isEmpty()) item(key = "none") { note("Tap the heart on an artist and they are kept here.") }
                items(rows, key = { "a" + it.key }) { row ->
                    ArtistRow(row.title, null, row.image, artistHeart(accountVm, row.key)) {
                        open(Artists.Artist(row.key, row.title, row.image))
                    }
                }
            }
        }
    }
}

/**
 * Discover Artists: the artists behind the member's favorite albums and songs (Reed, 2026-12-23), then the top artists
 * of the past year, fifty more each time the list's end is reached. Each artist once, in the first section it is in.
 */
@Composable
private fun DiscoverArtists(accountVm: AccountViewModel, search: ArtistSearchViewModel, onBack: () -> Unit, onOpen: (Artists.Artist) -> Unit) {
    val context = LocalContext.current
    val favorites by accountVm.favorites.collectAsStateWithLifecycle()
    val behind = (favorites as? FavoritesState.Loaded)?.snapshot?.favoriteArtists.orEmpty()
    val named by produceState(emptyMap<String, Artists.Artist>(), behind.map { it.guid }) {
        value = Artists.named(context, behind.map { it.guid })
    }
    val mine = behind.map { b ->
        val n = named[b.guid]
        Artists.Artist(b.guid, n?.title ?: b.title, n?.img) to b.favorites
    }
    val mineGuids = mine.mapTo(HashSet()) { it.first.guid }
    val query by search.query.collectAsStateWithLifecycle()
    val found by search.found.collectAsStateWithLifecycle()
    val q = MusicSearch.normalize(query)
    val scope = rememberCoroutineScope()
    var shown by remember { mutableStateOf<List<Artists.Artist>>(emptyList()) }
    var next by remember { mutableStateOf<Int?>(0) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun more() {
        val at = next ?: return
        if (loading) return
        loading = true; failed = false
        scope.launch {
            val got = Artists.top(context, at)
            loading = false
            if (got == null) { failed = true; return@launch }
            val have = shown.mapTo(HashSet()) { it.guid }
            shown = shown + got.artists.filter { it.guid !in have }
            next = got.next
        }
    }
    LaunchedEffect(Unit) { if (shown.isEmpty()) more() }
    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "top") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                Spacer(Modifier.width(4.dp))
                Text("Discover Artists", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = query, onValueChange = search::setQuery,
                placeholder = { Text("Search artists") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true, shape = RoundedCornerShape(28.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search.submit() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (q.length >= MusicSearch.MIN_CHARS) {
            item(key = "foundHeading") { SectionHeading("Artists Matching \u201c$q\u201d") }
            val r = found
            val list = r?.second
            when {
                r == null || r.first != q -> item(key = "searching") {
                    Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
                list == null -> item(key = "searchFailed") {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Couldn't search just now.", modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = search::submit) { Text("Try Again") }
                    }
                }
                list.isEmpty() -> item(key = "searchNone") {
                    Text("No artist on OnlyBoosts matches that.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                }
                else -> items(list, key = { "s" + it.guid }) { a ->
                    ArtistRow(a.title ?: "Unknown artist", albumsLine(a.albums), a.art, artistHeart(accountVm, a.guid)) { onOpen(a) }
                }
            }
            return@LazyColumn
        }
        if (mine.isNotEmpty()) {
            item(key = "mineHeading") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f, fill = false)) { SectionHeading("Artists From Your Favorite Music") }
                    AboutRecommendedArtistsButton(Modifier.padding(top = 12.dp))
                }
            }
            items(mine, key = { "f" + it.first.guid }) { (a, n) ->
                ArtistRow(a.title ?: "Unknown artist", if (n == 1) "1 of your favorites" else "$n of your favorites", a.art, artistHeart(accountVm, a.guid)) { onOpen(a) }
            }
        }
        item(key = "topHeading") { SectionHeading("Top Artists Of The Past Year") }
        items(shown.filter { it.guid !in mineGuids }, key = { "t" + it.guid }) { a ->
            ArtistRow(a.title ?: "Unknown artist", albumsLine(a.albums), a.art, artistHeart(accountVm, a.guid)) { onOpen(a) }
        }
        item(key = "foot") {
            when {
                loading -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
                failed -> Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Couldn't read the artists. Check your connection.", modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { more() }) { Text("Try Again") }
                }
                // Reaching the end of what is shown reads the next fifty.
                next != null -> LaunchedEffect(next, shown.size) { more() }
                else -> Text("That's every artist on the chart for the past year.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

/** One artist: who they are, their heart, then their albums on OnlyBoosts, each opening its own screen. */
@Composable
internal fun ArtistScreen(accountVm: AccountViewModel, artist: Artists.Artist, onBack: () -> Unit, onOpenAlbum: (AlbumRef) -> Unit) {
    val context = LocalContext.current
    var attempt by rememberSaveable { mutableIntStateOf(0) }
    val page by produceState<Artists.Page?>(null, artist.guid, attempt) { value = Artists.page(context, artist) }
    var tried by remember { mutableStateOf(false) }
    LaunchedEffect(page) { if (page == null) { kotlinx.coroutines.delay(15_000); tried = true } }
    val who = page?.artist ?: artist
    val name = who.title ?: artist.title ?: "Unknown artist"
    val heart = artistHeart(accountVm, artist.guid)
    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "top") {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                Artwork(who.art ?: artist.art, Modifier.size(120.dp).clip(CircleShape))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    page?.let { Text(albumsLine(it.albums.size).orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                heart?.let { HeartButton(it, Modifier.size(48.dp)) }
            }
            Text(
                "Albums", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 20.dp, bottom = 4.dp),
            )
        }
        val p = page
        if (p == null) {
            item(key = "loading") {
                if (tried) Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Couldn't reach OnlyBoosts. Check your connection.", modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { tried = false; attempt++ }) { Text("Try Again") }
                } else Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            return@LazyColumn
        }
        if (p.albums.isEmpty()) item(key = "none") {
            Text("OnlyBoosts lists no albums of theirs yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(p.albums, key = { "al" + it.guid }) { a ->
            val ref = AlbumRef(a.guid, a.title?.takeIf { it.isNotBlank() } ?: "Untitled album", name, a.art2 ?: a.img)
            PlaylistRow(
                title = ref.title, subtitle = null, art = ref.artUrl, dimmed = false,
                onClick = { onOpenAlbum(ref) }, heart = albumHeart(accountVm, a.guid), station = StationItem.album(ref),
            )
        }
    }
}

@Composable
private fun SectionHeading(text: String) = Text(
    text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
)

internal fun albumsLine(n: Int): String? = when {
    n <= 0 -> null
    n == 1 -> "1 album"
    else -> "%,d albums".format(n)
}

/** An artist in a list: their picture in a circle, as artists are shown elsewhere, their name, and their heart. */
@Composable
internal fun ArtistRow(title: String, subtitle: String?, art: String?, heart: HeartChoice?, rank: Int? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Open $title", onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        rank?.let { RankNumber(it) }
        Artwork(art, Modifier.size(56.dp).clip(CircleShape))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
        }
        heart?.let { HeartButton(it, Modifier.size(44.dp)) }
    }
}
