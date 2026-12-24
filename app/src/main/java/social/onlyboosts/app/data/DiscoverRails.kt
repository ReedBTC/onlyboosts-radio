package social.onlyboosts.app.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.putJsonArray
import social.onlyboosts.app.BuildConfig
import social.onlyboosts.app.boost.OkHttpGet
import social.onlyboosts.app.nostr.RelayReader
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Two of Discover's rails (Reed, 2026-12-24): New and Noteworthy Music and Top Songs From Your Nostr Follows, the
 * website's home-page rails of those names, each kept six hours on the phone (OB-web, 2026-12-23).
 */
object DiscoverRails {
    private val json = Json { ignoreUnknownKeys = true }
    private const val MAX_AGE_MS = 6 * 60 * 60 * 1000L
    /** The most follows the site takes in one ask (a longer list is a 400). */
    private const val MAX_FOLLOWS = 5000
    private const val FOLLOWS_SONGS = 50
    private val HEX64 = Regex("^[0-9a-f]{64}$")

    @Serializable
    private data class SavedSongs(val fetchedAt: Long, val songs: List<Song>)

    @Serializable
    private data class SavedBody(val fetchedAt: Long, val body: String)

    private fun dir(context: Context) = File(context.applicationContext.filesDir, "discover").apply { mkdirs() }

    /**
     * The albums whose first boost came in the last 90 days, by boosters, as the website's New and Noteworthy Music
     * rail (`/api/v1/discover/new-music`, OB-web's, 2026-12-23). Null until OnlyBoosts answers it: the rail is not
     * shown before the address exists, or when it can't be read and the phone has no copy.
     */
    suspend fun newMusic(context: Context): List<DiscoverAlbum>? = withContext(Dispatchers.IO) {
        val file = File(dir(context), "new-music.json")
        val saved = try { json.decodeFromString<SavedBody>(file.readText()) } catch (e: Exception) { null }
        val body = if (saved != null && System.currentTimeMillis() - saved.fetchedAt < MAX_AGE_MS) saved.body else {
            val r = try { OkHttpGet.get("${BuildConfig.API_ORIGIN}/api/v1/discover/new-music", 1_000_000, 20_000) }
                catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            if (r?.status == 200 && r.body != null) {
                try { file.writeText(json.encodeToString(SavedBody.serializer(), SavedBody(System.currentTimeMillis(), r.body))) } catch (e: Exception) { }
                r.body
            } else saved?.body
        } ?: return@withContext null
        val excluded = PlaylistRepository(context.applicationContext).excludes().shows
        TopAlbums.parse(body)?.albums?.filter { it.guid !in excluded }
    }

    /**
     * Most Favorited Songs (OB-web, 2026-12-24): the songs on the most boosters' public favorites lists, two lists at
     * least, the whole list in one read (up to 100), kept six hours on the phone. Null when it couldn't be read. The
     * site's exclusions are left out; the rows carry no chart rank, so the player shows none.
     */
    suspend fun mostFavorited(context: Context): List<Song>? = withContext(Dispatchers.IO) {
        val body = cachedGet(context, "most-favorited.json", "${BuildConfig.API_ORIGIN}/api/v1/discover/most-favorited") ?: return@withContext null
        val ex = PlaylistRepository(context.applicationContext).excludes()
        ChartRepository.songsOf(body, "all")?.filter { it.itemGuid !in ex.episodes && it.albumGuid !in ex.shows }
    }

    /** A GET answer kept six hours on the phone; the last copy when a fresh read fails; null with neither. */
    private suspend fun cachedGet(context: Context, name: String, url: String): String? {
        val file = File(dir(context), name)
        val saved = try { json.decodeFromString<SavedBody>(file.readText()) } catch (e: Exception) { null }
        if (saved != null && System.currentTimeMillis() - saved.fetchedAt < MAX_AGE_MS) return saved.body
        val r = try { OkHttpGet.get(url, 1_000_000, 20_000) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        if (r?.status == 200 && r.body != null) {
            try { file.writeText(json.encodeToString(SavedBody.serializer(), SavedBody(System.currentTimeMillis(), r.body))) } catch (e: Exception) { }
            return r.body
        }
        return saved?.body
    }

    /**
     * The songs the member's Nostr follows boosted most, all time, as the website's rail of that name: their follow
     * list (kind 3) from the relays, then one ask of OnlyBoosts with it. Null when it couldn't be read; empty when they
     * follow nobody, or nobody they follow has boosted a song.
     */
    suspend fun followsSongs(context: Context, pubkey: String): List<Song>? = withContext(Dispatchers.IO) {
        val file = File(dir(context), "follows-songs-${pubkey.take(16)}.json")
        val saved = try { json.decodeFromString<SavedSongs>(file.readText()) } catch (e: Exception) { null }
        if (saved != null && System.currentTimeMillis() - saved.fetchedAt < MAX_AGE_MS) return@withContext saved.songs
        val read = try { RelayReader.readNewest(pubkey, 3) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        val event = read?.event
        if (event == null) {
            // No answer to believe: the last copy, if any. A trusted answer with no list: they follow nobody yet.
            return@withContext if (read?.trusted == true) emptyList() else saved?.songs
        }
        val follows = followsOf(event.tags)
        if (follows.isEmpty()) return@withContext emptyList()
        val body = buildJsonObject { putJsonArray("follows") { follows.forEach { add(it) } } }.toString()
        val url = "${BuildConfig.API_ORIGIN}/api/v1/episodes?medium=music&sort=chart&range=all&limit=$FOLLOWS_SONGS"
        val answer = try { post(url, body) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            ?: return@withContext saved?.songs
        val songs = ChartRepository.songsOf(answer, "all") ?: return@withContext saved?.songs
        try { file.writeText(json.encodeToString(SavedSongs.serializer(), SavedSongs(System.currentTimeMillis(), songs))) } catch (e: Exception) { }
        songs
    }

    /** The accounts a kind 3 follows: its `p` tags, each once, at most as many as the site takes. */
    internal fun followsOf(tags: List<List<String>>): List<String> =
        tags.asSequence().filter { it.size >= 2 && it[0] == "p" }.map { it[1].trim().lowercase() }
            .filter { HEX64.matches(it) }.distinct().take(MAX_FOLLOWS).toList()

    private fun post(url: String, body: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", ChartRepository.USER_AGENT)
            conn.outputStream.use { it.write(body.toByteArray()) }
            return if (conn.responseCode == 200) conn.inputStream.bufferedReader().use { it.readText() } else null
        } finally {
            conn.disconnect()
        }
    }
}
