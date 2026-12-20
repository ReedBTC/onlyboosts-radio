package social.onlyboosts.app.favorites

import org.junit.Assert.assertEquals
import org.junit.Test
import social.onlyboosts.app.ui.AccountViewModel

/** The site's single rule (docs/favorites.md, The Heart, 2026-12-19), as the app's song heart applies it. */
class SingleHeartTest {
    private val f = "album-guid"
    private val i = "item-guid"

    private fun kinds(changes: List<FavoritesWriter.Change>) = changes.map { (if (it.add) "+" else "-") + it.kind }

    @Test
    fun addWritesTheSongAloneWhateverIsHeld() {
        for ((item, album) in listOf(false to false, false to true)) {
            val c = AccountViewModel.favoriteChanges(f, i, add = true, itemHeld = item, albumHeld = album)
            assertEquals(listOf("+item"), kinds(c))
            assertEquals("podcast:guid:$f", c[0].feedId)
            assertEquals("podcast:item:guid:$i", c[0].itemId)
            assertEquals("music", c[0].medium)
        }
    }

    @Test
    fun removeTakesOffExactlyWhatIsHeld() {
        assertEquals(listOf("-item", "-feed"), kinds(AccountViewModel.favoriteChanges(f, i, add = false, itemHeld = true, albumHeld = true)))
        assertEquals(listOf("-feed"), kinds(AccountViewModel.favoriteChanges(f, i, add = false, itemHeld = false, albumHeld = true)))
        assertEquals(listOf("-item"), kinds(AccountViewModel.favoriteChanges(f, i, add = false, itemHeld = true, albumHeld = false)))
        val feed = AccountViewModel.favoriteChanges(f, i, add = false, itemHeld = false, albumHeld = true).single()
        assertEquals("podcast:guid:$f", feed.id)
    }

    @Test
    fun aSingleIsOneTrackByTheIndexAndOneSongInItsOwnFeed() {
        val single = setOf("s1", "s2", "s3")
        val items = mapOf("s1" to listOf("x"), "s2" to listOf("y", "z"), "a1" to listOf("w"), "s3" to listOf("q", "q"))
        val got = FavoritesRepository.singleAlbumSongs(listOf("s1", "s2", "a1", "s3", "s4"), { it in single || it == "s4" }, { items[it] })
        // s1: single by count, one song. s2: the feed lists more songs than the count says, so it stays an album.
        // a1: not a single by count. s3: one song listed twice. s4: its feed wasn't read, so it stays an album.
        assertEquals(mapOf("s1" to "s1\nx", "s3" to "s3\nq"), got)
    }
}
