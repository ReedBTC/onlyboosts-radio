package social.onlyboosts.app.radio

/**
 * Tells a song whose own link is dead from a connection that has stopped working while Android still calls it up: a
 * network that changed under the app, a Wi-Fi sign-in page, a VPN that dropped. Both look the same for one song (it
 * would not connect), and a dead link is skipped quietly and left alone for a day. Treating a bad connection that
 * way walks down a playlist in silence, writing each song off for a day (seen 2026-12-20: 23 songs in a minute and a
 * half).
 *
 * The rule: one host that will not connect is that host's trouble, and its songs are skipped. Songs on different
 * hosts failing one after another, with nothing playing in between, is the connection's. From then on nothing is
 * written off, the songs written off on the way here are given back, and the song at hand is tried again patiently,
 * as it is when Android says there is no connection at all.
 */
class ConnectionTrouble {
    sealed interface Verdict {
        /** The song's own link: write it off for the day and go on to the next. */
        data object Dead : Verdict

        /**
         * The connection. [giveBack] are songs written off on the way to finding this out. Try this song again
         * after a wait; or, once it has been tried [PATIENCE] times, [moveOn] to the next without writing it off,
         * so three truly dead links in a row cannot stop a playlist for good.
         */
        data class Connection(val giveBack: List<String>, val moveOn: Boolean) : Verdict
    }

    private val streak = ArrayList<Pair<String, String?>>()
    private var suspected = false
    private var triedId: String? = null
    private var tries = 0

    /** A song played, or a host answered (even with "not found"): the connection works, and the count starts over. */
    fun reached() {
        streak.clear()
        suspected = false
        triedId = null
        tries = 0
    }

    /** [songId], on [host], would not connect. */
    fun failed(songId: String, host: String?): Verdict {
        if (suspected) {
            if (songId != triedId) { triedId = songId; tries = 0 }
            tries++
            return Verdict.Connection(emptyList(), moveOn = tries > PATIENCE)
        }
        if (streak.lastOrNull()?.first != songId) streak.add(songId to host)
        if (streak.size < IN_A_ROW || streak.distinctBy { it.second }.size < 2) return Verdict.Dead
        suspected = true
        triedId = songId
        tries = 1
        // The song at hand was never written off; the ones before it in the run were.
        return Verdict.Connection(streak.dropLast(1).map { it.first }, moveOn = false)
    }

    companion object {
        /** This many songs failing one after another, on at least two hosts, is the connection. */
        const val IN_A_ROW = 3

        /** Tries of one song, each after a longer wait, before going on to the next while the connection is doubted. */
        const val PATIENCE = 5
    }
}
