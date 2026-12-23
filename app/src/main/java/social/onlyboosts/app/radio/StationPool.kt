package social.onlyboosts.app.radio

import social.onlyboosts.app.data.DeMu
import social.onlyboosts.app.data.Song

/**
 * What a station plays (PLAN.md Stations), worked out the same way for the player and for the station's editor, so
 * the mix the editor shows is the mix that plays.
 *
 * A song belongs to one source only: the most personal one it is in ([StationSource.Kind.priority]), and it plays
 * as often as that source says. A ranked source brings its top [StationSource.count] songs that no more personal
 * source has taken and that are not excluded (Don't Recommend), so excluding a song never shrinks a source: the next
 * one down takes its place. Stations always honor Don't Recommend; the favorites follow their own rule, applied
 * before they get here. The favorites, an album and songs added are never trimmed. Over [MAX_SONGS] the least
 * personal songs go first.
 */
object StationPool {
    /** At most this many songs a station (Reed, 2026-12-21; a guess to be checked on the phone). */
    const val MAX_SONGS = 10_000

    /** The songs each source can draw from, as the phone has them. */
    data class Inputs(
        /** The songs favorited one by one: always played, whatever Don't Recommend says. */
        val favoriteSongs: List<Song> = emptyList(),
        /** The favorite albums' other songs, Don't Recommend already applied the favorites' way. */
        val favoriteAlbumSongs: List<Song> = emptyList(),
        /** For You, strongest first. */
        val forYou: List<Song> = emptyList(),
        /** The chart of each period (the API's `range`), in the server's order. */
        val charts: Map<String, List<Song>> = emptyMap(),
        /** Each playlist's songs by guid, in the curator's order, music only. */
        val playlists: Map<String, List<Song>> = emptyMap(),
        /** Each album's songs by guid, in the album's order. */
        val albums: Map<String, List<Song>> = emptyMap(),
        /** The DeMu list's album guids, lowercased, for a DeMu Only station; null when it could not be read. */
        val demu: Set<String>? = null,
    )

    data class Built(
        /** Every song once, most personal source first. */
        val songs: List<Song>,
        /** The source index (into the station's sources) each song came from. */
        val sourceOf: Map<String, Int>,
        /** How many songs each source brought, in the station's order. */
        val counts: List<Int>,
        private val sources: List<StationSource>,
        /** More than [MAX_SONGS] songs were asked for; the least personal were left out. */
        val overLimit: Boolean = false,
        /** The songs a playlist lists more than once, with how many times, where its repeats are switched on. */
        val repeats: Map<String, Int> = emptyMap(),
        /** For each source, how many of the songs it brought its playlist lists more than once, switched on or not. */
        val listedTwice: List<Int> = List(counts.size) { 0 },
        /** Each source's plays a round before How Often: its songs, each counted as many times as it plays. */
        private val listed: List<Int> = counts,
    ) {
        fun often(songId: String): Often = sourceOf[songId]?.let { sources[it].often } ?: Often.NORMAL

        /** How many times the song plays each time around, before How Often: more than once only for a duplicate. */
        fun times(songId: String): Int = repeats[songId] ?: 1

        fun kindOf(songId: String): StationSource.Kind? = sourceOf[songId]?.let { sources[it].kind }

        /** Each source's share of what plays, from its songs and how often each plays; zeros when nothing plays. */
        fun shares(): List<Double> {
            val weights = listed.mapIndexed { i, n -> n * sources[i].often.weight }
            val total = weights.sum()
            return if (total <= 0.0) weights.map { 0.0 } else weights.map { it / total }
        }

        /** Plays in one round of the station, on average. */
        fun playsPerRound(): Double = listed.mapIndexed { i, n -> n * sources[i].often.weight }.sum()
    }

    /**
     * A playlist's songs as a station takes them (Reed, 2026-12-21): most boosts first, sats breaking ties, then the
     * curator's order. A song with no figures counts as none.
     */
    fun rankPlaylist(songs: List<Song>): List<Song> =
        songs.sortedWith(compareByDescending<Song> { it.boosts ?: 0 }.thenByDescending { it.sats ?: 0L })

    fun build(
        station: Station,
        inputs: Inputs,
        excluded: (Song) -> Boolean = { false },
        maxSongs: Int = MAX_SONGS,
    ): Built {
        val sources = station.sources
        // Removed from this station: left out of every source, the favorites too; a ranked source takes the next.
        val removed = station.removed.mapTo(HashSet()) { it.id }
        // DeMu Only leaves out every song whose album is not on the list, from every source; with no list, everything.
        val demu = inputs.demu
        val notDemu = { song: Song -> station.demuOnly && (demu == null || !DeMu.holds(demu, song)) }
        val out = { song: Song -> song.id in removed || notDemu(song) }
        val left = { song: Song -> out(song) || excluded(song) }
        val taken = LinkedHashMap<String, Pair<Song, Int>>()
        val repeats = HashMap<String, Int>()
        val listedTwice = MutableList(sources.size) { 0 }
        val order = sources.indices.sortedWith(compareBy({ sources[it].kind.priority }, { it }))
        for (i in order) {
            val source = sources[i]
            when (source.kind) {
                StationSource.Kind.FAVORITES ->
                    inputs.favoriteSongs.forEach { if (it.id !in taken && !out(it)) taken[it.id] = it to i }
                StationSource.Kind.FAVORITE_ALBUMS ->
                    inputs.favoriteAlbumSongs.forEach { if (it.id !in taken && !out(it)) taken[it.id] = it to i }
                StationSource.Kind.SONGS -> takeTop(source.songs, Int.MAX_VALUE, i, taken, left)
                StationSource.Kind.ALBUM -> takeTop(inputs.albums[source.ref].orEmpty(), Int.MAX_VALUE, i, taken, left)
                StationSource.Kind.PLAYLIST -> {
                    val songs = inputs.playlists[source.ref].orEmpty()
                    takeTop(rankPlaylist(songs), source.count.coerceAtLeast(0), i, taken, left)
                    // A song this playlist lists more than once, and that it brought, plays as many times as it is
                    // listed when its repeats are on. A song a more personal source took plays by that source's rule.
                    val times = songs.groupingBy { it.id }.eachCount()
                    taken.forEach { (id, t) ->
                        val n = times[id] ?: 1
                        if (t.second == i && n > 1) {
                            listedTwice[i]++
                            if (source.duplicates) repeats[id] = n
                        }
                    }
                }
                StationSource.Kind.FOR_YOU -> takeTop(
                    // The site fills a short For You with the most boosted songs; in a station the chart is its own
                    // source, so For You is only what was recommended from the listener's favorites and boosts.
                    inputs.forYou.filter { it.because?.kind != Song.Because.POPULAR },
                    source.count.coerceIn(0, StationSource.FOR_YOU_MAX), i, taken, left,
                )
                StationSource.Kind.CHART -> takeTop(
                    inputs.charts[source.range ?: RadioSettings.Start.YEAR.range!!].orEmpty(),
                    source.count.coerceAtLeast(0), i, taken, left,
                )
            }
        }
        val kept = taken.values.take(maxSongs.coerceAtLeast(0))
        val over = taken.size > kept.size
        val counts = MutableList(sources.size) { 0 }
        val listed = MutableList(sources.size) { 0 }
        kept.forEach { (song, i) -> counts[i]++; listed[i] += repeats[song.id] ?: 1 }
        val keptIds = kept.mapTo(HashSet()) { it.first.id }
        return Built(
            songs = kept.map { it.first },
            sourceOf = kept.associate { (song, i) -> song.id to i },
            counts = counts,
            sources = sources,
            overLimit = over,
            repeats = repeats.filterKeys { it in keptIds },
            listedTwice = listedTwice,
            listed = listed,
        )
    }

    /**
     * Whether each of [station]'s charts for [range] brings all the songs its slider asks for from the songs in
     * [inputs]; when one falls short, the chart must be read further. A station at its song limit is full.
     */
    fun chartFull(station: Station, inputs: Inputs, excluded: (Song) -> Boolean, range: String): Boolean {
        val built = build(station, inputs, excluded)
        if (built.overLimit) return true
        return station.sources.withIndex().all { (i, s) ->
            s.kind != StationSource.Kind.CHART || (s.range ?: RadioSettings.Start.YEAR.range!!) != range ||
                built.counts[i] >= s.count
        }
    }

    private fun takeTop(
        songs: List<Song>,
        count: Int,
        index: Int,
        taken: LinkedHashMap<String, Pair<Song, Int>>,
        excluded: (Song) -> Boolean,
    ) {
        var n = 0
        for (song in songs) {
            if (n >= count) break
            if (song.id in taken || excluded(song)) continue
            taken[song.id] = song to index
            n++
        }
    }
}
