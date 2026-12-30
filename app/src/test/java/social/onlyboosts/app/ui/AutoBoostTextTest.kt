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

    @Test
    fun aLongPressOnBoostSaysWhatItDid() {
        assertEquals("Auto boost on: 33 sats per song", autoBoostToggledText(on, walletReady = true, favorite = false))
        assertEquals("Auto boost on: 33 sats per favorite song", autoBoostToggledText(on.copy(favoritesOnly = true), walletReady = true, favorite = true))
        // The ring stays off on this song, so the message says why.
        assertEquals("Auto boost on, for favorite songs only. This song isn't one.", autoBoostToggledText(on.copy(favoritesOnly = true), walletReady = true, favorite = false))
        assertEquals("Auto boost on, but no wallet is connected", autoBoostToggledText(on, walletReady = false, favorite = true))
        assertEquals("Auto boost off", autoBoostToggledText(on.copy(enabled = false), walletReady = true, favorite = true))
    }
}
