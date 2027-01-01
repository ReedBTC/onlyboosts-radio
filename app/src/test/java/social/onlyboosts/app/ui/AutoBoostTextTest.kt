package social.onlyboosts.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import social.onlyboosts.app.boost.AutoBoostSettings

class AutoBoostTextTest {
    private val on = AutoBoostSettings(enabled = true, sats = 33, introduced = true)

    @Test
    fun theMenuLineSaysPerSong() {
        assertEquals("33 sats per song", autoBoostSummary(on, walletReady = true))
        assertEquals("33 sats per favorite song", autoBoostSummary(on.copy(favoritesOnly = true), walletReady = true))
        assertEquals("Off", autoBoostSummary(on.copy(enabled = false), walletReady = true))
    }
}
