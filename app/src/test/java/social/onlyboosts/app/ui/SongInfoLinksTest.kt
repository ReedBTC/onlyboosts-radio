package social.onlyboosts.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import social.onlyboosts.app.data.AlbumRef
import social.onlyboosts.app.data.FeedReader

class SongInfoLinksTest {
    private fun song(id: String = "album-guid\nitem-guid", title: String = "Paper Kites", artist: String = "The Lanterns", album: String = "Night Market", feedUrl: String? = null) =
        NowPlaying(id, title, artist, album, "https://art.example/cover.jpg", null, null, null, null, feedUrl = feedUrl)

    private fun details(publisherGuid: String?, publisherTitle: String? = null) =
        FeedReader.Details("About it.", false, null, null, publisherGuid, publisherTitle)

    @Test fun `the album opens by its own guid, with the address Song Info found for it`() {
        assertEquals(
            AlbumRef("album-guid", "Night Market", "The Lanterns", "https://art.example/cover.jpg", "https://feeds.example/night-market.xml"),
            SongInfoLinks.album(song(), "https://feeds.example/night-market.xml"),
        )
        // Not yet found: the song's own address, else none, and the album screen looks for it as it always does.
        assertEquals("https://feeds.example/own.xml", SongInfoLinks.album(song(feedUrl = "https://feeds.example/own.xml"), null)?.feedUrl)
        val unknown = SongInfoLinks.album(song(), null)
        assertEquals("album-guid", unknown?.guid)
        assertNull(unknown?.feedUrl)
    }

    @Test fun `a title track still links to its album, and a song with no album or no proper id links to none`() {
        assertEquals("Night Market", SongInfoLinks.album(song(title = "Night Market"), null)?.title)
        assertNull(SongInfoLinks.album(song(album = "  "), null))
        assertNull(SongInfoLinks.album(song(id = "just-one-part"), null))
        assertNull(SongInfoLinks.album(song(id = "\nitem-guid"), null))
    }

    @Test fun `the artist is the publisher feed the album names, and never a guess from the name`() {
        assertEquals(Artists.Artist("pub-guid-1", "The Lanterns (Band)"), SongInfoLinks.artist(song(), details("pub-guid-1", "The Lanterns (Band)")))
        // The feed names the publisher without a title: the song's artist name is shown until the page reads its own.
        assertEquals(Artists.Artist("pub-guid-1", "The Lanterns"), SongInfoLinks.artist(song(), details("pub-guid-1")))
        assertNull(SongInfoLinks.artist(song(), details(null)))
        assertNull(SongInfoLinks.artist(song(), null))
    }

    @Test fun `a publisher guid that is not a plain guid is not followed`() {
        assertNull(SongInfoLinks.artist(song(), details("../members/x")))
        assertNull(SongInfoLinks.artist(song(), details("guid?with=query")))
        assertNull(SongInfoLinks.artist(song(), details("a".repeat(65))))
    }
}
