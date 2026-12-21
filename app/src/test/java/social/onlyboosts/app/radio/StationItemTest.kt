package social.onlyboosts.app.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import social.onlyboosts.app.data.AlbumRef
import social.onlyboosts.app.data.Song

class StationItemTest {
    private fun song(n: Int) = Song("item$n", "album$n", "Song $n", "Artist", "Album", null, "https://example.com/$n.mp3")
    private val chart = StationSource(StationSource.Kind.CHART, range = "1y")
    private val station = Station("s", "Late Night", listOf(chart))

    @Test fun aSongGoesIntoSongsYouAddedWhichIsMadeTheFirstTime() {
        val one = station.with(StationItem.Track(song(1)))
        assertEquals(listOf(StationSource.Kind.CHART, StationSource.Kind.SONGS), one.sources.map { it.kind })
        val two = one.with(StationItem.Track(song(2)))
        assertEquals(2, two.sources.size)
        assertEquals(listOf(song(1), song(2)), two.sources[1].songs)
        assertTrue(two.holds(StationItem.Track(song(2))))
        // Twice is once.
        assertEquals(two, two.with(StationItem.Track(song(2))))
    }

    @Test fun addingASongRemovedFromTheStationPutsItBack() {
        val removed = station.copy(removed = listOf(RemovedSong(song(1).id, "Song 1", "Artist")))
        val back = removed.with(StationItem.Track(song(1)))
        assertTrue(back.removed.isEmpty())
        assertTrue(song(1).id in StationPool.build(back, StationPool.Inputs()).songs.map { it.id })
    }

    @Test fun theLastSongTakenOutTakesSongsYouAddedWithIt() {
        val two = station.with(StationItem.Track(song(1))).with(StationItem.Track(song(2)))
        val one = two.without(StationItem.Track(song(1)))
        assertEquals(listOf(song(2)), one.sources[1].songs)
        assertEquals(listOf(chart), one.without(StationItem.Track(song(2))).sources)
    }

    @Test fun anAlbumIsKnownAsTheEditorAddsIt() {
        val ref = AlbumRef("guid1", "An Album", "Artist", null, "https://example.com/feed.xml")
        val withAlbum = station.with(StationItem.album(ref))
        // The editor's Add a Source makes the same source, so the station knows it has it.
        val fromEditor = StationSource(StationSource.Kind.ALBUM, ref = "guid1", title = "Other words")
        assertTrue(station.copy(sources = listOf(fromEditor)).holds(StationItem.album(ref)))
        assertEquals(withAlbum, withAlbum.with(StationItem.album(ref)))
        assertFalse(withAlbum.without(StationItem.album(ref)).holds(StationItem.album(ref)))
    }

    @Test fun aStationMadeFromASongStartsWithIt() {
        assertEquals(listOf(StationSource(StationSource.Kind.SONGS, songs = listOf(song(1)))), StationItem.Track(song(1)).startingSources())
    }
}
