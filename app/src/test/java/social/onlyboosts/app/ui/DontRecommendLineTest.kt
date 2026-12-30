package social.onlyboosts.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class DontRecommendLineTest {
    @Test
    fun theRowAlwaysSaysSomething() {
        assertEquals("Nothing yet. No station plays what you add.", dontRecommendLine(0, ListRead.READ))
        assertEquals("3 songs and albums, never played on any station", dontRecommendLine(3, ListRead.READING))
        // The phone's copy is shown even when Nostr couldn't be read.
        assertEquals("1 song or album, never played on any station", dontRecommendLine(1, ListRead.FAILED))
        assertEquals("Couldn't read your list just now.", dontRecommendLine(null, ListRead.FAILED))
        assertEquals("Reading your list…", dontRecommendLine(null, ListRead.READING))
        assertEquals("A view-only login can't open this list.", dontRecommendLine(null, ListRead.VIEW_ONLY))
        assertEquals("Log in to keep this list. No station plays what you add.", dontRecommendLine(null, ListRead.LOGGED_OUT))
    }
}
