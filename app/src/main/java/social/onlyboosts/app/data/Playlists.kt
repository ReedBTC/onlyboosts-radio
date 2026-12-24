package social.onlyboosts.app.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import social.onlyboosts.app.BuildConfig
import social.onlyboosts.app.boost.HttpGet
import social.onlyboosts.app.boost.OkHttpGet
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** One playlist as OnlyBoosts' directory lists it. Every string is feed text and is shown as plain text. */
@Serializable
data class Playlist(
    val guid: String,
    val title: String,
    /** The site's credit line: "Curated by ChadF", "Made on v4vmusic.com". */
    val credit: String? = null,
    val artUrl: String? = null,
    /** The feed's own count of songs: a fact about the playlist, not a count of what was boosted. */
    val songs: Int = 0,
    /** The curator's own feed date. It moves only when their software bumps it. */
    val updated: Long? = null,
    /** When the collector last saw the content change; null until the site sends it. */
    val changed: Long? = null,
    /** Podcast Index holds the feed, so other apps can resolve a favorite of it: the heart's gate (the site's rule). */
    val inPi: Boolean = false,
    /**
     * How many of [songs] declare a medium other than music (the site's `non_music`, OB-web, 2026-12-20; the same
     * test as [PlaylistTrack.isMusic]). Null until the site sends it, which reads as none.
     */
    val nonMusic: Int? = null,
    /**
     * The npub of the playlist's maker, as the site's directory names it (`owner_npub`): the account a playlist made on
     * Boost Me Bitch was made under, or the npub its own feed declares. My Playlists is the member's own (Reed,
     * 2026-12-24). Never shown.
     */
    val ownerNpub: String? = null,
) {
    /** The size the app shows: the playlist's music. The app never lists, counts or plays the rest. */
    val musicSongs: Int get() = (songs - (nonMusic ?: 0)).coerceAtLeast(0)

    /** The site says it has entries and not one of them is music: the app does not show it. */
    val hasNoMusic: Boolean get() = nonMusic != null && songs > 0 && nonMusic >= songs
}

/**
 * The playlists the member with [pubkeyHex] made: the site's own rule for a member's page (the maker the directory
 * names), in the directory's order. None when logged out.
 */
internal fun List<Playlist>.madeBy(pubkeyHex: String?): List<Playlist> {
    val npub = pubkeyHex?.let { runCatching { social.onlyboosts.app.nostr.Bech32.npubFromHex(it.lowercase()) }.getOrNull() } ?: return emptyList()
    return filter { it.ownerNpub == npub }
}

/** One entry of a playlist, at the curator's [position] (positions skip; they are never renumbered). */
@Serializable
data class PlaylistTrack(
    val position: Int,
    val itemGuid: String? = null,
    val albumGuid: String? = null,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val artUrl: String? = null,
    /** The audio file, when the site knows it. Null for a song whose feed the collector has not resolved. */
    val audioUrl: String? = null,
    val feedUrl: String? = null,
    val durationS: Int? = null,
    /** The index's medium for the song's feed; null when the index does not hold it. */
    val medium: String? = null,
    /** The curator's own section label this song sits under ("166th Edition"), or null. */
    val section: String? = null,
    val sats: Long? = null,
    val boosts: Int? = null,
    val boosters: Int? = null,
) {
    /**
     * Whether the entry is music. The app is music only (Reed, 2026-12-20: "we just don't surface podcasts in any
     * way"): an entry whose feed the index marks as anything else, a podcast episode a curator put in a list, is
     * never listed, counted or played. An entry with no medium is one the index has not identified; it stays.
     */
    val isMusic: Boolean get() = medium == null || medium.equals("music", ignoreCase = true)
}

/** The site's exclusion list, as the two sets the app filters by. */
@Serializable
data class Excludes(val shows: Set<String> = emptySet(), val episodes: Set<String> = emptySet()) {
    fun hidesPlaylist(guid: String) = guid in shows

    /** The site's match: a song goes when its item guid is listed, or its album is. */
    fun hides(t: PlaylistTrack) = (t.itemGuid != null && t.itemGuid in episodes) || (t.albumGuid != null && t.albumGuid in shows)

    companion object {
        val NONE = Excludes()
    }
}

/**
 * Playlists from OnlyBoosts (PLAN.md, Playlists; OB-web's contract of 2026-12-20), kept on the phone.
 *
 * The OnlyBoosts server has a monthly read budget, so nothing here runs on a timer:
 *  - the directory is fetched when a screen or the player asks for it, at most every [DIRECTORY_MAX_AGE_MS];
 *  - a playlist's songs are fetched once and refetched only when the directory says the playlist changed;
 *  - the site's exclusion list (a static file, no database behind it) is read with the directory and filters every
 *    answer, so a song excluded after it was saved here stops showing and playing within six hours.
 * A stale copy is always preferred to nothing.
 *
 * Music only (Reed, 2026-12-20): every answer leaves out the entries that are not music ([PlaylistTrack.isMusic]),
 * and the directory leaves out a playlist that has none. The saved copies keep what the site sent, so the rule is
 * applied on the way out and covers copies saved before it.
 */
class PlaylistRepository(
    private val dir: File,
    private val http: HttpGet = OkHttpGet,
    private val origin: String = BuildConfig.API_ORIGIN,
    private val now: () -> Long = System::currentTimeMillis,
) {
    constructor(context: Context) : this(File(context.filesDir, "playlists"))

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * [playlists] is what the app shows. [noMusic] names the playlists left out of it for holding no music, so the
     * screens can leave them out of the member's favorites and pins as well.
     */
    data class Directory(val playlists: List<Playlist>, val fetchedAt: Long, val noMusic: Set<String> = emptySet())

    sealed interface Songs {
        /** [complete] is false while later pages have not been read yet. */
        data class Ok(val tracks: List<PlaylistTrack>, val complete: Boolean) : Songs
        /** OnlyBoosts no longer lists it (or never did): not playable here. */
        data object Gone : Songs
        data object Failed : Songs
    }

    /** The directory, fetched if the phone's copy is older than six hours. Null when there is none and no connection. */
    suspend fun directory(): Directory? = directoryLock.withLock {
        withContext(Dispatchers.IO) {
            val saved = readDirectory()
            // A copy saved before the app read the makers is read again once, so My Playlists has them at once.
            if (saved != null && saved.version >= DIRECTORY_VERSION && now() - saved.fetchedAt < DIRECTORY_MAX_AGE_MS) return@withContext saved.visible()
            refreshExcludes()
            val fresh = try { fetchDirectory() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            if (fresh != null) {
                val out = SavedDirectory(now(), fresh, DIRECTORY_VERSION)
                write(directoryFile, json.encodeToString(SavedDirectory.serializer(), out))
                out.visible()
            } else {
                saved?.visible()
            }
        }
    }

    /** The phone's copy only, never the network. */
    fun cachedDirectory(): Directory? = readDirectory()?.visible()

    /**
     * A playlist's songs in the curator's order. With [all], every page is read before it answers (shuffle and play
     * need the whole list); without it, a playlist never opened before answers with its first page.
     */
    suspend fun songs(guid: String, all: Boolean): Songs {
        val listing = directory()
        val row = listing?.playlists?.firstOrNull { it.guid == guid }
        // The directory answered and does not list it: gone, or excluded. With no directory at all, the copy stands.
        if (listing != null && row == null) return Songs.Gone
        return locks.computeIfAbsent(guid) { Mutex() }.withLock {
            withContext(Dispatchers.IO) { load(guid, row, all) }
        }
    }

    /** The phone's copy of a playlist's songs, never the network; null when it has none. */
    fun cachedSongs(guid: String): Songs.Ok? = readSaved(guid)?.let { Songs.Ok(visible(it.tracks), it.next == null) }

    /** A saved copy as the answer; a whole one is also checked for holding any music at all ([noteMusic]). */
    private fun answer(saved: Saved): Songs.Ok {
        noteMusic(saved)
        return Songs.Ok(visible(saved.tracks), saved.next == null)
    }

    private suspend fun load(guid: String, row: Playlist?, all: Boolean): Songs {
        val saved = readSaved(guid)
        if (saved != null && isFresh(saved.stamp(), row, now())) {
            if (saved.next == null || !all) return answer(saved)
            // The rest of a list whose first pages are already here.
            val rest = fetchFrom(guid, saved.next, saved.tracks) ?: return Songs.Failed
            val done = saved.copy(tracks = rest, next = null, fetchedAt = now())
            writeSaved(guid, done)
            return answer(done)
        }
        // Never read, or changed since: from the top. A copy that was whole is replaced only by a whole one.
        val wantAll = all || saved?.next == null && saved != null
        val first = try { page(guid, after = null) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        if (first == null) return saved?.let { Songs.Ok(visible(it.tracks), it.next == null) } ?: Songs.Failed
        if (first.gone) {
            file(guid).delete()
            return Songs.Gone
        }
        var tracks = first.tracks
        var next = first.next
        if (wantAll && next != null) {
            tracks = fetchFrom(guid, next, tracks)
                ?: return saved?.let { Songs.Ok(visible(it.tracks), it.next == null) } ?: run {
                    // Nothing older to fall back on: keep the first page, so the screen has something to show.
                    writeSaved(guid, Saved(guid, row?.updated, row?.songs, row?.changed, now(), next, tracks))
                    if (all) Songs.Failed else Songs.Ok(visible(tracks), false)
                }
            next = null
        }
        val out = Saved(guid, row?.updated, row?.songs, row?.changed, now(), next, tracks)
        writeSaved(guid, out)
        return answer(out)
    }

    /**
     * A playlist read to its end that holds entries and not one of them music is remembered, with the directory's
     * `changed` stamp it was read at, and the directory then leaves it out ("if you find a playlist that is all
     * podcasts, don't even show the playlist at all", Reed, 2026-12-20). It comes back when the curator changes it,
     * to be looked at again. The phone learns this only by having read the playlist once; the site's own count
     * ([Playlist.nonMusic]), once the directory carries it, hides it from the start.
     */
    private fun noteMusic(saved: Saved) {
        if (saved.next != null) return
        val none = saved.tracks.isNotEmpty() && saved.tracks.none { it.isMusic }
        val known = readNoMusic()
        if (none) {
            if (saved.guid !in known || known[saved.guid] != saved.changed) writeNoMusic(known + (saved.guid to saved.changed))
        } else if (saved.guid in known) {
            writeNoMusic(known - saved.guid)
        }
    }

    /** Every later page after [after], added to [have]; null when one of them cannot be read. */
    private suspend fun fetchFrom(guid: String, after: Int, have: List<PlaylistTrack>): List<PlaylistTrack>? {
        val out = have.toMutableList()
        var next: Int? = after
        var pages = 0
        while (next != null) {
            if (++pages > MAX_PAGES) return null
            val p = try { page(guid, next) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            if (p == null || p.gone) return null
            // A page that does not move forward would never end.
            if (p.next != null && p.next <= next) return null
            out += p.tracks
            next = p.next
        }
        return out
    }

    private class Page(val tracks: List<PlaylistTrack>, val next: Int?, val gone: Boolean)

    private suspend fun page(guid: String, after: Int?): Page? {
        val path = URLEncoder.encode(guid, "UTF-8").replace("+", "%20")
        val url = "$origin/api/v1/playlists/$path?limit=$PAGE" + (after?.let { "&after=$it" } ?: "")
        val r = http.get(url, SONGS_CAP, TIMEOUT_MS)
        if (r.status == 404) return Page(emptyList(), null, gone = true)
        if (r.status != 200 || r.body == null) return null
        return parseSongs(r.body)?.let { Page(it.first, it.second, gone = false) }
    }

    private suspend fun fetchDirectory(): List<Playlist>? {
        val out = ArrayList<Playlist>()
        var offset: Int? = 0
        var pages = 0
        while (offset != null) {
            if (++pages > MAX_PAGES) break
            val r = http.get("$origin/api/v1/playlists?limit=100&offset=$offset", DIRECTORY_CAP, TIMEOUT_MS)
            if (r.status != 200 || r.body == null) return null
            val page = try { json.decodeFromString<ApiDirectory>(r.body) } catch (e: Exception) { return null }
            // "Pending" means the site has no answer yet; an empty list then is not a fact.
            if (page.pending && page.playlists.isEmpty()) return null
            out += page.playlists.mapNotNull { it.toPlaylist() }
            offset = page.nextOffset?.takeIf { it > offset!! }
        }
        return out.distinctBy { it.guid }
    }

    /** The exclusion list in force: the phone's copy, which [directory] keeps no older than six hours. */
    fun excludes(): Excludes = try {
        json.decodeFromString(SavedExcludes.serializer(), excludesFile.readText()).excludes
    } catch (e: Exception) {
        Excludes.NONE
    }

    /** The exclusion list, read again first when the phone's copy is six hours old (Discover Albums uses it too). */
    suspend fun freshExcludes(): Excludes = withContext(Dispatchers.IO) {
        val saved = try { json.decodeFromString(SavedExcludes.serializer(), excludesFile.readText()) } catch (e: Exception) { null }
        if (saved == null || now() - saved.fetchedAt >= DIRECTORY_MAX_AGE_MS) refreshExcludes()
        excludes()
    }

    private suspend fun refreshExcludes() {
        val r = try { http.get("$origin/excludes.json", EXCLUDES_CAP, TIMEOUT_MS) } catch (e: CancellationException) { throw e } catch (e: Exception) { return }
        if (r.status != 200 || r.body == null) return
        val parsed = parseExcludes(r.body) ?: return
        write(excludesFile, json.encodeToString(SavedExcludes.serializer(), SavedExcludes(now(), parsed)))
    }

    /** What the app may show of a playlist: its music, less what the site excludes. */
    private fun visible(tracks: List<PlaylistTrack>): List<PlaylistTrack> {
        val ex = excludes()
        return tracks.filter { it.isMusic && !ex.hides(it) }
    }

    private fun SavedDirectory.visible(): Directory {
        val ex = excludes()
        val known = readNoMusic()
        val listed = playlists.filterNot { ex.hidesPlaylist(it.guid) }
        // The site's count says so; or the phone found it so by reading it, and it is unchanged since.
        val noMusic = listed.filter { it.hasNoMusic || (it.guid in known && known[it.guid] == it.changed) }.mapTo(HashSet()) { it.guid }
        return Directory(listed.filterNot { it.guid in noMusic }, fetchedAt, noMusic)
    }

    private fun readNoMusic(): Map<String, Long?> = try {
        json.decodeFromString(NoMusic.serializer(), noMusicFile.readText()).found
    } catch (e: Exception) {
        emptyMap()
    }

    private fun writeNoMusic(found: Map<String, Long?>) = write(noMusicFile, json.encodeToString(NoMusic.serializer(), NoMusic(found)))

    private val directoryFile get() = File(dir, "directory.json")
    private val excludesFile get() = File(dir, "excludes.json")
    private val noMusicFile get() = File(dir, "no-music.json")
    private fun file(guid: String) = File(dir, "songs-" + sha256(guid) + ".json")

    private fun readDirectory(): SavedDirectory? = try {
        json.decodeFromString(SavedDirectory.serializer(), directoryFile.readText())
    } catch (e: Exception) {
        null
    }

    private fun readSaved(guid: String): Saved? = try {
        json.decodeFromString(Saved.serializer(), file(guid).readText()).takeIf { it.guid == guid }
    } catch (e: Exception) {
        null
    }

    private fun writeSaved(guid: String, saved: Saved) = write(file(guid), json.encodeToString(Saved.serializer(), saved))

    private fun write(file: File, text: String) {
        dir.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(text)
        tmp.renameTo(file)
    }

    @Serializable
    private data class SavedDirectory(val fetchedAt: Long, val playlists: List<Playlist>, val version: Int = 0)

    @Serializable
    private data class SavedExcludes(val fetchedAt: Long, val excludes: Excludes)

    /** Playlists found to hold no music, each with the directory's `changed` stamp it was read at. */
    @Serializable
    private data class NoMusic(val found: Map<String, Long?> = emptyMap())

    /** A playlist's songs as saved; [next] is the position to ask after, null once every page is here. */
    @Serializable
    private data class Saved(
        val guid: String,
        val updated: Long?,
        val songs: Int?,
        val changed: Long?,
        val fetchedAt: Long,
        val next: Int?,
        val tracks: List<PlaylistTrack>,
    ) {
        fun stamp() = Stamp(updated, songs, changed, fetchedAt)
    }

    /** What a saved copy was read against. */
    data class Stamp(val updated: Long?, val songs: Int?, val changed: Long?, val fetchedAt: Long)

    @Serializable
    private data class ApiDirectory(
        val playlists: List<ApiPlaylist> = emptyList(),
        @SerialName("next_offset") val nextOffset: Int? = null,
        val pending: Boolean = false,
    )

    @Serializable
    private data class ApiPlaylist(
        val guid: String? = null,
        val title: String? = null,
        val author: String? = null,
        val credit: String? = null,
        val img: String? = null,
        val songs: Int? = null,
        val updated: Long? = null,
        val changed: Long? = null,
        @SerialName("in_pi") val inPi: Boolean? = null,
        @SerialName("non_music") val nonMusic: Int? = null,
        @SerialName("owner_npub") val ownerNpub: String? = null,
    ) {
        fun toPlaylist(): Playlist? {
            val g = guid?.trim()?.takeIf { it.isNotEmpty() && it.length <= GUID_MAX } ?: return null
            return Playlist(
                guid = g,
                title = title?.trim().orEmpty().ifEmpty { "Untitled playlist" },
                credit = credit?.trim()?.takeIf { it.isNotEmpty() } ?: author?.trim()?.takeIf { it.isNotEmpty() },
                artUrl = web(img),
                songs = (songs ?: 0).coerceAtLeast(0),
                updated = updated,
                changed = changed,
                // False and null both mean no heart (the site's rule).
                inPi = inPi == true,
                nonMusic = nonMusic?.takeIf { it >= 0 },
                ownerNpub = ownerNpub?.trim()?.lowercase()?.takeIf { it.startsWith("npub1") && it.length <= NPUB_MAX },
            )
        }
    }

    @Serializable
    private data class ApiSongs(val songs: List<ApiSong> = emptyList(), val next: Int? = null)

    @Serializable
    private data class ApiSong(
        val position: Int? = null,
        val guid: String? = null,
        val title: String? = null,
        val img: String? = null,
        val url: String? = null,
        val duration: Double? = null,
        @SerialName("in_index") val inIndex: Boolean = false,
        val sats: Long? = null,
        val boosts: Int? = null,
        val boosters: Int? = null,
        val section: String? = null,
        val show: ApiShow? = null,
    )

    @Serializable
    private data class ApiShow(
        val guid: String? = null,
        val title: String? = null,
        val img: String? = null,
        val feed: String? = null,
        val medium: String? = null,
        val author: String? = null,
    )

    @Serializable
    private data class ApiExcludeEntry(val guid: String? = null)

    @Serializable
    private data class ApiExcludes(val shows: List<ApiExcludeEntry> = emptyList(), val episodes: List<ApiExcludeEntry> = emptyList())

    /** One page of songs and the position to ask after next; null when the answer is not one. */
    internal fun parseSongs(body: String): Pair<List<PlaylistTrack>, Int?>? {
        val page = try { json.decodeFromString<ApiSongs>(body) } catch (e: Exception) { return null }
        val tracks = page.songs.mapNotNull { s ->
            val position = s.position ?: return@mapNotNull null
            PlaylistTrack(
                position = position,
                itemGuid = s.guid?.trim()?.takeIf { it.isNotEmpty() },
                albumGuid = s.show?.guid?.trim()?.takeIf { it.isNotEmpty() },
                title = s.title?.trim().orEmpty().ifEmpty { "Unknown song" },
                artist = s.show?.author?.trim().orEmpty(),
                album = s.show?.title?.trim().orEmpty(),
                artUrl = web(s.img) ?: web(s.show?.img),
                audioUrl = web(s.url),
                feedUrl = web(s.show?.feed),
                durationS = s.duration?.takeIf { it > 0 && it < Int.MAX_VALUE }?.toInt(),
                medium = s.show?.medium?.trim()?.takeIf { it.isNotEmpty() },
                section = s.section?.trim()?.takeIf { it.isNotEmpty() },
                sats = s.sats.takeIf { s.inIndex },
                boosts = s.boosts.takeIf { s.inIndex },
                boosters = s.boosters.takeIf { s.inIndex },
            )
        }
        return tracks to page.next
    }

    /** The site's excludes.json: `shows` and `episodes` by guid. Its other lists, and keys starting with `_`, are not ours. */
    internal fun parseExcludes(body: String): Excludes? = try {
        val f = json.decodeFromString<ApiExcludes>(body)
        Excludes(f.shows.mapNotNullTo(HashSet()) { it.guid?.takeIf { g -> g.isNotEmpty() } }, f.episodes.mapNotNullTo(HashSet()) { it.guid?.takeIf { g -> g.isNotEmpty() } })
    } catch (e: Exception) {
        null
    }

    companion object {
        private val directoryLock = Mutex()
        private val locks = ConcurrentHashMap<String, Mutex>()

        const val DIRECTORY_MAX_AGE_MS = 6 * 60 * 60 * 1000L
        /** The saved directory's shape: 1 since it carries each playlist's maker. An older copy is read again once. */
        const val DIRECTORY_VERSION = 1
        private const val NPUB_MAX = 100
        /** Until the site's `changed` stamp is live, a copy is read again after a week whatever the directory says. */
        const val SAFETY_REFETCH_MS = 7 * 24 * 60 * 60 * 1000L
        /** The API's largest page of songs. */
        const val PAGE = 500
        private const val MAX_PAGES = 40
        private const val GUID_MAX = 200
        private const val DIRECTORY_CAP = 2_000_000
        private const val SONGS_CAP = 4_000_000
        private const val EXCLUDES_CAP = 4_000_000
        private const val TIMEOUT_MS = 20_000L

        private fun web(u: String?) = u?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

        private fun sha256(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

        /**
         * Whether a saved copy still stands against the directory's [row] (null: no directory to check against, so it
         * stands). With the site's `changed` stamp, only that decides. Without it, the curator's date and the count
         * decide, with a weekly refetch as the safety (OB-web, 2026-12-20: `updated` alone is not reliable).
         */
        internal fun isFresh(saved: Stamp, row: Playlist?, now: Long): Boolean = when {
            row == null -> true
            row.changed != null -> saved.changed == row.changed
            else -> saved.updated == row.updated && saved.songs == row.songs && now - saved.fetchedAt < SAFETY_REFETCH_MS
        }
    }
}
