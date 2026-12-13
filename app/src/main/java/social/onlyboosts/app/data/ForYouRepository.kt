package social.onlyboosts.app.data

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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/**
 * For You: albums the site recommends from the member's favorites and boosts (POST /api/v1/recommend, music
 * side only), and a few songs from each, for the radio's pool. Cached for a day; refreshed at most every ten
 * minutes after the favorites change. Never per track, never polled. The request body (which may include
 * private favorites) is never logged or stored.
 */
class ForYouRepository(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    private val feeds = FeedReader(context)
    private val state = context.getSharedPreferences("for_you", Context.MODE_PRIVATE)

    @Serializable
    private data class Row(val title: String? = null, val feed: String? = null)

    /** Refreshes when due. [seeds] are the album guids of every music favorite (a song seeds its album). */
    suspend fun refreshIfDue(pubkey: String?, seeds: List<String>, favoritesChanged: Boolean) = withContext(Dispatchers.IO) {
        val last = state.getLong("at", 0)
        val age = System.currentTimeMillis() - last
        val seedKey = seeds.sorted().hashCode()
        val changed = favoritesChanged || state.getInt("seeds", 0) != seedKey || state.getString("who", null) != pubkey
        val due = age > DAY_MS || (changed && age > CHANGE_GAP_MS)
        if (!due) return@withContext
        if (pubkey == null && seeds.isEmpty()) {
            save(emptyList())
        } else {
            val songs = fetch(pubkey, seeds.take(500)) ?: return@withContext
            save(songs)
        }
        state.edit().putLong("at", System.currentTimeMillis()).putInt("seeds", seedKey).putString("who", pubkey).apply()
    }

    private suspend fun fetch(pubkey: String?, seeds: List<String>): List<Song>? = coroutineScope {
        val body = buildJsonObject {
            pubkey?.let { put("pubkey", it) }
            putJsonArray("favorites") { seeds.forEach { add(it) } }
            put("limit", 50)
        }.toString()
        val answer = post(RECOMMEND_URL, body) ?: return@coroutineScope null
        val albums = try {
            Json.parseToJsonElement(answer).jsonObject["music"]!!.jsonArray.mapNotNull {
                ((it as? JsonObject)?.get("guid") as? JsonPrimitive)?.content
            }
        } catch (e: Exception) {
            return@coroutineScope null
        }
        if (albums.isEmpty()) return@coroutineScope emptyList()

        // Feed URLs: one resolve call for all of them.
        val resolveBody = buildJsonObject {
            putJsonArray("feeds") { albums.forEach { add(it) } }
            putJsonArray("items") {}
            putJsonArray("publishers") {}
        }.toString()
        val rows: Map<String, Row> = try {
            val r = Json.parseToJsonElement(post(RESOLVE_URL, resolveBody) ?: "{}").jsonObject["feeds"]?.jsonObject ?: JsonObject(emptyMap())
            r.mapValues { json.decodeFromJsonElement(Row.serializer(), it.value) }
        } catch (e: Exception) {
            emptyMap()
        }

        val gate = Semaphore(4)
        val today = LocalDate.now().toEpochDay()
        albums.mapIndexed { rank, guid ->
            async {
                val url = rows[guid]?.feed ?: return@async emptyList()
                val feed = gate.withPermit { feeds.read(url) } ?: return@async emptyList()
                // A few songs from each album, a different few each day, so a recommendation is a sample, not the album.
                feed.items.shuffled(kotlin.random.Random(today * 31 + guid.hashCode())).take(SONGS_PER_ALBUM).map { item ->
                    Song(
                        itemGuid = item.guid, albumGuid = guid, title = item.title, artist = feed.author,
                        album = feed.title, artUrl = item.image ?: feed.image, audioUrl = item.audioUrl, feedUrl = url,
                    )
                }.also { rank }
            }
        }.awaitAll().flatten().distinctBy { it.id }
    }

    private fun post(url: String, body: String): String? {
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

    private fun save(songs: List<Song>) {
        val file = File(context.filesDir, FILE)
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json.encodeToString(ListSerializer(Song.serializer()), songs))
        tmp.renameTo(file)
    }

    fun clear() {
        File(context.filesDir, FILE).delete()
        state.edit().clear().apply()
    }

    companion object {
        const val RECOMMEND_URL = "https://onlyboosts.social/api/v1/recommend"
        const val RESOLVE_URL = "https://onlyboosts.social/api/v1/favorites/resolve"
        const val FILE = "for-you-songs.json"
        const val SONGS_PER_ALBUM = 3
        private const val DAY_MS = 24 * 60 * 60 * 1000L
        private const val CHANGE_GAP_MS = 10 * 60 * 1000L

        /** For You songs in recommendation order (strongest album first). Empty when none. */
        fun savedSongs(context: Context): List<Song> = try {
            Json { ignoreUnknownKeys = true }.decodeFromString(ListSerializer(Song.serializer()), File(context.filesDir, FILE).readText())
        } catch (e: Exception) {
            emptyList()
        }
    }
}
