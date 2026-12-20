package social.onlyboosts.app.playback

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionCheckTest {
    @Test fun `an answer in time is passed on`() = runBlocking {
        assertTrue(ConnectionCheck.within(5_000) { true })
        assertFalse(ConnectionCheck.within(5_000) { false })
    }

    @Test fun `a question that hangs is given up on time and counts as no connection`() = runBlocking {
        val started = System.nanoTime()
        // Stands in for a name lookup that hangs: it blocks, and cannot be stopped from outside.
        val answer = ConnectionCheck.within(200) { Thread.sleep(4_000); true }
        val tookMs = (System.nanoTime() - started) / 1_000_000
        assertFalse(answer)
        assertTrue("took $tookMs ms", tookMs < 2_000)
    }
}
