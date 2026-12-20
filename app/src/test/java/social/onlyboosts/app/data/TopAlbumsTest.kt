package social.onlyboosts.app.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.file.Files

class TopAlbumsTest {
    private fun album(g: String) = DiscoverAlbum(g, "Album $g", "Artist", null, "https://x/$g.xml")

    @Test fun theChartIsReadAtOneFixedAddressPerPage() {
        val t = TopAlbums(Files.createTempDirectory("top").toFile(), origin = "https://onlyboosts.social")
        assertEquals("https://onlyboosts.social/api/v1/podcasts?medium=music&sort=chart&range=1y&limit=50", t.url(0))
        assertEquals("https://onlyboosts.social/api/v1/podcasts?medium=music&sort=chart&range=1y&limit=50&offset=100", t.url(100))
    }

    @Test fun aPageKeepsMusicOnlyAndSaysWhereTheNextStarts() {
        val page = TopAlbums.parse("""{"next_offset":50,"podcasts":[
            {"guid":"a","title":"A","medium":"music","author":"X","feed":"https://x/a.xml"},
            {"guid":"b","title":"B","medium":"podcast"},
            {"guid":"","title":"No guid","medium":"music"}]}""")!!
        assertEquals(listOf("a"), page.albums.map { it.guid })
        assertEquals(50, page.next)
        assertNull(TopAlbums.parse("not json"))
    }

    @Test fun theRecommendedComeFirstAndEachAlbumOnlyOnce() {
        val (mine, rest) = TopAlbums.merge(
            forYou = listOf(album("r1"), album("r2"), album("r1")),
            top = listOf(album("t1"), album("r2"), album("t2"), album("t1"), album("gone")),
            hidden = { it.guid == "gone" },
        )
        assertEquals(listOf("r1", "r2"), mine.map { it.guid })
        assertEquals("a recommended album is not shown again, nor one that moved across a page", listOf("t1", "t2"), rest.map { it.guid })
    }

    @Test fun aPageIsKeptForSixHoursThenReadAgain() = runBlocking {
        var now = 1_000_000L
        var asked = 0
        val dir = Files.createTempDirectory("top").toFile()
        val http = social.onlyboosts.app.boost.HttpGet { _, _, _ ->
            asked++
            social.onlyboosts.app.boost.HttpGet.Response(200, """{"next_offset":null,"podcasts":[{"guid":"a$asked","title":"A","medium":"music"}]}""")
        }
        val t = TopAlbums(dir, http, "https://onlyboosts.social") { now }
        assertEquals(listOf("a1"), t.page(0)!!.albums.map { it.guid })
        now += TopAlbums.MAX_AGE_MS - 1
        assertEquals(listOf("a1"), t.page(0)!!.albums.map { it.guid })
        assertEquals(1, asked)
        now += 2
        assertEquals(listOf("a2"), t.page(0)!!.albums.map { it.guid })
        assertEquals(2, asked)
    }

    @Test fun aFailedReadFallsBackToThePhonesCopy() = runBlocking {
        var now = 1_000_000L
        var up = true
        val dir = Files.createTempDirectory("top").toFile()
        val http = social.onlyboosts.app.boost.HttpGet { _, _, _ ->
            if (up) social.onlyboosts.app.boost.HttpGet.Response(200, """{"podcasts":[{"guid":"a","title":"A","medium":"music"}]}""")
            else social.onlyboosts.app.boost.HttpGet.Response(503, null)
        }
        val t = TopAlbums(dir, http, "https://onlyboosts.social") { now }
        t.page(0)
        up = false
        now += TopAlbums.MAX_AGE_MS * 2
        assertEquals(listOf("a"), t.page(0)!!.albums.map { it.guid })
        assertNull(t.page(50))
    }

    @Test fun theChartNamesTheArtistWhereItCan() {
        val page = TopAlbums.parse("""{"podcasts":[
            {"guid":"a","title":"A","medium":"music","publisher":"P-1"},
            {"guid":"b","title":"B","medium":"music","publisher":null},
            {"guid":"c","title":"C","medium":"music"}]}""")!!
        assertEquals(listOf("P-1", null, null), page.albums.map { it.publisher })
    }

    @Test fun dontRecommendHidesAnAlbumAndAnArtistsAlbumsButNeverMatchesAnUnknownArtist() {
        val hidden = TopAlbums.hiddenBy(excluded = setOf("ex"), dontRecommendFeeds = listOf("DR-ALBUM"), dontRecommendArtists = listOf("p-1"))
        val (_, rest) = TopAlbums.merge(
            forYou = emptyList(),
            top = listOf(
                album("ex"), album("dr-album"),
                album("by-artist").copy(publisher = "P-1"),
                album("other-artist").copy(publisher = "p-2"),
                album("no-artist").copy(publisher = null),
            ),
            hidden = hidden,
        )
        assertEquals(listOf("other-artist", "no-artist"), rest.map { it.guid })
    }
}
