package social.onlyboosts.app.playback

import android.content.Context
import androidx.core.content.edit

/** The song that was playing and where it stopped, so a resume picks up where the listener left off. */
class LastPlayed(context: Context) {
    private val prefs = context.getSharedPreferences("last_played", Context.MODE_PRIVATE)

    fun set(songId: String, positionMs: Long) = prefs.edit {
        putString(KEY_ID, songId)
        putLong(KEY_POSITION, positionMs.coerceAtLeast(0))
    }

    fun get(): Pair<String, Long>? {
        val id = prefs.getString(KEY_ID, null) ?: return null
        return id to prefs.getLong(KEY_POSITION, 0)
    }

    private companion object {
        const val KEY_ID = "id"
        const val KEY_POSITION = "position"
    }
}
