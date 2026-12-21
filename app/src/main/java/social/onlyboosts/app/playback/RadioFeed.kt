package social.onlyboosts.app.playback

import social.onlyboosts.app.data.Song

/**
 * The rest of a station's round that the player has not been handed yet (PLAN.md Stations: a big station is fed to the
 * player a batch at a time, as playlists are). A round of a station of thousands of songs stays here, and the player
 * holds only the next [batch] of it. A new round is worked out only when this one is used up.
 */
class RadioFeed(private val batch: Int = BATCH) {
    private val pending = ArrayDeque<Song>()

    val isEmpty: Boolean get() = pending.isEmpty()
    val size: Int get() = pending.size

    /** Starts [round] over whatever was waiting; returns its first batch for the player. */
    fun start(round: List<Song>): List<Song> {
        pending.clear()
        pending.addAll(round)
        return next()
    }

    /** The next batch of the round, in its order; empty when the round is used up. */
    fun next(): List<Song> {
        val out = ArrayList<Song>(minOf(batch, pending.size))
        while (out.size < batch && pending.isNotEmpty()) out += pending.removeFirst()
        return out
    }

    /** Leaves out what may no longer play (Don't Recommend, a song found not to be one, no connection). */
    fun retain(keep: (Song) -> Boolean) {
        pending.removeAll { !keep(it) }
    }

    fun clear() = pending.clear()

    companion object {
        const val BATCH = 100
    }
}
