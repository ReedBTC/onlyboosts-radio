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

    @Test fun `the song playing heads the list, so the list shows which way it runs`() {
        var list = emptyList<Played>()
        for (n in 1..11) list = PlayHistory.add(list, song(n))
        val now = song(11)
        val rows = listOf(now) + PlayHistory.past(list, now.id)
        assertEquals((11 downTo 1).map { "Song $it" }, rows.map { it.title })
        // A song still starting is not in the history yet; it heads the list all the same, and nothing repeats.
        val starting = song(12)
        val rows2 = listOf(starting) + PlayHistory.past(list, starting.id)
        assertEquals(listOf("Song 12", "Song 11", "Song 10"), rows2.take(3).map { it.title })
        assertEquals(PlayHistory.SHOWN + 1, rows2.size)
    }

    @Test fun `what is saved reads back, and anything unreadable is an empty history`() {
        val list = (1..3).fold(emptyList<Played>()) { l, n -> PlayHistory.add(l, song(n).copy(sats = 21L * n, rank = n)) }
        assertEquals(list, PlayHistory.decode(Json.encodeToString(list)))
        assertEquals(emptyList<Played>(), PlayHistory.decode("{not json"))
        assertEquals(emptyList<Played>(), PlayHistory.decode(null))
    }

    @Test fun `a tap goes back to the nearest play behind the one playing, never ahead`() {
        // A favorite plays twice in this playlist: once behind the song playing (index 1) and once still to come (5).
        val ids = listOf("a", "fav", "b", "c", "now", "fav", "d")
        assertEquals(1, PlayHistory.indexBehind(ids, 4, "fav"))
        assertEquals(3, PlayHistory.indexBehind(ids, 4, "c"))
        assertEquals(null, PlayHistory.indexBehind(ids, 4, "d"))
        assertEquals(null, PlayHistory.indexBehind(ids, 4, "now"))
        assertEquals(null, PlayHistory.indexBehind(ids, 0, "a"))
        assertEquals(null, PlayHistory.indexBehind(emptyList(), 3, "a"))
    }

    @Test fun `after a restart a tap replays that song and the ones after it, oldest first`() {
        var list = emptyList<Played>()
        for (n in 1..5) list = PlayHistory.add(list, song(n))   // newest first: 5, 4, 3, 2, 1
        assertEquals(listOf(3, 4, 5).map { song(it) }, PlayHistory.replayFrom(list, song(3).id))
        assertEquals(listOf(song(5)), PlayHistory.replayFrom(list, song(5).id))
        assertEquals(null, PlayHistory.replayFrom(list, "album\nnever"))
    }

    @Test fun `songs recorded before the audio address was kept still read`() {
        val old = """[{"id":"album\nitem1","title":"Song 1","artist":"Artist","album":"Album"}]"""
        assertEquals(listOf(song(1)), PlayHistory.decode(old))
        assertEquals(null, PlayHistory.decode(old).single().audioUrl)
    }
}
