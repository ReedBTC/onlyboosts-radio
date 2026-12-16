package social.onlyboosts.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import social.onlyboosts.app.boost.Recipient
import social.onlyboosts.app.data.FeedReader
import java.time.LocalDate

class SongInfoTextTest {
    @Test fun `a share is the leg's weight over every leg's, fee legs included, as a boost pays`() {
        // 90 to the artist, 5 to the host, 5 to a fee leg: the payment divides by 100, so the sheet does too.
        assertEquals("90%", SongInfoText.share(90.0, 100.0))
        assertEquals("5%", SongInfoText.share(5.0, 100.0))
        assertEquals("33%", SongInfoText.share(1.0, 3.0))
        assertEquals("100%", SongInfoText.share(7.0, 7.0))
        assertEquals("<1%", SongInfoText.share(1.0, 300.0))
        assertEquals("99%", SongInfoText.share(999.0, 1000.0))
        assertEquals("", SongInfoText.share(1.0, 0.0))
    }

    @Test fun `a leg with no name never shows a node's pubkey`() {
        fun leg(name: String, type: String, address: String) = Recipient(name, type, address, 1.0)
        val pubkey = "03" + "ab".repeat(32)
        assertEquals("Matt Finlay", SongInfoText.payee(leg("Matt Finlay", "node", pubkey)))
        assertEquals("Lightning node", SongInfoText.payee(leg("", "node", pubkey)))
        assertEquals("Lightning node", SongInfoText.payee(leg(pubkey, "node", pubkey)))
        assertEquals("Lightning node", SongInfoText.payee(leg("ab".repeat(32), "node", pubkey)))
        assertEquals("artist@getalby.com", SongInfoText.payee(leg(" ", "lnaddress", "artist@getalby.com")))
    }

    @Test fun `a release date reads from an RSS pubDate, and anything else is no date`() {
        assertEquals(LocalDate.of(2024, 7, 15), FeedReader.releaseDate("Mon, 15 Jul 2024 17:38:58 GMT"))
        assertEquals(LocalDate.of(2025, 1, 3), FeedReader.releaseDate(" Fri, 3 Jan 2025 09:00:00 +0000 "))
        assertNull(FeedReader.releaseDate("2024-07-15"))
        assertNull(FeedReader.releaseDate(""))
        assertNull(FeedReader.releaseDate(null))
    }
}
