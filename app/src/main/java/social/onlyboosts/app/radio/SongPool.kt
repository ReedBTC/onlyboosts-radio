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
 * Often song plays on one pass in [lessOftenEvery] (every other pass by default). A favorite plays [favoriteTimes] times a pass, once in
 * each part of it. A song is never played twice in a row, within a pass or across its start.
 */
class Shuffler(private val random: Random = Random.Default) {
    private var pass = 0
    /**
     * Where this session starts in the Play Less Often cycle. A session usually ends long before its first pass does
     * (a pass is many hours), so starting every session at pass 0 would play those songs at the full rate. A random
     * start gives a session's first pass the same one-in-n chance as any later pass. 12 suits every choice (2, 3, 4).
     */
    private val phase = random.nextInt(12)

    fun nextPass(
        pool: List<Song>,
        playLessOften: Set<String> = emptySet(),
        unavailable: Set<String> = emptySet(),
        lastPlayedId: String? = null,
        /** Played [favoriteTimes] times a pass, once in each of that many parts of it. */
        favorites: Set<String> = emptySet(),
        favoriteTimes: Int = 2,
        /** A Play Less Often song plays on one pass in this many (RadioSettings.EVERY). */
        lessOftenEvery: Int = 2,
    ): List<Song> {
        val thisPass = pass++
        val songs = pool
            .filter { it.id !in unavailable }
            .filter { it.id !in playLessOften || (thisPass + phase) % lessOftenEvery.coerceAtLeast(1) == 0 }
            .shuffled(random)
            .toMutableList()
        if (songs.size > 1 && songs.first().id == lastPlayedId) {
            val swapWith = 1 + random.nextInt(songs.size - 1)
            songs[0] = songs[swapWith].also { songs[swapWith] = songs[0] }
        }
        if (favorites.isEmpty() || favoriteTimes <= 1 || songs.size < 2 * favoriteTimes) return songs
        // The pass in [favoriteTimes] parts; a favorite's extra plays go one into each part it isn't already in.
        val parts = favoriteTimes
        val n = songs.size
        fun partOf(i: Int) = i * parts / n
        val buckets = List(parts) { mutableListOf<Song>() }
        songs.forEachIndexed { i, s -> buckets[partOf(i)].add(s) }
        songs.forEachIndexed { i, s ->
            if (s.id !in favorites) return@forEachIndexed
            val own = partOf(i)
            for (b in 0 until parts) if (b != own) buckets[b].add(random.nextInt(buckets[b].size + 1), s)
        }
        return separateRepeats(buckets.flatten(), lastPlayedId)
    }

    /** Moves a song that would play twice in a row (or right after [lastPlayedId]) to a place where it doesn't. */
    private fun separateRepeats(list: List<Song>, lastPlayedId: String?): List<Song> {
        val out = list.toMutableList()
        fun clash(i: Int) = out[i].id == (if (i == 0) lastPlayedId else out[i - 1].id) ||
            (i + 1 < out.size && out[i].id == out[i + 1].id)
        for (i in out.indices) {
            if (!clash(i)) continue
            val j = (out.indices).shuffled(random).firstOrNull { j ->
                j != i && run {
                    out[i] = out[j].also { out[j] = out[i] }
                    val fine = !clash(i) && !clash(j)
                    out[i] = out[j].also { out[j] = out[i] }
                    fine
                }
            } ?: continue
            out[i] = out[j].also { out[j] = out[i] }
        }
        return out
    }
}
