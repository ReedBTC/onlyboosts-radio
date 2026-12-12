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
}
