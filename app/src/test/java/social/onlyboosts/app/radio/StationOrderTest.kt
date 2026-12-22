package social.onlyboosts.app.radio

import org.junit.Assert.assertEquals
import org.junit.Test
import social.onlyboosts.app.data.Pin
import social.onlyboosts.app.data.Pins

/** Home's reorder (Reed, 2026-12-22): what is dragged moves among its own kind; everything else keeps its place. */
class StationOrderTest {
    private fun st(id: String, pinned: Boolean) = Station(id, id, emptyList(), pinned = pinned)

    @Test fun pinnedStationsTakeThePinnedPlacesAndTheRestStay() {
        val list = listOf(st("a", true), st("x", false), st("b", true), st("c", true))
        assertEquals(listOf("c", "x", "a", "b"), Stations.withPinnedOrder(list, listOf("c", "a", "b")).map { it.id })
        // An id not pinned, or not there, is passed over.
        assertEquals(listOf("b", "x", "a", "c"), Stations.withPinnedOrder(list, listOf("b", "x", "zz", "a", "c")).map { it.id })
    }

    @Test fun aPinGroupMovesWithoutTouchingTheOtherGroupOrAHiddenPin() {
        val p = { kind: String, g: String -> Pin(kind, g, g) }
        val pins = listOf(p(Pins.PLAYLIST, "p1"), p(Pins.ALBUM, "a1"), p(Pins.PLAYLIST, "hidden"), p(Pins.ALBUM, "a2"))
        val after = Pins.withOrder(pins, listOf("album:a2", "album:a1"))
        assertEquals(listOf("p1", "a2", "hidden", "a1"), after.map { it.guid })
    }
}
