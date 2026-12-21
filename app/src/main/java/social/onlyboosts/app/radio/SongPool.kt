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
 * Plays the pool in passes: every song once per pass, in a fresh order each pass. A song's [Often] says how much
 * more or less: twice or three times a pass, once in each part of it, or half as often (on one pass in two). A Play
 * Less Often song plays on one pass in [lessOftenEvery] (every other pass by default). A song is never played twice
 * in a row, within a pass or across its start.
 */
class Shuffler(private val random: Random = Random.Default) {
    private var pass = 0
    /**
     * Where this session starts in the cycles above. A session usually ends long before its first pass does (a pass
     * is many hours), so starting every session at pass 0 would play those songs at the full rate. A random start
     * gives a session's first pass the same one-in-n chance as any later pass. 24 suits every cycle (2, 3, 4, 6, 8).
     */
    private val phase = random.nextInt(24)

    fun nextPass(
        pool: List<Song>,
        playLessOften: Set<String> = emptySet(),
        unavailable: Set<String> = emptySet(),
        lastPlayedId: String? = null,
        /** Played [favoriteTimes] times a pass, once in each of that many parts of it, unless [often] says otherwise. */
        favorites: Set<String> = emptySet(),
        favoriteTimes: Int = 2,
        /** A Play Less Often song plays on one pass in this many (RadioSettings.EVERY). */
        lessOftenEvery: Int = 2,
        /** Each song's Often, from its station source (StationPool); a song not in it plays as [favorites] says. */
        often: Map<String, Often> = emptyMap(),
        /** A duplicate a station allows (StationPool.Built.repeats): its plays a pass are multiplied by this. */
        repeats: Map<String, Int> = emptyMap(),
    ): List<Song> {
        val thisPass = pass++
        fun oftenOf(id: String) = often[id] ?: if (id in favorites) Often.ofTimes(favoriteTimes) else Often.NORMAL
        fun timesOf(id: String) = oftenOf(id).timesPerRound * (repeats[id] ?: 1)
        val songs = pool
            .filter { it.id !in unavailable }
            .filter {
                val every = oftenOf(it.id).everyRounds * (if (it.id in playLessOften) lessOftenEvery.coerceAtLeast(1) else 1)
                (thisPass + phase) % every == 0
            }
            .shuffled(random)
            .toMutableList()
        if (songs.size > 1 && songs.first().id == lastPlayedId) {
            val swapWith = 1 + random.nextInt(songs.size - 1)
            songs[0] = songs[swapWith].also { songs[swapWith] = songs[0] }
        }
        // At most half as many parts as songs, so no part is a song alone; a song asked to play more times than
        // that plays once in every part.
        val parts = minOf(songs.maxOfOrNull { timesOf(it.id) } ?: 1, songs.size / 2)
        if (parts <= 1) return songs
        // The pass in [parts] parts; a song's extra plays go one into each of that many parts it isn't already in.
        val n = songs.size
        fun partOf(i: Int) = i * parts / n
        val buckets = List(parts) { mutableListOf<Song>() }
        songs.forEachIndexed { i, s -> buckets[partOf(i)].add(s) }
        songs.forEachIndexed { i, s ->
            val times = timesOf(s.id)
            if (times <= 1) return@forEachIndexed
            val own = partOf(i)
            val others = (0 until parts).filter { it != own }.let { if (times >= parts) it else it.shuffled(random).take(times - 1) }
            for (b in others) buckets[b].add(random.nextInt(buckets[b].size + 1), s)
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
