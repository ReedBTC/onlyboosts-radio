package social.onlyboosts.app.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import social.onlyboosts.app.BuildConfig
import social.onlyboosts.app.boost.OkHttpGet
import social.onlyboosts.app.favorites.FavoritesRepository
import social.onlyboosts.app.nostr.sha256Hex
import java.io.File
import java.net.URLEncoder

/**
 * An album to open (Reed, 2026-12-20, PLAN.md Albums): what its screen shows before its songs are read, and where its
 * songs are. It comes from the member's favorites, a pin, Search or Discover. Feed text, shown as text.
 */
@Serializable
data class AlbumRef(
    val guid: String,
    val title: String,
    val artist: String? = null,
    val artUrl: String? = null,
    /** The album's RSS address; null where only the phone's copy of its songs is known. */
    val feedUrl: String? = null,
)

/**
 * An album's songs, for its screen and for playing it. They come from the album's own feed, on the artist's host, so
 * reading them costs OnlyBoosts nothing (FeedReader keeps each feed a day). A favorite album's songs are already on
 * the phone from the favorites. Every album opened keeps a copy of its songs here, so a pinned album, or one that was
 * playing, plays and resumes after a restart with no connection and whether or not it is still a favorite.
 */
object Albums {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Its songs in the album's order, from the favorites, the feed or the phone's copy, less what the site excludes;
     * null when none can be found. The feed's address is looked for on the phone before OnlyBoosts is asked for it,
     * and OnlyBoosts is asked only when the phone has no copy of the album at all.
     */
    suspend fun songs(context: Context, ref: AlbumRef, favorite: List<Song>? = null): List<Song>? = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val copy = saved(app, ref.guid)
        val fromFeed = if (favorite.isNullOrEmpty()) {
            val url = ref.feedUrl ?: copy.firstNotNullOfOrNull { it.feedUrl }
                ?: FavoritesRepository.savedSongs(app).firstOrNull { it.albumGuid == ref.guid && it.feedUrl != null }?.feedUrl
                ?: if (copy.isEmpty()) feedUrlOf(ref.guid) else null
            url?.let { read(app, ref, it) }
        } else null
        val got = favorite?.takeIf { it.isNotEmpty() } ?: fromFeed ?: copy.takeIf { it.isNotEmpty() }
        if (got != null) keep(app, ref.guid, got)
        got?.let { visible(it, PlaylistRepository(app).freshExcludes()) }
    }

    /**
     * What the app may play of an album (CLAUDE.md: honor excludes.json): nothing when the site excludes the album,
     * otherwise its songs less any the site excludes by item guid. The website's match, as for a playlist.
     */
    fun visible(songs: List<Song>, ex: Excludes): List<Song> =
        songs.filter { it.albumGuid !in ex.shows && it.itemGuid !in ex.episodes }

    /** Whether the site excludes the album, by the phone's copy of the list: its screen and its pin say so. */
    fun excluded(context: Context, guid: String): Boolean = guid in PlaylistRepository(context.applicationContext).excludes().shows

    private suspend fun read(context: Context, ref: AlbumRef, url: String): List<Song>? {
        val feed = try { FeedReader(context).read(url) } catch (e: CancellationException) { throw e } catch (e: Exception) { null } ?: return null
        // The app is music only: a feed that says it is something else is not played as an album.
        if (feed.medium != null && !feed.medium.equals("music", ignoreCase = true)) return emptyList()
        return feed.items.map { i ->
            Song(
                itemGuid = i.guid, albumGuid = ref.guid, title = i.title,
                artist = feed.author.ifBlank { ref.artist.orEmpty() }, album = feed.title.ifBlank { ref.title },
                artUrl = i.image ?: feed.image ?: ref.artUrl, audioUrl = i.audioUrl, feedUrl = url,
            )
        }
    }

    /**
     * An album's RSS address from OnlyBoosts, for one that came with none (a recommended album before the site gave
     * the address with it). One small read, only when such an album is opened.
     */
    private suspend fun feedUrlOf(guid: String): String? {
        val r = try {
            OkHttpGet.get("${BuildConfig.API_ORIGIN}/api/v1/podcasts/${URLEncoder.encode(guid, "UTF-8")}?episodes=0", 200_000, 15_000)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { return null }
        if (r.status != 200 || r.body == null) return null
        val feed = try { (json.parseToJsonElement(r.body).jsonObject["feed"] as? JsonPrimitive)?.contentOrNull } catch (e: Exception) { null }
        return feed?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
    }

    /** The phone's copy of an album's songs; empty when it has none. */
    fun saved(context: Context, guid: String): List<Song> = try {
        json.decodeFromString(ListSerializer(Song.serializer()), file(context, guid).readText())
    } catch (e: Exception) {
        emptyList()
    }

    /** What playing an album looks its songs up in: the favorites' songs and the album's own copy, less what the site excludes. */
    fun lookup(context: Context, guid: String): Map<String, Song> {
        val ex = PlaylistRepository(context.applicationContext).excludes()
        return visible(FavoritesRepository.savedSongs(context) + saved(context, guid), ex).associateBy { it.id }
    }

    private fun keep(context: Context, guid: String, songs: List<Song>) {
        if (songs.isEmpty() || saved(context, guid) == songs) return
        try {
            val f = file(context, guid)
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(json.encodeToString(ListSerializer(Song.serializer()), songs))
            if (!tmp.renameTo(f)) { f.writeText(tmp.readText()); tmp.delete() }
        } catch (e: Exception) {
            // Not kept: the album still plays now, from what was read.
        }
    }

    private fun file(context: Context, guid: String) = File(File(context.applicationContext.filesDir, "albums"), sha256Hex(guid) + ".json")
}
