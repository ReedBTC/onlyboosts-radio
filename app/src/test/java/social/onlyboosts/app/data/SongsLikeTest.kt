package social.onlyboosts.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SongsLikeTest {
    private fun song(n: Int, album: String = "album-$n") = Song(
        itemGuid = "item-$n", albumGuid = album, title = "Song $n", artist = "Artist", album = "Album",
        artUrl = null, audioUrl = "https://example.test/$n.mp3",
    )

    @Test
    fun theSiteSongsComeInItsOrderWithoutTheSeedOrWhatIsLeftOut() {
        val seed = song(1)
        val answer = listOf(song(2), seed, song(3), song(2), song(4))
        val picked = SongsLike.pick(seed, answer, fallback = listOf(song(9)), out = { it.itemGuid == "item-3" })
        assertEquals(listOf("item-2", "item-4"), picked.map { it.itemGuid })
    }

    @Test
    fun withNothingFromTheSiteTheChartStandsIn() {
        val seed = song(1)
        val picked = SongsLike.pick(seed, emptyList(), fallback = listOf(seed, song(8), song(9)), out = { false })
        assertEquals(listOf("item-8", "item-9"), picked.map { it.itemGuid })
    }

    @Test
    fun atMostOneHundred() {
        val picked = SongsLike.pick(song(0), (1..150).map { song(it) }, emptyList(), out = { false })
        assertEquals(SongsLike.MAX, picked.size)
    }

    @Test
    fun theRequestIsTheSongAloneWithNoPubkey() {
        val seed = song(1)
        val body = Json.parseToJsonElement(
            ForYouRepository.requestBody(
                null, ForYouRepository.Seeds(emptyList(), listOf(seed.albumGuid to seed.itemGuid)),
                ForYouRepository.Exclude(listOf("bad-album"), emptyList(), emptyList()), albumsLimit = 1,
            ),
        ).jsonObject
        assertFalse(body.containsKey("pubkey"))
        val favs = body["favorites"]!!.jsonArray
        assertEquals(1, favs.size)
        assertEquals("album-1", favs[0].jsonObject["feed"]!!.jsonPrimitive.content)
        assertEquals("item-1", favs[0].jsonObject["item"]!!.jsonPrimitive.content)
        assertEquals(1, body["limit"]!!.jsonPrimitive.content.toInt())
        assertEquals("bad-album", body["exclude"]!!.jsonObject["feeds"]!!.jsonArray[0].jsonPrimitive.content)
    }

    @Test
    fun theListIsNamedForTheSong() {
        assertEquals("Songs Like Song 1", SongsLike.title(song(1)))
    }
}
