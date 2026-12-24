package social.onlyboosts.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class DiscoverRailsTest {
    private val a = "a".repeat(64)
    private val b = "B".repeat(64)

    @Test fun `a follow list is its p tags, each once, lowercased, nothing that isn't a key`() {
        val tags = listOf(listOf("p", a), listOf("p", b, "wss://relay"), listOf("p", a), listOf("e", "c".repeat(64)), listOf("p", "npub1xyz"), listOf("p"))
        assertEquals(listOf(a, b.lowercase()), DiscoverRails.followsOf(tags))
    }

    @Test fun `a follow list longer than the site takes is cut to 5000`() {
        val tags = (0 until 5200).map { listOf("p", "%064x".format(it)) }
        assertEquals(5000, DiscoverRails.followsOf(tags).size)
    }

    @Test fun `New and Noteworthy marks its singles, and a row that doesn't say is an album`() {
        val body = """{"count":3,"window_days":90,"podcasts":[
            {"guid":"g1","title":"The Path","medium":"music","author":"A","single":true,"first_boost_ts":1766000000},
            {"guid":"g2","title":"Blue Jeans","medium":"music","author":"B","single":false},
            {"guid":"g3","title":"Old Chart Row","medium":"music","author":"C"}]}"""
        val albums = TopAlbums.parse(body)!!.albums
        assertEquals(listOf(true, false, false), albums.map { it.single })
    }

    @Test fun `Most Favorited Songs reads as songs with no chart rank`() {
        val body = """{"count":1,"min_favorites":2,"episodes":[
            {"guid":"i1","title":"Bloodshot Lies Funky","url":"https://example.com/a.mp3","favorites":4,"num":3,
             "show":{"guid":"f1","title":"Bloodshot Lies","author":"The Doerfels"}}]}"""
        val s = ChartRepository.songsOf(body, "all")!!.single()
        assertEquals("Bloodshot Lies Funky", s.title)
        assertEquals("The Doerfels", s.artist)
        assertEquals(null, s.rank)
    }
}
