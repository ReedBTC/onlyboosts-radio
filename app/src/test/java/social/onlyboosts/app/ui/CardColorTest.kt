package social.onlyboosts.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class CardColorTest {
    @Test fun aNewStationTakesTheFirstColorNoStationHasAfterBlue() {
        assertEquals(CardColor.GREEN, CardColor.next(listOf(null)))
        assertEquals(CardColor.PURPLE, CardColor.next(listOf(null, "GREEN")))
        assertEquals(CardColor.GREEN, CardColor.next(listOf(null, "PURPLE", "BLUE")))
    }

    @Test fun withEveryColorTakenItGoesRoundAgain() {
        val all = CardColor.entries.map { it.name }
        assertEquals(true, CardColor.next(all) != CardColor.BLUE)
    }

    @Test fun anUnknownOrMissingColorIsTheRadiosBlue() {
        assertEquals(CardColor.BLUE, CardColor.of(null))
        assertEquals(CardColor.BLUE, CardColor.of("PLAID"))
    }
}
