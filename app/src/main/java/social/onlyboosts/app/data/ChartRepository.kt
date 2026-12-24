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
 * It comes in pages of [PAGE] rows. The first is read for every chart; a station reads further pages only when its
 * other sources and Don't Recommend leave the chart short of the songs its slider asks for (Reed, 2026-12-23: "if
 * they favorite another we'd reach down to 151 automatically"), up to [MAX_PAGES].
 *
 * The OnlyBoosts server has a monthly read budget, so the chart is kept on the phone and fetched
 * again at most every [MAX_AGE_MS], and only when the radio or the Home card's covers ask for it. A stale copy is always
 * preferred to no music: if the server cannot be reached, the last copy is used however old it is.
 */
class ChartRepository(context: Context, private val range: String = "1y") {

    private val cacheFile = File(context.filesDir, "chart-$range.json")
    private val json = Json { ignoreUnknownKeys = true }

    sealed interface Result {
        /** [more]: the chart goes on past these songs, and another page may be read. */
        data class Ok(val songs: List<Song>, val more: Boolean = false) : Result
        data class Failed(val reason: String) : Result
    }

    /**
     * One fetch per period at a time, app-wide: Home's covers and the radio can ask at once, and the second asker then
     * finds the first one's fresh copy instead of fetching again.
     */
    suspend fun chart(pages: Int = 1): Result = locks.computeIfAbsent(range) { Mutex() }.withLock { load(pages.coerceIn(1, MAX_PAGES)) }

    private suspend fun load(pages: Int): Result = withContext(Dispatchers.IO) {
        val first = page(0, notBefore = 0L)
            ?: return@withContext Result.Failed("Couldn't reach OnlyBoosts. Check your connection and try again.")
        val songs = LinkedHashMap<String, Song>()
        first.songs.forEach { songs.putIfAbsent(it.id, it) }
        var last = first
        var read = 1
        // A deeper page is read again whenever the first one was, so the pages follow one ranking. One that can't be
        // had ends the chart there; the songs already read still play.
        while (read < pages && last.full) {
            last = page(read, notBefore = first.fetchedAt) ?: return@withContext Result.Ok(songs.values.toList(), more = false)
            last.songs.forEach { songs.putIfAbsent(it.id, it) }
            read++
        }
        Result.Ok(songs.values.toList(), more = last.full && read < MAX_PAGES)
    }

    /** Page [n], from the phone when its copy is fresh and no older than [notBefore]; the last copy if the server can't be reached. */
    private fun page(n: Int, notBefore: Long): CachedChart? {
        val file = cacheFile(n)
        val cached = readCache(file)
        val now = System.currentTimeMillis()
        if (cached != null && now - cached.fetchedAt < MAX_AGE_MS && cached.fetchedAt >= notBefore) return cached
        return try {
            val (songs, rows) = fetch(n)
            CachedChart(now, songs, full = rows >= PAGE).also { writeCache(file, it) }
        } catch (e: Exception) {
            cached
        }
    }

    private fun cacheFile(n: Int) = if (n == 0) cacheFile else File(cacheFile.parentFile, "chart-$range-$n.json")

    /** Page [n]'s songs, and how many rows the server sent (a short page is the chart's end). */
    private fun fetch(n: Int): Pair<List<Song>, Int> {
        val conn = URL(chartUrl(range, n * PAGE)).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept", "application/json")
            if (conn.responseCode != 200) error("HTTP ${conn.responseCode}")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val rows = json.decodeFromString<ApiPage>(body).episodes
            return rows.mapNotNull { it.toSong(range) } to rows.size
        } finally {
            conn.disconnect()
        }
    }

    /** The phone's copy only, never the network: for naming rows on the Account tab's lists. */
    fun cachedSongs(): List<Song> = (0 until MAX_PAGES).flatMap { readCache(cacheFile(it))?.songs.orEmpty() }

    private fun readCache(file: File): CachedChart? = try {
        if (file.isFile) json.decodeFromString<CachedChart>(file.readText()) else null
    } catch (e: Exception) {
        null
    }

    private fun writeCache(file: File, chart: CachedChart) {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json.encodeToString(CachedChart.serializer(), chart))
        tmp.renameTo(file)
    }

    /** [full]: the server sent a whole page, so the chart may go on (a copy from before pages were read says so). */
    @Serializable
    private data class CachedChart(val fetchedAt: Long, val songs: List<Song>, val full: Boolean = true)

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
                // A row with no rank (Most Favorited Songs, say) has none, never a rank of 0.
                rank = rank.takeIf { it > 0 },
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

        /** Rows a page: the most the API sends at once. */
        const val PAGE = 200
        /** At most this many pages a chart, 1,000 songs: deep enough for a DeMu Only station's chart. */
        const val MAX_PAGES = 5

        // `range` is one of the API's 1w, 1m, 1y, all; the radio offers 1m, 1y and all (RadioSettings).
        private val rowsJson = Json { ignoreUnknownKeys = true }

        /** Songs from an episodes answer in the chart's shape (a follows chart's, say); null when it can't be read. */
        internal fun songsOf(body: String, range: String): List<Song>? =
            try { rowsJson.decodeFromString<ApiPage>(body).episodes.mapNotNull { it.toSong(range) } } catch (e: Exception) { null }

        fun chartUrl(range: String, offset: Int = 0) =
            "https://onlyboosts.social/api/v1/episodes?medium=music&sort=chart&range=$range&limit=$PAGE" +
                (if (offset > 0) "&offset=$offset" else "")
    }
}
