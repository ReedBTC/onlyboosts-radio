package social.onlyboosts.app.favorites

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FavoritesListTest {
    @Test fun readsTheThreeShapesAndTheLegacyItem() {
        val list = FavoritesList.fromTags(
            listOf(
                listOf("alt", "favorites"),
                listOf("medium", "music"),
                listOf("i", "podcast:publisher:guid:P1"),
                listOf("i", "podcast:guid:F1"),
                listOf("i", "podcast:item:guid:legacy"),
                listOf("i", "podcast:guid:F2", "podcast:item:guid:X2"),
                listOf("medium", "podcast"),
                listOf("i", "podcast:guid:S1"),
            ),
        )
        assertEquals(listOf("F1", "S1"), list.feeds.map { it.feedGuid })
        assertEquals(listOf("music", "podcast"), list.feeds.map { it.mediumHint })
        assertEquals(listOf("F1" to "legacy", "F2" to "X2"), list.items.map { it.feedGuid to it.itemGuid })
        assertEquals(listOf("P1"), list.publishers.map { it.publisherGuid })
        assertEquals(5, list.size)
    }

    @Test fun readsAPrivateHalf() {
        val list = FavoritesList.fromPrivatePlaintext("""[["medium","music"],["i","podcast:guid:F9"]]""")!!
        assertEquals("F9", list.feeds.single().feedGuid)
        assertEquals(0, FavoritesList.fromPrivatePlaintext("")!!.size)
        assertNull(FavoritesList.fromPrivatePlaintext("not json"))
    }

    @Test fun bothHalvesTogetherCountOnce() {
        val a = FavoritesList.fromTags(listOf(listOf("i", "podcast:guid:F1")))
        val b = FavoritesList.fromTags(listOf(listOf("i", "podcast:guid:F1"), listOf("i", "podcast:guid:F2")))
        assertEquals(2, (a + b).size)
    }

    @Test fun aFavoritedPlaylistIsNeverPlayedAsAnAlbum() {
        val list = FavoritesList.fromTags(
            listOf(
                listOf("medium", "music"),
                listOf("i", "podcast:guid:A1"),
                listOf("i", "podcast:guid:A2", "podcast:item:guid:S1"),
                listOf("medium", "musicL"),
                listOf("i", "podcast:guid:PL1"),
                listOf("medium", "podcast"),
                listOf("i", "podcast:guid:P1"),
            ),
        )
        val k = FavoritesRepository.sortKinds(list, { null }, { _, _ -> null })
        assertEquals(listOf("A1"), k.musicFeeds.map { it.feedGuid })
        assertEquals(listOf("S1"), k.musicItems.map { it.itemGuid })
        assertEquals(1, k.playlists)
        assertEquals(1, k.other)
        // The index's medium wins over the hint, both ways.
        val k2 = FavoritesRepository.sortKinds(list, { if (it == "PL1") "musicL" else if (it == "A1") "musicL" else null }, { _, _ -> null })
        assertEquals(emptyList<String>(), k2.musicFeeds.map { it.feedGuid })
        assertEquals(2, k2.playlists)
    }
}
