package social.onlyboosts.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import social.onlyboosts.app.ui.SearchViewModel

class MusicSearchTest {
    private val songs = """
        {"type":"episodes","q":"zaza","medium":"music","count":4,"episodes":[
          {"guid":"item-1","title":"The Path","img":null,"date":1,"url":"https://cdn.example/1.mp3",
           "show":{"guid":"feed-1","title":"The Path","img":"https://img.example/a.jpg","art2":null,"feed":"https://feeds.example/1.xml","medium":"music","author":"Zazawowow"},
           "boosts":3,"sats":2100,"boosters":2,"latest":5},
          {"guid":"item-2","title":"Stream","url":"rtmp://live.example/x","show":{"guid":"feed-2","medium":"music"}},
          {"guid":"item-3","title":"A Talk","url":"https://cdn.example/3.mp3","show":{"guid":"feed-3","medium":"podcast"}},
          {"guid":"item-1","title":"The Path","url":"https://cdn.example/1.mp3","show":{"guid":"feed-1","medium":"music"}}
        ]}
    """.trimIndent()

    @Test fun `songs keep only playable music, with the play fields`() {
        val got = MusicSearch.parseSongs(songs)
        assertEquals(1, got.size)
        val s = got[0]
        assertEquals("feed-1\nitem-1", s.id)
        assertEquals("https://cdn.example/1.mp3", s.audioUrl)
        assertEquals("Zazawowow", s.artist)
        assertEquals("https://img.example/a.jpg", s.artUrl)
        assertEquals("https://feeds.example/1.xml", s.feedUrl)
        assertEquals(2100L, s.sats)
    }

    @Test fun `rows not marked as music never show, as from an API that ignored the music filter`() {
        val old = """{"episodes":[{"guid":"i","title":"Ep","url":"https://c/e.mp3","show":{"guid":"f","title":"Show"}}]}"""
        assertTrue(MusicSearch.parseSongs(old).isEmpty())
        assertTrue(MusicSearch.parseAlbums("""{"podcasts":[{"guid":"f","title":"A Podcast","feed":"https://f/x.xml"}]}""").isEmpty())
    }

    @Test fun `a broken answer is no songs, never a crash`() {
        assertTrue(MusicSearch.parseSongs("<html>").isEmpty())
        assertTrue(MusicSearch.parseAlbums("{\"podcasts\":7}").isEmpty())
    }

    @Test fun `Podcast Index failing is not ok, so it can be asked again`() {
        assertFalse(MusicSearch.parseMore("""{"type":"podcast-index","ok":false,"count":0,"podcasts":[]}""").ok)
        assertFalse(MusicSearch.parseMore("not json").ok)
        val more = MusicSearch.parseMore(
            """{"type":"podcast-index","ok":true,"count":1,"podcasts":[{"guid":"feed-9","title":"Them","img":"https://i/x.jpg","feed":"https://f/9.xml","medium":"music","author":"The Doerfels","has_value":true}]}""",
        )
        assertTrue(more.ok)
        assertEquals(listOf("feed-9"), more.albums.map { it.guid })
    }

    @Test fun `a single already listed as a song is left out of Albums`() {
        val found = MusicSearch.parseSongs(songs)
        val albums = listOf(
            MusicSearch.Album("feed-1", "the path ", "Zazawowow", null, null),
            MusicSearch.Album("feed-1x", "The Path", "Someone Else", null, null),
            MusicSearch.Album("feed-7", "Collected Works", "Zazawowow", null, null),
        )
        assertEquals(listOf("feed-1x", "feed-7"), SearchViewModel.foldSingles(albums, found).map { it.guid })
    }

    @Test fun `queries are trimmed and encoded`() {
        assertEquals("the path", MusicSearch.normalize("  the   path "))
        assertTrue(MusicSearch.url("episodes", "rock & roll", 30).endsWith("?q=rock+%26+roll&type=episodes&medium=music&limit=30"))
    }
}
