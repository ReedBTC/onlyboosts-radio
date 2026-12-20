package social.onlyboosts.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PinsTest {
    private fun playlist(guid: String, title: String = "List $guid", songs: Int = 10) =
        Playlist(guid = guid, title = title, credit = "Curated by Someone", artUrl = "https://example.com/$guid.png", songs = songs, updated = null, changed = null, inPi = true)

    @Test fun pinsKeepTheOrderTheyWerePinnedIn() {
        var pins = emptyList<Pin>()
        pins = Pins.added(pins, Pins.of(playlist("a")))!!
        pins = Pins.added(pins, Pins.of(playlist("b")))!!
        pins = Pins.added(pins, Pin(Pins.ALBUM, "c", "An Album", "An Artist"))!!
        assertEquals(listOf("playlist:a", "playlist:b", "album:c"), pins.map { it.key })
    }

    @Test fun pinningTwiceReplacesTheRecordInPlace() {
        var pins = listOf(Pins.of(playlist("a")), Pins.of(playlist("b")))
        pins = Pins.added(pins, Pins.of(playlist("a", title = "Renamed", songs = 12)))!!
        assertEquals(listOf("a", "b"), pins.map { it.guid })
        assertEquals("Renamed", pins[0].title)
        assertEquals(12, pins[0].songs)
    }

    @Test fun anAlbumAndAPlaylistWithTheSameGuidAreTwoPins() {
        var pins = listOf(Pins.of(playlist("same")))
        pins = Pins.added(pins, Pin(Pins.ALBUM, "same", "An Album"))!!
        assertEquals(2, pins.size)
    }

    @Test fun homeHoldsOnlySoManyPins() {
        val full = (1..Pins.MAX).map { Pins.of(playlist("p$it")) }
        assertNull(Pins.added(full, Pins.of(playlist("one more"))))
        // One already pinned can still be updated.
        assertEquals(Pins.MAX, Pins.added(full, Pins.of(playlist("p1", title = "New Name")))!!.size)
    }

    @Test fun theDirectoryRefreshesPinnedPlaylistsOnly() {
        val pins = listOf(Pins.of(playlist("a", title = "Old", songs = 5)), Pin(Pins.ALBUM, "a", "An Album", songs = 9), Pins.of(playlist("gone")))
        val out = Pins.refreshed(pins, listOf(playlist("a", title = "New", songs = 7)))
        assertEquals("New", out[0].title)
        assertEquals(7, out[0].songs)
        // The album with the same guid is not the playlist.
        assertEquals("An Album", out[1].title)
        assertEquals(9, out[1].songs)
        // A playlist the directory no longer lists keeps its record: Home says it is gone, and it can be unpinned.
        assertEquals(pins[2], out[2])
    }

    @Test fun anAlbumPinKeepsItsSongsInOrderAndWhereToReadThemAgain() {
        val songs = (1..3).map { Song("i$it", "alb", "Song $it", "Artist", "Album", null, "https://example.com/$it.mp3", feedUrl = "https://example.com/feed.xml") }
        val pin = Pins.ofAlbum(AlbumRef("alb", "Album", "Artist", "https://example.com/art.png"), songs)
        assertEquals("album:alb", pin.key)
        assertEquals(listOf("alb\ni1", "alb\ni2", "alb\ni3"), pin.songIds)
        assertEquals(3, pin.songs)
        assertEquals("the feed's address comes with the songs", "https://example.com/feed.xml", pin.feedUrl)
        assertEquals(AlbumRef("alb", "Album", "Artist", "https://example.com/art.png", "https://example.com/feed.xml"), pin.albumRef())
    }
}
