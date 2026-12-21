package social.onlyboosts.app.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import social.onlyboosts.app.data.Song
import kotlin.random.Random

class StationPoolTest {

    private fun song(n: Int, album: String = "album$n", because: Song.Because? = null) = Song(
        itemGuid = "item$n", albumGuid = album, title = "Song $n", artist = "Artist", album = "Album",
        artUrl = null, audioUrl = "https://example.invalid/$n.mp3", sats = 0, boosts = 0, boosters = 0, rank = n,
        because = because,
    )

    private val chart = (1..200).map { song(it) }
    private val recommended = Song.Because(Song.Because.FAVORITE, "A Seed")

    /** Today's radio, as the settings a new listener has: the year's top 100, favorites twice as often, For You. */
    private val radio = Stations.fromRadioSettings(RadioSettings.Start.YEAR, 2)

    private fun build(
        station: Station = radio,
        favorites: List<Song> = emptyList(),
        forYou: List<Song> = emptyList(),
        excluded: (Song) -> Boolean = { false },
        maxSongs: Int = StationPool.MAX_SONGS,
    ) = StationPool.build(station, StationPool.Inputs(favorites, forYou, mapOf("1y" to chart)), excluded, maxSongs)

    // The radio's rules from PLAN.md, The Radio's Song Pool, as SongPoolTest checks them for the old pool.

    @Test fun emptyListenerGetsTheTop100() {
        val built = build()
        assertEquals((1..100).map { "item$it" }, built.songs.map { it.itemGuid })
    }

    @Test fun excludingASongBackfillsFromTheChart() {
        val built = build(excluded = { it.itemGuid == "item7" })
        assertEquals(100, built.songs.size)
        assertFalse(built.songs.any { it.itemGuid == "item7" })
        assertTrue(built.songs.any { it.itemGuid == "item101" })
    }

    @Test fun excludingAnAlbumRemovesAllItsSongsAndBackfillsEach() {
        val withAlbum = chart.mapIndexed { i, s -> if (i < 3) s.copy(albumGuid = "same") else s }
        val built = StationPool.build(radio, StationPool.Inputs(charts = mapOf("1y" to withAlbum)), { it.albumGuid == "same" })
        assertEquals(100, built.songs.size)
        assertEquals("item103", built.songs.last().itemGuid)
    }

    @Test fun favoritesAreAddedAndTheChartPartSkipsThem() {
        val built = build(favorites = listOf(song(5), song(500)))
        assertEquals(102, built.songs.size)
        assertEquals(1, built.songs.count { it.itemGuid == "item5" })
        assertTrue(built.songs.any { it.itemGuid == "item101" })
        // A favorite on the chart counts as a favorite, and plays as often as favorites do.
        assertEquals(Often.TWICE, built.often(song(5).id))
        assertEquals(StationSource.Kind.FAVORITES, built.kindOf(song(5).id))
    }

    @Test fun favoritesAreNeverTakenOutByDontRecommend() {
        // The caller applies the favorites' own rule; the station keeps every favorite it is given.
        val built = build(favorites = listOf(song(5)), excluded = { it.itemGuid == "item5" })
        assertTrue(built.songs.any { it.itemGuid == "item5" })
    }

    @Test fun forYouComesBeforeTheChartAndTheChartSkipsIt() {
        val forYou = listOf(song(3, because = recommended), song(300, because = recommended))
        val built = build(forYou = forYou)
        assertEquals(102, built.songs.size)
        assertEquals(StationSource.Kind.FOR_YOU, built.kindOf(song(3).id))
        assertTrue(built.songs.any { it.itemGuid == "item101" })
    }

    @Test fun forYouLeavesOutTheSitesPopularFill() {
        val forYou = listOf(song(300, because = recommended), song(301, because = Song.Because(Song.Because.POPULAR, null)))
        val built = build(forYou = forYou)
        assertTrue(built.songs.any { it.itemGuid == "item300" })
        assertFalse(built.songs.any { it.itemGuid == "item301" })
        assertEquals(1, built.counts[2])
    }

    @Test fun aNewListenersForYouIsEmpty() {
        assertEquals(0, build().counts[2])
    }

    @Test fun matchesTheOldPoolWhileUnderItsLimit() {
        // The old pool for the same listener, whenever the 500 limit doesn't bite and For You has no popular fill.
        for (seed in 0 until 30) {
            val r = Random(seed)
            val favorites = (1..r.nextInt(0, 60)).map { song(r.nextInt(1, 400)) }
            val forYou = (1..r.nextInt(0, 100)).map { song(r.nextInt(1, 400), because = recommended) }.distinctBy { it.id }
            val out = (1..r.nextInt(0, 20)).map { "item" + r.nextInt(1, 400) }.toSet()
            val excluded = { s: Song -> s.itemGuid in out }
            val old = SongPool.build(chart, favorites, excluded, forYou = forYou)
            val new = build(favorites = favorites, forYou = forYou, excluded = excluded)
            assertEquals("seed $seed", old.map { it.id }.toSet(), new.songs.map { it.id }.toSet())
        }
    }

    @Test fun overTheLimitTheChartGoesFirstThenForYouNeverFavorites() {
        val favorites = (301..350).map { song(it) }
        val forYou = (401..450).map { song(it, because = recommended) }
        val built = build(favorites = favorites, forYou = forYou, maxSongs = 120)
        assertEquals(120, built.songs.size)
        assertEquals(50, built.counts[1])
        assertEquals(50, built.counts[2])
        assertEquals(20, built.counts[0])
    }

    @Test fun theChartCountIsTheTopN() {
        val station = radio.copy(sources = listOf(StationSource(StationSource.Kind.CHART, count = 30, range = "1y")))
        assertEquals((1..30).map { "item$it" }, build(station).songs.map { it.itemGuid })
    }

    @Test fun aChartOfAnotherPeriodReadsThatChart() {
        val month = (1..50).map { song(1000 + it) }
        val station = Stations.fromRadioSettings(RadioSettings.Start.MONTH, 2)
        val built = StationPool.build(station, StationPool.Inputs(charts = mapOf("1y" to chart, "1m" to month)))
        assertEquals(50, built.songs.size)
        assertTrue(built.songs.all { it.itemGuid.startsWith("item10") })
    }

    @Test fun sharesCountSongsTimesHowOften() {
        val built = build(favorites = (301..350).map { song(it) })
        // 100 chart songs once, 50 favorites twice: half the plays are favorites.
        val shares = built.shares()
        assertEquals(0.5, shares[0], 1e-9)
        assertEquals(0.5, shares[1], 1e-9)
        assertEquals(0.0, shares[2], 1e-9)
        assertEquals(200.0, built.playsPerRound(), 1e-9)
    }

    @Test fun halfAsOftenCountsHalf() {
        val station = radio.copy(sources = listOf(
            StationSource(StationSource.Kind.CHART, count = 100, range = "1y", often = Often.HALF),
            StationSource(StationSource.Kind.FAVORITES),
        ))
        val built = build(station, favorites = (301..350).map { song(it) })
        assertEquals(0.5, built.shares()[0], 1e-9)
    }

    @Test fun favoritesOnlyIsTheFavoritesAlone() {
        val station = Stations.fromRadioSettings(RadioSettings.Start.FAVORITES, 3)
        val built = build(station, favorites = listOf(song(5), song(500)), forYou = listOf(song(9, because = recommended)))
        assertEquals(setOf("item5", "item500"), built.songs.map { it.itemGuid }.toSet())
        assertEquals(Often.NORMAL, built.often(song(5).id))
    }

    @Test fun theOldSettingsBecomeTheRadioStation() {
        for (start in RadioSettings.Start.entries) for (times in RadioSettings.TIMES) {
            val s = Stations.fromRadioSettings(start, times)
            assertEquals(Station.RADIO_ID, s.id)
            assertEquals("OnlyBoosts Radio", s.name)
            if (start.range == null) {
                assertEquals(listOf(StationSource(StationSource.Kind.FAVORITES)), s.sources)
            } else {
                assertEquals(
                    listOf(StationSource.Kind.CHART, StationSource.Kind.FAVORITES, StationSource.Kind.FOR_YOU),
                    s.sources.map { it.kind },
                )
                assertEquals(start.range, s.sources[0].range)
                assertEquals(100, s.sources[0].count)
                assertEquals(Often.ofTimes(times), s.sources[1].often)
                assertEquals(100, s.sources[2].count)
            }
        }
    }

    // How often, in the shuffle.

    private fun idsOf(n: IntRange) = n.map { song(it).id }.toSet()

    @Test fun favoritesTwiceAPassPlayTwice() {
        // Today's spread, through the old setting and through a source's Often alike.
        val pool = chart.take(100)
        val favs = idsOf(1..10)
        for (seed in 0 until 10) {
            val viaSetting = Shuffler(Random(seed)).nextPass(pool, favorites = favs, favoriteTimes = 2)
            val viaOften = Shuffler(Random(seed)).nextPass(pool, often = favs.associateWith { Often.TWICE })
            assertEquals(viaSetting.map { it.id }, viaOften.map { it.id })
            assertEquals(110, viaOften.size)
            for (id in favs) assertEquals(2, viaOften.count { it.id == id })
        }
    }

    @Test fun threeTimesAPassPlaysThreeTimesAndOthersOnce() {
        val pool = chart.take(60)
        val often = idsOf(1..3).associateWith { Often.THREE } + idsOf(4..6).associateWith { Often.TWICE }
        val pass = Shuffler(Random(4)).nextPass(pool, often = often)
        for (id in idsOf(1..3)) assertEquals(3, pass.count { it.id == id })
        for (id in idsOf(4..6)) assertEquals(2, pass.count { it.id == id })
        for (id in idsOf(7..60)) assertEquals(1, pass.count { it.id == id })
        for (i in 1 until pass.size) assertTrue(pass[i].id != pass[i - 1].id)
    }

    @Test fun halfAsOftenPlaysOnOnePassInTwoAndComposesWithPlayLessOften() {
        val pool = chart.take(40)
        val half = song(1).id
        val halfAndLess = song(2).id
        for (seed in 0 until 20) {
            val shuffler = Shuffler(Random(seed))
            val passes = (0 until 16).map {
                shuffler.nextPass(pool, playLessOften = setOf(halfAndLess), lessOftenEvery = 2,
                    often = mapOf(half to Often.HALF, halfAndLess to Often.HALF))
            }
            assertEquals("seed $seed", 8, passes.count { p -> p.any { it.id == half } })
            assertEquals("seed $seed", 4, passes.count { p -> p.any { it.id == halfAndLess } })
            assertTrue(passes.all { p -> p.count { it.id == song(3).id } == 1 })
        }
    }
}
