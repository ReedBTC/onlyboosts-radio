package social.onlyboosts.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import social.onlyboosts.app.ui.SavedMessage.Heart.ALBUM
import social.onlyboosts.app.ui.SavedMessage.Heart.PLAYLIST
import social.onlyboosts.app.ui.SavedMessage.Heart.SONG

class SavedMessageTest {
    @Test fun `one heart reads as before`() {
        assertEquals("Added to your favorites.", SavedMessage.of(listOf(ALBUM to true)))
        assertEquals("Removed from your favorites.", SavedMessage.of(listOf(SONG to false)))
    }

    @Test fun `several hearts saved together are counted`() {
        assertEquals("3 albums added to your favorites.", SavedMessage.of(List(3) { ALBUM to true }))
        assertEquals("2 songs removed from your favorites.", SavedMessage.of(List(2) { SONG to false }))
        assertEquals(
            "1 song, 2 albums and 1 playlist added to your favorites.",
            SavedMessage.of(listOf(ALBUM to true, SONG to true, PLAYLIST to true, ALBUM to true)),
        )
    }

    @Test fun `adds and removes together say both`() {
        assertEquals(
            "Favorites saved: 2 albums added, 1 song removed.",
            SavedMessage.of(listOf(ALBUM to true, SONG to false, ALBUM to true)),
        )
    }

    @Test fun `an unknown heart falls back to the plain message`() {
        assertEquals("Added to your favorites.", SavedMessage.of(listOf(null to true, ALBUM to true)))
    }
}
