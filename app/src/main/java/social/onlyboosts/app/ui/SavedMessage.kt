package social.onlyboosts.app.ui

/**
 * The message after hearts are saved. One heart reads as before; several saved together (one approval) are counted, so
 * the listener can see that one approval covered them all (Reed, 2026-12-23: "3 albums added to your favorites").
 */
object SavedMessage {
    enum class Heart(val one: String, val many: String) {
        SONG("song", "songs"),
        ALBUM("album", "albums"),
        PLAYLIST("playlist", "playlists"),
        ARTIST("artist", "artists"),
    }

    /** [saved] is each press's heart (null when unknown) and whether it added. */
    fun of(saved: List<Pair<Heart?, Boolean>>): String {
        val adds = saved.filter { it.second }
        val removes = saved.filterNot { it.second }
        if (saved.size <= 1 || saved.any { it.first == null }) return when {
            removes.isEmpty() -> "Added to your favorites."
            adds.isEmpty() -> "Removed from your favorites."
            else -> "Your favorites are saved."
        }
        val added = count(adds.map { it.first!! })
        val removed = count(removes.map { it.first!! })
        return when {
            removes.isEmpty() -> "${capital(added)} added to your favorites."
            adds.isEmpty() -> "${capital(removed)} removed from your favorites."
            else -> "Favorites saved: $added added, $removed removed."
        }
    }

    /** "3 albums", "2 songs and 1 album", "1 song, 2 albums and 1 playlist". */
    private fun count(hearts: List<Heart>): String {
        val parts = Heart.entries.mapNotNull { h ->
            hearts.count { it == h }.takeIf { it > 0 }?.let { n -> "$n ${if (n == 1) h.one else h.many}" }
        }
        return if (parts.size <= 1) parts.joinToString() else parts.dropLast(1).joinToString(", ") + " and " + parts.last()
    }

    private fun capital(s: String) = s.replaceFirstChar { it.uppercase() }
}
