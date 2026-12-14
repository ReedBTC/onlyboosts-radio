package social.onlyboosts.app.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import social.onlyboosts.app.data.Song
import kotlin.random.Random

class SongPoolTest {

    private fun song(n: Int, album: String = "album$n") = Song(
        itemGuid = "item$n", albumGuid = album, title = "Song $n", artist = "Artist", album = "Album",
        artUrl = null, audioUrl = "https://example.invalid/$n.mp3", sats = 0, boosts = 0, boosters = 0, rank = n,
    )

    private val chart = (1..200).map { song(it) }

    @Test fun emptyListenerGetsTheTop100() {
        val pool = SongPool.build(chart)
        assertEquals(100, pool.size)
        assertEquals((1..100).map { "item$it" }, pool.map { it.itemGuid })
    }

    @Test fun excludingASongBackfillsFromTheChart() {
        val pool = SongPool.build(chart, excluded = { it.itemGuid == "item7" })
        assertEquals(100, pool.size)
        assertFalse(pool.any { it.itemGuid == "item7" })
        assertTrue(pool.any { it.itemGuid == "item101" })
    }

    @Test fun excludingAnAlbumRemovesAllItsSongsAndBackfillsEach() {
        val withAlbum = chart.mapIndexed { i, s -> if (i < 3) s.copy(albumGuid = "same") else s }
        val pool = SongPool.build(withAlbum, excluded = { it.albumGuid == "same" })
        assertEquals(100, pool.size)
        assertEquals("item103", pool.last().itemGuid)
    }

    @Test fun favoritesAreAddedAndTheChartPartSkipsThem() {
        val favorites = listOf(song(5), song(500))
        val pool = SongPool.build(chart, favorites)
        assertEquals(102, pool.size)
        assertEquals(1, pool.count { it.itemGuid == "item5" })
        assertTrue(pool.any { it.itemGuid == "item101" })
    }

    @Test fun sameItemGuidInDifferentAlbumsAreDifferentSongs() {
        val a = song(1, album = "A"); val b = song(1, album = "B")
        assertNotEquals(a.id, b.id)
        assertEquals(2, SongPool.build(listOf(a, b)).size)
    }

    @Test fun aPassPlaysEverySongOnce() {
        val pool = SongPool.build(chart)
        val pass = Shuffler(Random(1)).nextPass(pool)
        assertEquals(pool.map { it.id }.toSet(), pass.map { it.id }.toSet())
        assertEquals(pool.size, pass.size)
    }

    @Test fun playLessOftenSitsOutEveryOtherPass() {
        val pool = SongPool.build(chart)
        val less = setOf(pool[0].id)
        val shuffler = Shuffler(Random(2))
        val counts = (0 until 10).map { shuffler.nextPass(pool, playLessOften = less).count { it.id in less } }
        assertEquals(listOf(1, 0, 1, 0, 1, 0, 1, 0, 1, 0), counts)
    }

    @Test fun playLessOftenCanBeAThirdOrAQuarter() {
        val pool = SongPool.build(chart)
        val less = setOf(pool[0].id, pool[5].id)
        for ((every, want) in listOf(3 to listOf(2, 0, 0, 2, 0, 0, 2, 0, 0), 4 to listOf(2, 0, 0, 0, 2, 0, 0, 0, 2))) {
            val shuffler = Shuffler(Random(every))
            val counts = (0 until 9).map { shuffler.nextPass(pool, playLessOften = less, lessOftenEvery = every).count { it.id in less } }
            assertEquals("one pass in $every", want, counts)
        }
        // Every other song still plays every pass.
        val pass = Shuffler(Random(9)).apply { nextPass(pool, playLessOften = less, lessOftenEvery = 4) }.nextPass(pool, playLessOften = less, lessOftenEvery = 4)
        assertEquals(pool.size - 2, pass.size)
    }

    @Test fun playLessOftenSettingsReadAsWords() {
        assertEquals(listOf("Half as often", "A third as often", "A quarter as often"), RadioSettings.EVERY.map { RadioSettings.everyLabel(it) })
        assertEquals(7L * 86_400, RadioSettings.LessOftenFor.WEEK.seconds)
        assertEquals(30L * 86_400, RadioSettings.LessOftenFor.MONTH.seconds)
        assertEquals(null, RadioSettings.LessOftenFor.FOREVER.seconds)
    }

    @Test fun unavailableSongsAreSkipped() {
        val pool = SongPool.build(chart)
        val pass = Shuffler(Random(3)).nextPass(pool, unavailable = setOf(pool[3].id))
        assertEquals(99, pass.size)
    }

    @Test fun neverTheSameSongTwiceInARowAcrossPasses() {
        val pool = SongPool.build(chart.take(3))
        repeat(200) { seed ->
            val shuffler = Shuffler(Random(seed))
            val first = shuffler.nextPass(pool)
            val second = shuffler.nextPass(pool, lastPlayedId = first.last().id)
            assertNotEquals(first.last().id, second.first().id)
        }
    }
}
