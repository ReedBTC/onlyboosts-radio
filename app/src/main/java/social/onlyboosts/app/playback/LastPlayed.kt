package social.onlyboosts.app.playback

import android.content.Context
import androidx.core.content.edit

/**
 * The song that was playing and where it stopped, so a resume picks up where the listener left off; and the playlist
 * it was playing from, when it was one, so a resume returns to the playlist and not to the radio.
 */
class LastPlayed(context: Context) {
    private val prefs = context.getSharedPreferences("last_played", Context.MODE_PRIVATE)

    /** [playlistPosition] is the song's place in the playlist it came from; null for any other song. */
    fun set(songId: String, positionMs: Long, playlistPosition: Int? = null) = prefs.edit {
        putString(KEY_ID, songId)
        putLong(KEY_POSITION, positionMs.coerceAtLeast(0))
        if (playlistPosition != null) putInt(KEY_PLAYLIST_POSITION, playlistPosition) else remove(KEY_PLAYLIST_POSITION)
    }

    fun get(): Pair<String, Long>? {
        val id = prefs.getString(KEY_ID, null) ?: return null
        return id to prefs.getLong(KEY_POSITION, 0)
    }

    fun playlistPosition(): Int? = if (prefs.contains(KEY_PLAYLIST_POSITION)) prefs.getInt(KEY_PLAYLIST_POSITION, 0) else null

    /** A playlist that was playing: which one, the name it was shown under, and whether it was shuffled. */
    data class Playlist(val guid: String, val title: String, val shuffle: Boolean)

    /** What was playing: [playlist], or null for the radio and Shuffle Favorites. */
    fun setPlaylist(playlist: Playlist?) = prefs.edit {
        if (playlist == null) {
            remove(KEY_PLAYLIST_GUID); remove(KEY_PLAYLIST_TITLE); remove(KEY_PLAYLIST_SHUFFLE)
        } else {
            putString(KEY_PLAYLIST_GUID, playlist.guid)
            putString(KEY_PLAYLIST_TITLE, playlist.title)
            putBoolean(KEY_PLAYLIST_SHUFFLE, playlist.shuffle)
        }
    }

    fun playlist(): Playlist? {
        val guid = prefs.getString(KEY_PLAYLIST_GUID, null) ?: return null
        return Playlist(guid, prefs.getString(KEY_PLAYLIST_TITLE, null).orEmpty(), prefs.getBoolean(KEY_PLAYLIST_SHUFFLE, false))
    }

    private companion object {
        const val KEY_ID = "id"
        const val KEY_POSITION = "position"
        const val KEY_PLAYLIST_POSITION = "playlist_position"
        const val KEY_PLAYLIST_GUID = "playlist_guid"
        const val KEY_PLAYLIST_TITLE = "playlist_title"
        const val KEY_PLAYLIST_SHUFFLE = "playlist_shuffle"
    }
}
