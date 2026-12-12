package social.onlyboosts.app.radio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongRulesTest {
    @Test fun liveStreamsAreNotSongs() {
        assertTrue(SongRules.isStream("https://x.cloudflarestream.com/abc/manifest/video.m3u8?protocol=llhlsbeta"))
        assertTrue(SongRules.isStream("https://x.example/live.MPD"))
        assertFalse(SongRules.isStream("https://x.example/song.mp3?m3u8=1"))
        assertFalse(SongRules.isStream("https://x.example/song.mp3"))
    }

    @Test fun twentyMinutesIsTheLine() {
        assertFalse(SongRules.isTooLong(20 * 60 * 1000L))
        assertTrue(SongRules.isTooLong(20 * 60 * 1000L + 1))
        assertFalse(SongRules.isTooLong(4 * 60 * 1000L))
    }
}

class PoolShapeTest {
    private fun song(n: Int, album: String = "a") = social.onlyboosts.app.data.Song(
        itemGuid = "i$n", albumGuid = album, title = "t$n", artist = "", album = "", artUrl = null, audioUrl = "https://x/$n.mp3",
    )

    @Test fun favoritesThenForYouThenChartWithoutRepeats() {
        val chart = (1..150).map { song(it) }
        val favs = listOf(song(1), song(500))
        val recs = listOf(song(2), song(600))
        val pool = SongPool.build(chart, favs, forYou = recs)
        assertTrue(pool.map { it.id }.distinct().size == pool.size)
        assertTrue(pool.take(4).map { it.itemGuid } == listOf("i1", "i500", "i2", "i600"))
        assertTrue(pool.size == 104) // 2 favorites + 2 For You + 100 chart songs not already in
    }

    @Test fun overTheCapTheChartTailGoesFirstThenTheWeakestRecommendations() {
        val chart = (1..100).map { song(it, "c") }
        val favs = (1..300).map { song(it, "f") }
        val recs = (1..150).map { song(it, "r") }
        val pool = SongPool.build(chart, favs, forYou = recs, maxPool = 500)
        assertTrue(pool.size == 500)
        assertTrue(pool.count { it.albumGuid == "f" } == 300)
        assertTrue(pool.count { it.albumGuid == "r" } == 150)
        assertTrue(pool.count { it.albumGuid == "c" } == 50)
        val big = SongPool.build(chart, favs, forYou = (1..400).map { song(it, "r") }, maxPool = 500)
        assertTrue(big.count { it.albumGuid == "c" } == 0 && big.count { it.albumGuid == "r" } == 200)
        val huge = SongPool.build(chart, (1..600).map { song(it, "f") }, forYou = recs, maxPool = 500)
        assertTrue(huge.size == 600) // favorites are never trimmed
    }

    @Test fun favoritesPlayTwiceAPass() {
        val pool = (1..20).map { song(it) }
        val pass = Shuffler(kotlin.random.Random(7)).nextPass(pool, twice = setOf(pool[0].id, pool[1].id))
        assertTrue(pass.size == 22)
        assertTrue(pass.count { it.id == pool[0].id } == 2)
        assertTrue(pass.zipWithNext().none { (a, b) -> a.id == b.id })
    }
}
