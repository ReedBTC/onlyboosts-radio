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
    ) = StationPool.build(station, StationPool.Inputs(favoriteSongs = favorites, forYou = forYou, charts = mapOf("1y" to chart)), excluded, maxSongs)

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
        assertEquals(1, built.counts[3])
    }

    @Test fun aNewListenersForYouIsEmpty() {
        assertEquals(0, build().counts[3])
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
        assertEquals(50, built.counts[3])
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
        assertEquals(0.0, shares[3], 1e-9)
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
            assertTrue(s.pinned)
            if (start.range == null) {
                assertEquals(listOf(StationSource(StationSource.Kind.FAVORITES), StationSource(StationSource.Kind.FAVORITE_ALBUMS)), s.sources)
            } else {
                assertEquals(
                    listOf(StationSource.Kind.CHART, StationSource.Kind.FAVORITES, StationSource.Kind.FAVORITE_ALBUMS, StationSource.Kind.FOR_YOU),
                    s.sources.map { it.kind },
                )
                assertEquals(start.range, s.sources[0].range)
                assertEquals(100, s.sources[0].count)
                assertEquals(Often.ofTimes(times), s.sources[1].often)
                assertEquals(Often.ofTimes(times), s.sources[2].often)
                assertEquals(100, s.sources[3].count)
            }
        }
    }

    // Step 2: the favorites in two, and the new sources.

    @Test fun aStepOneRadioGetsBothFavoritesSourcesAtTheSameHowOften() {
        val v1 = Station(Station.RADIO_ID, Station.RADIO_NAME, listOf(
            StationSource(StationSource.Kind.CHART, count = 100, range = "1y"),
            StationSource(StationSource.Kind.FAVORITES, often = Often.THREE),
            StationSource(StationSource.Kind.FOR_YOU, count = 100),
        ))
        val v2 = Stations.splitFavorites(listOf(v1)).single()
        assertEquals(
            listOf(StationSource.Kind.CHART, StationSource.Kind.FAVORITES, StationSource.Kind.FAVORITE_ALBUMS, StationSource.Kind.FOR_YOU),
            v2.sources.map { it.kind },
        )
        assertEquals(Often.THREE, v2.sources[2].often)
        // Run again, nothing changes.
        assertEquals(v2, Stations.splitFavorites(listOf(v2)).single())
    }

    @Test fun favoritesInTwoSourcesPlayExactlyAsTheOneSourceDid() {
        val chosen = (301..340).map { song(it) }
        val albumSongs = (341..352).map { song(it, album = "fav-album") }
        val one = StationPool.build(
            Station("x", "x", listOf(StationSource(StationSource.Kind.CHART, count = 100, range = "1y"), StationSource(StationSource.Kind.FAVORITES, often = Often.TWICE))),
            StationPool.Inputs(favoriteSongs = chosen + albumSongs, charts = mapOf("1y" to chart)),
        )
        val two = StationPool.build(
            Stations.splitFavorites(listOf(Station("x", "x", listOf(StationSource(StationSource.Kind.CHART, count = 100, range = "1y"), StationSource(StationSource.Kind.FAVORITES, often = Often.TWICE))))).single(),
            StationPool.Inputs(favoriteSongs = chosen, favoriteAlbumSongs = albumSongs, charts = mapOf("1y" to chart)),
        )
        assertEquals(one.songs.map { it.id }.toSet(), two.songs.map { it.id }.toSet())
        assertTrue(two.songs.all { one.often(it.id) == two.often(it.id) })
        assertEquals(one.playsPerRound(), two.playsPerRound(), 1e-9)
    }

    private val everyKind = Station("s", "Every Kind", listOf(
        StationSource(StationSource.Kind.CHART, count = 200, range = "1y"),
        StationSource(StationSource.Kind.FOR_YOU, count = 100),
        StationSource(StationSource.Kind.PLAYLIST, count = StationSource.ALL, ref = "pl"),
        StationSource(StationSource.Kind.ALBUM, ref = "al"),
        StationSource(StationSource.Kind.FAVORITE_ALBUMS),
        StationSource(StationSource.Kind.FAVORITES),
        StationSource(StationSource.Kind.SONGS, songs = listOf(song(1))),
    ))

    @Test fun aSongCountsUnderItsMostPersonalSource() {
        // Song 1 is everywhere; each source down the line loses it to the one before.
        val inputs = StationPool.Inputs(
            favoriteSongs = listOf(song(1), song(2)),
            favoriteAlbumSongs = listOf(song(1), song(2), song(3)),
            forYou = listOf(1, 2, 3, 4, 5, 6).map { song(it, because = recommended) },
            charts = mapOf("1y" to chart),
            playlists = mapOf("pl" to listOf(1, 2, 3, 4, 5).map { song(it) }),
            albums = mapOf("al" to listOf(1, 2, 3, 4).map { song(it) }),
        )
        val built = StationPool.build(everyKind, inputs)
        assertEquals(StationSource.Kind.SONGS, built.kindOf(song(1).id))
        assertEquals(StationSource.Kind.FAVORITES, built.kindOf(song(2).id))
        assertEquals(StationSource.Kind.FAVORITE_ALBUMS, built.kindOf(song(3).id))
        assertEquals(StationSource.Kind.ALBUM, built.kindOf(song(4).id))
        assertEquals(StationSource.Kind.PLAYLIST, built.kindOf(song(5).id))
        assertEquals(StationSource.Kind.FOR_YOU, built.kindOf(song(6).id))
        assertEquals(StationSource.Kind.CHART, built.kindOf(song(7).id))
        assertEquals(200, built.songs.size)
    }

    @Test fun aPlaylistRanksByBoostsThenSatsThenTheCuratorsOrder() {
        val curator = listOf(
            song(1).copy(boosts = 2, sats = 100), song(2).copy(boosts = 5, sats = 10), song(3).copy(boosts = 2, sats = 500),
            song(4).copy(boosts = null, sats = null), song(5).copy(boosts = 0, sats = 0), song(6).copy(boosts = 2, sats = 100),
        )
        assertEquals(listOf(2, 3, 1, 6, 4, 5).map { "item$it" }, StationPool.rankPlaylist(curator).map { it.itemGuid })
        val station = Station("s", "s", listOf(StationSource(StationSource.Kind.PLAYLIST, count = 3, ref = "pl")))
        val built = StationPool.build(station, StationPool.Inputs(playlists = mapOf("pl" to curator)))
        assertEquals(listOf("item2", "item3", "item1"), built.songs.map { it.itemGuid })
    }

    @Test fun stationsHonorDontRecommendOnEverySourceButTheSongsFavoritedByThemselves() {
        val inputs = StationPool.Inputs(
            favoriteSongs = listOf(song(1)),
            playlists = mapOf("pl" to listOf(song(2), song(12))),
            albums = mapOf("al" to listOf(song(3), song(13))),
            charts = mapOf("1y" to chart),
        )
        val dont = setOf(song(1).id, song(2).id, song(3).id, song(4).id)
        val station = everyKind.copy(sources = everyKind.sources.map { if (it.kind == StationSource.Kind.SONGS) it.copy(songs = listOf(song(4), song(14))) else it })
        val built = StationPool.build(station, inputs, excluded = { it.id in dont })
        val ids = built.songs.map { it.id }.toSet()
        assertTrue(song(1).id in ids)
        assertFalse(song(2).id in ids)
        assertFalse(song(3).id in ids)
        assertFalse(song(4).id in ids)
        assertTrue(listOf(12, 13, 14).all { song(it).id in ids })
    }

    @Test fun overTenThousandTheLeastPersonalGoAndTheStationSaysSo() {
        val big = (1..10_050).map { song(it) }
        val station = Station("s", "s", listOf(
            StationSource(StationSource.Kind.PLAYLIST, count = StationSource.ALL, ref = "pl"),
            StationSource(StationSource.Kind.FAVORITES),
        ))
        val built = StationPool.build(station, StationPool.Inputs(favoriteSongs = (20_001..20_100).map { song(it) }, playlists = mapOf("pl" to big)))
        assertEquals(StationPool.MAX_SONGS, built.songs.size)
        assertTrue(built.overLimit)
        assertEquals(100, built.counts[1])
        assertEquals(StationPool.MAX_SONGS - 100, built.counts[0])
        assertFalse(build().overLimit)
    }

    // DeMu Only (Reed, 2026-12-22): one switch for the whole station, every source, the favorites included.

    private val demuAlbums = setOf("album2", "album4", "album6", "demufav")

    @Test fun deMuOnlyLeavesOutEverySongNotOnTheList() {
        val station = radio.copy(demuOnly = true)
        val built = StationPool.build(station, StationPool.Inputs(
            favoriteSongs = listOf(song(900, album = "DemuFav"), song(901, album = "notdemu")),
            charts = mapOf("1y" to chart), demu = demuAlbums,
        ))
        // The favorite on the list stays (guids compared lowercased); the other favorite and the chart's others go.
        assertEquals(setOf("item900", "item2", "item4", "item6"), built.songs.map { it.itemGuid }.toSet())
    }

    @Test fun deMuOnlyWithNoListPlaysNothing() {
        val built = StationPool.build(radio.copy(demuOnly = true), StationPool.Inputs(favoriteSongs = listOf(song(900)), charts = mapOf("1y" to chart), demu = null))
        assertTrue(built.songs.isEmpty())
    }

    @Test fun deMuOffIgnoresTheList() {
        val built = StationPool.build(radio, StationPool.Inputs(charts = mapOf("1y" to chart), demu = demuAlbums))
        assertEquals(100, built.songs.size)
    }

    @Test fun aRankedSourceOnDeMuOnlyTakesTheNextSongOnTheList() {
        val listed = (1..200).filter { it % 3 == 0 }.map { "album$it" }.toSet()
        val station = Station("s", "s", listOf(StationSource(StationSource.Kind.CHART, count = 10, range = "1y")), demuOnly = true)
        val built = StationPool.build(station, StationPool.Inputs(charts = mapOf("1y" to chart), demu = listed))
        assertEquals((1..10).map { "item${it * 3}" }, built.songs.map { it.itemGuid })
    }

    // Duplicates from playlists (Reed, 2026-12-21).

    private val listedTwiceAndThrice = listOf(1, 2, 2, 3, 3, 3, 4).map { song(it) } + (5..40).map { song(it) }

    private fun playlistStation(duplicates: Boolean, often: Often = Often.NORMAL) = Station("s", "s", listOf(
        StationSource(StationSource.Kind.FAVORITES),
        StationSource(StationSource.Kind.PLAYLIST, count = StationSource.ALL, ref = "pl", often = often, duplicates = duplicates),
    ))

    @Test fun duplicatesOffEachSongPlaysOnce() {
        val built = StationPool.build(playlistStation(false), StationPool.Inputs(playlists = mapOf("pl" to listedTwiceAndThrice)))
        assertEquals(40, built.songs.size)
        assertTrue(built.repeats.isEmpty())
        assertEquals(40.0, built.playsPerRound(), 1e-9)
        // The editor still says how many it lists more than once, to offer the switch.
        assertEquals(listOf(0, 2), built.listedTwice)
    }

    @Test fun duplicatesOnASongPlaysAsOftenAsThePlaylistListsIt() {
        val built = StationPool.build(playlistStation(true, Often.TWICE), StationPool.Inputs(
            favoriteSongs = listOf(song(3)),
            playlists = mapOf("pl" to listedTwiceAndThrice),
        ))
        // Still 40 songs; song 2 twice, song 3 is a favorite and plays by the favorites' rule.
        assertEquals(40, built.songs.size)
        assertEquals(mapOf(song(2).id to 2), built.repeats)
        assertEquals(listOf(0, 1), built.listedTwice)
        assertEquals(1, built.times(song(3).id))
        assertEquals(StationSource.Kind.FAVORITES, built.kindOf(song(3).id))
        // 1 favorite once, 39 playlist songs and one extra play of song 2, all twice as often.
        assertEquals(1.0 + 40 * 2.0, built.playsPerRound(), 1e-9)
        assertEquals(80.0 / 81.0, built.shares()[1], 1e-9)
    }

    @Test fun aDuplicatePlaysThatManyTimesAPassNeverBackToBack() {
        val built = StationPool.build(playlistStation(true), StationPool.Inputs(playlists = mapOf("pl" to listedTwiceAndThrice)))
        for (seed in 0 until 20) {
            val pass = Shuffler(Random(seed)).nextPass(built.songs, often = built.songs.associate { it.id to built.often(it.id) }, repeats = built.repeats)
            assertEquals(43, pass.size)
            assertEquals(2, pass.count { it.id == song(2).id })
            assertEquals(3, pass.count { it.id == song(3).id })
            assertEquals(1, pass.count { it.id == song(4).id })
            for (i in 1 until pass.size) assertTrue("seed $seed", pass[i].id != pass[i - 1].id)
        }
        // Three times as often and listed three times: nine plays.
        val nine = Shuffler(Random(1)).nextPass(built.songs, often = mapOf(song(3).id to Often.THREE), repeats = built.repeats)
        assertEquals(9, nine.count { it.id == song(3).id })
    }

    // Remove From Station (Reed, 2026-12-21).

    @Test fun aSongRemovedFromAStationLeavesEverySourceAndTheNextOneFillsIn() {
        val station = Station("s", "s", listOf(
            StationSource(StationSource.Kind.FAVORITES),
            StationSource(StationSource.Kind.CHART, count = 10, range = "1y"),
        ), removed = listOf(RemovedSong(song(3).id, "Song 3", "Artist"), RemovedSong(song(500).id, "Song 500", "Artist")))
        val built = StationPool.build(station, StationPool.Inputs(favoriteSongs = listOf(song(500), song(501)), charts = mapOf("1y" to chart)))
        val ids = built.songs.map { it.id }.toSet()
        assertFalse(song(3).id in ids)
        assertFalse(song(500).id in ids)
        assertTrue(song(501).id in ids)
        assertEquals(listOf(1, 10), built.counts)
        assertTrue(song(11).id in ids)
        // Another station is untouched.
        assertTrue(song(3).id in StationPool.build(station.copy(removed = emptyList()), StationPool.Inputs(charts = mapOf("1y" to chart))).songs.map { it.id })
    }

    // The OnlyBoosts Radio can be deleted (Reed, 2026-12-21).

    @Test fun aPhoneNewToStationsStartsWithTheRadioAndTheExamples() {
        val radio = Stations.fromRadioSettings(RadioSettings.Start.YEAR, 1)
        val out = Stations.startingList(null, 1, 5L) { radio }
        // Reed, 2026-12-22: OnlyBoosts Radio (blue), DeMu Thrashes (orange), Christmas (green), all pinned.
        assertEquals(listOf(Station.RADIO_ID, "demu-thrashes", "christmas"), out.map { it.id })
        assertEquals(radio, out[0])
        assertEquals(listOf(null, "ORANGE", "GREEN"), out.map { it.color })
        assertTrue(out.all { it.pinned && it.untouched })
        val thrashes = out[1]
        assertTrue(thrashes.demuOnly)
        assertEquals(listOf(true), thrashes.sources.map { it.duplicates })
        assertEquals(listOf(StationSource.ALL), thrashes.sources.map { it.count })
        assertEquals(listOf(Often.NORMAL, Often.NORMAL), out[2].sources.map { it.often })
        assertFalse(out[2].demuOnly)
        // Logging out starts the phone over with the same three.
        assertEquals(listOf(Stations.stock()) + out.drop(1), Stations.defaults())
    }

    @Test fun aDeletedRadioStaysDeleted() {
        val radio = Stations.fromRadioSettings(RadioSettings.Start.YEAR, 1)
        assertEquals(emptyList<Station>(), Stations.startingList(emptyList(), 3, 5L) { radio })
        val own = Station("s1", "Late Night", emptyList(), addedAt = 4, editedAt = 4)
        assertEquals(listOf(own), Stations.startingList(listOf(own), 3, 5L) { radio })
    }

    // The backup's times (2026-12-21).

    @Test fun stationsMadeBeforeTimesAreDatedButTheStockRadioIsNot() {
        val own = Station("s1", "Late Night", emptyList())
        val stock = Stations.stock()
        val tuned = Stations.fromRadioSettings(RadioSettings.Start.MONTH, 3)
        val out = Stations.startingList(listOf(stock, own, tuned), 2, 77L) { error("not asked") }
        assertTrue(out[0].untouched)
        assertEquals(77L, out[1].addedAt); assertEquals(77L, out[1].editedAt)
        assertEquals(77L, out[2].addedAt)
        // Version 3 lists are left as they are.
        assertEquals(listOf(own), Stations.startingList(listOf(own), 3, 77L) { error("not asked") })
    }

    @Test fun aChangeIsDatedLaterThanTheLastAndAnUnchangedStationKeepsItsTimes() {
        val a = Station("s1", "A", emptyList(), addedAt = 10, editedAt = 50)
        val renamed = a.copy(name = "B", addedAt = 0, editedAt = 0)
        val out = Stations.stamped(listOf(a), listOf(renamed), nowMs = 40)
        assertEquals(10L, out[0].addedAt)
        assertEquals(51L, out[0].editedAt) // the clock behind the last change still moves it forward
        assertEquals(listOf(a), Stations.stamped(listOf(a), listOf(a.copy(addedAt = 0, editedAt = 0)), 99))
        val made = Stations.stamped(listOf(a), listOf(a, Station("s2", "New", emptyList())), 99)[1]
        assertEquals(99L, made.addedAt); assertEquals(99L, made.editedAt)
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

    // Reed, 2026-12-23: "if they want 100 songs off the top charts we'll reach down to 150 if they have 50 favorited and
    // if they favorite another we'd reach down to 151 automatically".

    @Test fun theChartReachesPastFavoritesForItsOwnSongs() {
        val station = radio.copy(sources = listOf(
            StationSource(StationSource.Kind.CHART, count = 100, range = "1y"),
            StationSource(StationSource.Kind.FAVORITES),
        ))
        val deep = (1..400).map { song(it) }
        fun built(favorites: Int) = StationPool.build(
            station, StationPool.Inputs(favoriteSongs = (1..favorites).map { song(it) }, charts = mapOf("1y" to deep)),
        )
        val fifty = built(50)
        assertEquals(listOf(100, 50), fifty.counts)
        assertEquals("item150", fifty.songs.filter { fifty.kindOf(it.id) == StationSource.Kind.CHART }.last().itemGuid)
        val more = built(51)
        assertEquals(listOf(100, 51), more.counts)
        assertEquals("item151", more.songs.filter { more.kindOf(it.id) == StationSource.Kind.CHART }.last().itemGuid)
    }

    @Test fun aChartShortOfItsSliderAsksForMore() {
        val station = radio.copy(sources = listOf(
            StationSource(StationSource.Kind.CHART, count = 200, range = "1y"),
            StationSource(StationSource.Kind.FAVORITES),
        ))
        val favorites = (1..57).map { song(it) }
        val onePage = StationPool.Inputs(favoriteSongs = favorites, charts = mapOf("1y" to chart))
        assertFalse(StationPool.chartFull(station, onePage, { false }, "1y"))
        assertEquals(143, StationPool.build(station, onePage).counts[0])
        val twoPages = onePage.copy(charts = mapOf("1y" to (1..400).map { song(it) }))
        assertTrue(StationPool.chartFull(station, twoPages, { false }, "1y"))
        assertEquals(200, StationPool.build(station, twoPages).counts[0])
        // Another period's chart is not this one's business.
        assertTrue(StationPool.chartFull(station, onePage, { false }, "1m"))
    }
}
