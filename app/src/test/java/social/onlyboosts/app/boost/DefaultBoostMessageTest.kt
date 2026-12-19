package social.onlyboosts.app.boost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DefaultBoostMessageTest {
    @Test fun keepsTheMessageTrimmed() {
        assertEquals("Great track!", DefaultBoostMessage.clean("  Great track!\n"))
        assertEquals("", DefaultBoostMessage.clean("   "))
    }

    @Test fun refusesWhatABoostCannotCarry() {
        // 300 bytes is the cap, counted in UTF-8: 75 four-byte emoji fit, 76 do not.
        assertEquals(300, BoostRules.utf8Bytes(DefaultBoostMessage.clean("🎸".repeat(75))!!))
        assertNull(DefaultBoostMessage.clean("🎸".repeat(76)))
        assertEquals(300, DefaultBoostMessage.clean("a".repeat(300))!!.length)
        assertNull(DefaultBoostMessage.clean("a".repeat(301)))
    }
}
