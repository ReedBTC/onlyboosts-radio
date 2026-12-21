package social.onlyboosts.app.radio

import kotlinx.serialization.Serializable

/**
 * A station (Reed, 2026-12-21, PLAN.md Stations): a name and the sources it blends, each tuned by how many of its
 * songs it brings and how often each of them plays. It plays forever, in rounds, like the radio always has.
 * Kept on the phone ([Stations]).
 */
@Serializable
data class Station(
    val id: String,
    val name: String,
    val sources: List<StationSource>,
) {
    companion object {
        /** The OnlyBoosts Radio: always there, never deleted. */
        const val RADIO_ID = "radio"
        const val RADIO_NAME = "OnlyBoosts Radio"
    }
}

/**
 * One source of a station. [count] is how many songs a ranked source brings (the chart's top N, For You's first N);
 * a whole source (the favorites) brings all of its songs and ignores it. [range] is the chart's period (the chart
 * API's `range`: 1m, 1y or all).
 */
@Serializable
data class StationSource(
    val kind: Kind,
    val count: Int = DEFAULT_COUNT,
    val often: Often = Often.NORMAL,
    val range: String? = null,
) {
    @Serializable
    enum class Kind(val ranked: Boolean) {
        CHART(ranked = true),
        FOR_YOU(ranked = true),
        FAVORITES(ranked = false),
    }

    companion object {
        const val DEFAULT_COUNT = 100
        /** For You is at most this long: the most the site's recommender returns. */
        const val FOR_YOU_MAX = 100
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
