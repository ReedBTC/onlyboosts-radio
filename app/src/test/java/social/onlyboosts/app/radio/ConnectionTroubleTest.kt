package social.onlyboosts.app.radio

import org.junit.Assert.assertEquals
import org.junit.Test
import social.onlyboosts.app.radio.ConnectionTrouble.Verdict

class ConnectionTroubleTest {
    @Test fun `one or two songs that will not connect are dead links`() {
        val t = ConnectionTrouble()
        assertEquals(Verdict.Dead, t.failed("a"))
        // The next one plays: whatever fails later starts a new count, and nothing is given back.
        assertEquals(emptyList<String>(), t.played())
        assertEquals(Verdict.Dead, t.failed("b"))
        assertEquals(Verdict.Dead, t.failed("c"))
        assertEquals(emptyList<String>(), t.played())
        assertEquals(Verdict.Dead, t.failed("d"))
    }

    @Test fun `the third in a row is not guessed at`() {
        val t = ConnectionTrouble()
        assertEquals(Verdict.Dead, t.failed("a"))
        assertEquals(Verdict.Dead, t.failed("b"))
        assertEquals(Verdict.Check, t.failed("c"))
    }

    @Test fun `no connection gives back the songs written off and waits on the song at hand`() {
        val t = ConnectionTrouble()
        t.failed("a"); t.failed("b")
        assertEquals(Verdict.Check, t.failed("c"))
        assertEquals(Verdict.Retry(now = false, giveBack = listOf("a", "b")), t.checked("c", works = false))
        // Tried again and again while OnlyBoosts cannot be reached: nothing more is written off or given back.
        repeat(ConnectionTrouble.PATIENCE - 1) {
            assertEquals(Verdict.Check, t.failed("c"))
            assertEquals(Verdict.Retry(now = false), t.checked("c", works = false))
        }
        // Then on to the next, not written off, and the next is waited on the same way.
        assertEquals(Verdict.Check, t.failed("c"))
        assertEquals(Verdict.MoveOn, t.checked("c", works = false))
        assertEquals(Verdict.Check, t.failed("d"))
        assertEquals(Verdict.Retry(now = false), t.checked("d", works = false))
    }

    @Test fun `a whole album on one host is held, not written off, when the connection is what failed`() {
        val t = ConnectionTrouble()
        assertEquals(Verdict.Dead, t.failed("track1"))
        assertEquals(Verdict.Dead, t.failed("track2"))
        assertEquals(Verdict.Check, t.failed("track3"))
        assertEquals(Verdict.Retry(now = false, giveBack = listOf("track1", "track2")), t.checked("track3", works = false))
    }

    @Test fun `dead links in a row cost one more try each third song, with no wait`() {
        val t = ConnectionTrouble()
        assertEquals(Verdict.Dead, t.failed("a"))
        assertEquals(Verdict.Dead, t.failed("b"))
        assertEquals(Verdict.Check, t.failed("c"))
        // OnlyBoosts answers: the song is tried once more at once.
        assertEquals(Verdict.Retry(now = true), t.checked("c", works = true))
        // It fails again and OnlyBoosts still answers: its link is dead. Nothing is given back.
        assertEquals(Verdict.Check, t.failed("c"))
        assertEquals(Verdict.Dead, t.checked("c", works = true))
        // The run is explained, and the count starts over.
        assertEquals(Verdict.Dead, t.failed("d"))
        assertEquals(Verdict.Dead, t.failed("e"))
        assertEquals(Verdict.Check, t.failed("f"))
        assertEquals(Verdict.Retry(now = true), t.checked("f", works = true))
        assertEquals(Verdict.Check, t.failed("f"))
        assertEquals(Verdict.Dead, t.checked("f", works = true))
    }

    @Test fun `a passing break gives back the songs it cost`() {
        val t = ConnectionTrouble()
        t.failed("a"); t.failed("b")
        assertEquals(Verdict.Check, t.failed("c"))
        // The connection is back by the time it is asked about: the song is tried again, and plays.
        assertEquals(Verdict.Retry(now = true), t.checked("c", works = true))
        assertEquals(listOf("a", "b"), t.played())
        // Given back once only.
        assertEquals(emptyList<String>(), t.played())
    }

    @Test fun `the connection dropping between the check and the retry is not the song's fault`() {
        val t = ConnectionTrouble()
        t.failed("a"); t.failed("b")
        assertEquals(Verdict.Check, t.failed("c"))
        assertEquals(Verdict.Retry(now = true), t.checked("c", works = true))
        assertEquals(Verdict.Check, t.failed("c"))
        assertEquals(Verdict.Retry(now = false, giveBack = listOf("a", "b")), t.checked("c", works = false))
    }

    @Test fun `once the connection returns a song that plays ends the wait and one that does not is a dead link`() {
        val t = ConnectionTrouble()
        t.failed("a"); t.failed("b"); t.failed("c")
        t.checked("c", works = false)
        // It plays on a later try: all is well, and there is nothing left to give back.
        assertEquals(emptyList<String>(), t.played())
        assertEquals(Verdict.Dead, t.failed("d"))

        val u = ConnectionTrouble()
        u.failed("a"); u.failed("b"); u.failed("c")
        u.checked("c", works = false)
        // The connection returns but this song still will not connect: tried once more, then written off.
        assertEquals(Verdict.Check, u.failed("c"))
        assertEquals(Verdict.Retry(now = true), u.checked("c", works = true))
        assertEquals(Verdict.Check, u.failed("c"))
        assertEquals(Verdict.Dead, u.checked("c", works = true))
        assertEquals(Verdict.Dead, u.failed("d"))
    }

    @Test fun `a host that answers with an error proves the connection and starts the count over`() {
        val t = ConnectionTrouble()
        t.failed("a"); t.failed("b")
        t.answered()
        assertEquals(Verdict.Dead, t.failed("c"))
        assertEquals(Verdict.Dead, t.failed("d"))
        assertEquals(Verdict.Check, t.failed("e"))
    }

    @Test fun `patience is counted for each song by itself`() {
        val t = ConnectionTrouble()
        t.failed("a"); t.failed("b"); t.failed("c")
        repeat(3) { t.checked("c", works = false); t.failed("c") }
        // The listener moves to another song, which fails too: its own count.
        assertEquals(Verdict.Check, t.failed("z"))
        repeat(ConnectionTrouble.PATIENCE) {
            assertEquals(Verdict.Retry(now = false), t.checked("z", works = false))
            assertEquals(Verdict.Check, t.failed("z"))
        }
        assertEquals(Verdict.MoveOn, t.checked("z", works = false))
    }
}
