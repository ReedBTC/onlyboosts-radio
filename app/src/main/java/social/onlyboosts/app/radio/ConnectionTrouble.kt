package social.onlyboosts.app.radio

/**
 * Tells a song whose own link is dead from a connection that has stopped working while Android still calls it up: a
 * network that changed under the app, a Wi-Fi sign-in page, a VPN that dropped. Both look the same for one song (it
 * would not connect). A dead link is skipped quietly and left alone for a day; treating a bad connection that way
 * walks down a playlist in silence, writing each song off for a day (seen 2026-12-20: 23 songs in a minute and a
 * half).
 *
 * The rule: one or two songs that will not connect are taken for dead links and skipped, as they always were. A
 * third in a row, with nothing playing in between, cannot be told from here, so the question is asked outright: can
 * the phone reach OnlyBoosts ([Verdict.Check], answered by the service)?
 *
 * - It cannot: the connection. The songs written off on the way are given back, nothing more is written off, and
 *   the song at hand is tried again patiently, as when Android says there is no connection at all.
 * - It can: the song is tried once more at once, now that the connection is known to work. If it fails again and
 *   OnlyBoosts still answers, its link is dead, and so were the ones before it. If it plays, the failures were a
 *   passing break, and the songs written off in it are given back.
 *
 * So dead links cost a moment each, however many come in a row, and a bad connection writes nothing off.
 */
class ConnectionTrouble {
    sealed interface Verdict {
        /** The song's own link: write it off for the day and go on to the next. */
        data object Dead : Verdict

        /** It cannot be told from here: find out whether OnlyBoosts can be reached, and bring the answer to [checked]. */
        data object Check : Verdict

        /**
         * Try this song again: [now], because the connection was just seen working, or after a wait, because it was
         * not. [giveBack] are songs written off on the way to finding that out.
         */
        data class Retry(val now: Boolean, val giveBack: List<String> = emptyList()) : Verdict

        /**
         * OnlyBoosts could not be reached in [PATIENCE] tries of this song: on to the next without writing this one
         * off, so that dead links met while OnlyBoosts itself is down cannot stop a playlist for good.
         */
        data object MoveOn : Verdict
    }

    /** Songs written off one after another with nothing playing in between: not final until the run is explained. */
    private val written = ArrayList<String>()

    /** A check found the connection down, and nothing has been reached since. */
    private var down = false

    /** The song given one more try because a check found the connection working. */
    private var cleared: String? = null
    private var triedId: String? = null
    private var tries = 0

    /**
     * A song is playing: the connection works, and the count starts over. Returns the songs to give back: those
     * written off just before, when what plays now is a song that was only retried because the connection was
     * found working, which makes those failures a passing break.
     */
    fun played(): List<String> {
        val giveBack = if (cleared != null) written.toList() else emptyList()
        reset()
        return giveBack
    }

    /** A host answered, even with "not found": the connection works and the song is at fault. The count starts over. */
    fun answered() = reset()

    /** [songId] would not connect. */
    fun failed(songId: String): Verdict {
        if (down || cleared == songId) return Verdict.Check
        if (songId in written) return Verdict.Dead
        if (written.size < IN_A_ROW - 1) {
            written.add(songId)
            return Verdict.Dead
        }
        return Verdict.Check
    }

    /** The answer to a [Verdict.Check] for [songId]: whether OnlyBoosts could be reached. Never asks again itself. */
    fun checked(songId: String, works: Boolean): Verdict {
        if (works) {
            down = false
            triedId = null
            tries = 0
            if (cleared == songId) {
                // It failed again with the connection working before and after: its link. The run is explained.
                reset()
                return Verdict.Dead
            }
            cleared = songId
            return Verdict.Retry(now = true)
        }
        val giveBack = written.toList()
        written.clear()
        down = true
        cleared = null
        if (songId != triedId) { triedId = songId; tries = 0 }
        tries++
        return if (tries > PATIENCE) Verdict.MoveOn else Verdict.Retry(now = false, giveBack = giveBack)
    }

    private fun reset() {
        written.clear()
        down = false
        cleared = null
        triedId = null
        tries = 0
    }

    companion object {
        /** The song at which failures one after another stop being taken for dead links without asking. */
        const val IN_A_ROW = 3

        /** Tries of one song, each after a longer wait, before going on to the next while OnlyBoosts cannot be reached. */
        const val PATIENCE = 5
    }
}
