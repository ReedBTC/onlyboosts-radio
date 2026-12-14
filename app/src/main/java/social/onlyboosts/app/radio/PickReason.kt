package social.onlyboosts.app.radio

import social.onlyboosts.app.data.Song

/**
 * Why the radio picked a song, said in a line under it on Now Playing (Reed, 2026-12-14). It is fixed when the song
 * is queued: favoriting a chart song while it plays doesn't change why it was picked. Playlists join this later
 * ("From your playlist …").
 */
enum class PickReason(val key: String) {
    FAVORITE("favorite"),
    FOR_YOU("for_you"),
    CHART("chart"),
    ;

    companion object {
        fun of(key: String?): PickReason? = entries.firstOrNull { it.key == key }

        /** Why each song in [pool] is there: a favorite first, then For You, and otherwise the chart. */
        fun forPool(pool: List<Song>, favoriteIds: Set<String>, forYouIds: Set<String>): Map<String, PickReason> =
            pool.associate {
                it.id to when (it.id) {
                    in favoriteIds -> FAVORITE
                    in forYouIds -> FOR_YOU
                    else -> CHART
                }
            }

        /** The line under the song on Now Playing, or null when there is nothing to say. */
        fun line(reason: PickReason?, rank: Int?, rankRange: String?): String? = when (reason) {
            FAVORITE -> "One of your favorites"
            FOR_YOU -> "Recommended for you, from your favorites and boosts"
            CHART, null -> rank?.let { "No. $it on the OnlyBoosts song chart, ${RadioSettings.rankLabel(rankRange)}" }
        }
    }
}
