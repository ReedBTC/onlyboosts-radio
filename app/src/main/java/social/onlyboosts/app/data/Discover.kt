package social.onlyboosts.app.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import social.onlyboosts.app.BuildConfig
import social.onlyboosts.app.boost.HttpGet
import social.onlyboosts.app.boost.OkHttpGet
import java.io.File

/** An album in Discover Albums: recommended, from the chart or from search. Feed text, shown as text. */
@Serializable
data class DiscoverAlbum(
    val guid: String,
    val title: String,
    val artist: String,
    val artUrl: String?,
    /** Its RSS address, where the site gave it; null means it is looked up when the album is opened. */
    val feedUrl: String?,
    /** The artist's publisher guid, where the chart gives it; null is "no artist known", never a match. */
    val publisher: String? = null,
    /** How many of the member's favorite songs it holds, for Albums From Your Favorite Songs; 0 elsewhere. */
    val favoriteSongs: Int = 0,
    /** A feed of one song, where the site says so (New and Noteworthy Music); false where it doesn't. */
    val single: Boolean = false,
) {
    fun ref() = AlbumRef(guid, title, artist.ifBlank { null }, artUrl, feedUrl)
}

/**
 * The top albums of the past 365 days (Reed, 2026-12-20: fill in after the recommended albums "with the top albums of
 * the year... load 50 more, load 50 more"). The site's Albums chart, singles already left out: 50 at a time, a page
 * read only when the listener scrolls to it and kept on the phone for six hours. The address is always the same
 * for a page, so every listener shares the website's cached copy of it (OB-web, 2026-12-20).
 */
class TopAlbums(
    private val dir: File,
    private val http: HttpGet = OkHttpGet,
    private val origin: String = BuildConfig.API_ORIGIN,
    /** The chart's period, the API's `range`: Discover Albums reads the past year, Discover's charts each period. */
    private val range: String = "1y",
    private val now: () -> Long = System::currentTimeMillis,
) {
    constructor(context: Context, range: String = "1y") : this(File(context.filesDir, "discover"), range = range)

    data class Page(val albums: List<DiscoverAlbum>, val next: Int?)

    /** The page at [offset], from the phone when it is fresh; null when it could not be read and the phone has none. */
    suspend fun page(offset: Int): Page? = withContext(Dispatchers.IO) {
        val f = File(dir, "top-$range-$offset.json")
        val saved = try { json.decodeFromString(Saved.serializer(), f.readText()) } catch (e: Exception) { null }
        if (saved != null && now() - saved.fetchedAt < MAX_AGE_MS) return@withContext saved.page()
        val r = try { http.get(url(offset), CAP, TIMEOUT_MS) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        val fresh = r?.takeIf { it.status == 200 }?.body?.let(::parse) ?: return@withContext saved?.page()
        try {
            dir.mkdirs()
            val tmp = File(dir, f.name + ".tmp")
            tmp.writeText(json.encodeToString(Saved.serializer(), Saved(now(), fresh.albums, fresh.next)))
            if (!tmp.renameTo(f)) { f.writeText(tmp.readText()); tmp.delete() }
        } catch (e: Exception) {
            // Not kept: the page still shows now.
        }
        fresh
    }

    internal fun url(offset: Int) = "$origin/api/v1/podcasts?medium=music&sort=chart&range=$range&limit=$PAGE" + (if (offset > 0) "&offset=$offset" else "")

    @Serializable
    private data class Saved(val fetchedAt: Long, val albums: List<DiscoverAlbum>, val next: Int?) {
        fun page() = Page(albums, next)
    }

    @Serializable
    private data class Row(
        val guid: String? = null, val title: String? = null, val img: String? = null, val art2: String? = null,
        val feed: String? = null, val medium: String? = null, val author: String? = null, val publisher: String? = null,
        val single: Boolean? = null,
    )

    @Serializable
    private data class Answer(val podcasts: List<Row> = emptyList(), @SerialName("next_offset") val nextOffset: Int? = null)

    companion object {
        const val PAGE = 50
        const val MAX_AGE_MS = 6 * 60 * 60 * 1000L
        private const val CAP = 1_000_000
        private const val TIMEOUT_MS = 20_000L
        private val json = Json { ignoreUnknownKeys = true }

        private fun web(u: String?) = u?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

        /** Music only, always: a row not marked music is dropped. */
        internal fun parse(body: String): Page? {
            val a = try { json.decodeFromString(Answer.serializer(), body) } catch (e: Exception) { return null }
            val albums = a.podcasts.mapNotNull { r ->
                if (r.medium != "music") return@mapNotNull null
                val guid = r.guid?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                DiscoverAlbum(
                    guid, r.title?.trim().orEmpty().ifEmpty { "Untitled" }, r.author?.trim().orEmpty(), web(r.art2) ?: web(r.img), web(r.feed),
                    publisher = r.publisher?.trim()?.takeIf { it.isNotEmpty() },
                    single = r.single == true,
                )
            }
            return Page(albums, a.nextOffset)
        }

        /**
         * What Discover lists: the recommended albums, then the chart's, each album once, less the site's exclusions
         * and the member's Don't Recommend albums. A chart page can repeat an album the page before showed (the
         * chart moves between reads), so the chart is deduplicated across pages too.
         */
        fun merge(forYou: List<DiscoverAlbum>, top: List<DiscoverAlbum>, hidden: (DiscoverAlbum) -> Boolean): Pair<List<DiscoverAlbum>, List<DiscoverAlbum>> {
            val seen = HashSet<String>()
            val mine = forYou.filter { !hidden(it) && seen.add(it.guid) }
            val rest = top.filter { !hidden(it) && seen.add(it.guid) }
            return mine to rest
        }

        /**
         * What Discover leaves out (Reed, 2026-12-20: Don't Recommend albums and artists are hidden from the chart
         * fill too, "I think hide them"): an album the site excludes, an album on the member's Don't Recommend list,
         * or one whose artist is. Guids are compared lowercased, as the site's recommend does; an album whose artist
         * the chart does not name is never matched by artist.
         */
        fun hiddenBy(excluded: Set<String>, dontRecommendFeeds: Collection<String>, dontRecommendArtists: Collection<String>): (DiscoverAlbum) -> Boolean {
            val feeds = dontRecommendFeeds.mapTo(HashSet()) { it.lowercase() }
            val artists = dontRecommendArtists.mapTo(HashSet()) { it.lowercase() }
            return { a -> a.guid in excluded || a.guid.lowercase() in feeds || a.publisher?.lowercase()?.let { it in artists } == true }
        }
    }
}
