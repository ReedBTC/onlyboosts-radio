package social.onlyboosts.app.favorites

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.putJsonArray
import social.onlyboosts.app.data.ChartRepository
import social.onlyboosts.app.data.FeedReader
import social.onlyboosts.app.data.Song
import social.onlyboosts.app.nostr.NostrEvent
import social.onlyboosts.app.nostr.RelayReader
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads the member's favorites, names them, and finds the songs they hold. Read only: nothing here publishes.
 */
class FavoritesRepository(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    private val feeds = FeedReader(context)

    data class Row(val key: String, val title: String, val subtitle: String?, val image: String?)

    /** An album some of the member's favorite songs come from: [favorites] is how many. */
    data class SongAlbum(val guid: String, val title: String, val artist: String, val artUrl: String?, val feedUrl: String?, val favorites: Int)

    /** An artist behind the member's favorite albums and songs: their publisher guid, the name the album gives, how many. */
    data class FavoriteArtist(val guid: String, val title: String?, val favorites: Int)

    data class Snapshot(
        /** False when too few relays answered: what is shown may be stale, and nothing would ever be written on it. */
        val trusted: Boolean,
        val found: Boolean,
        val songs: List<Row>,
        val albums: List<Row>,
        val artists: List<Row>,
        /** Podcast-side favorites: kept on the list, not shown in a music app. */
        val otherCount: Int,
        /** Favorited playlists (musicL feeds): kept on the list, never expanded into the radio (Reed, 2026-12-19). */
        val playlistCount: Int = 0,
        /**
         * The favorited playlists, for the Playlists tab (Reed, 2026-12-20): each feed guid with the name and picture
         * the site resolved for it. Their songs are never read here; a playlist's songs come from OnlyBoosts' playlist
         * API when it is opened.
         */
        val playlists: List<Row> = emptyList(),
        /** The private part this phone has not opened yet (the member can open it with the signer). */
        val lockedCiphertext: String?,
        /** Everything playable: favorite songs plus every song of each favorite album. */
        val playable: List<Song>,
        /** Each favorite album's songs (ids into [playable]), in the order its feed lists them. */
        val albumSongs: Map<String, List<String>> = emptyMap(),
        /** Every song on the list (either half, any medium), as "feedGuid|itemGuid". */
        val itemKeys: Set<String> = emptySet(),
        /** Every album or show on the list (either half, any medium), straight from the list: no lookup involved. */
        val feedKeys: Set<String> = emptySet(),
        /**
         * Singles on the list as their album (the site's single rule, docs/favorites.md "The Heart"): feed guid to
         * the single's one song id ("feedGuid\nitemGuid"). Its heart is filled through the album entry, and a remove
         * takes the album entry off too. Shown among Songs, not Albums.
         */
        val singleAlbumSong: Map<String, String> = emptyMap(),
        /** For You's seeds: music albums favorited whole, and music songs favorited as (album, item). */
        val seedAlbums: List<String> = emptyList(),
        val seedSongs: List<Pair<String, String>> = emptyList(),
        /**
         * Albums the member has favorite songs from but has not favorited whole, singles left out, the most favorite
         * songs first (Reed, 2026-12-20): Discover's first section. Built from the feeds this load already read.
         */
        val songAlbums: List<SongAlbum> = emptyList(),
        /**
         * The artists behind the favorite albums and songs, the most favorites first (Reed, 2026-12-23): Discover
         * Artists' first section. Read off each album's own feed, which names its artist's publisher feed.
         */
        val favoriteArtists: List<FavoriteArtist> = emptyList(),
        /** The relay read behind what is shown, and the write relays it used: the writer keeps it as its floor. */
        val relayRead: RelayReader.Result? = null,
        val writeRelays: List<String> = emptyList(),
        /** The private half this load opened, ciphertext to plaintext (memory only, never stored or logged). */
        val opened: Map<String, String> = emptyMap(),
    )

    @Serializable
    private data class ResolveRow(
        val title: String? = null,
        val image: String? = null,
        val artwork: String? = null,
        val medium: String? = null,
        val feed: String? = null,
        /** A show's author: for an album, its artist. */
        val author: String? = null,
        /** A music feed of one track by the index's count (the site's single; never true for a count it hasn't read). */
        val single: Boolean? = null,
    )

    @Serializable
    private data class ResolveAnswer(
        val feeds: Map<String, ResolveRow> = emptyMap(),
        val items: Map<String, ResolveRow> = emptyMap(),
        val publishers: Map<String, ResolveRow> = emptyMap(),
    )

    /**
     * [decryptInBackground] opens a private half without a prompt, or returns null. [privatePlaintext], when given,
     * is a private half the member opened on screen, as (ciphertext, plaintext). It is used only if the list read now
     * holds that same ciphertext, so a half opened for an earlier version is never applied to a newer one (and never
     * reaches the writer).
     */
    suspend fun load(
        pubkey: String,
        decryptInBackground: suspend (String) -> String?,
        privatePlaintext: Pair<String, String>? = null,
        floor: NostrEvent? = null,
    ): Snapshot = coroutineScope {
        val writeRelays = RelayReader.writeRelays(pubkey)
        val read = RelayReader.readNewest(pubkey, 10333, extraRelays = writeRelays, waitWhenEmpty = true)
        // This device's own copy (the writer's floor) wins over an older relay answer, as on the website.
        val ev = if (read.trusted && floor != null) RelayReader.newest(listOfNotNull(read.event, floor)) else read.event
        var list = ev?.let { FavoritesList.fromTags(it.tags) } ?: FavoritesList.EMPTY
        var locked: String? = null
        val opened = HashMap<String, String>()
        if (ev != null && ev.content.isNotBlank()) {
            val plain = privatePlaintext?.takeIf { it.first == ev.content }?.second ?: decryptInBackground(ev.content)
            val priv = plain?.let { FavoritesList.fromPrivatePlaintext(it) }
            if (priv != null) { list += priv; opened[ev.content] = plain } else locked = ev.content
        }

        val names = resolve(list)
        val kinds = sortKinds(list, { names.feeds[it]?.medium }, { f, i -> names.items["$f|$i"]?.medium })
        val musicFeeds = kinds.musicFeeds
        val musicItems = kinds.musicItems

        // Audio comes from each feed's own RSS: one fetch per feed, four at a time.
        val feedUrls = (musicFeeds.map { it.feedGuid to names.feeds[it.feedGuid]?.feed } +
            musicItems.map { it.feedGuid to (names.items["${it.feedGuid}|${it.itemGuid}"]?.feed ?: names.feeds[it.feedGuid]?.feed) })
            .filter { it.second != null }.distinctBy { it.first }
        val gate = Semaphore(4)
        val rss = feedUrls.map { (guid, url) -> async { guid to gate.withPermit { feeds.read(url!!) } } }
            .awaitAll().toMap()

        val urlOf = feedUrls.filter { it.second != null }.toMap()
        fun songOf(feedGuid: String, item: FeedReader.Item, feed: FeedReader.Feed) = Song(
            itemGuid = item.guid, albumGuid = feedGuid, title = item.title, artist = feed.author,
            album = feed.title, artUrl = item.image ?: feed.image, audioUrl = item.audioUrl, feedUrl = urlOf[feedGuid],
        )

        val playable = buildList {
            for (it in musicItems) {
                val feed = rss[it.feedGuid] ?: continue
                feed.items.firstOrNull { i -> i.guid == it.itemGuid }?.let { i -> add(songOf(it.feedGuid, i, feed)) }
            }
            for (f in musicFeeds) {
                val feed = rss[f.feedGuid] ?: continue
                feed.items.forEach { i -> add(songOf(f.feedGuid, i, feed)) }
            }
        }.distinctBy { it.id }
        val singles = singleAlbumSongs(musicFeeds.map { it.feedGuid }, { names.feeds[it]?.single == true },
            { f -> rss[f]?.items?.map { i -> i.guid } })
        // What the phone keeps for the radio, for a pinned album and for playing downloads with no connection. It
        // follows the downloads' own rule (Downloads): a read that cannot be believed takes nothing away.
        val wholeFeeds = musicFeeds.mapTo(HashSet()) { it.feedGuid }
        val wantedItems = musicItems.mapTo(HashSet()) { Song.idOf(it.feedGuid, it.itemGuid) }
        val keep = songsToSave(
            read = playable, saved = savedSongs(context), trusted = read.trusted,
            failedFeeds = (wholeFeeds + musicItems.map { it.feedGuid }).filterTo(HashSet()) { rss[it] == null },
            stillWanted = { it.albumGuid in wholeFeeds || it.id in wantedItems },
        )
        if (keep != null) {
            saveForRadio(keep)
            // Songs the member chose one by one (a single on the list as its album counts: a single is its song).
            // Don't Recommend never removes these from the radio.
            File(context.filesDir, CHOSEN_SONGS_FILE).writeText(
                (musicItems.map { "${it.feedGuid}|${it.itemGuid}" } + singles.values.map { it.replace('\n', '|') }).distinct().joinToString("\n"),
            )
            // The albums favorited whole (a single is its song), for Home's Your Favorite Albums.
            File(context.filesDir, FAVORITE_ALBUMS_FILE).writeText(
                musicFeeds.map { it.feedGuid }.filter { it !in singles }.distinct().joinToString("\n"),
            )
        }

        Snapshot(
            trusted = read.trusted,
            found = ev != null,
            songs = (musicItems.map {
                val row = names.items["${it.feedGuid}|${it.itemGuid}"]
                val feed = rss[it.feedGuid]
                Row("${it.feedGuid}|${it.itemGuid}", row?.title ?: feed?.items?.firstOrNull { i -> i.guid == it.itemGuid }?.title ?: "Unknown song",
                    feed?.author?.takeIf { a -> a.isNotBlank() } ?: feed?.title, row?.artwork ?: row?.image ?: feed?.image)
            } + singles.map { (feedGuid, songId) ->
                // A single on the list as its album is shown as its song.
                val row = names.feeds[feedGuid]
                val feed = rss[feedGuid]
                val item = feed?.items?.firstOrNull { i -> "$feedGuid\n${i.guid}" == songId }
                Row(songId.replace('\n', '|'), item?.title ?: row?.title ?: "Unknown song",
                    feed?.author?.takeIf { a -> a.isNotBlank() } ?: row?.author, item?.image ?: row?.artwork ?: row?.image ?: feed?.image)
            }).distinctBy { it.key },
            albums = musicFeeds.filter { it.feedGuid !in singles }.map {
                val row = names.feeds[it.feedGuid]
                val feed = rss[it.feedGuid]
                Row(it.feedGuid, row?.title ?: feed?.title ?: "Unknown album", feed?.author?.takeIf { a -> a.isNotBlank() },
                    row?.artwork ?: row?.image ?: feed?.image)
            },
            artists = list.publishers.map {
                val row = names.publishers[it.publisherGuid]
                Row(it.publisherGuid, row?.title ?: "Unknown artist", null, row?.artwork ?: row?.image)
            },
            otherCount = kinds.other,
            playlistCount = kinds.playlists,
            playlists = kinds.playlistFeeds.map {
                val row = names.feeds[it.feedGuid]
                Row(it.feedGuid, row?.title?.takeIf { t -> t.isNotBlank() } ?: "Unknown playlist", row?.author?.takeIf { a -> a.isNotBlank() }, row?.artwork ?: row?.image)
            },
            itemKeys = list.items.mapTo(HashSet()) { "${it.feedGuid}|${it.itemGuid}" },
            feedKeys = list.feeds.mapTo(HashSet()) { it.feedGuid },
            // A single seeds For You as its song, which seeds its album too (the site's request rule).
            seedAlbums = musicFeeds.map { it.feedGuid }.filter { it !in singles }.distinct(),
            seedSongs = (musicItems.map { it.feedGuid to it.itemGuid } +
                singles.values.map { it.substringBefore('\n') to it.substringAfter('\n') }).distinct(),
            singleAlbumSong = singles,
            songAlbums = songAlbumsOf(musicItems.map { it.feedGuid to it.itemGuid }, wholeFeeds + singles.keys) { guid ->
                rss[guid]?.let { f -> SongAlbumFeed(f.title, f.author, f.image, urlOf[guid], f.items.size) }
            },
            favoriteArtists = favoriteArtistsOf(musicFeeds.map { it.feedGuid }, musicItems.map { it.feedGuid to it.itemGuid }, singles) { guid ->
                rss[guid]?.let { f -> f.publisherGuid?.let { it to f.publisherTitle } }
            },
            relayRead = read,
            writeRelays = writeRelays,
            opened = opened,
            lockedCiphertext = locked,
            playable = playable,
            albumSongs = musicFeeds.associate { f -> f.feedGuid to rss[f.feedGuid]?.items.orEmpty().map { i -> "${f.feedGuid}\n${i.guid}" } },
        )
    }

    /** What the site names a private list's entry with: a title, a picture, and for an album its artist. */
    data class Named(val title: String?, val image: String?, val author: String? = null)

    /** The answer to [lookup]: feed guid, "feedGuid|itemGuid" and publisher guid to what the site named. */
    data class Lookup(val feeds: Map<String, Named>, val items: Map<String, Named>, val publishers: Map<String, Named>)

    /**
     * Names for the private lists' rows, from one call to the site's resolve (which names an item's album too, so
     * a song row gets its artist). Best effort: null when the site can't be reached.
     */
    suspend fun lookup(feeds: List<String>, items: List<Pair<String, String>>, publishers: List<String>): Lookup? = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            putJsonArray("feeds") { feeds.take(500).forEach { add(it) } }
            putJsonArray("items") { items.take(500).forEach { (f, i) -> addJsonArray { add(f); add(i) } } }
            putJsonArray("publishers") { publishers.take(100).forEach { add(it) } }
        }.toString()
        val a = try { json.decodeFromString<ResolveAnswer>(post(RESOLVE_URL, body) ?: return@withContext null) } catch (e: Exception) { return@withContext null }
        fun named(m: Map<String, ResolveRow>) = m.mapValues { (_, r) -> Named(r.title?.takeIf { it.isNotBlank() }, r.artwork ?: r.image, r.author?.takeIf { it.isNotBlank() }) }
        Lookup(named(a.feeds), named(a.items), named(a.publishers))
    }

    /** POST /api/v1/favorites/resolve, chunked to its caps (500 feeds, 500 items, 100 publishers). */
    private suspend fun resolve(list: FavoritesList): ResolveAnswer = withContext(Dispatchers.IO) {
        val feedsOut = mutableMapOf<String, ResolveRow>()
        val itemsOut = mutableMapOf<String, ResolveRow>()
        val pubsOut = mutableMapOf<String, ResolveRow>()
        val feedChunks = list.feeds.map { it.feedGuid }.chunked(500)
        val itemChunks = list.items.chunked(500)
        val pubChunks = list.publishers.map { it.publisherGuid }.chunked(100)
        val rounds = maxOf(feedChunks.size, itemChunks.size, pubChunks.size)
        for (i in 0 until rounds) {
            val body = buildJsonObject {
                putJsonArray("feeds") { feedChunks.getOrNull(i)?.forEach { add(it) } }
                putJsonArray("items") { itemChunks.getOrNull(i)?.forEach { addJsonArray { add(it.feedGuid); add(it.itemGuid) } } }
                putJsonArray("publishers") { pubChunks.getOrNull(i)?.forEach { add(it) } }
            }.toString()
            val answer = try { post(RESOLVE_URL, body) } catch (e: Exception) { null } ?: continue
            val a = try { json.decodeFromString<ResolveAnswer>(answer) } catch (e: Exception) { continue }
            feedsOut += a.feeds; itemsOut += a.items; pubsOut += a.publishers
        }
        ResolveAnswer(feedsOut, itemsOut, pubsOut)
    }

    private fun post(url: String, body: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("User-Agent", ChartRepository.USER_AGENT)
            conn.outputStream.use { it.write(body.toByteArray()) }
            return if (conn.responseCode == 200) conn.inputStream.bufferedReader().use { it.readText() } else null
        } finally {
            conn.disconnect()
        }
    }

    private fun saveForRadio(songs: List<Song>) {
        val file = File(context.filesDir, FAVORITE_SONGS_FILE)
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json.encodeToString(ListSerializer(Song.serializer()), songs))
        tmp.renameTo(file)
    }

    /** What an album's own feed says, for [songAlbumsOf]. */
    internal data class SongAlbumFeed(val title: String, val author: String, val image: String?, val feedUrl: String?, val songs: Int)

    companion object {
        /**
         * The artists of [albums] and [songs], each favorite counted once (a single on the list as its album and as
         * its song is one), by the artist its feed names ([artistOf]: publisher guid and title). The most first.
         */
        internal fun favoriteArtistsOf(
            albums: List<String>,
            songs: List<Pair<String, String>>,
            singles: Map<String, String>,
            artistOf: (String) -> Pair<String, String?>?,
        ): List<FavoriteArtist> {
            val favorites = albums.map { f -> f to (singles[f] ?: f) } + songs.map { (f, i) -> f to "$f\n$i" }
            return favorites.distinctBy { it.second }
                .mapNotNull { (feed, _) -> artistOf(feed) }
                .groupBy { it.first }
                .map { (guid, all) -> FavoriteArtist(guid, all.firstNotNullOfOrNull { it.second }, all.size) }
                .sortedByDescending { it.favorites }
        }

        /**
         * The albums the favorite [songs] (album guid, item guid) come from, less those in [skip] (favorited whole, or
         * a single on the list as its album): one favorite song is enough (Reed: "I already like one song on this
         * album... it's one less step away"), but never a single, so an album whose feed could not be read, or holds
         * one song, is left out. The most favorite songs first, then the order of the list.
         */
        internal fun songAlbumsOf(songs: List<Pair<String, String>>, skip: Set<String>, feedOf: (String) -> SongAlbumFeed?): List<SongAlbum> =
            songs.distinct().groupBy({ it.first }, { it.second })
                .filterKeys { it !in skip }
                .mapNotNull { (guid, items) ->
                    val f = feedOf(guid)?.takeIf { it.songs >= 2 } ?: return@mapNotNull null
                    SongAlbum(guid, f.title.ifBlank { "Untitled" }, f.author, f.image, f.feedUrl, items.size)
                }
                .sortedByDescending { it.favorites }

        /**
         * Which favorites the app plays. Only medium "music" counts: an album's songs and single songs. A playlist
         * (medium "musicL", a list of other feeds' songs, often thousands) is never expanded into songs, so the
         * Favorites radio stays the member's own picks (Reed, 2026-12-19). The index's medium wins over the list's hint.
         */
        /**
         * The singles among albums favorited whole: those the index counts as one track ([isSingle]) whose own feed
         * lists exactly one song ([itemsOf]). With no feed read, or more songs than the count says, it stays an album,
         * as the site's /show keeps the album's heart.
         */
        internal fun singleAlbumSongs(albums: List<String>, isSingle: (String) -> Boolean, itemsOf: (String) -> List<String>?): Map<String, String> =
            albums.distinct().mapNotNull { f ->
                val items = itemsOf(f)?.distinct() ?: return@mapNotNull null
                if (!isSingle(f) || items.size != 1) null else f to "$f\n${items[0]}"
            }.toMap()

        internal data class Kinds(
            val musicFeeds: List<FavoritesList.Entry.Feed>,
            val musicItems: List<FavoritesList.Entry.Item>,
            val playlists: Int,
            val other: Int,
            /** The feeds behind [playlists], in the list's order. */
            val playlistFeeds: List<FavoritesList.Entry.Feed> = emptyList(),
        )

        internal fun sortKinds(
            list: FavoritesList,
            feedMedium: (String) -> String?,
            itemMedium: (String, String) -> String?,
        ): Kinds {
            val feedKinds = list.feeds.map { it to (feedMedium(it.feedGuid) ?: it.mediumHint) }
            val itemKinds = list.items.map { it to (itemMedium(it.feedGuid, it.itemGuid) ?: it.mediumHint) }
            val musicFeeds = feedKinds.filter { it.second == "music" }.map { it.first }
            val musicItems = itemKinds.filter { it.second == "music" }.map { it.first }
            val playlistFeeds = feedKinds.filter { it.second == "musicL" }.map { it.first }
            val playlists = playlistFeeds.size
            val other = list.size - musicFeeds.size - musicItems.size - list.publishers.size - playlists
            return Kinds(musicFeeds, musicItems, playlists, other.coerceAtLeast(0), playlistFeeds)
        }

        /** Debug builds can point it at a preview of the site (-PobApiOrigin); release builds never do. */
        val RESOLVE_URL = "${social.onlyboosts.app.BuildConfig.API_ORIGIN}/api/v1/favorites/resolve"
        const val FAVORITE_SONGS_FILE = "favorite-songs.json"
        const val CHOSEN_SONGS_FILE = "favorite-chosen-songs.txt"
        const val FAVORITE_ALBUMS_FILE = "favorite-albums.txt"

        /** Guids of the albums favorited whole, as the last read kept them. */
        fun favoriteAlbumGuids(context: Context): Set<String> = try {
            File(context.filesDir, FAVORITE_ALBUMS_FILE).readLines().filter { it.isNotBlank() }.toSet()
        } catch (e: Exception) {
            emptySet()
        }

        /**
         * The favorite songs to keep on the phone after a read, or null to leave the saved copy as it is.
         *
         * A read too few relays answered (no connection, most often) never replaces a saved copy: before 2026-12-20
         * it did, and opening the app offline emptied the list the radio and the downloads play from. With nothing
         * saved yet, what was read is kept. A trusted read replaces the copy, except that a song whose album's feed
         * could not be fetched just now ([failedFeeds]) stays as it was saved while the list still holds it
         * ([stillWanted]); a song taken off the list goes either way.
         */
        internal fun songsToSave(
            read: List<Song>,
            saved: List<Song>,
            trusted: Boolean,
            failedFeeds: Set<String>,
            stillWanted: (Song) -> Boolean,
        ): List<Song>? {
            if (!trusted) return if (saved.isEmpty()) read else null
            if (failedFeeds.isEmpty() || saved.isEmpty()) return read
            val have = read.mapTo(HashSet()) { it.id }
            return read + saved.filter { it.albumGuid in failedFeeds && it.id !in have && stillWanted(it) }
        }

        /** Ids (album guid, newline, item guid) of songs favorited one by one. */
        fun chosenSongIds(context: Context): Set<String> = try {
            File(context.filesDir, CHOSEN_SONGS_FILE).readLines().filter { it.isNotBlank() }.mapTo(HashSet()) { it.replace('|', '\n') }
        } catch (e: Exception) {
            emptySet()
        }

        /** The favorite songs the last read found, for the radio's pool. Empty when logged out or never read. */
        fun savedSongs(context: Context): List<Song> = try {
            Json { ignoreUnknownKeys = true }.decodeFromString(
                ListSerializer(Song.serializer()),
                File(context.filesDir, FAVORITE_SONGS_FILE).readText(),
            )
        } catch (e: Exception) {
            emptyList()
        }

        fun clearSaved(context: Context) {
            File(context.filesDir, FAVORITE_SONGS_FILE).delete()
            File(context.filesDir, CHOSEN_SONGS_FILE).delete()
            File(context.filesDir, FAVORITE_ALBUMS_FILE).delete()
        }
    }
}
