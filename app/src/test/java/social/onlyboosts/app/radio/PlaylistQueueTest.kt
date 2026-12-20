package social.onlyboosts.app.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import social.onlyboosts.app.data.PlaylistTrack
import social.onlyboosts.app.data.Pins
import kotlin.random.Random

class PlaylistQueueTest {

    private fun track(position: Int, item: String? = "item$position", album: String? = "album$position", url: String? = "https://example.invalid/$position.mp3",
        medium: String? = "music", durationS: Int? = 200) =
        PlaylistTrack(position = position, itemGuid = item, albumGuid = album, title = "Song $position", audioUrl = url, medium = medium, durationS = durationS)

    @Test fun `an entry with no audio address is not played, and nothing else is tried`() {
        assertNull(PlaylistQueue.songOf(track(1, url = null)))
        assertNull(PlaylistQueue.songOf(track(1, item = null)))
        assertNull(PlaylistQueue.songOf(track(1, album = null)))
    }

    @Test fun `music plays, an entry the index does not hold plays, a podcast episode does not`() {
        assertNotNull(PlaylistQueue.songOf(track(1, medium = "music")))
        assertNotNull(PlaylistQueue.songOf(track(1, medium = null)))
        assertNull(PlaylistQueue.songOf(track(1, medium = "podcast")))
        assertNull(PlaylistQueue.songOf(track(1, medium = "video")))
        assertNotNull(PlaylistQueue.songOf(track(1, medium = "Music")))
        assertTrue(track(1, medium = null).isMusic)
        assertFalse(track(1, medium = "podcast").isMusic)
    }

    @Test fun `over twenty minutes or a live stream is not a song, and an unknown length plays`() {
        assertNotNull(PlaylistQueue.songOf(track(1, durationS = 20 * 60)))
        assertNull(PlaylistQueue.songOf(track(1, durationS = 20 * 60 + 1)))
        assertNotNull(PlaylistQueue.songOf(track(1, durationS = null)))
        assertNull(PlaylistQueue.songOf(track(1, url = "https://example.invalid/live.m3u8")))
    }

    @Test fun `the song carries what a boost and the heart need`() {
        val t = PlaylistTrack(position = 4, itemGuid = "i", albumGuid = "a", title = "T", artist = "Ar", album = "Al", artUrl = "https://example.invalid/x.jpg",
            audioUrl = "https://example.invalid/x.mp3", feedUrl = "https://example.invalid/feed.xml", sats = 21, boosts = 2, boosters = 1)
        val s = PlaylistQueue.songOf(t)!!
        assertEquals("a\ni", s.id)
        assertEquals("https://example.invalid/feed.xml", s.feedUrl)
        assertEquals(21L, s.sats)
        assertEquals("Ar", s.artist)
    }

    @Test fun `in order keeps the curator's order, positions that skip, and a song listed twice`() {
        val tracks = listOf(track(2), track(5), track(9, item = "item2", album = "album2"), track(12, url = null), track(40))
        val order = PlaylistQueue.order(tracks, shuffle = false)
        assertEquals(listOf(2, 5, 9, 40), order.map { it.position })
        assertEquals(order[0].song.id, order[2].song.id)
    }

    @Test fun `a skipped entry is left out of either order`() {
        val tracks = (1..10).map { track(it) }
        val skip = { e: PlaylistQueue.Entry -> e.position % 2 == 0 }
        assertEquals(listOf(1, 3, 5, 7, 9), PlaylistQueue.order(tracks, shuffle = false, skip = skip).map { it.position })
        assertEquals(setOf(1, 3, 5, 7, 9), PlaylistQueue.order(tracks, shuffle = true, skip = skip, random = Random(7)).map { it.position }.toSet())
    }

    @Test fun `shuffle plays each song once, in another order`() {
        val tracks = (1..50).map { track(it) } + track(51, item = "item1", album = "album1")
        val order = PlaylistQueue.order(tracks, shuffle = true, random = Random(1))
        assertEquals(50, order.size)
        assertEquals((1..50).map { "album$it\nitem$it" }.toSet(), order.map { it.song.id }.toSet())
        assert(order.map { it.position } != (1..50).toList())
    }

    @Test fun `a resumed shuffle leads with the song that was playing, once`() {
        val tracks = (1..20).map { track(it) }
        val order = PlaylistQueue.order(tracks, shuffle = true, first = 13, random = Random(3))
        assertEquals(13, order[0].position)
        assertEquals(20, order.size)
        assertEquals(1, order.count { it.position == 13 })
        // A position that cannot play leads nothing.
        assertEquals(19, PlaylistQueue.order(tracks.map { if (it.position == 13) it.copy(audioUrl = null) else it }, shuffle = true, first = 13).size)
    }

    @Test fun `a tap starts at that entry, or the next one that can play`() {
        val order = PlaylistQueue.order(listOf(track(2), track(5), track(9, url = null), track(40)), shuffle = false)
        assertEquals(0, PlaylistQueue.startIndex(order, null))
        assertEquals(1, PlaylistQueue.startIndex(order, 5))
        assertEquals(2, PlaylistQueue.startIndex(order, 9))
        assertEquals(0, PlaylistQueue.startIndex(order, 99))
    }

    @Test fun `the player gets a few songs behind the start and a batch ahead`() {
        assertEquals(PlaylistQueue.Window(0, 100), PlaylistQueue.window(size = 2000, start = 0, behind = 20, ahead = 100))
        assertEquals(PlaylistQueue.Window(480, 600), PlaylistQueue.window(size = 2000, start = 500, behind = 20, ahead = 100))
        assertEquals(PlaylistQueue.Window(0, 12), PlaylistQueue.window(size = 12, start = 5, behind = 20, ahead = 100))
        assertEquals(PlaylistQueue.Window(1975, 2000), PlaylistQueue.window(size = 2000, start = 1995, behind = 20, ahead = 100))
    }

    private fun albumSong(n: Int, url: String = "https://example.invalid/a$n.mp3") =
        social.onlyboosts.app.data.Song(itemGuid = "i$n", albumGuid = "album", title = "Track $n", artist = "Band", album = "Album", artUrl = null, audioUrl = url)

    @Test fun `a favorited album plays in its own order, numbered from one`() {
        val saved = (1..4).map { albumSong(it) }.associateBy { it.id }
        val entries = PlaylistQueue.albumEntries(listOf("album\ni3", "album\ni1", "album\ni2"), saved)
        assertEquals(listOf("Track 3", "Track 1", "Track 2"), entries.map { it.song.title })
        assertEquals(listOf(1, 2, 3), entries.map { it.position })
        // In order, a tap on the second song starts there; the order holds each song once.
        val order = PlaylistQueue.arrange(entries, shuffle = false)
        assertEquals(1, PlaylistQueue.startIndex(order, 2))
    }

    @Test fun `an album song the phone no longer holds, a repeat, or a stream is left out`() {
        val saved = listOf(albumSong(1), albumSong(2, url = "https://example.invalid/live.m3u8"), albumSong(3)).associateBy { it.id }
        val entries = PlaylistQueue.albumEntries(listOf("album\ni1", "album\ni1", "album\ni2", "album\ngone", "album\ni3"), saved)
        assertEquals(listOf("Track 1", "Track 3"), entries.map { it.song.title })
        assertEquals(listOf(1, 2), entries.map { it.position })
        assertEquals(emptyList<PlaylistQueue.Entry>(), PlaylistQueue.albumEntries(listOf("album\ni9"), saved))
    }

    @Test fun `a shuffled album plays every song once and can lead with the one it resumes on`() {
        val saved = (1..8).map { albumSong(it) }.associateBy { it.id }
        val entries = PlaylistQueue.albumEntries((1..8).map { "album\ni$it" }, saved)
        val order = PlaylistQueue.arrange(entries, shuffle = true, first = 5, random = Random(7))
        assertEquals(5, order.first().position)
        assertEquals((1..8).toSet(), order.map { it.position }.toSet())
        assertEquals(8, order.size)
        // A song the listener's setting keeps out is not in the order at all.
        val without = PlaylistQueue.arrange(entries, shuffle = false, skip = { it.position == 2 })
        assertEquals(listOf(1, 3, 4, 5, 6, 7, 8), without.map { it.position })
    }

    // Shuffle and repeat on the player (Reed, 2026-12-20).

    private fun base(n: Int) = PlaylistQueue.order((1..n).map { track(it * 10) }, shuffle = false)

    @Test fun `turning shuffle on keeps the song playing in front, and every song once after it`() {
        val base = base(20)
        val r = PlaylistQueue.reorder(base, shuffle = true, playing = 70, carryOn = 80, random = Random(3))
        assertEquals(0, r.at)
        assertEquals(1, r.from)
        assertEquals(70, r.entries[0].position)
        assertEquals(base.map { it.position }.toSet(), r.entries.map { it.position }.toSet())
        assertEquals(20, r.entries.size)
        assertTrue(r.entries.map { it.position } != base.map { it.position })
    }

    @Test fun `turning shuffle off goes back to the curator's order, carrying on from the song playing`() {
        val base = base(20)
        val r = PlaylistQueue.reorder(base, shuffle = false, playing = 70, carryOn = 30)
        assertEquals(base, r.entries)
        assertEquals(6, r.at)
        assertEquals(7, r.from)
        // The last song: nothing is left to come.
        val last = PlaylistQueue.reorder(base, shuffle = false, playing = 200, carryOn = null)
        assertEquals(19, last.at)
        assertEquals(20, last.from)
    }

    @Test fun `a song the listener cut in with is not in the playlist, so shuffle is all of it and the order picks up where it was going`() {
        val base = base(20)
        val on = PlaylistQueue.reorder(base, shuffle = true, playing = null, carryOn = 80, random = Random(5))
        assertEquals(-1, on.at)
        assertEquals(0, on.from)
        assertEquals(20, on.entries.size)
        val off = PlaylistQueue.reorder(base, shuffle = false, playing = null, carryOn = 80)
        assertEquals(-1, off.at)
        assertEquals(7, off.from)
        // Nothing was coming: the playlist is over when the song playing ends.
        assertEquals(20, PlaylistQueue.reorder(base, shuffle = false, playing = null, carryOn = null).from)
    }

    @Test fun `a song playing that has since left the playlist is treated as one cut in`() {
        val base = base(20)
        val on = PlaylistQueue.reorder(base, shuffle = true, playing = 999, carryOn = 80, random = Random(1))
        assertEquals(-1, on.at)
        assertEquals(0, on.from)
        assertEquals(20, on.entries.size)
        assertEquals(7, PlaylistQueue.reorder(base, shuffle = false, playing = 999, carryOn = 80).from)
    }

    @Test fun `a song listed twice is shuffled once, and stays the entry that was playing`() {
        val twice = PlaylistQueue.order(listOf(track(1), track(2), track(3, item = "item1", album = "album1"), track(4)), shuffle = false)
        assertEquals(4, twice.size)
        val r = PlaylistQueue.reorder(twice, shuffle = true, playing = 3, carryOn = 4, random = Random(2))
        assertEquals(3, r.entries.size)
        assertEquals(3, r.entries[0].position)
        assertEquals(1, r.entries.count { it.song.id == twice[0].song.id })
        // Back in order, the second listing is where it carries on from.
        assertEquals(2, PlaylistQueue.reorder(twice, shuffle = false, playing = 3, carryOn = null).at)
    }

    @Test fun `the place of an entry is found by its position`() {
        val base = base(5)
        assertEquals(2, PlaylistQueue.indexOf(base, 30))
        assertEquals(-1, PlaylistQueue.indexOf(base, 31))
        assertEquals(-1, PlaylistQueue.indexOf(base, null))
    }

    @Test fun `the repeat button goes round off, all, one, and an unknown saved value is off`() {
        assertEquals(PlaylistQueue.Repeat.ALL, PlaylistQueue.Repeat.OFF.next())
        assertEquals(PlaylistQueue.Repeat.ONE, PlaylistQueue.Repeat.ALL.next())
        assertEquals(PlaylistQueue.Repeat.OFF, PlaylistQueue.Repeat.ONE.next())
        assertEquals(PlaylistQueue.Repeat.ONE, PlaylistQueue.Repeat.of("ONE"))
        assertEquals(PlaylistQueue.Repeat.OFF, PlaylistQueue.Repeat.of(null))
        assertEquals(PlaylistQueue.Repeat.OFF, PlaylistQueue.Repeat.of("sideways"))
    }

    @Test fun `another lap under repeat leaves out the songs found unplayable`() {
        val base = base(6)
        val dead = setOf(base[1].song.id, base[4].song.id)
        val lap = PlaylistQueue.arrange(base, shuffle = false, skip = { it.song.id in dead })
        assertEquals(listOf(10, 30, 40, 60), lap.map { it.position })
        val shuffled = PlaylistQueue.arrange(base, shuffle = true, skip = { it.song.id in dead }, random = Random(4))
        assertEquals(setOf(10, 30, 40, 60), shuffled.map { it.position }.toSet())
        assertTrue(PlaylistQueue.arrange(base, shuffle = false, skip = { true }).isEmpty())
    }

    private fun fav(n: Int, album: String = "album$n", url: String = "https://example.invalid/f$n.mp3") =
        social.onlyboosts.app.data.Song(itemGuid = "i$n", albumGuid = album, title = "Favorite $n", artist = "Band", album = "Album", artUrl = null, audioUrl = url)

    @Test fun `the favorites play as a list in the order the phone keeps them, each once, numbered from one`() {
        val saved = listOf(fav(1), fav(2), fav(1), fav(3, url = "https://example.invalid/live.m3u8"), fav(4))
        val entries = PlaylistQueue.favoriteEntries(saved, chosen = emptySet(), excluded = { false })
        assertEquals(listOf("Favorite 1", "Favorite 2", "Favorite 4"), entries.map { it.song.title })
        assertEquals(listOf(1, 2, 3), entries.map { it.position })
        assertTrue(PlaylistQueue.favoriteEntries(emptyList(), emptySet()) { false }.isEmpty())
    }

    @Test fun `Don't Recommend takes a favorite album's song out of the favorites, never a song favorited by itself`() {
        val saved = listOf(fav(1), fav(2), fav(3))
        val dontRecommend = setOf(fav(1).id, fav(2).id)
        // The first was favorited by itself; the second is there only through its album.
        val entries = PlaylistQueue.favoriteEntries(saved, chosen = setOf(fav(1).id), excluded = { it.id in dontRecommend })
        assertEquals(listOf("Favorite 1", "Favorite 3"), entries.map { it.song.title })
        assertEquals(listOf(1, 2), entries.map { it.position })
    }

    @Test fun `with no connection the favorites go on to the next song kept on the phone`() {
        val entries = PlaylistQueue.favoriteEntries((1..6).map { fav(it) }, emptySet()) { false }
        val have = setOf(fav(2).id, fav(5).id)
        val downloaded = { e: PlaylistQueue.Entry -> e.song.id in have }
        assertEquals(1, PlaylistQueue.nextWhere(entries, 0, downloaded))
        assertEquals(1, PlaylistQueue.nextWhere(entries, 1, downloaded))
        assertEquals(4, PlaylistQueue.nextWhere(entries, 2, downloaded))
        // Past the last downloaded song there is none: the list is at its end.
        assertEquals(-1, PlaylistQueue.nextWhere(entries, 5, downloaded))
        assertEquals(-1, PlaylistQueue.nextWhere(entries, 99, downloaded))
        assertEquals(1, PlaylistQueue.nextWhere(entries, -3, downloaded))
        assertEquals(-1, PlaylistQueue.nextWhere(entries, 0) { false })
        // Shuffled, it is the next in the order playing, not in the list's own order.
        val shuffled = listOf(entries[5], entries[4], entries[0], entries[1])
        assertEquals(1, PlaylistQueue.nextWhere(shuffled, 0, downloaded))
        assertEquals(3, PlaylistQueue.nextWhere(shuffled, 2, downloaded))
    }

    @Test fun `a resume finds the favorite that was playing wherever the list has moved it`() {
        // It was third of four; a song was favorited above it since, and the one before it removed.
        val now = PlaylistQueue.favoriteEntries(listOf(fav(9), fav(1), fav(3), fav(4)), emptySet()) { false }
        assertEquals(3, PlaylistQueue.positionOfSong(now, fav(3).id, fallback = 3))
        assertEquals(4, PlaylistQueue.positionOfSong(now, fav(4).id, fallback = 2))
        // The song itself has left the favorites: the place it had is where the list carries on.
        assertEquals(2, PlaylistQueue.positionOfSong(now, fav(2).id, fallback = 2))
        assertNull(PlaylistQueue.positionOfSong(now, null, fallback = null))
        // Shuffled again with the song in front, as a playlist's resume is.
        val order = PlaylistQueue.arrange(now, shuffle = true, first = PlaylistQueue.positionOfSong(now, fav(4).id, 2), random = Random(3))
        assertEquals("Favorite 4", order.first().song.title)
        assertEquals(4, order.size)
    }

    @Test fun `only the three kinds of list are known, and anything else is a playlist`() {
        assertEquals(social.onlyboosts.app.data.Pins.ALBUM, PlaylistQueue.kindOf("album"))
        assertEquals(PlaylistQueue.FAVORITES, PlaylistQueue.kindOf("favorites"))
        assertEquals(social.onlyboosts.app.data.Pins.PLAYLIST, PlaylistQueue.kindOf("playlist"))
        assertEquals(social.onlyboosts.app.data.Pins.PLAYLIST, PlaylistQueue.kindOf(null))
        assertEquals(social.onlyboosts.app.data.Pins.PLAYLIST, PlaylistQueue.kindOf("station"))
    }

    @Test fun `the player offers Don't Recommend and Play Less Often for the radio only`() {
        // The radio: no list is playing.
        assertTrue(PlaylistQueue.offersDontRecommend(null, skipInPlaylists = false))
        assertTrue(PlaylistQueue.offersPlayLessOften(null))
        for (kind in listOf(Pins.PLAYLIST, Pins.ALBUM, PlaylistQueue.FAVORITES)) {
            assertFalse(kind, PlaylistQueue.offersDontRecommend(kind, skipInPlaylists = false))
            assertFalse(kind, PlaylistQueue.offersPlayLessOften(kind))
        }
    }

    @Test fun `Don't Recommend returns to a playlist's player when the listener has it apply to playlists`() {
        assertTrue(PlaylistQueue.offersDontRecommend(Pins.PLAYLIST, skipInPlaylists = true))
        assertTrue(PlaylistQueue.offersDontRecommend(Pins.ALBUM, skipInPlaylists = true))
        // The setting does not reach the favorites, and Play Less Often never changes a list.
        assertFalse(PlaylistQueue.offersDontRecommend(PlaylistQueue.FAVORITES, skipInPlaylists = true))
        assertFalse(PlaylistQueue.offersPlayLessOften(Pins.PLAYLIST))
    }
}
