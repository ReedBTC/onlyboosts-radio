package social.onlyboosts.app.favorites

import org.junit.Assert.assertEquals
import org.junit.Test
import social.onlyboosts.app.favorites.FavoritesRepository.SongAlbumFeed

class SongAlbumsTest {
    private val feeds = mapOf(
        "one-fav" to SongAlbumFeed("One Fav", "A", null, "https://x/1.xml", songs = 10),
        "three-favs" to SongAlbumFeed("Three Favs", "B", null, "https://x/3.xml", songs = 8),
        "single" to SongAlbumFeed("A Single", "C", null, "https://x/s.xml", songs = 1),
        "whole" to SongAlbumFeed("Favorited Whole", "D", null, "https://x/w.xml", songs = 12),
    )

    private fun albums(songs: List<Pair<String, String>>, skip: Set<String> = emptySet()) =
        FavoritesRepository.songAlbumsOf(songs, skip) { feeds[it] }

    @Test fun oneFavoriteSongIsEnoughAndMoreFavoritesComeFirst() {
        val got = albums(listOf("one-fav" to "a", "three-favs" to "x", "three-favs" to "y", "three-favs" to "z"))
        assertEquals(listOf("three-favs" to 3, "one-fav" to 1), got.map { it.guid to it.favorites })
    }

    @Test fun aSingleAnAlbumFavoritedWholeAndAnUnreadFeedAreLeftOut() {
        val got = albums(
            listOf("single" to "s", "whole" to "w", "unread" to "u", "one-fav" to "a"),
            skip = setOf("whole"),
        )
        assertEquals(listOf("one-fav"), got.map { it.guid })
    }

    @Test fun theSameSongTwiceCountsOnce() {
        assertEquals(1, albums(listOf("one-fav" to "a", "one-fav" to "a")).single().favorites)
    }
}
