package social.onlyboosts.app.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import social.onlyboosts.app.data.Song
import social.onlyboosts.app.favorites.FavoritesRepository

class DownloadsTest {
    private fun song(album: String, item: String) = Song(item, album, "T $item", "A", "Al", null, "https://host/$item.mp3")
    private fun snap(
        trusted: Boolean = true,
        locked: String? = null,
        items: Set<String> = emptySet(),
        feeds: Set<String> = emptySet(),
        playable: List<Song> = emptyList(),
    ) = FavoritesRepository.Snapshot(
        trusted = trusted, found = true, songs = emptyList(), albums = emptyList(), artists = emptyList(), otherCount = 0,
        lockedCiphertext = locked, playable = playable, itemKeys = items, feedKeys = feeds,
    )

    @Test fun `the list keeps a song by itself or through its album, from the list's own entries`() {
        val s = snap(items = setOf("alb1|i1"), feeds = setOf("alb2"))
        assertTrue(Downloads.keeps(s, "alb1\ni1"))
        assertTrue(Downloads.keeps(s, "alb2\nanything"))
        assertFalse(Downloads.keeps(s, "alb1\ni2"))
        assertFalse(Downloads.keeps(s, "no newline"))
    }

    @Test fun `only a trusted read with its private half open may remove`() {
        assertTrue(Downloads.mayRemove(snap()))
        assertFalse(Downloads.mayRemove(snap(trusted = false)))
        assertFalse(Downloads.mayRemove(snap(locked = "ciphertext")))
    }

    @Test fun `a song missing from what the feeds returned is never removed while the list still holds it`() {
        // The album's feed failed to load, so its songs are not in `wanted`; the list still has the album.
        val s = snap(feeds = setOf("alb"))
        val p = Downloads.plan(emptyList(), kept = listOf("alb\ni1", "alb\ni2"), failed = emptySet(),
            mayAdd = true, mayRemove = true, keeps = { Downloads.keeps(s, it) })
        assertEquals(emptyList<String>(), p.remove)
    }

    @Test fun `an unhearted song goes on a read that can be believed, and only then`() {
        val s = snap(items = setOf("a|1"))
        val kept = listOf("a\n1", "a\n2")
        val believed = Downloads.plan(emptyList(), kept, emptySet(), mayAdd = true, mayRemove = true) { Downloads.keeps(s, it) }
        assertEquals(listOf("a\n2"), believed.remove)
        val untrusted = Downloads.plan(emptyList(), kept, emptySet(), mayAdd = false, mayRemove = false) { Downloads.keeps(s, it) }
        assertEquals(emptyList<String>(), untrusted.remove)
    }

    @Test fun `new favorites are added once, a failed one again, and nothing from an untrusted read`() {
        val one = song("a", "1"); val two = song("a", "2"); val three = song("a", "3")
        val s = snap(items = setOf("a|1", "a|2", "a|3"))
        val p = Downloads.plan(listOf(one, two, three, one), kept = listOf("a\n1", "a\n2"), failed = setOf("a\n2"),
            mayAdd = true, mayRemove = true) { Downloads.keeps(s, it) }
        assertEquals(listOf("a\n2", "a\n3"), p.add.map { it.id })
        val none = Downloads.plan(listOf(three), emptyList(), emptySet(), mayAdd = false, mayRemove = false) { true }
        assertEquals(emptyList<Song>(), none.add)
    }

    @Test fun `a wanted song the list doesn't hold is not added, so nothing cycles between add and remove`() {
        val s = snap(items = setOf("a|1"))
        val p = Downloads.plan(listOf(song("a", "1"), song("b", "9")), emptyList(), emptySet(), mayAdd = true, mayRemove = true) {
            Downloads.keeps(s, it)
        }
        assertEquals(listOf("a\n1"), p.add.map { it.id })
    }

    @Test fun `the status line`() {
        assertEquals("Keep your favorites on this phone, to play them with no connection.", Downloads.describe(Downloads.Status()))
        assertEquals("Nothing to download yet.", Downloads.describe(Downloads.Status(on = true)))
        assertEquals("All 108 songs on this phone · 612 MB",
            Downloads.describe(Downloads.Status(on = true, total = 108, done = 108, bytes = 612_400_000)))
        assertEquals("37 of 108 on this phone · waiting for Wi-Fi",
            Downloads.describe(Downloads.Status(on = true, total = 108, done = 37, bytes = 1, waiting = true)))
        assertEquals("37 of 108 on this phone · 1.2 GB · 2 couldn't download",
            Downloads.describe(Downloads.Status(on = true, total = 108, done = 37, failed = 2, bytes = 1_234_000_000)))
    }
}
