package social.onlyboosts.app.radio

import social.onlyboosts.app.data.Song
import kotlin.random.Random

/**
 * What the radio plays (PLAN.md, The Radio's Song Pool).
 *
 * [chart] must be in the order the server returned it (ranks can tie; the server breaks ties).
 * The pool is the listener's favorites plus the top [chartSize] chart songs that are not favorites
 * and not excluded. An excluded song (Don't Recommend) is replaced by the next song on the chart,
 * so removing songs never shrinks the pool; it only makes it more specific.
 */
object SongPool {
    /** At most this many songs, so a song comes back around (Reed, 2026-12-12). Favorites are never trimmed. */
    const val MAX_POOL = 500

    /**
     * The listener's own radio: favorites, then For You (strongest first), then the top [chartSize] chart songs,
     * none repeated, none excluded. Over [MAX_POOL], the chart's tail goes first, then the weakest For You songs.
     */
    fun build(
        chart: List<Song>,
        favorites: List<Song> = emptyList(),
        excluded: (Song) -> Boolean = { false },
        chartSize: Int = 100,
        forYou: List<Song> = emptyList(),
        maxPool: Int = MAX_POOL,
    ): List<Song> {
        val favs = favorites.distinctBy { it.id }
        val taken = favs.mapTo(HashSet()) { it.id }
        val recs = forYou.distinctBy { it.id }.filter { it.id !in taken && !excluded(it) }
        taken += recs.map { it.id }
        val chartPart = chart
            .distinctBy { it.id }
            .filter { it.id !in taken && !excluded(it) }
            .take(chartSize)
        val room = (maxPool - favs.size).coerceAtLeast(0)
        val chartKept = chartPart.take((room - recs.size).coerceAtLeast(0).coerceAtMost(chartPart.size))
        val recsKept = recs.take((room - chartKept.size).coerceAtLeast(0))
        return favs + recsKept + chartKept
    }
}

/**
 * Plays the pool in passes: every song once per pass, in a fresh order each pass. A Play Less
 * Often song sits out every other pass. A song is never played twice in a row across a pass
 * boundary.
 */
class Shuffler(private val random: Random = Random.Default) {
    private var pass = 0

    fun nextPass(
        pool: List<Song>,
        playLessOften: Set<String> = emptySet(),
        unavailable: Set<String> = emptySet(),
        lastPlayedId: String? = null,
        /** Played twice a pass, the second play in the other half of the pass from the first. */
        twice: Set<String> = emptySet(),
    ): List<Song> {
        val thisPass = pass++
        val songs = pool
            .filter { it.id !in unavailable }
            .filter { it.id !in playLessOften || thisPass % 2 == 0 }
            .shuffled(random)
            .toMutableList()
        if (songs.size > 1 && songs.first().id == lastPlayedId) {
            val swapWith = 1 + random.nextInt(songs.size - 1)
            songs[0] = songs[swapWith].also { songs[swapWith] = songs[0] }
        }
        if (twice.isEmpty() || songs.size < 4) return songs
        // The second play of each favorite goes into the other half of the pass from its first.
        val half = songs.size / 2
        val seconds = songs.withIndex().filter { it.value.id in twice }.map { it }
        val out = songs.toMutableList()
        for ((i, song) in seconds.sortedByDescending { it.index }) {
            val target = if (i < half) half + random.nextInt(songs.size - half + 1) else random.nextInt(half + 1)
            out.add(target.coerceAtMost(out.size), song)
        }
        return out
    }
}
