package social.onlyboosts.app.playback

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayHistoryTest {
    private fun song(n: Int) = Played(id = "album\nitem$n", title = "Song $n", artist = "Artist", album = "Album")

    @Test fun `newest first, a replay moves up instead of repeating, and eleven are kept`() {
        var list = emptyList<Played>()
        for (n in 1..15) list = PlayHistory.add(list, song(n))
        assertEquals((15 downTo 5).map { "Song $it" }, list.map { it.title })
        list = PlayHistory.add(list, song(9))
        assertEquals(listOf("Song 9", "Song 15", "Song 14"), list.take(3).map { it.title })
        assertEquals(1, list.count { it.title == "Song 9" })
        assertEquals(PlayHistory.KEPT, list.size)
    }

    @Test fun `the screen shows ten, never the song playing now`() {
        var list = emptyList<Played>()
        for (n in 1..11) list = PlayHistory.add(list, song(n))
        val shown = PlayHistory.past(list, currentId = song(11).id)
        assertEquals((10 downTo 1).map { "Song $it" }, shown.map { it.title })
        // Nothing playing: the ten newest.
        assertEquals((11 downTo 2).map { "Song $it" }, PlayHistory.past(list, null).map { it.title })
    }

    @Test fun `what is saved reads back, and anything unreadable is an empty history`() {
        val list = (1..3).fold(emptyList<Played>()) { l, n -> PlayHistory.add(l, song(n).copy(sats = 21L * n, rank = n)) }
        assertEquals(list, PlayHistory.decode(Json.encodeToString(list)))
        assertEquals(emptyList<Played>(), PlayHistory.decode("{not json"))
        assertEquals(emptyList<Played>(), PlayHistory.decode(null))
    }
}
