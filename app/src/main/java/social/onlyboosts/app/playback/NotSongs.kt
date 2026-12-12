package social.onlyboosts.app.playback

import android.content.Context
import androidx.core.content.edit

/**
 * Items the player found are not songs: over [SongRules.MAX_SONG_MS] long, or a live stream.
 * The radio never picks them again (Reed, 2026-12-12: "over 20 minutes, it's not a song anymore").
 */
class NotSongs(context: Context) {
    private val prefs = context.getSharedPreferences("not_songs", Context.MODE_PRIVATE)

    fun mark(songId: String) = prefs.edit { putLong(songId, System.currentTimeMillis()) }

    fun all(): Set<String> = prefs.all.keys
}
