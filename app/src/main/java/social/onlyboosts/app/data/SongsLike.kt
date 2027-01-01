package social.onlyboosts.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import social.onlyboosts.app.BuildConfig
import social.onlyboosts.app.dontrecommend.ListsCache
import social.onlyboosts.app.playback.NotSongs
import social.onlyboosts.app.radio.SongRules
import java.io.File

/**
 * Songs Like This (a tester's idea, Reed 2027-01-01): a song tapped in search with nothing playing plays on into songs
 * like it. One POST /api/v1/recommend with that song as the only seed and no pubkey, so the listener's own boosts
 * don't seed it (OB-web, 2027-01-01: no endpoint change; a one-song seed returns up to 100 songs, those boosted by the
 * song's boosters first, then the album fill, then the most boosted). Don't Recommend goes along as `exclude`, as For
 * You sends it. Nothing here touches For You's own copy.
 *
 * Kept on the phone for a day per song ([MAX_KEPT] songs), so the same song tapped again asks nothing. Never polled,
 * never per track. When the site has nothing (a song whose album it doesn't know as music) or can't be reached, the
 * past year's song chart stands in, from its own copy on the phone.
 */
class SongsLike(
    private val context: Context,
    /** The site; debug builds can point at a preview of it (-PobApiOrigin), release builds never do. */
    private val origin: String = BuildConfig.API_ORIGIN,
) {
    private val file = File(context.filesDir, FILE)

    /** The songs to play after [seed], best first, without [seed]. Empty only when nothing at all can be had. */
    suspend fun after(seed: Song): List<Song> = withContext(Dispatchers.IO) {
        val lists = ListsCache.load(context)
        val notSongs = NotSongs(context).all()
        val hidden = PlaylistRepository(context).excludes()
        val out = { s: Song ->
            s.id in notSongs || SongRules.isStream(s.audioUrl) || lists.excludes(s) ||
                s.albumGuid in hidden.shows || s.itemGuid in hidden.episodes
        }
        val answer = kept(seed.id) ?: fetch(seed, lists)?.also { keep(seed.id, it) }
        val fallback = if (answer.isNullOrEmpty()) {
            when (val r = ChartRepository(context).chart(1)) {
                is ChartRepository.Result.Ok -> r.songs
                is ChartRepository.Result.Failed -> emptyList()
            }
        } else emptyList()
        pick(seed, answer.orEmpty(), fallback, out)
    }

    private fun fetch(seed: Song, lists: ListsCache): List<Song>? {
        val body = ForYouRepository.requestBody(
            pubkey = null,
            seeds = ForYouRepository.Seeds(albums = emptyList(), songs = listOf(seed.albumGuid to seed.itemGuid)),
            exclude = ForYouRepository.excludeOf(lists.dontRecommend),
            // Only `songs` is read; the album list is asked for at its least.
            albumsLimit = 1,
        )
        val answer = ForYouRepository.post(origin + ForYouRepository.PATH, body) ?: return null
        return ForYouRepository.parse(answer)
    }

    @Serializable
    private data class Kept(val at: Long, val songs: List<Song>)

    private fun readAll(): Map<String, Kept> = try {
        json.decodeFromString(MapSerializer(String.serializer(), Kept.serializer()), file.readText())
    } catch (e: Exception) {
        emptyMap()
    }

    private fun kept(id: String): List<Song>? =
        readAll()[id]?.takeIf { System.currentTimeMillis() - it.at in 0 until DAY_MS }?.songs

    private fun keep(id: String, songs: List<Song>) {
        val now = System.currentTimeMillis()
        val all = readAll().filterValues { now - it.at in 0 until DAY_MS } + (id to Kept(now, songs))
        val trimmed = all.entries.sortedByDescending { it.value.at }.take(MAX_KEPT).associate { it.key to it.value }
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json.encodeToString(MapSerializer(String.serializer(), Kept.serializer()), trimmed))
        tmp.renameTo(file)
    }

    companion object {
        const val FILE = "songs-like.json"
        private const val MAX_KEPT = 10
        private const val DAY_MS = 24 * 60 * 60 * 1000L
        /** The site's most, and what one answer brings. */
        const val MAX = 100
        private val json = Json { ignoreUnknownKeys = true }

        /** "Songs Like …", the list's name on the player. The song's title is feed text, shown as text. */
        fun title(seed: Song) = "Songs Like ${seed.title}"

        /**
         * The site's songs in its order, or when it has none the [fallback] (the chart), less [seed], anything [out]
         * leaves out and repeats; at most [MAX].
         */
        fun pick(seed: Song, answer: List<Song>, fallback: List<Song>, out: (Song) -> Boolean): List<Song> =
            answer.ifEmpty { fallback }.asSequence()
                .filter { it.id != seed.id && !out(it) }
                .distinctBy { it.id }
                .take(MAX)
                .toList()
    }
}
