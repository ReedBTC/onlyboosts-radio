package social.onlyboosts.app.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import social.onlyboosts.app.data.Pin
import social.onlyboosts.app.data.Pins
import social.onlyboosts.app.radio.Station

class CarLibraryTest {
    private val stations = listOf(
        Station(Station.RADIO_ID, "OnlyBoosts Radio", emptyList()),
        Station("st-2", "Sunday Drive", emptyList()),
    )
    private val pins = listOf(
        Pin(Pins.PLAYLIST, "pl-guid-1", "Night Shift Mix", subtitle = "Curated by Example Curator", artUrl = "https://example.com/pl.jpg"),
        Pin(Pins.ALBUM, "al-guid-1", "Harbor Lights", subtitle = "The Example Band", songIds = listOf("al-guid-1\nt1")),
        Pin(Pins.PLAYLIST, "pl-guid-2", "Porch Songs"),
    )

    @Test
    fun theTabsAreTheStationsTheFavoritesAndWhatIsPinned() {
        val root = CarLibrary.children(CarLibrary.ROOT, stations, pins, favoriteSongs = true, favoriteAlbums = true)
        assertEquals(listOf("Stations", "Favorites", "Playlists", "Albums"), root.map { it.title })
        assertTrue(root.all { it.folder })
    }

    @Test
    fun loggedOutThereIsNoFavoritesTabAndAnEmptyTabIsLeftOut() {
        val root = CarLibrary.children(CarLibrary.ROOT, stations, emptyList(), favoriteSongs = false, favoriteAlbums = false)
        assertEquals(listOf("Stations"), root.map { it.title })
        val onlyAlbums = CarLibrary.children(CarLibrary.ROOT, stations, pins.filter { it.kind == Pins.ALBUM }, false, false)
        assertEquals(listOf("Stations", "Albums"), onlyAlbums.map { it.title })
    }

    @Test
    fun eachTabListsItsItemsInTheListenersOrder() {
        val st = CarLibrary.children(CarLibrary.STATIONS, stations, pins, true, true) { "line for ${it.name}" }
        assertEquals(listOf("OnlyBoosts Radio", "Sunday Drive"), st.map { it.title })
        assertEquals("line for Sunday Drive", st[1].subtitle)
        assertEquals(listOf("Night Shift Mix", "Porch Songs"), CarLibrary.children(CarLibrary.PLAYLISTS, stations, pins, true, true).map { it.title })
        assertEquals(listOf("Harbor Lights"), CarLibrary.children(CarLibrary.ALBUMS, stations, pins, true, true).map { it.title })
        assertEquals(listOf(CarLibrary.FAVORITE_SONGS), CarLibrary.children(CarLibrary.FAVORITES, stations, pins, favoriteSongs = true, favoriteAlbums = false).map { it.title })
    }

    @Test
    fun everyItemPlaysWhatItNamesAndCanBeFoundAgain() {
        val tabs = listOf(CarLibrary.STATIONS, CarLibrary.FAVORITES, CarLibrary.PLAYLISTS, CarLibrary.ALBUMS)
        val choices = tabs.flatMap { tab ->
            CarLibrary.children(tab, stations, pins, true, true).map { e ->
                assertEquals(tab, CarLibrary.parentOf(e.id))
                CarLibrary.choice(e.id)
            }
        }
        assertEquals(
            listOf(
                CarLibrary.Choice.Station(Station.RADIO_ID), CarLibrary.Choice.Station("st-2"),
                CarLibrary.Choice.FavoriteSongs, CarLibrary.Choice.FavoriteAlbums,
                CarLibrary.Choice.Pinned(Pins.PLAYLIST, "pl-guid-1"), CarLibrary.Choice.Pinned(Pins.PLAYLIST, "pl-guid-2"),
                CarLibrary.Choice.Pinned(Pins.ALBUM, "al-guid-1"),
            ),
            choices,
        )
        for (tab in tabs) assertEquals(CarLibrary.ROOT, CarLibrary.parentOf(tab))
    }

    @Test
    fun anythingElsePlaysTheStationLastPlayed() {
        // The one item older versions listed, an assistant's "play", and ids the car never had.
        for (id in listOf(null, "", "radio", "car:station:", "car:pin:podcast:x", "car:pin:playlist:", "something")) {
            assertNull(id, CarLibrary.choice(id))
        }
        assertNull(CarLibrary.parentOf("radio"))
    }

    @Test
    fun aCarGetsThePageItAskedFor() {
        val items = (1..7).toList()
        assertEquals(listOf(1, 2, 3), CarLibrary.page(items, 0, 3))
        assertEquals(listOf(4, 5, 6), CarLibrary.page(items, 1, 3))
        assertEquals(listOf(7), CarLibrary.page(items, 2, 3))
        assertEquals(emptyList<Int>(), CarLibrary.page(items, 3, 3))
        assertEquals(items, CarLibrary.page(items, 0, Int.MAX_VALUE))
        assertEquals(emptyList<Int>(), CarLibrary.page(items, 1, Int.MAX_VALUE))
    }

    @Test
    fun aLongListIsCutShortForTheCar() {
        val many = (1..80).map { Station("st-$it", "Station $it", emptyList()) }
        assertEquals(CarLibrary.MAX_ITEMS, CarLibrary.children(CarLibrary.STATIONS, many, emptyList(), false, false).size)
    }
}
