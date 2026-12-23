package social.onlyboosts.app.data

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import social.onlyboosts.app.boost.HttpGet
import java.net.URLEncoder

/**
 * Music search (Reed, 2026-12-18): songs and albums from OnlyBoosts' index, then albums from Podcast Index when the
 * listener asks for more. Through `/api/v1/search` with `medium=music`, which OB-web built for the app: it reads only
 * the rows that match, so searching as the listener types is affordable (OB-web, 2026-12-18). The index holds only
 * songs someone has boosted; Podcast Index finds albums, never single songs. The site's exclude list is applied
 * server-side on every path. Answers are kept in memory for the session, per query.
 */
object MusicSearch {
    /** Where searches go. Debug builds may point this at the site's preview to test an API change before it ships. */
    @Volatile var origin = "https://onlyboosts.social"
    const val MIN_CHARS = 2
    /** Music Index and Podcast Index are asked from three characters: at two they mostly answer noise (OB-web, 2026-12-22). */
    const val OUTSIDE_MIN_CHARS = 3
    private const val SONGS = 30
    /**
     * Albums a search lists, on Home and in Discover alike: the same request, so the same albums (Reed, 2026-12-21).
     * The site leaves singles out of it (medium=music); their songs are among the songs.
     */
    private const val ALBUMS = 30
    private const val CAP = 1_000_000
    private const val TIMEOUT_MS = 15_000L
    private val json = Json { ignoreUnknownKeys = true }

    data class Album(val guid: String, val title: String, val artist: String, val artUrl: String?, val feedUrl: String?)
    data class Results(val songs: List<Song>, val albums: List<Album>)
    /** Podcast Index's albums; [ok] false when it didn't answer (worth trying again). */
    data class More(val ok: Boolean, val albums: List<Album>)
    /**
     * Songs from Music Index; [ok] false when it couldn't be asked (worth trying again), never "no results".
     * [publishers]: each song's feed publisher by song id (e.g. Wavlake), which tells copies of one song apart.
     */
    data class Indexed(val ok: Boolean, val songs: List<Song>, val publishers: Map<String, String> = emptyMap())

    private val results = object : LinkedHashMap<String, Results>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Results>?) = size > 40
    }
    private val albumResults = object : LinkedHashMap<String, List<Album>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Album>>?) = size > 40
    }
    private val more = object : LinkedHashMap<String, More>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, More>?) = size > 20
    }
    private val indexed = object : LinkedHashMap<String, Indexed>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Indexed>?) = size > 40
    }

    /** The query as it is sent and cached: trimmed, with runs of spaces folded. */
    fun normalize(q: String) = q.trim().replace(Regex("\\s+"), " ")

    fun url(type: String, q: String, limit: Int): String =
        "$origin/api/v1/search?q=${URLEncoder.encode(q, "UTF-8")}&type=$type&medium=music&limit=$limit"

    /** Songs and albums from OnlyBoosts, or null when the search didn't answer. */
    suspend fun search(http: HttpGet, query: String): Results? {
        val q = normalize(query)
        if (q.length < MIN_CHARS) return Results(emptyList(), emptyList())
        synchronized(results) { results[q.lowercase()] }?.let { return it }
        val got = coroutineScope {
            val songs = async { http.get(url("episodes", q, SONGS), CAP, TIMEOUT_MS) }
            val albums = async { http.get(url("podcasts", q, ALBUMS), CAP, TIMEOUT_MS) }
            val s = songs.await(); val a = albums.await()
            if (s.status != 200 || s.body == null) return@coroutineScope null
            Results(parseSongs(s.body), if (a.status == 200 && a.body != null) parseAlbums(a.body) else emptyList())
        } ?: return null
        synchronized(results) { results[q.lowercase()] = got }
        return got
    }

    /**
     * Albums alone, for Discover Albums' search box (Reed: "search is going to be key"): OnlyBoosts' own albums, singles
     * left out by the site (medium=music). Null when the search didn't answer.
     */
    suspend fun albums(http: HttpGet, query: String): List<Album>? {
        val q = normalize(query)
        if (q.length < MIN_CHARS) return emptyList()
        synchronized(albumResults) { albumResults[q.lowercase()] }?.let { return it }
        val a = http.get(url("podcasts", q, ALBUMS), CAP, TIMEOUT_MS)
        if (a.status != 200 || a.body == null) return null
        val got = parseAlbums(a.body)
        synchronized(albumResults) { albumResults[q.lowercase()] = got }
        return got
    }

    private val songResults = object : LinkedHashMap<String, List<Song>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Song>>?) = size > 40
    }

    /**
     * Songs alone, for Discover Songs' search box (Reed, 2026-12-23: songs only there, no albums): OnlyBoosts' own songs.
     * Null when the search didn't answer. Podcast Index has no song search, so Music Index is the other lane.
     */
    suspend fun songs(http: HttpGet, query: String): List<Song>? {
        val q = normalize(query)
        if (q.length < MIN_CHARS) return emptyList()
        synchronized(songResults) { songResults[q.lowercase()] }?.let { return it }
        val r = http.get(url("episodes", q, SONGS), CAP, TIMEOUT_MS)
        if (r.status != 200 || r.body == null) return null
        val got = parseSongs(r.body)
        synchronized(songResults) { songResults[q.lowercase()] = got }
        return got
    }

    /** Albums from Podcast Index, less any in [shown]; the search screen leaves out those OnlyBoosts already lists. */
    suspend fun more(http: HttpGet, query: String, shown: Collection<String>): More {
        val q = normalize(query)
        val got = synchronized(more) { more[q.lowercase()] } ?: run {
            val r = http.get(url("podcast-index", q, 20), CAP, TIMEOUT_MS)
            val parsed = if (r.status == 200 && r.body != null) parseMore(r.body) else More(false, emptyList())
            // A failed answer is never kept, so trying again asks again.
            if (parsed.ok) synchronized(more) { more[q.lowercase()] = parsed }
            parsed
        }
        return got.copy(albums = got.albums.filter { it.guid !in shown })
    }

    /**
     * Songs nobody has boosted yet, from Music Index (musicindex.org, Hey Citizen's open index; Reed, 2026-12-22),
     * through the site's `type=musicindex` lane, never musicindex.org itself: the site applies the exclude list and
     * caches per query, so asking on every pause in typing is fine (OB-back, OB-web). Rows carry no figures and no feed
     * address, on purpose: a boost pays by the song's guids through /api/value, never by anything from Music Index.
     */
    suspend fun musicIndex(http: HttpGet, query: String): Indexed {
        val q = normalize(query)
        if (q.length < MIN_CHARS) return Indexed(true, emptyList())
        synchronized(indexed) { indexed[q.lowercase()] }?.let { return it }
        val r = http.get(url("musicindex", q, SONGS), CAP, TIMEOUT_MS)
        val got = if (r.status == 200 && r.body != null) parseMusicIndex(r.body) else Indexed(false, emptyList())
        // A failed answer is never kept, so trying again asks again.
        if (got.ok) synchronized(indexed) { indexed[q.lowercase()] = got }
        return got
    }

    /** Music Index's songs that OnlyBoosts didn't already list (the same album and song): the boosted row, with its figures, wins. */
    fun notListed(boosted: List<Song>, indexed: List<Song>): List<Song> {
        val shown = boosted.mapTo(HashSet()) { it.id }
        return indexed.filter { it.id !in shown }
    }

    @Serializable private data class Show(
        val guid: String? = null, val title: String? = null, val img: String? = null, val art2: String? = null,
        val feed: String? = null, val medium: String? = null, val author: String? = null,
    )
    @Serializable private data class Episode(
        val guid: String? = null, val title: String? = null, val img: String? = null, val url: String? = null,
        val show: Show? = null, val sats: Long? = null, val boosts: Int? = null, val boosters: Int? = null,
        val publisher: String? = null,
    )
    @Serializable private data class EpisodesPage(val episodes: List<Episode> = emptyList())
    /** No `ok` means an answer from something other than the Music Index lane: treated as not answered. */
    @Serializable private data class IndexPage(val ok: Boolean = false, val type: String? = null, val episodes: List<Episode> = emptyList())
    @Serializable private data class PodcastsPage(val ok: Boolean = true, val podcasts: List<Show> = emptyList())

    private fun web(u: String?) = u?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

    internal fun parseSongs(body: String): List<Song> {
        val page = try { json.decodeFromString<EpisodesPage>(body) } catch (e: Exception) { return emptyList() }
        return songsOf(page.episodes)
    }

    internal fun parseMusicIndex(body: String): Indexed {
        val page = try { json.decodeFromString<IndexPage>(body) } catch (e: Exception) { return Indexed(false, emptyList()) }
        if (!page.ok || page.type != "musicindex") return Indexed(false, emptyList())
        val songs = songsOf(page.episodes)
        val publishers = page.episodes.mapNotNull { e ->
            val id = Song.idOf(e.show?.guid?.trim().orEmpty(), e.guid?.trim().orEmpty())
            e.publisher?.trim()?.takeIf { it.isNotEmpty() }?.let { id to it }
        }.toMap()
        return Indexed(true, songs, publishers.filterKeys { k -> songs.any { it.id == k } })
    }

    private fun songsOf(episodes: List<Episode>): List<Song> {
        return episodes.mapNotNull { e ->
            val show = e.show ?: return@mapNotNull null
            // Music only, always: a row the API didn't mark as music (an older API that ignored medium=) is dropped.
            if (show.medium != "music") return@mapNotNull null
            val itemGuid = e.guid?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val albumGuid = show.guid?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val audio = web(e.url) ?: return@mapNotNull null
            Song(
                itemGuid = itemGuid, albumGuid = albumGuid,
                title = e.title?.trim().orEmpty().ifEmpty { "Untitled" },
                artist = show.author?.trim().orEmpty(), album = show.title?.trim().orEmpty(),
                artUrl = web(e.img) ?: web(show.img), audioUrl = audio,
                sats = e.sats, boosts = e.boosts, boosters = e.boosters, feedUrl = web(show.feed),
            )
        }.distinctBy { it.id }
    }

    private fun albumsOf(rows: List<Show>): List<Album> = rows.mapNotNull { p ->
        if (p.medium != "music") return@mapNotNull null
        val guid = p.guid?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        Album(guid, p.title?.trim().orEmpty().ifEmpty { "Untitled" }, p.author?.trim().orEmpty(), web(p.art2) ?: web(p.img), web(p.feed))
    }.distinctBy { it.guid }

    internal fun parseAlbums(body: String): List<Album> =
        try { albumsOf(json.decodeFromString<PodcastsPage>(body).podcasts) } catch (e: Exception) { emptyList() }

    internal fun parseMore(body: String): More = try {
        val page = json.decodeFromString<PodcastsPage>(body)
        More(page.ok, if (page.ok) albumsOf(page.podcasts) else emptyList())
    } catch (e: Exception) {
        More(false, emptyList())
    }
}
