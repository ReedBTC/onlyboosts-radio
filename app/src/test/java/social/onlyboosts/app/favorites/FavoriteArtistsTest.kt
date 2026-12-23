package social.onlyboosts.app.favorites

import org.junit.Assert.assertEquals
import org.junit.Test

class FavoriteArtistsTest {
    private val artistOf = mapOf("a1" to ("p1" to "One"), "a2" to ("p1" to null), "a3" to ("p2" to "Two"))

    private fun of(albums: List<String>, songs: List<Pair<String, String>>, singles: Map<String, String> = emptyMap()) =
        FavoritesRepository.favoriteArtistsOf(albums, songs, singles) { artistOf[it] }

    @Test fun `albums and songs both count toward their artist, the most favorites first`() {
        val got = of(listOf("a3"), listOf("a1" to "s1", "a1" to "s2", "a2" to "s3"))
        assertEquals(listOf("p1", "p2"), got.map { it.guid })
        assertEquals(listOf(3, 1), got.map { it.favorites })
        assertEquals("One", got[0].title)
    }

    @Test fun `a single on the list as its album and as its song counts once`() {
        val got = of(listOf("a3"), listOf("a3" to "only"), singles = mapOf("a3" to "a3\nonly"))
        assertEquals(1, got.single().favorites)
    }

    @Test fun `an album whose feed names no artist is left out`() {
        assertEquals(emptyList<FavoritesRepository.FavoriteArtist>(), of(listOf("nobody"), listOf("nobody" to "x")))
    }
}
