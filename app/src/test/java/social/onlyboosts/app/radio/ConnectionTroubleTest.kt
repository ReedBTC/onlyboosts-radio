package social.onlyboosts.app.radio

import org.junit.Assert.assertEquals
import org.junit.Test
import social.onlyboosts.app.radio.ConnectionTrouble.Verdict

class ConnectionTroubleTest {
    @Test fun `one song that will not connect is a dead link`() {
        val t = ConnectionTrouble()
        assertEquals(Verdict.Dead, t.failed("a", "one.example"))
        // The next one plays: whatever fails later starts a new count.
        t.reached()
        assertEquals(Verdict.Dead, t.failed("b", "two.example"))
        assertEquals(Verdict.Dead, t.failed("c", "three.example"))
        t.reached()
        assertEquals(Verdict.Dead, t.failed("d", "four.example"))
    }

    @Test fun `a host that is down takes its own songs with it, however many`() {
        val t = ConnectionTrouble()
        for (i in 1..12) assertEquals(Verdict.Dead, t.failed("song$i", "down.example"))
    }

    @Test fun `three in a row on different hosts is the connection, and the songs written off are given back`() {
        val t = ConnectionTrouble()
        assertEquals(Verdict.Dead, t.failed("a", "one.example"))
        assertEquals(Verdict.Dead, t.failed("b", "one.example"))
        // The third is on another host: the first two are given back, and this one is tried again, not written off.
        assertEquals(Verdict.Connection(listOf("a", "b"), moveOn = false), t.failed("c", "two.example"))
        // Tried again and again while it will not connect, and nothing more is written off.
        for (i in 2..ConnectionTrouble.PATIENCE) assertEquals(Verdict.Connection(emptyList(), moveOn = false), t.failed("c", "two.example"))
        // After that it moves on, so dead links in a row cannot stop a playlist for good; the next gets the same patience.
        assertEquals(Verdict.Connection(emptyList(), moveOn = true), t.failed("c", "two.example"))
        assertEquals(Verdict.Connection(emptyList(), moveOn = false), t.failed("d", "three.example"))
    }

    @Test fun `once a song plays the connection is trusted again`() {
        val t = ConnectionTrouble()
        t.failed("a", "one.example"); t.failed("b", "two.example")
        assertEquals(Verdict.Connection(listOf("a", "b"), moveOn = false), t.failed("c", "three.example"))
        t.reached()
        assertEquals(Verdict.Dead, t.failed("d", "four.example"))
    }

    @Test fun `the same song failing again is still one song`() {
        val t = ConnectionTrouble()
        assertEquals(Verdict.Dead, t.failed("a", "one.example"))
        assertEquals(Verdict.Dead, t.failed("a", "one.example"))
        assertEquals(Verdict.Dead, t.failed("b", "two.example"))
        assertEquals(Verdict.Connection(listOf("a", "b"), moveOn = false), t.failed("c", "two.example"))
    }

    @Test fun `an address with no host counts as a host of its own`() {
        val t = ConnectionTrouble()
        t.failed("a", null); t.failed("b", null)
        assertEquals(Verdict.Dead, t.failed("c", null))
        assertEquals(Verdict.Connection(listOf("a", "b", "c"), moveOn = false), t.failed("d", "one.example"))
    }
}
