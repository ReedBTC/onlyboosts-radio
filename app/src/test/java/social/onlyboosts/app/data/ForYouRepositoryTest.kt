package social.onlyboosts.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import social.onlyboosts.app.radio.PickReason

class ForYouRepositoryTest {
    private fun body(pubkey: String?, seeds: ForYouRepository.Seeds, exclude: ForYouRepository.Exclude) =
        Json.parseToJsonElement(ForYouRepository.requestBody(pubkey, seeds, exclude)).jsonObject

    @Test
    fun songsGoAsPairsAndAlbumsFavoritedWholeAsBareGuids() {
        val b = body("ab".repeat(32), ForYouRepository.Seeds(listOf("album-1"), listOf("album-2" to "song-1")), ForYouRepository.Exclude(emptyList(), emptyList(), emptyList()))
        val favs = b["favorites"]!!.jsonArray
        assertEquals(2, favs.size)
        assertEquals("album-2", favs[0].jsonObject["feed"]!!.jsonPrimitive.content)
        assertEquals("song-1", favs[0].jsonObject["item"]!!.jsonPrimitive.content)
        assertEquals("album-1", (favs[1] as JsonPrimitive).content)
        assertEquals(100, b["songs_limit"]!!.jsonPrimitive.content.toInt())
        assertEquals("ab".repeat(32), b["pubkey"]!!.jsonPrimitive.content)
        // No list, no `exclude`: the site runs the request it ran before.
        assertFalse(b.containsKey("exclude"))
    }

    @Test
    fun fiveHundredFavoritesInAllSongsFirst() {
        val songs = (1..450).map { "a$it" to "s$it" }
        val albums = (1..100).map { "b$it" }
        val favs = body(null, ForYouRepository.Seeds(albums, songs), ForYouRepository.Exclude(emptyList(), emptyList(), emptyList()))["favorites"]!!.jsonArray
        assertEquals(500, favs.size)
        assertEquals(450, favs.count { it is JsonObject })
        assertEquals(50, favs.count { it is JsonPrimitive })
    }

    @Test
    fun dontRecommendKeysBecomeTheApisExclude() {
        val ex = ForYouRepository.excludeOf(
            setOf(
                "podcast:guid:album-x",
                "podcast:publisher:guid:artist-y",
                "podcast:item:guid:song-z @ album-w",
                "something:else",
            ),
        )
        assertEquals(listOf("album-x"), ex.feeds)
        assertEquals(listOf("artist-y"), ex.publishers)
        assertEquals(listOf("album-w" to "song-z"), ex.items)

        val sent = body(null, ForYouRepository.Seeds(listOf("a"), emptyList()), ex)["exclude"]!!.jsonObject
        assertEquals("album-x", sent["feeds"]!!.jsonArray.single().jsonPrimitive.content)
        assertEquals("artist-y", sent["publishers"]!!.jsonArray.single().jsonPrimitive.content)
        val item = sent["items"]!!.jsonArray.single().jsonObject
        assertEquals("album-w", item["feed"]!!.jsonPrimitive.content)
        assertEquals("song-z", item["item"]!!.jsonPrimitive.content)
    }

    @Test
    fun songRowsBecomeSongsWithTheirReason() {
        val answer = """
            {"seeds":2,"music":[],"podcasts":[],"because":[],"songs":[
              {"guid":"i1","title":" Song One ","img":"https://x/1.jpg","url":"https://x/1.mp3",
               "show":{"guid":"f1","title":"Album","img":"https://x/a.jpg","art2":null,"feed":"https://x/feed.xml","medium":"music","author":"Artist","publisher":null},
               "sats":21,"boosts":2,"boosters":1,"because":{"kind":"favorite","feed":"f9","title":"Seed Album"}},
              {"guid":"i2","title":"Song Two","img":null,"url":"https://x/2.mp3",
               "show":{"guid":"f2","title":"Other","img":"https://x/b.jpg","feed":null,"medium":"music","author":"B"},
               "sats":0,"boosts":0,"boosters":0,"because":{"kind":"boost","feed":"f8","item":"i8","title":"Seed Song"}},
              {"guid":"i3","title":"Song Three","img":null,"url":"https://x/3.mp3",
               "show":{"guid":"f3","title":"Third","medium":"music","author":"C"},"because":null},
              {"guid":"i4","title":"A Podcast","url":"https://x/4.mp3","show":{"guid":"f4","medium":"podcast"},"because":null},
              {"guid":"i5","title":"No Audio","url":"ftp://x/5.mp3","show":{"guid":"f5","medium":"music"},"because":null},
              {"title":"No Guid","url":"https://x/6.mp3","show":{"guid":"f6","medium":"music"},"because":null}
            ]}
        """.trimIndent()
        val songs = ForYouRepository.parse(answer)!!
        assertEquals(listOf("i1", "i2", "i3"), songs.map { it.itemGuid })
        val one = songs[0]
        assertEquals("f1", one.albumGuid)
        assertEquals("Song One", one.title)
        assertEquals("Artist", one.artist)
        assertEquals("https://x/1.mp3", one.audioUrl)
        assertEquals("https://x/feed.xml", one.feedUrl)
        assertEquals(21L, one.sats)
        assertEquals(Song.Because("favorite", "Seed Album"), one.because)
        assertEquals("https://x/b.jpg", songs[1].artUrl)
        assertEquals(Song.Because(Song.Because.POPULAR, null), songs[2].because)

        assertEquals("Because you favorited “Seed Album”", PickReason.line(PickReason.FOR_YOU, null, null, songs[0].because))
        assertEquals("Because you boosted “Seed Song”", PickReason.line(PickReason.FOR_YOU, null, null, songs[1].because))
        assertEquals("One of the most boosted songs on OnlyBoosts", PickReason.line(PickReason.FOR_YOU, null, null, songs[2].because))
        // A list saved before reasons came, or a reason with no title: the general line.
        assertEquals("Recommended for you, from your favorites and boosts", PickReason.line(PickReason.FOR_YOU, null, null, null))
        assertEquals("Recommended for you, from your favorites and boosts", PickReason.line(PickReason.FOR_YOU, null, null, Song.Because("boost", null)))
    }

    @Test
    fun anAnswerWithoutSongsKeepsTheOldList() {
        // A site without the change answers with albums only: null, so the caller keeps what it saved.
        assertNull(ForYouRepository.parse("""{"seeds":1,"music":[{"guid":"f1"}],"podcasts":[],"because":[]}"""))
        assertNull(ForYouRepository.parse("""{"error":"pubkey or favorites required"}"""))
        assertNull(ForYouRepository.parse("not json"))
        // An empty list is an answer: a member with no music seed gets no For You songs.
        assertEquals(emptyList<Song>(), ForYouRepository.parse("""{"songs":[]}"""))
        assertEquals(0, (Json.parseToJsonElement("""{"songs":[]}""").jsonObject["songs"] as JsonArray).size)
    }

    @Test
    fun albumsComeFiftyAtATimeWithSinglesLeftOutByTheSite() {
        val b = body("ab".repeat(32), ForYouRepository.Seeds(listOf("album-1"), emptyList()), ForYouRepository.Exclude(emptyList(), emptyList(), emptyList()))
        assertEquals(50, b["limit"]!!.jsonPrimitive.content.toInt())
        assertEquals("the literal false is the opt-in", "false", b["album_singles"]!!.toString())
    }

    @Test
    fun albumsForYouKeepOnlyRowsTheSiteSaysAreNotSingles() {
        val answer = """{"songs":[],"music":[
            {"guid":"a1","title":"First","img":"https://x/1.png","author":"Artist One","medium":"music","feed":"https://x/1.xml","single":false},
            {"guid":"a2","title":"A Single","medium":"music","single":true},
            {"guid":"a3","title":"Unmarked","medium":"music"},
            {"guid":"a4","title":"A Podcast","medium":"podcast","single":false},
            {"guid":"a1","title":"First again","medium":"music","single":false},
            {"guid":"a5","title":"Second","art2":"https://x/5b.png","img":"https://x/5.png","author":"Two","medium":"music","single":false}
        ]}"""
        val albums = ForYouRepository.parseAlbums(answer)
        assertEquals(listOf("a1", "a5"), albums.map { it.guid })
        assertEquals("https://x/1.xml", albums[0].feedUrl)
        assertEquals("second-chance art first, as elsewhere", "https://x/5b.png", albums[1].artUrl)
        assertNull(albums[1].feedUrl)
    }

    @Test
    fun noMusicListMeansNoAlbums() {
        assertEquals(emptyList<DiscoverAlbum>(), ForYouRepository.parseAlbums("""{"songs":[]}"""))
    }
}
