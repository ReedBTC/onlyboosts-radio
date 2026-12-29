package social.onlyboosts.app.playback

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One song that played, with what Boost and Favorite need to act on it later. */
@Serializable
data class Played(
    /** The song's id: album guid, newline, item guid. */
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val artUrl: String? = null,
    val feedUrl: String? = null,
    val sats: Long? = null,
    val boosts: Int? = null,
    val boosters: Int? = null,
    val rank: Int? = null,
    /**
     * The song's own audio address (never the debug stand-in), so a tap in Recently Played can play it again after
     * the app restarts. Null for songs recorded before 2026-12-16.
     */
    val audioUrl: String? = null,
    /** Sats this play's auto boost landed, once it has (Recently Played marks it); null otherwise. */
    val autoBoosted: Long? = null,
)

/**
 * The songs that played most recently, newest first, kept on this phone only (Reed, 2026-12-13: the last 10 songs,
 * on the player screen, each with Boost and Favorite). A song is recorded once it is actually playing, so a dead link
 * or a skipped non-song never appears. The player service writes it; the screens read [songs].
 */
object PlayHistory {
    /** Shown on the player screen. */
    const val SHOWN = 10
    /** Kept: the songs shown, plus the one playing now (it is on screen already, so the list leaves it out). */
    const val KEPT = SHOWN + 1
    private const val KEY = "songs"

    private val json = Json { ignoreUnknownKeys = true }
    private val _songs = MutableStateFlow<List<Played>>(emptyList())
    val songs: StateFlow<List<Played>> = _songs
    @Volatile private var prefs: SharedPreferences? = null

    fun load(context: Context): SharedPreferences = prefs ?: synchronized(this) {
        prefs ?: context.applicationContext.getSharedPreferences("play_history", Context.MODE_PRIVATE).also { p ->
            _songs.value = decode(p.getString(KEY, null))
            prefs = p
        }
    }

    fun record(context: Context, song: Played) {
        val p = load(context)
        val next = add(_songs.value, song)
        if (next == _songs.value) return
        _songs.value = next
        p.edit { putString(KEY, json.encodeToString(next)) }
    }

    /**
     * The song [id]'s auto boost landed [sats]: its row in Recently Played says so. A later play of the same song is a
     * new row, unmarked until its own auto boost lands.
     */
    fun markAutoBoosted(context: Context, id: String, sats: Long) {
        val p = load(context)
        synchronized(this) {
            val cur = _songs.value
            val k = cur.indexOfFirst { it.id == id }
            if (k < 0) return
            val next = cur.toMutableList().also { it[k] = it[k].copy(autoBoosted = sats) }
            _songs.value = next
            p.edit { putString(KEY, json.encodeToString(next)) }
        }
    }

    /** [song] first; an earlier play of the same song moves up rather than appearing twice. */
    fun add(list: List<Played>, song: Played): List<Played> =
        (listOf(song) + list.filter { it.id != song.id }).take(KEPT)

    /** What the player screen lists: up to [SHOWN] songs, newest first, without the one playing now. */
    fun past(list: List<Played>, currentId: String?): List<Played> =
        list.filter { it.id != currentId }.take(SHOWN)

    /**
     * Where a tap in Recently Played goes back to in the player's own playlist: the nearest play of [id] behind
     * [current], searching backwards so a song that plays twice a pass is found behind, never ahead. Null when the
     * playlist no longer holds it.
     */
    fun indexBehind(playlistIds: List<String>, current: Int, id: String): Int? =
        (minOf(current, playlistIds.size) - 1 downTo 0).firstOrNull { playlistIds[it] == id }

    /** The song [id] and every song recorded after it, oldest first, ending with the newest; null when it isn't here. */
    fun replayFrom(list: List<Played>, id: String): List<Played>? {
        val k = list.indexOfFirst { it.id == id }
        return if (k < 0) null else list.subList(0, k + 1).asReversed()
    }

    fun decode(text: String?): List<Played> =
        if (text == null) emptyList()
        else try { json.decodeFromString<List<Played>>(text).take(KEPT) } catch (e: Exception) { emptyList() }
}
