package social.onlyboosts.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import social.onlyboosts.app.data.Pins
import social.onlyboosts.app.radio.PlaylistQueue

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
        // The member's favorites played as a list are no playlist either, and the word standing for their guid is no feed's.
        assertNull(boostTargetOf(np(PlaylistQueue.FAVORITES_GUID, PlaylistQueue.FAVORITES))!!.playlistGuid)
        assertNull(boostTargetOf(np("", Pins.PLAYLIST))!!.playlistGuid)
        assertNull(boostTargetOf(np("pl", null))!!.playlistGuid)
        // Recently Played and search hand over a song with no playlist on it.
        assertNull(boostTargetOf(np("pl", Pins.PLAYLIST).toPlayed().toNowPlaying())!!.playlistGuid)
    }

    @Test fun anIdThatIsNotASongOpensNothing() {
        assertNull(boostTargetOf(np().copy(id = "album")))
    }

    @Test fun aSongBoostedFromItsRowOnAPlaylistsScreenCarriesThePlaylist() {
        val song = social.onlyboosts.app.data.Song(
            itemGuid = "item", albumGuid = "album", title = "Song", artist = "Band", album = "Album", artUrl = null,
            audioUrl = "https://example.invalid/a.mp3", feedUrl = "https://example.invalid/feed.xml",
        )
        val t = boostTargetOf(song.toNowPlayingFrom("pl", "A Playlist", 7))!!
        assertEquals("pl", t.playlistGuid)
        // The song and its feed are the song's own: the payment reads its splits through that feed, as from anywhere.
        assertEquals("album", t.albumGuid)
        assertEquals("item", t.itemGuid)
        assertEquals("https://example.invalid/feed.xml", t.feedUrl)
        // The same song found in search carries none.
        assertNull(boostTargetOf(song.toNowPlaying())!!.playlistGuid)
    }
}
