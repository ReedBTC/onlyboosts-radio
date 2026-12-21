package social.onlyboosts.app.radio

import social.onlyboosts.app.data.Song

/**
 * Why the radio picked a song, said in a line under it on Now Playing (Reed, 2026-12-14). It is fixed when the song
 * is queued: favoriting a chart song while it plays doesn't change why it was picked. A song that plays from a playlist says
 * which one.
 */
enum class PickReason(val key: String) {
    FAVORITE("favorite"),
    FOR_YOU("for_you"),
    CHART("chart"),
    PLAYLIST("playlist"),
    /** A song played from an album, favorite or not: the player already names the album, so nothing more is said. */
    ALBUM("album"),
    /** A song played from a list of songs (a search's songs, Recently Played): the player names the list. */
    LIST("list"),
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
        fun line(reason: PickReason?, rank: Int?, rankRange: String?, because: Song.Because? = null, playlistTitle: String? = null): String? = when (reason) {
            // The playlist's name is feed text, shown as text.
            PLAYLIST -> playlistTitle?.takeIf { it.isNotBlank() }?.let { "From the playlist “$it”" } ?: "From a playlist"
            FAVORITE -> "One of your favorites"
            ALBUM, LIST -> null
            FOR_YOU -> forYouLine(because)
            CHART, null -> rank?.let { "No. $it on the OnlyBoosts song chart, ${RadioSettings.rankLabel(rankRange)}" }
        }

        /** For You's line: the seed it came from, when the site named one (its title is feed text, shown as text). */
        private fun forYouLine(because: Song.Because?): String {
            val title = because?.title
            return when {
                because?.kind == Song.Because.FAVORITE && title != null -> "Because you favorited “$title”"
                because?.kind == Song.Because.BOOST && title != null -> "Because you boosted “$title”"
                because?.kind == Song.Because.POPULAR -> "One of the most boosted songs on OnlyBoosts"
                else -> "Recommended for you, from your favorites and boosts"
            }
        }
    }
}
