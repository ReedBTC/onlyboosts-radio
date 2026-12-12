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
    fun build(
        chart: List<Song>,
        favorites: List<Song> = emptyList(),
        excluded: (Song) -> Boolean = { false },
        chartSize: Int = 100,
    ): List<Song> {
        val favoriteIds = favorites.mapTo(HashSet()) { it.id }
        val chartPart = chart
            .distinctBy { it.id }
            .filter { it.id !in favoriteIds && !excluded(it) }
            .take(chartSize)
        return favorites.distinctBy { it.id } + chartPart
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
        return songs
    }
}
