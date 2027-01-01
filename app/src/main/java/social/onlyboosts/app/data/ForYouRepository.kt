package social.onlyboosts.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import social.onlyboosts.app.BuildConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * For You: the songs the site recommends from the member's favorites and boosts (POST /api/v1/recommend, its
 * `songs` list: songs first class, Reed 2026-12-19), for the radio's pool. One request a refresh; no feed reads.
 * Cached for a day; refreshed at most every ten minutes after the favorites or Don't Recommend change. Never per
 * track, never polled. The request body (which may include private favorites and the Don't Recommend list) is
 * never logged or stored.
 */
class ForYouRepository(
    private val context: Context,
    /** The site; debug builds can point at a preview of it (-PobApiOrigin), release builds never do. */
    private val origin: String = BuildConfig.API_ORIGIN,
) {
    private val state = context.getSharedPreferences("for_you", Context.MODE_PRIVATE)

    /** What the member's music favorites seed: albums favorited whole (feed guids) and songs as (feed, item). */
    data class Seeds(val albums: List<String>, val songs: List<Pair<String, String>>) {
        val isEmpty get() = albums.isEmpty() && songs.isEmpty()
    }

    /** The Don't Recommend list as the API takes it: albums, artists, and songs under their album. */
    data class Exclude(val feeds: List<String>, val publishers: List<String>, val items: List<Pair<String, String>>) {
        val isEmpty get() = feeds.isEmpty() && publishers.isEmpty() && items.isEmpty()
    }

    /** Refreshes when due. A failed request keeps the last list. */
    suspend fun refreshIfDue(pubkey: String?, seeds: Seeds, exclude: Exclude, favoritesChanged: Boolean) = withContext(Dispatchers.IO) {
        val last = state.getLong("at", 0)
        val age = System.currentTimeMillis() - last
        val key = keyOf(seeds, exclude)
        val changed = favoritesChanged || state.getInt("key", 0) != key || state.getString("who", null) != pubkey ||
            state.getInt("format", 0) != FORMAT
        val due = age > DAY_MS || (changed && age > CHANGE_GAP_MS) || state.getInt("format", 0) != FORMAT
        if (!due) return@withContext
        if (pubkey == null && seeds.isEmpty) {
            save(emptyList())
            saveAlbums(emptyList())
        } else {
            val answer = post(origin + PATH, requestBody(pubkey, seeds, exclude)) ?: return@withContext
            val songs = parse(answer) ?: return@withContext
            save(songs)
            saveAlbums(parseAlbums(answer))
        }
        state.edit().putLong("at", System.currentTimeMillis()).putInt("key", key).putString("who", pubkey)
            .putInt("format", FORMAT).apply()
    }

    private fun save(songs: List<Song>) {
        val file = File(context.filesDir, FILE)
        val tmp = File(file.path + ".tmp")
        tmp.writeText(Json.encodeToString(ListSerializer(Song.serializer()), songs))
        tmp.renameTo(file)
    }

    /** Albums For You, for Discover Albums (PLAN.md Albums): from the same answer, never a request of their own. */
    private fun saveAlbums(albums: List<DiscoverAlbum>) {
        val file = File(context.filesDir, ALBUMS_FILE)
        val tmp = File(file.path + ".tmp")
        tmp.writeText(Json.encodeToString(ListSerializer(DiscoverAlbum.serializer()), albums))
        tmp.renameTo(file)
    }

    fun clear() {
        File(context.filesDir, FILE).delete()
        File(context.filesDir, ALBUMS_FILE).delete()
        state.edit().clear().apply()
    }

    @Serializable
    private data class Row(
        val guid: String? = null,
        val title: String? = null,
        val img: String? = null,
        val url: String? = null,
        val show: Show? = null,
        val sats: Long? = null,
        val boosts: Int? = null,
        val boosters: Int? = null,
        val because: Because? = null,
    )

    @Serializable
    private data class Show(
        val guid: String? = null,
        val title: String? = null,
        val img: String? = null,
        val feed: String? = null,
        val medium: String? = null,
        val author: String? = null,
    )

    @Serializable
    private data class Because(val kind: String? = null, val title: String? = null)

    /** One of the `music` rows: an album recommended for the member (the site's booster overlap). */
    @Serializable
    private data class AlbumRow(
        val guid: String? = null,
        val title: String? = null,
        val img: String? = null,
        val art2: String? = null,
        val author: String? = null,
        val medium: String? = null,
        val feed: String? = null,
        val single: Boolean? = null,
    )

    companion object {
        internal const val PATH = "/api/v1/recommend"
        const val FILE = "for-you-songs.json"
        const val ALBUMS_FILE = "for-you-albums.json"
        /** Albums For You: the API's most. Asking for 50 in place of 1 costs about 1% more (OB-web, 2026-12-20). */
        const val ALBUMS_LIMIT = 50
        /** The API's most, and its default. */
        const val SONGS_LIMIT = 100
        /** The API takes 500 favorites in all, and 500 of each kind of exclusion. */
        const val MAX_FAVORITES = 500
        const val MAX_EXCLUDE = 500
        /** 3: albums for Discover too (2026-12-20); 2: songs from the API with a reason each; 0 or 1: albums sampled from feeds. */
        private const val FORMAT = 3
        private const val DAY_MS = 24 * 60 * 60 * 1000L
        private const val CHANGE_GAP_MS = 10 * 60 * 1000L
        private const val FEED = "podcast:guid:"
        private const val ITEM = "podcast:item:guid:"
        private const val PUBLISHER = "podcast:publisher:guid:"

        private val json = Json { ignoreUnknownKeys = true }

        /** One POST to the site; null on anything but a 200. The body is never logged. */
        internal fun post(url: String, body: String): String? {
            val conn = URL(url).openConnection() as HttpURLConnection
            return try {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("User-Agent", ChartRepository.USER_AGENT)
                conn.outputStream.use { it.write(body.toByteArray()) }
                if (conn.responseCode == 200) conn.inputStream.bufferedReader().use { it.readText() } else null
            } catch (e: Exception) {
                null
            } finally {
                conn.disconnect()
            }
        }

        /**
         * The request: songs first, then albums, [MAX_FAVORITES] in all (a song is the stronger seed). A bare feed
         * guid tells the site the album was favorited whole, so it leaves that album's songs out; a song's album
         * still seeds the album side through its pair.
         */
        internal fun requestBody(pubkey: String?, seeds: Seeds, exclude: Exclude, albumsLimit: Int = ALBUMS_LIMIT): String = buildJsonObject {
            pubkey?.let { put("pubkey", it) }
            val songs = seeds.songs.distinct().take(MAX_FAVORITES)
            val albums = seeds.albums.distinct().take(MAX_FAVORITES - songs.size)
            putJsonArray("favorites") {
                songs.forEach { (feed, item) -> addJsonObject { put("feed", feed); put("item", item) } }
                albums.forEach { add(it) }
            }
            put("songs_limit", SONGS_LIMIT)
            // The albums are Discover's Albums For You, singles left out before the list is cut (Reed: "the album
            // discovery should not include singles"). The podcast side and the Because rails come along unused.
            put("limit", albumsLimit)
            put("album_singles", false)
            if (!exclude.isEmpty) {
                putJsonObject("exclude") {
                    putJsonArray("feeds") { exclude.feeds.distinct().take(MAX_EXCLUDE).forEach { add(it) } }
                    putJsonArray("publishers") { exclude.publishers.distinct().take(MAX_EXCLUDE).forEach { add(it) } }
                    putJsonArray("items") {
                        exclude.items.distinct().take(MAX_EXCLUDE).forEach { (feed, item) ->
                            addJsonObject { put("feed", feed); put("item", item) }
                        }
                    }
                }
            }
        }.toString()

        /**
         * The `songs` list as the radio's songs, in the site's order (strongest first). Null when the answer has no
         * `songs` list at all (a site without the change): the caller keeps what it had. Music only; a row without
         * both guids or a web address for its audio is dropped.
         */
        internal fun parse(answer: String): List<Song>? {
            val rows = try {
                val list = json.parseToJsonElement(answer).jsonObject["songs"] as? JsonArray ?: return null
                list.mapNotNull { runCatching { json.decodeFromJsonElement(Row.serializer(), it) }.getOrNull() }
            } catch (e: Exception) {
                return null
            }
            return rows.mapNotNull { r ->
                val show = r.show ?: return@mapNotNull null
                if (show.medium != "music") return@mapNotNull null
                val item = r.guid?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val album = show.guid?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val audio = web(r.url) ?: return@mapNotNull null
                Song(
                    itemGuid = item, albumGuid = album,
                    title = r.title?.trim().orEmpty().ifEmpty { "Untitled" },
                    artist = show.author?.trim().orEmpty(), album = show.title?.trim().orEmpty(),
                    artUrl = web(r.img) ?: web(show.img), audioUrl = audio,
                    sats = r.sats, boosts = r.boosts, boosters = r.boosters, feedUrl = web(show.feed),
                    because = when (r.because?.kind) {
                        null -> Song.Because(Song.Because.POPULAR, null)
                        else -> Song.Because(r.because.kind, r.because.title?.trim()?.takeIf { it.isNotEmpty() })
                    },
                )
            }.distinctBy { it.id }
        }

        /**
         * The `music` list as Discover's albums, strongest first. A row is kept only where the site marked it not a
         * single (`single: false`): a site without that mark cannot say, so nothing is shown until it can.
         */
        internal fun parseAlbums(answer: String): List<DiscoverAlbum> {
            val rows = try {
                val list = json.parseToJsonElement(answer).jsonObject["music"] as? JsonArray ?: return emptyList()
                list.mapNotNull { runCatching { json.decodeFromJsonElement(AlbumRow.serializer(), it) }.getOrNull() }
            } catch (e: Exception) {
                return emptyList()
            }
            return rows.mapNotNull { r ->
                if (r.single != false || r.medium != "music") return@mapNotNull null
                val guid = r.guid?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                DiscoverAlbum(guid, r.title?.trim().orEmpty().ifEmpty { "Untitled" }, r.author?.trim().orEmpty(), web(r.art2) ?: web(r.img), web(r.feed))
            }.distinctBy { it.guid }
        }

        /** Albums For You as last fetched, strongest first. Empty when none. */
        fun savedAlbums(context: Context): List<DiscoverAlbum> = try {
            json.decodeFromString(ListSerializer(DiscoverAlbum.serializer()), File(context.filesDir, ALBUMS_FILE).readText())
        } catch (e: Exception) {
            emptyList()
        }

        /** Don't Recommend's entry keys (the private list's, as [social.onlyboosts.app.dontrecommend.ListsCache] holds them). */
        fun excludeOf(keys: Set<String>): Exclude {
            val feeds = mutableListOf<String>()
            val publishers = mutableListOf<String>()
            val items = mutableListOf<Pair<String, String>>()
            for (k in keys) {
                when {
                    // A song is its item under its album: "podcast:item:guid:I @ F".
                    k.startsWith(ITEM) && " @ " in k -> {
                        val item = k.substring(ITEM.length).substringBeforeLast(" @ ")
                        val feed = k.substringAfterLast(" @ ").removePrefix(FEED)
                        if (item.isNotEmpty() && feed.isNotEmpty()) items += feed to item
                    }
                    k.startsWith(PUBLISHER) -> publishers += k.substring(PUBLISHER.length)
                    k.startsWith(FEED) -> feeds += k.substring(FEED.length)
                }
            }
            return Exclude(feeds.sorted(), publishers.sorted(), items.sortedWith(compareBy({ it.first }, { it.second })))
        }

        private fun keyOf(seeds: Seeds, exclude: Exclude) =
            listOf(seeds.albums.sorted(), seeds.songs.map { "${it.first}|${it.second}" }.sorted(), exclude).hashCode()

        private fun web(u: String?) = u?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

        /** For You songs in recommendation order (strongest first). Empty when none. */
        fun savedSongs(context: Context): List<Song> = try {
            json.decodeFromString(ListSerializer(Song.serializer()), File(context.filesDir, FILE).readText())
        } catch (e: Exception) {
            emptyList()
        }
    }
}
