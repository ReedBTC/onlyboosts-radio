package social.onlyboosts.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import social.onlyboosts.app.data.Pins

/** Which boosts carry a playlist: only a song playing from one (Reed, 2026-12-20; docs/money-paths.md on the site). */
class BoostTargetTest {
    private fun np(guid: String? = null, kind: String? = null) =
        NowPlaying("album\nitem", "Song", "Band", "Album", null, 0, 0, 0, null, "https://example.invalid/feed.xml", playlistGuid = guid, playlistKind = kind)

    @Test fun aSongPlayingFromAPlaylistCarriesIt() {
        val t = boostTargetOf(np("pl", Pins.PLAYLIST))!!
        assertEquals("pl", t.playlistGuid)
        // The song is still the song: its own album and item, never the playlist's guid.
        assertEquals("album", t.albumGuid)
        assertEquals("item", t.itemGuid)
    }

    @Test fun aSongFromAnywhereElseCarriesNone() {
        assertNull(boostTargetOf(np())!!.playlistGuid)
        // A favorited album played from a Home pin is not a playlist.
        assertNull(boostTargetOf(np("album", Pins.ALBUM))!!.playlistGuid)
        assertNull(boostTargetOf(np("", Pins.PLAYLIST))!!.playlistGuid)
        assertNull(boostTargetOf(np("pl", null))!!.playlistGuid)
        // Recently Played and search hand over a song with no playlist on it.
        assertNull(boostTargetOf(np("pl", Pins.PLAYLIST).toPlayed().toNowPlaying())!!.playlistGuid)
    }

    @Test fun anIdThatIsNotASongOpensNothing() {
        assertNull(boostTargetOf(np().copy(id = "album")))
    }
}
