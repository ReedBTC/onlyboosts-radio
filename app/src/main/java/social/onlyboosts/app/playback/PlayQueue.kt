package social.onlyboosts.app.playback

import kotlinx.coroutines.flow.MutableStateFlow
import social.onlyboosts.app.radio.PlaylistQueue

/**
 * The playlist (or favorited album) playing, in the order it is playing, for the player's queue panel (Reed,
 * 2026-12-20: "Sometimes I want to know, where am I in this playlist?"). The player service writes it and the
 * screens read it; both live in one process, as with [PlayHistory]. A long playlist is thousands of songs, which is
 * why the order is shared here and not sent through the media session.
 */
object PlayQueue {
    /**
     * [entries] is the whole play order. [index] is the song playing, when [playing]; when the listener cut in with
     * a song of their own, it is the song the playlist carries on with (-1 when nothing is left to come).
     */
    data class State(val guid: String, val entries: List<PlaylistQueue.Entry>, val index: Int, val playing: Boolean)

    /** Null while the radio or Shuffle Favorites plays: neither is a list with a place in it. */
    val state = MutableStateFlow<State?>(null)
}
