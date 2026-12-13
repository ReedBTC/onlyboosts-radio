package social.onlyboosts.app.downloads

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.media3.common.util.UnstableApi
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.scheduler.Requirements
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import social.onlyboosts.app.BuildConfig
import social.onlyboosts.app.data.ChartRepository
import social.onlyboosts.app.data.Song
import social.onlyboosts.app.favorites.FavoritesRepository
import social.onlyboosts.app.playback.DebugAudio
import social.onlyboosts.app.playback.NotSongs
import social.onlyboosts.app.radio.SongRules
import java.io.File
import java.util.concurrent.Executors

/**
 * Downloaded Favorites (PLAN.md, stage 5). While the switch is on, every favorite song is kept on the phone; a new
 * favorite downloads when the list next reads, and an unhearted one is removed.
 *
 * Media3's DownloadManager does the work, with no download service: downloads run while the app is open or the radio
 * is playing (which keeps the process alive), and pick up where they left off the next time either starts. Each
 * download is keyed by the song's id, in the cache and in the player's MediaItem alike, and carries the song itself,
 * so the radio can play downloaded songs with no connection at all.
 *
 * ⚠️ A download is removed only when a list read that can be believed no longer holds the song: the read was trusted,
 * its private half was open, and neither the song nor its album is on the list. A failed feed fetch or an untrusted
 * read never deletes anything; deleting and downloading again would count again in the artist's download stats.
 *
 * Main thread only.
 */
@OptIn(UnstableApi::class)
object Downloads {
    data class Status(
        val on: Boolean = false,
        val mobileData: Boolean = false,
        /** Songs this phone is keeping, in any state. */
        val total: Int = 0,
        val done: Int = 0,
        val failed: Int = 0,
        val bytes: Long = 0,
        /** Songs waiting for Wi-Fi (or storage) before they can download. */
        val waiting: Boolean = false,
    )

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status
    private val _done = MutableStateFlow<Set<String>>(emptySet())
    /** Ids of the songs fully on this phone. */
    val done: StateFlow<Set<String>> = _done

    private var manager: DownloadManager? = null
    private var cache: SimpleCache? = null
    private lateinit var prefs: SharedPreferences
    private val all = LinkedHashMap<String, Download>()
    private val json = Json { ignoreUnknownKeys = true }

    /** The downloads' cache, which the player reads through so a downloaded song plays from the phone. */
    fun cache(context: Context): Cache {
        init(context)
        return cache!!
    }

    fun init(context: Context): DownloadManager {
        manager?.let { return it }
        val app = context.applicationContext
        prefs = app.getSharedPreferences("downloads", Context.MODE_PRIVATE)
        val db = StandaloneDatabaseProvider(app)
        val c = SimpleCache(File(app.filesDir, "downloads"), NoOpCacheEvictor(), db)
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(ChartRepository.USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
        val m = DownloadManager(app, db, c, http, Executors.newFixedThreadPool(2))
        m.maxParallelDownloads = 2
        m.requirements = requirements(prefs.getBoolean(KEY_MOBILE, false))
        m.addListener(object : DownloadManager.Listener {
            override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) {
                all[download.request.id] = download
                publish()
            }

            override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
                all.remove(download.request.id)
                publish()
            }

            override fun onRequirementsStateChanged(downloadManager: DownloadManager, requirements: Requirements, notMetRequirements: Int) = publish()
            override fun onDownloadsPausedChanged(downloadManager: DownloadManager, downloadsPaused: Boolean) = publish()
        })
        m.downloadIndex.getDownloads().use { cursor ->
            while (cursor.moveToNext()) cursor.download.let { all[it.request.id] = it }
        }
        cache = c
        manager = m
        resumeIfAllowed()
        publish()
        return m
    }

    /** Debug builds download only the local silent file (tests never fetch a real song); release builds always may. */
    private fun allowed() = !BuildConfig.DEBUG || DebugAudio.url != null

    private fun resumeIfAllowed() {
        val m = manager ?: return
        if (prefs.getBoolean(KEY_ON, false) && allowed()) m.resumeDownloads() else m.pauseDownloads()
    }

    private fun requirements(mobileData: Boolean) = Requirements(
        (if (mobileData) Requirements.NETWORK else Requirements.NETWORK_UNMETERED) or Requirements.DEVICE_STORAGE_NOT_LOW,
    )

    /** Turns the switch on (and downloads the list now) or off (and removes every download). */
    fun setOn(context: Context, on: Boolean, snapshot: FavoritesRepository.Snapshot?) {
        val m = init(context)
        prefs.edit { putBoolean(KEY_ON, on) }
        if (on) {
            resumeIfAllowed()
            snapshot?.let { sync(context, it) }
        } else {
            m.removeAllDownloads()
            m.pauseDownloads()
        }
        publish()
    }

    fun setMobileData(context: Context, on: Boolean) {
        val m = init(context)
        prefs.edit { putBoolean(KEY_MOBILE, on) }
        m.requirements = requirements(on)
        publish()
    }

    /** Logging out removes the account's downloads and turns the switch off. */
    fun clear(context: Context) = setOn(context, false, null)

    /** Brings the downloads in line with a list just read. Does nothing while the switch is off. */
    fun sync(context: Context, snap: FavoritesRepository.Snapshot) {
        val m = init(context)
        if (!prefs.getBoolean(KEY_ON, false) || !allowed()) return
        resumeIfAllowed()
        val skip = NotSongs(context).all()
        val wanted = snap.playable.filter { it.id !in skip && !SongRules.isStream(it.audioUrl) }
        val failed = all.values.filter { it.state == Download.STATE_FAILED }.mapTo(HashSet()) { it.request.id }
        val p = plan(wanted, all.keys, failed, mayAdd = snap.trusted, mayRemove = mayRemove(snap), keeps = { keeps(snap, it) })
        p.remove.forEach { m.removeDownload(it) }
        p.add.forEach { m.addDownload(request(it)) }
        // The cover too, into the image cache, so a downloaded song shows its art with no connection.
        val images = SingletonImageLoader.get(context)
        p.add.mapNotNull { it.artUrl }.distinct().forEach { images.enqueue(ImageRequest.Builder(context).data(it).build()) }
    }

    /** The songs fully on this phone, for the radio with no connection. */
    fun songs(): List<Song> = all.values.filter { it.state == Download.STATE_COMPLETED }.mapNotNull { d ->
        try { json.decodeFromString(Song.serializer(), d.request.data.decodeToString()) } catch (e: Exception) { null }
    }

    private fun request(song: Song) = DownloadRequest.Builder(song.id, Uri.parse(DebugAudio.url ?: song.audioUrl))
        .setCustomCacheKey(song.id)
        .setData(json.encodeToString(Song.serializer(), song).encodeToByteArray())
        .build()

    private fun publish() {
        val m = manager ?: return
        val downloads = all.values
        val done = downloads.filter { it.state == Download.STATE_COMPLETED }
        val pending = downloads.count { it.state == Download.STATE_QUEUED || it.state == Download.STATE_DOWNLOADING || it.state == Download.STATE_RESTARTING }
        _done.value = done.mapTo(HashSet()) { it.request.id }
        _status.value = Status(
            on = prefs.getBoolean(KEY_ON, false),
            mobileData = prefs.getBoolean(KEY_MOBILE, false),
            total = downloads.count { it.state != Download.STATE_REMOVING },
            done = done.size,
            failed = downloads.count { it.state == Download.STATE_FAILED },
            bytes = done.sumOf { it.bytesDownloaded },
            waiting = pending > 0 && m.notMetRequirements != 0,
        )
    }

    data class Plan(val add: List<Song>, val remove: List<String>)

    /**
     * What to add and remove. On a trusted read ([mayAdd]), a wanted song the list [keeps] is added if it is not kept
     * yet or its download failed. A kept song is removed only when [mayRemove] and the list no longer [keeps] it, never
     * merely because it is missing from [wanted]: that list depends on every feed fetch succeeding.
     */
    fun plan(
        wanted: List<Song>,
        kept: Collection<String>,
        failed: Set<String>,
        mayAdd: Boolean,
        mayRemove: Boolean,
        keeps: (String) -> Boolean,
    ): Plan {
        val have = kept.toHashSet()
        val remove = if (mayRemove) kept.filter { !keeps(it) } else emptyList()
        val add = if (!mayAdd) emptyList() else wanted.distinctBy { it.id }
            .filter { (it.id !in have || it.id in failed) && keeps(it.id) }
        return Plan(add, remove)
    }

    /** A read that can be believed: trusted, with its private half open (a locked half may hold the song). */
    fun mayRemove(snap: FavoritesRepository.Snapshot) = snap.trusted && snap.lockedCiphertext == null

    /** The list holds the song itself or its album, from the list's own entries (no feed fetch involved). */
    fun keeps(snap: FavoritesRepository.Snapshot, songId: String): Boolean {
        val parts = songId.split('\n')
        if (parts.size != 2) return false
        return "${parts[0]}|${parts[1]}" in snap.itemKeys || parts[0] in snap.feedKeys
    }

    /** The card's status line. */
    fun describe(st: Status): String {
        if (!st.on) return "Keep your favorites on this phone, to play them with no connection."
        if (st.total == 0) return "Nothing to download yet."
        val size = size(st.bytes)
        val base = when {
            st.done == st.total -> "All ${st.total} ${if (st.total == 1) "song" else "songs"} on this phone · $size"
            st.waiting -> "${st.done} of ${st.total} on this phone · waiting for ${if (st.mobileData) "a connection" else "Wi-Fi"}"
            else -> "${st.done} of ${st.total} on this phone · $size"
        }
        return if (st.failed > 0) "$base · ${st.failed} couldn't download" else base
    }

    fun size(bytes: Long): String = when {
        bytes >= 1_000_000_000 -> String.format(java.util.Locale.ROOT, "%.1f GB", bytes / 1e9)
        else -> "${(bytes + 500_000) / 1_000_000} MB"
    }

    private const val KEY_ON = "on"
    private const val KEY_MOBILE = "mobile_data"
}
