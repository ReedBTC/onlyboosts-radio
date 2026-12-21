package social.onlyboosts.app.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import social.onlyboosts.app.data.Song

class RadioFeedTest {
    private fun song(n: Int) = Song(itemGuid = "item$n", albumGuid = "album", title = "Song $n", artist = "A", album = "B", artUrl = null, audioUrl = "https://example.com/$n.mp3")

    @Test fun `a round is handed out a batch at a time, in its order, and nothing is lost`() {
        val round = (1..250).map { song(it) }
        val feed = RadioFeed(batch = 100)
        val handed = feed.start(round).toMutableList()
        assertEquals(100, handed.size)
        assertEquals(150, feed.size)
        handed += feed.next()
        handed += feed.next()
        assertEquals(round, handed)
        assertTrue(feed.isEmpty)
        assertTrue(feed.next().isEmpty())
    }

    @Test fun `a new round replaces what was waiting`() {
        val feed = RadioFeed(batch = 10)
        feed.start((1..50).map { song(it) })
        val again = feed.start((101..105).map { song(it) })
        assertEquals((101..105).map { song(it) }, again)
        assertTrue(feed.isEmpty)
    }

    @Test fun `what may no longer play leaves the waiting songs only`() {
        val feed = RadioFeed(batch = 3)
        val first = feed.start((1..9).map { song(it) })
        feed.retain { it.itemGuid != "item5" && it.itemGuid != "item2" }
        assertEquals(3, first.size)
        assertEquals(listOf(4, 6, 7, 8, 9).map { song(it) }, feed.next() + feed.next())
    }
}
