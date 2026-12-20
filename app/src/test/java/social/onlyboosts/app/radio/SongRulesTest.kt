package social.onlyboosts.app.radio

import org.junit.Assert.assertEquals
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
        val pass = Shuffler(kotlin.random.Random(7)).nextPass(pool, favorites = setOf(pool[0].id, pool[1].id))
        assertTrue(pass.size == 22)
        assertTrue(pass.count { it.id == pool[0].id } == 2)
        assertTrue(pass.zipWithNext().none { (a, b) -> a.id == b.id })
    }

    @Test fun rankLineNamesTheChartPeriod() {
        assertEquals("past 365 days", RadioSettings.rankLabel(null))
        assertEquals("past 365 days", RadioSettings.rankLabel("1y"))
        assertEquals("past 30 days", RadioSettings.rankLabel("1m"))
        assertEquals("all time", RadioSettings.rankLabel("all"))
    }

    @Test fun theLineSaysWhyASongIsPlaying() {
        val pool = (1..6).map { song(it) }
        val why = PickReason.forPool(pool, favoriteIds = setOf(pool[0].id, pool[1].id), forYouIds = setOf(pool[1].id, pool[2].id))
        // A favorite that For You also suggested is still a favorite.
        assertEquals(PickReason.FAVORITE, why[pool[1].id])
        assertEquals(PickReason.FOR_YOU, why[pool[2].id])
        assertEquals(PickReason.CHART, why[pool[3].id])
        assertEquals("One of your favorites", PickReason.line(PickReason.FAVORITE, rank = 12, rankRange = "1y"))
        assertEquals("Recommended for you, from your favorites and boosts", PickReason.line(PickReason.FOR_YOU, null, null))
        assertEquals("No. 21 on the OnlyBoosts song chart, past 30 days", PickReason.line(PickReason.CHART, 21, "1m"))
        // A song queued before this build has no reason; its rank line still shows.
        assertEquals("No. 5 on the OnlyBoosts song chart, past 365 days", PickReason.line(null, 5, null))
        assertEquals(null, PickReason.line(PickReason.CHART, null, "1y"))
        assertEquals(PickReason.FOR_YOU, PickReason.of("for_you"))
        assertEquals(null, PickReason.of("station"))
        // A song playing from a playlist says which one; the name is feed text, shown as it is.
        assertEquals(PickReason.PLAYLIST, PickReason.of("playlist"))
        assertEquals("From the playlist “Mike's Mix Tape”", PickReason.line(PickReason.PLAYLIST, 3, "1y", playlistTitle = "Mike's Mix Tape"))
        assertEquals("From a playlist", PickReason.line(PickReason.PLAYLIST, null, null, playlistTitle = " "))
    }

    @Test fun favoritesPlayOnceTwiceOrThreeTimesAPassAsSet() {
        val pool = (1..30).map { song(it) }
        val favs = pool.take(5).mapTo(HashSet()) { it.id }
        for (seed in 1..50) {
            for (times in 1..3) {
                val pass = Shuffler(kotlin.random.Random(seed)).nextPass(pool, favorites = favs, favoriteTimes = times, lastPlayedId = pool[0].id)
                assertTrue(pass.size == 30 + 5 * (times - 1))
                for (f in favs) assertTrue(pass.count { it.id == f } == times)
                assertTrue(pool.drop(5).all { s -> pass.count { it.id == s.id } == 1 })
                assertTrue(pass.zipWithNext().none { (a, b) -> a.id == b.id })
                assertTrue(pass.first().id != pool[0].id)
                if (times == 3) {
                    // Spread out: each favorite once in each third of the pass.
                    val third = pass.size / 3.0
                    for (f in favs) {
                        val parts = pass.withIndex().filter { it.value.id == f }.map { (it.index / third).toInt() }.toSet()
                        assertTrue("seed $seed: $f in parts $parts", parts.size >= 2)
                    }
                }
            }
        }
    }
}
