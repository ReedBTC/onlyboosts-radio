package social.onlyboosts.app.data

import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import social.onlyboosts.app.BuildConfig
import java.util.concurrent.ConcurrentHashMap
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The OnlyBoosts song chart for one period (past year unless the radio settings choose another), ranked by chart rank.
 *
 * The OnlyBoosts server has a monthly read budget, so the chart is kept on the phone and fetched
 * again at most every [MAX_AGE_MS], and only when the radio or the Home card's covers ask for it. A stale copy is always
 * preferred to no music: if the server cannot be reached, the last copy is used however old it is.
 */
class ChartRepository(context: Context, private val range: String = "1y") {

    private val cacheFile = File(context.filesDir, "chart-$range.json")
    private val json = Json { ignoreUnknownKeys = true }

    sealed interface Result {
        data class Ok(val songs: List<Song>) : Result
        data class Failed(val reason: String) : Result
    }

    /**
     * One fetch per period at a time, app-wide: Home's covers and the radio can ask at once, and the second asker then
     * finds the first one's fresh copy instead of fetching again.
     */
    suspend fun chart(): Result = locks.computeIfAbsent(range) { Mutex() }.withLock { load() }

    private suspend fun load(): Result = withContext(Dispatchers.IO) {
        val cached = readCache()
        if (cached != null && System.currentTimeMillis() - cached.fetchedAt < MAX_AGE_MS) {
            return@withContext Result.Ok(cached.songs)
        }
        try {
            val songs = fetch()
            writeCache(CachedChart(System.currentTimeMillis(), songs))
            Result.Ok(songs)
        } catch (e: Exception) {
            if (cached != null) Result.Ok(cached.songs)
            else Result.Failed("Couldn't reach OnlyBoosts. Check your connection and try again.")
        }
    }

    private fun fetch(): List<Song> {
        val conn = URL(chartUrl(range)).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept", "application/json")
            if (conn.responseCode != 200) error("HTTP ${conn.responseCode}")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            return parse(body)
        } finally {
            conn.disconnect()
        }
    }

    internal fun parse(body: String): List<Song> =
        json.decodeFromString<ApiPage>(body).episodes.mapNotNull { it.toSong(range) }

    /** The phone's copy only, never the network: for naming rows on the Account tab's lists. */
    fun cachedSongs(): List<Song> = readCache()?.songs.orEmpty()

    private fun readCache(): CachedChart? = try {
        if (cacheFile.isFile) json.decodeFromString<CachedChart>(cacheFile.readText()) else null
    } catch (e: Exception) {
        null
    }

    private fun writeCache(chart: CachedChart) {
        val tmp = File(cacheFile.path + ".tmp")
        tmp.writeText(json.encodeToString(CachedChart.serializer(), chart))
        tmp.renameTo(cacheFile)
    }

    @Serializable
    private data class CachedChart(val fetchedAt: Long, val songs: List<Song>)

    @Serializable
    private data class ApiPage(val episodes: List<ApiEpisode> = emptyList())

    @Serializable
    private data class ApiEpisode(
        val guid: String? = null,
        val title: String? = null,
        val img: String? = null,
        val url: String? = null,
        val show: ApiShow? = null,
        val sats: Long = 0,
        val boosts: Int = 0,
        val boosters: Int = 0,
        val rank: Int = 0,
    ) {
        fun toSong(range: String): Song? {
            val show = show ?: return null
            val itemGuid = guid ?: return null
            val albumGuid = show.guid ?: return null
            val audio = url?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: return null
            return Song(
                itemGuid = itemGuid,
                albumGuid = albumGuid,
                title = title?.trim().orEmpty().ifEmpty { "Untitled" },
                artist = show.author?.trim().orEmpty(),
                album = show.title?.trim().orEmpty(),
                artUrl = img ?: show.img,
                audioUrl = audio,
                sats = sats,
                boosts = boosts,
                boosters = boosters,
                rank = rank,
                rankRange = range,
                feedUrl = show.feed?.takeIf { it.startsWith("https://") || it.startsWith("http://") },
            )
        }
    }

    @Serializable
    private data class ApiShow(
        val guid: String? = null,
        val title: String? = null,
        val img: String? = null,
        val author: String? = null,
        val feed: String? = null,
        @SerialName("medium") val medium: String? = null,
    )

    companion object {
        private val locks = ConcurrentHashMap<String, Mutex>()
        const val MAX_AGE_MS = 6 * 60 * 60 * 1000L
        const val USER_AGENT = "OnlyBoostsAndroid/${BuildConfig.VERSION_NAME}"

        // 200 rows leaves room to backfill the top 100 after removals (Don't Recommend, stage 3). `range` is one of
        // the API's 1w, 1m, 1y, all; the radio offers 1m, 1y and all (RadioSettings).
        fun chartUrl(range: String) =
            "https://onlyboosts.social/api/v1/episodes?medium=music&sort=chart&range=$range&limit=200"
    }
}
