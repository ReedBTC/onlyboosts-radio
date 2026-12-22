package social.onlyboosts.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import social.onlyboosts.app.radio.Station
import social.onlyboosts.app.radio.StationSource
import social.onlyboosts.app.radio.StationSource.Kind

/** The card's line under a station's name (Reed, 2026-12-22). */
class StationLineTest {
    private fun playlist(title: String) = StationSource(Kind.PLAYLIST, ref = title, title = title)

    @Test fun theRadioSummarizesItsFourSources() {
        val radio = Station("radio", "OnlyBoosts Radio", listOf(StationSource(Kind.CHART), StationSource(Kind.FAVORITES), StationSource(Kind.FAVORITE_ALBUMS), StationSource(Kind.FOR_YOU)))
        assertEquals("OnlyBoosts Chart, Your Favorite Songs, Your Favorite Albums, For You", StationLine.full(radio))
        assertEquals("Chart · Favorites · For You", StationLine.short(radio))
    }

    @Test fun demuOnlyLeadsBothLines() {
        val demu = Station("d", "DeMu Thrashes", listOf(playlist("ChadF Lightning Thrashes Music Playlist")), demuOnly = true)
        assertEquals("DeMu only · ChadF Lightning Thrashes Music Playlist", StationLine.full(demu))
        // One source: its name, cut off at the card's end if it must be, rather than "1 playlist".
        assertNull(StationLine.short(demu))
    }

    @Test fun kindsAreCountedInTheStationsOrder() {
        val s = Station("n", "Mine", listOf(playlist("Nate Donovan and bands"), StationSource(Kind.CHART), playlist("Two"), StationSource(Kind.FAVORITES)))
        assertEquals("2 playlists · Chart · Favorite songs", StationLine.short(s))
        assertEquals("Nothing in it yet", StationLine.full(Station("e", "Empty", emptyList())))
    }
}
