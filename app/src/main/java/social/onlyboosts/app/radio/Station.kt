package social.onlyboosts.app.radio

import kotlinx.serialization.Serializable
import social.onlyboosts.app.data.Song

/**
 * A station (Reed, 2026-12-21, PLAN.md Stations): a name and the sources it blends, each tuned by how many of its
 * songs it brings and how often each of them plays. It plays forever, in rounds, like the radio always has.
 * Kept on the phone ([Stations]) and, for a member who is logged in, backed up to Nostr ([social.onlyboosts.app.backup]).
 */
@Serializable
data class Station(
    val id: String,
    val name: String,
    val sources: List<StationSource>,
    /** Shown under Pinned Stations on Home. */
    val pinned: Boolean = false,
    /**
     * Songs taken out of this station only (Reed, 2026-12-21: Remove From Station, on the player), whatever source
     * brings them; listed in its editor to be put back. Don't Recommend is the listener's list for every station.
     */
    val removed: List<RemovedSong> = emptyList(),
    /** Its card's color, by name (ui.CardColor); the OnlyBoosts Radio's blue when unset (Reed, 2026-12-21). */
    val color: String? = null,
    /**
     * DeMu Only (stations plan, 2026-12-21; Reed, 2026-12-22: one switch for the whole station, every source): a song
     * plays only if its album is on the DeMu list ([social.onlyboosts.app.data.DeMu]), favorites included.
     */
    val demuOnly: Boolean = false,
    /**
     * When the listener made it (or restored it), and when they last changed it, in milliseconds: the backup's
     * rules ([social.onlyboosts.app.backup.BackupMerge]). Both 0 on a station the app starts with and the listener
     * has not touched, which never overwrites the account's copy.
     */
    val addedAt: Long = 0,
    val editedAt: Long = 0,
) {
    /** Untouched since the app made it: a phone's starting station, which the account's own copy always replaces. */
    val untouched: Boolean get() = addedAt == 0L && editedAt == 0L

    /** The same station, its times aside. */
    fun sameAs(other: Station) = copy(addedAt = 0, editedAt = 0) == other.copy(addedAt = 0, editedAt = 0)

    companion object {
        /** The OnlyBoosts Radio, the station a phone starts with; it can be deleted like any other. */
        const val RADIO_ID = "radio"
        const val RADIO_NAME = "OnlyBoosts Radio"
    }
}

/** A song taken out of one station, with what its editor shows of it. */
@Serializable
data class RemovedSong(val id: String, val title: String, val artist: String, val artUrl: String? = null)

/**
 * One source of a station. [count] is how many songs a ranked source brings (the chart's top N, For You's first N, a
 * playlist's first N by boosts, [ALL] for all of it); a whole source (the favorites, an album, songs added) brings
 * all of its songs and ignores it. [range] is the chart's period (the chart API's `range`: 1w, 1m, 1y or all).
 */
@Serializable
data class StationSource(
    val kind: Kind,
    val count: Int = DEFAULT_COUNT,
    val often: Often = Often.NORMAL,
    val range: String? = null,
    /** A playlist's or an album's guid. */
    val ref: String? = null,
    /** A playlist's or an album's name, and under it the curator or the artist: feed text, shown as written. */
    val title: String? = null,
    val subtitle: String? = null,
    val artUrl: String? = null,
    /** An album's RSS address, where its songs are read from. */
    val feedUrl: String? = null,
    /** Songs You Added, one at a time. */
    val songs: List<Song> = emptyList(),
    /**
     * A playlist's repeats: a song it lists more than once plays that many times each time around (Reed, 2026-12-21:
     * "sometimes people like duplicates, it's a way to increase the frequency of a specific song"; one switch per
     * playlist, off by default).
     */
    val duplicates: Boolean = false,
) {
    /**
     * [priority] decides which source a song counts under when two bring it: the most personal one (Reed,
     * 2026-12-21: songs added, then favorite songs, favorite albums, an album, a playlist, For You, the chart).
     */
    @Serializable
    enum class Kind(val ranked: Boolean, val priority: Int) {
        CHART(ranked = true, priority = 6),
        FOR_YOU(ranked = true, priority = 5),
        /** The songs favorited one by one. Before 2026-12-21 it also held the favorite albums' songs ([Stations]). */
        FAVORITES(ranked = false, priority = 1),
        FAVORITE_ALBUMS(ranked = false, priority = 2),
        PLAYLIST(ranked = true, priority = 4),
        ALBUM(ranked = false, priority = 3),
        SONGS(ranked = false, priority = 0),
    }

    /** Which source this is, for telling two of a kind apart (two playlists, two charts). */
    val key: String get() = "$kind:${ref ?: range.orEmpty()}"

    companion object {
        const val DEFAULT_COUNT = 100
        /** For You is at most this long: the most the site's recommender returns. */
        const val FOR_YOU_MAX = 100
        /** The chart slider's top: a chart source brings at most this many songs of its own. */
        const val CHART_MAX = 200
        /** A playlist's whole length. */
        const val ALL = Int.MAX_VALUE
    }
}

/**
 * How often each song of a source plays, against any other song of the station (Reed, 2026-12-21): half as often
 * (one round in two), normal, twice or three times a round.
 */
@Serializable
enum class Often(val label: String, val timesPerRound: Int, val everyRounds: Int) {
    HALF("Half as often", 1, 2),
    NORMAL("Normal", 1, 1),
    TWICE("Twice as often", 2, 1),
    THREE("Three times as often", 3, 1),
    ;

    /** Plays a round, on average: what a song counts for in a station's mix. */
    val weight: Double get() = timesPerRound.toDouble() / everyRounds

    companion object {
        /** Today's "how often favorites play" setting (1, 2 or 3) as a source's Often. */
        fun ofTimes(times: Int): Often = when (times) { 2 -> TWICE; 3 -> THREE; else -> NORMAL }
    }
}
