package social.onlyboosts.app.nostr

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Reads real relays. Runs only with OB_LIVE=1, so ordinary test runs never touch the network. */
class LiveRelayTest {
    @Test fun readsTheBotsProfileFromRealRelays() = runBlocking {
        assumeTrue(System.getenv("OB_LIVE") == "1")
        val bot = "3a87a19c801d57111b0905569225d2b20b39d154fc93bef5a8f2860c409b84d9"
        val r = RelayReader.readNewest(bot, 0)
        println("trusted=${r.trusted} reached=${r.reached} answered=${r.answered} " +
            r.relays.joinToString { "${it.url}:${it.status}:${it.events.size}" })
        assertTrue(r.trusted)
        assertNotNull(r.event)
        assertTrue(r.event!!.verify())
    }
}
