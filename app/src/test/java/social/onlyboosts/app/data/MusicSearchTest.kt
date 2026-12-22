package social.onlyboosts.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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

    @Test fun `queries are trimmed and encoded`() {
        assertEquals("the path", MusicSearch.normalize("  the   path "))
        assertTrue(MusicSearch.url("episodes", "rock & roll", 30).endsWith("?q=rock+%26+roll&type=episodes&medium=music&limit=30"))
    }

    // OB-web's preview answer for "trust in life" (2026-12-22): five copies and versions of Longy's song, no figures, no feed.
    private val indexed = javaClass.getResource("/musicindex-trust-in-life.json")!!.readText()

    @Test fun `Music Index songs read as songs, with no figures and no feed address`() {
        val got = MusicSearch.parseMusicIndex(indexed)
        assertTrue(got.ok)
        assertEquals(5, got.songs.size)
        assertTrue(got.songs.all { it.sats == null && it.boosts == null && it.boosters == null })
        // Never a feed address from Music Index: a boost pays by guid through /api/value (OB-web's money rule).
        assertTrue(got.songs.all { it.feedUrl == null })
        assertTrue(got.songs.all { it.audioUrl.startsWith("https://") && it.artist == "Longy" })
        assertEquals(5, got.publishers.size)
        assertEquals("Wavlake", got.publishers[got.songs[0].id])
    }

    @Test fun `Music Index not answering is not ok, never no results`() {
        assertFalse(MusicSearch.parseMusicIndex("""{"type":"musicindex","q":"x","ok":false,"count":0,"episodes":[]}""").ok)
        assertFalse(MusicSearch.parseMusicIndex("not json").ok)
        // An answer from another lane (a site without Music Index yet) is not taken for one.
        assertFalse(MusicSearch.parseMusicIndex(songs).ok)
        val none = MusicSearch.parseMusicIndex("""{"type":"musicindex","q":"x","ok":true,"count":0,"episodes":[]}""")
        assertTrue(none.ok)
        assertTrue(none.songs.isEmpty())
    }

    @Test fun `a song OnlyBoosts already lists keeps its boosted row, and other copies stay`() {
        val all = MusicSearch.parseMusicIndex(indexed).songs
        val boosted = listOf(all[2].copy(sats = 5000, boosts = 4))
        val extra = MusicSearch.notListed(boosted, all)
        assertEquals(4, extra.size)
        assertFalse(extra.any { it.id == all[2].id })
        // The same song title in other feeds is a different song to pay: kept.
        assertTrue(extra.any { it.title == all[2].title })
    }
}
