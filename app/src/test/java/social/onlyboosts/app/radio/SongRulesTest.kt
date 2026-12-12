package social.onlyboosts.app.radio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongRulesTest {
    @Test fun liveStreamsAreNotSongs() {
        assertTrue(SongRules.isStream("https://x.cloudflarestream.com/abc/manifest/video.m3u8?protocol=llhlsbeta"))
        assertTrue(SongRules.isStream("https://x.example/live.MPD"))
        assertFalse(SongRules.isStream("https://x.example/song.mp3?m3u8=1"))
        assertFalse(SongRules.isStream("https://x.example/song.mp3"))
    }

    @Test fun twentyMinutesIsTheLine() {
        assertFalse(SongRules.isTooLong(20 * 60 * 1000L))
        assertTrue(SongRules.isTooLong(20 * 60 * 1000L + 1))
        assertFalse(SongRules.isTooLong(4 * 60 * 1000L))
    }
}
