package social.onlyboosts.app.radio

/** What counts as a song for the radio. */
object SongRules {
    /** Longer than this is a set, a mix or a recording, not a song (Reed, 2026-12-12). */
    const val MAX_SONG_MS = 20 * 60 * 1000L

    /** A streaming playlist (HLS or DASH) is a live event or a video, never a song file. */
    fun isStream(audioUrl: String): Boolean {
        val path = audioUrl.substringBefore('?').substringBefore('#').lowercase()
        return path.endsWith(".m3u8") || path.endsWith(".mpd")
    }

    fun isTooLong(durationMs: Long): Boolean = durationMs > MAX_SONG_MS
}
