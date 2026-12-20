package social.onlyboosts.app.radio

import org.junit.Assert.assertEquals
import org.junit.Test
import social.onlyboosts.app.data.Song

class PlaylistQueueFavoritesSplitTest {
    private fun song(album: String, item: String) = Song(item, album, "Song $item", "Artist", "Album $album", null, "https://x/$item.mp3")

    // Two songs favorited one by one (one of them also on a favorite album), and a favorite album's three songs.
    private val saved = listOf(song("s1", "a"), song("alb", "x"), song("alb", "y"), song("alb", "z"), song("s2", "b"))
    private val chosen = setOf(Song.idOf("s1", "a"), Song.idOf("alb", "y"), Song.idOf("s2", "b"))
    private val albums = setOf("alb")

    private fun of(scope: String, excluded: (Song) -> Boolean = { false }) =
        PlaylistQueue.favoriteEntries(saved, chosen, scope, albums, excluded).map { it.song.itemGuid }

    @Test fun favoriteSongsAreTheSongsFavoritedOneByOne() = assertEquals(listOf("a", "y", "b"), of(PlaylistQueue.FAVORITE_SONGS_GUID))

    @Test fun favoriteAlbumsAreTheirSongsInTheAlbumsOrder() = assertEquals(listOf("x", "y", "z"), of(PlaylistQueue.FAVORITE_ALBUMS_GUID))

    @Test fun allOfThemIsStillEverything() = assertEquals(listOf("a", "x", "y", "z", "b"), of(PlaylistQueue.FAVORITES_GUID))

    @Test fun dontRecommendTakesAnAlbumSongOutButNeverOneFavoritedByItself() =
        assertEquals(listOf("y", "z"), of(PlaylistQueue.FAVORITE_ALBUMS_GUID) { it.itemGuid == "x" || it.itemGuid == "y" })

    @Test fun onlyTheFavoritesWordsAreFavoritesLists() {
        assertEquals(true, PlaylistQueue.isFavorites(PlaylistQueue.FAVORITE_ALBUMS_GUID))
        assertEquals(false, PlaylistQueue.isFavorites("some-feed-guid"))
    }
}
