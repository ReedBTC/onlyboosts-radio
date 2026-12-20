package social.onlyboosts.app.playback

import android.content.Context
import androidx.core.content.edit

/**
 * Songs whose audio could not be played (a dead link on the artist's host). They are skipped
 * quietly and tried again after a day (PLAN.md).
 */
class UnavailableSongs(context: Context) {
    private val prefs = context.getSharedPreferences("unavailable_songs", Context.MODE_PRIVATE)

    fun mark(songId: String) {
        prefs.edit { putLong(songId, System.currentTimeMillis()) }
    }

    /** Written off by mistake: it was the connection that failed, not the song's link. */
    fun unmark(songIds: Collection<String>) {
        if (songIds.isNotEmpty()) prefs.edit { songIds.forEach { remove(it) } }
    }

    fun current(): Set<String> {
        val cutoff = System.currentTimeMillis() - RETRY_AFTER_MS
        val stale = prefs.all.filter { (it.value as? Long ?: 0L) < cutoff }.keys
        if (stale.isNotEmpty()) prefs.edit { stale.forEach { remove(it) } }
        return prefs.all.keys - stale
    }

    companion object {
        const val RETRY_AFTER_MS = 24 * 60 * 60 * 1000L
    }
}
