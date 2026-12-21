package social.onlyboosts.app.radio

import social.onlyboosts.app.data.Song

/**
 * What a station plays (PLAN.md Stations), worked out the same way for the player and for the station's editor, so
 * the mix the editor shows is the mix that plays.
 *
 * A song belongs to one source only: the most personal one it is in (the favorites, then For You, then the chart),
 * and it plays as often as that source says. A ranked source brings its top [StationSource.count] songs that no
 * more personal source has taken and that are not excluded (Don't Recommend), so excluding a song never shrinks a
 * source: the next one down takes its place. The favorites are never trimmed. Over [MAX_SONGS] the least personal
 * songs go first.
 */
object StationPool {
    /** At most this many songs a station (Reed, 2026-12-21; a guess to be checked on the phone). */
    const val MAX_SONGS = 10_000

    /** The songs each source can draw from, as the phone has them. */
    data class Inputs(
        /** The member's favorite songs, Don't Recommend already applied the favorites' way. */
        val favorites: List<Song> = emptyList(),
        /** For You, strongest first. */
        val forYou: List<Song> = emptyList(),
        /** The chart of each period (the API's `range`), in the server's order. */
        val charts: Map<String, List<Song>> = emptyMap(),
    )

    data class Built(
        /** Every song once, most personal source first. */
        val songs: List<Song>,
        /** The source index (into the station's sources) each song came from. */
        val sourceOf: Map<String, Int>,
        /** How many songs each source brought, in the station's order. */
        val counts: List<Int>,
        private val sources: List<StationSource>,
    ) {
        fun often(songId: String): Often = sourceOf[songId]?.let { sources[it].often } ?: Often.NORMAL

        fun kindOf(songId: String): StationSource.Kind? = sourceOf[songId]?.let { sources[it].kind }

        /** Each source's share of what plays, from its songs and how often each plays; zeros when nothing plays. */
        fun shares(): List<Double> {
            val weights = counts.mapIndexed { i, n -> n * sources[i].often.weight }
            val total = weights.sum()
            return if (total <= 0.0) weights.map { 0.0 } else weights.map { it / total }
        }

        /** Plays in one round of the station, on average. */
        fun playsPerRound(): Double = counts.mapIndexed { i, n -> n * sources[i].often.weight }.sum()
    }

    /** The order sources take their songs in: the most personal first. */
    private fun priority(kind: StationSource.Kind) = when (kind) {
        StationSource.Kind.FAVORITES -> 0
        StationSource.Kind.FOR_YOU -> 1
        StationSource.Kind.CHART -> 2
    }

    fun build(
        station: Station,
        inputs: Inputs,
        excluded: (Song) -> Boolean = { false },
        maxSongs: Int = MAX_SONGS,
    ): Built {
        val sources = station.sources
        val taken = LinkedHashMap<String, Pair<Song, Int>>()
        val order = sources.indices.sortedWith(compareBy({ priority(sources[it].kind) }, { it }))
        for (i in order) {
            val source = sources[i]
            when (source.kind) {
                StationSource.Kind.FAVORITES ->
                    inputs.favorites.forEach { if (it.id !in taken) taken[it.id] = it to i }
                StationSource.Kind.FOR_YOU -> takeTop(
                    // The site fills a short For You with the most boosted songs; in a station the chart is its own
                    // source, so For You is only what was recommended from the listener's favorites and boosts.
                    inputs.forYou.filter { it.because?.kind != Song.Because.POPULAR },
                    source.count.coerceIn(0, StationSource.FOR_YOU_MAX), i, taken, excluded,
                )
                StationSource.Kind.CHART -> takeTop(
                    inputs.charts[source.range ?: RadioSettings.Start.YEAR.range!!].orEmpty(),
                    source.count.coerceAtLeast(0), i, taken, excluded,
                )
            }
        }
        val kept = taken.values.take(maxSongs.coerceAtLeast(0))
        val counts = MutableList(sources.size) { 0 }
        kept.forEach { (_, i) -> counts[i]++ }
        return Built(
            songs = kept.map { it.first },
            sourceOf = kept.associate { (song, i) -> song.id to i },
            counts = counts,
            sources = sources,
        )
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
