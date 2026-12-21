package social.onlyboosts.app.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import social.onlyboosts.app.data.Pins

class SongListKindTest {
    @Test fun aSongListIsItsOwnKindNeverAPlaylist() {
        assertEquals(PlaylistQueue.SONGS, PlaylistQueue.kindOf(PlaylistQueue.SONGS))
        // A boost names a list only when it is a playlist; a search's songs must never be taken for one.
        assertEquals(false, PlaylistQueue.kindOf(PlaylistQueue.SONGS) == Pins.PLAYLIST)
    }

    @Test fun aSongFromASongListSaysNothingUnderIt() = assertNull(PickReason.line(PickReason.LIST, rank = 3, rankRange = "1y"))
}
