package social.onlyboosts.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class AlbumsTest {
    private fun song(album: String, item: String) = Song(item, album, "Song $item", "Artist", "Album $album", null, "https://x/$item.mp3")

    @Test fun anAlbumTheSiteExcludesHasNothingToPlay() {
        val songs = listOf(song("a", "1"), song("a", "2"))
        assertEquals(emptyList<Song>(), Albums.visible(songs, Excludes(shows = setOf("a"))))
    }

    @Test fun aSongTheSiteExcludesIsLeftOutAndTheRestStay() {
        val songs = listOf(song("a", "1"), song("a", "2"), song("a", "3"))
        assertEquals(listOf("1", "3"), Albums.visible(songs, Excludes(episodes = setOf("2"))).map { it.itemGuid })
    }

    @Test fun nothingExcludedLeavesTheAlbumAsItIs() {
        val songs = listOf(song("a", "1"), song("a", "2"))
        assertEquals(songs, Albums.visible(songs, Excludes.NONE))
    }

    @Test fun theFeedAddressIsReadFromResolvesAnswerForThatAlbumOnly() {
        val answer = """{"feeds":{"g1":{"feed":"https://x/g1.xml","author":"A","single":false},"g2":{"feed":null}},"items":{},"publishers":{}}"""
        assertEquals("https://x/g1.xml", Albums.feedOf(answer, "g1"))
        assertEquals(null, Albums.feedOf(answer, "g2"))
        assertEquals(null, Albums.feedOf(answer, "g3"))
        assertEquals(null, Albums.feedOf("not json", "g1"))
    }
}
