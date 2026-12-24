package social.onlyboosts.app.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import social.onlyboosts.app.boost.HttpGet

class PlaylistRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val origin = "https://ob.example"
    private var clock = 1_000_000_000_000L

    /** Answers by address, counting every request; an address with no answer is a network fault. */
    private class Web : HttpGet {
        val answers = HashMap<String, Pair<Int, String?>>()
        val asked = ArrayList<String>()
        override suspend fun get(url: String, capBytes: Int, timeoutMs: Long): HttpGet.Response {
            asked += url
            val (status, body) = answers[url] ?: throw java.io.IOException("offline")
            return HttpGet.Response(status, body)
        }
        fun count(part: String) = asked.count { part in it }
    }

    private val web = Web()
    private fun repo() = PlaylistRepository(tmp.root, web, origin) { clock }

    private fun row(guid: String, songs: Int = 3, updated: Long = 10, changed: Long? = null, inPi: String = "true", nonMusic: Int? = null) =
        """{"guid":"$guid","title":"List $guid","author":"ChadF","credit":"Curated by ChadF","img":"https://img.example/$guid.png","songs":$songs,"updated":$updated,"changed":${changed ?: "null"},"in_pi":$inPi,${nonMusic?.let { "\"non_music\":$it," } ?: ""}"boostable":false,"rank":1}"""

    private fun directory(vararg rows: String, next: Int? = null) =
        """{"count":${rows.size},"total":${rows.size},"next_offset":${next ?: "null"},"pending":false,"playlists":[${rows.joinToString(",")}]}"""

    private fun song(position: Int, item: String = "item$position", album: String = "album$position", url: String? = "https://cdn.example/$position.mp3", medium: String? = "music") =
        """{"position":$position,"guid":"$item","title":"Song $position","img":null,"in_index":true,"sats":21,"boosts":2,"boosters":1,"section":"166th Edition","section_purpose":"episode","url":${url?.let { "\"$it\"" } ?: "null"},"duration":249,"show":{"guid":"$album","title":"Album $position","img":"https://img.example/a.png","art2":null,"feed":"https://feeds.example/$album.xml","medium":${medium?.let { "\"$it\"" } ?: "null"},"author":"Artist $position","single":true}}"""

    private fun page(vararg songs: String, next: Int? = null) = """{"playlist":{"guid":"x"},"songs":[${songs.joinToString(",")}],"next":${next ?: "null"}}"""

    private fun dirUrl(offset: Int = 0) = "$origin/api/v1/playlists?limit=100&offset=$offset"
    private fun songsUrl(guid: String, after: Int? = null) = "$origin/api/v1/playlists/$guid?limit=500" + (after?.let { "&after=$it" } ?: "")
    private val excludesUrl = "$origin/excludes.json"

    private fun serve(vararg rows: String) { web.answers[dirUrl()] = 200 to directory(*rows) }

    @Test fun `a song record carries the play fields the site added for the app`() {
        val (tracks, next) = repo().parseSongs(page(song(1), song(7, url = null), next = 7))!!
        assertEquals(7, next)
        val t = tracks[0]
        assertEquals("https://cdn.example/1.mp3", t.audioUrl)
        assertEquals(249, t.durationS)
        assertEquals("album1", t.albumGuid)
        assertEquals("https://feeds.example/album1.xml", t.feedUrl)
        assertEquals("166th Edition", t.section)
        assertEquals("Artist 1", t.artist)
        assertNull(tracks[1].audioUrl)
        assertNull(repo().parseSongs("<html>"))
    }

    @Test fun `the directory follows the pages, and false or null in_pi both mean no heart`() = runBlocking {
        web.answers[dirUrl()] = 200 to directory(row("a"), row("b", inPi = "false"), next = 100)
        web.answers[dirUrl(100)] = 200 to directory(row("c", inPi = "null"))
        val d = repo().directory()!!
        assertEquals(listOf("a", "b", "c"), d.playlists.map { it.guid })
        assertEquals(listOf(true, false, false), d.playlists.map { it.inPi })
        assertEquals("Curated by ChadF", d.playlists[0].credit)
    }

    @Test fun `the directory is asked for at most every six hours, and a stale copy beats nothing`() = runBlocking {
        serve(row("a"))
        repo().directory()
        repo().directory()
        assertEquals(1, web.count("/api/v1/playlists?"))
        clock += PlaylistRepository.DIRECTORY_MAX_AGE_MS + 1
        repo().directory()
        assertEquals(2, web.count("/api/v1/playlists?"))
        clock += PlaylistRepository.DIRECTORY_MAX_AGE_MS + 1
        web.answers.remove(dirUrl())
        assertEquals(listOf("a"), repo().directory()!!.playlists.map { it.guid })
        assertNull(PlaylistRepository(tmp.newFolder(), web, origin) { clock }.directory())
    }

    @Test fun `My Playlists are the ones whose maker is the member, matched by key`() = runBlocking {
        val me = "ab".repeat(32)
        val mine = social.onlyboosts.app.nostr.Bech32.npubFromHex(me)
        val other = social.onlyboosts.app.nostr.Bech32.npubFromHex("cd".repeat(32))
        serve(
            row("a").replace("\"rank\"", "\"owner_npub\":\"$mine\",\"rank\""),
            row("b").replace("\"rank\"", "\"owner_npub\":\"$other\",\"rank\""),
            row("c"),
            row("d").replace("\"rank\"", "\"owner_npub\":\" ${mine.uppercase()} \",\"rank\""),
        )
        val d = repo().directory()!!
        assertEquals(listOf("a", "d"), d.playlists.madeBy(me).map { it.guid })
        assertEquals(listOf("a", "d"), d.playlists.madeBy(me.uppercase()).map { it.guid })
        assertEquals(emptyList<String>(), d.playlists.madeBy(null).map { it.guid })
        assertNull(d.playlists.first { it.guid == "c" }.ownerNpub)
    }

    @Test fun `a directory saved before the makers were read is asked for again once`() = runBlocking {
        // The shape the phones saved before: no version, no makers.
        java.io.File(tmp.root, "directory.json").writeText(
            """{"fetchedAt":$clock,"playlists":[{"guid":"a","title":"List a","songs":3,"inPi":true}]}"""
        )
        serve(row("a").replace("\"rank\"", "\"owner_npub\":\"${social.onlyboosts.app.nostr.Bech32.npubFromHex("ab".repeat(32))}\",\"rank\""))
        assertEquals(listOf("a"), repo().directory()!!.playlists.madeBy("ab".repeat(32)).map { it.guid })
        repo().directory()
        assertEquals(1, web.count("/api/v1/playlists?"))
    }

    @Test fun `a playlist opens on its first page, and play reads the rest once`() = runBlocking {
        serve(row("a", songs = 4))
        web.answers[songsUrl("a")] = 200 to page(song(1), song(2), next = 2)
        web.answers[songsUrl("a", 2)] = 200 to page(song(5), next = 5)
        web.answers[songsUrl("a", 5)] = 200 to page(song(9))
        val first = repo().songs("a", all = false) as PlaylistRepository.Songs.Ok
        assertEquals(listOf(1, 2), first.tracks.map { it.position })
        assertFalse(first.complete)
        val all = repo().songs("a", all = true) as PlaylistRepository.Songs.Ok
        assertEquals(listOf(1, 2, 5, 9), all.tracks.map { it.position })
        assertTrue(all.complete)
        // Whole now: nothing more is asked, for the screen or for play.
        repo().songs("a", all = true); repo().songs("a", all = false)
        assertEquals(3, web.count("/api/v1/playlists/a"))
    }

    @Test fun `a copy is whole only when the site says there is no next page`() = runBlocking {
        // Four songs promised, two excluded on the server: the count never matches, the null next is what ends it.
        serve(row("a", songs = 4))
        web.answers[songsUrl("a")] = 200 to page(song(1), song(2))
        val got = repo().songs("a", all = true) as PlaylistRepository.Songs.Ok
        assertTrue(got.complete)
        assertEquals(2, got.tracks.size)
    }

    @Test fun `a list that cannot be finished is not saved as whole`() = runBlocking {
        serve(row("a"))
        web.answers[songsUrl("a")] = 200 to page(song(1), next = 1)
        assertEquals(PlaylistRepository.Songs.Failed, repo().songs("a", all = true))
        val shown = repo().songs("a", all = false) as PlaylistRepository.Songs.Ok
        assertFalse(shown.complete)
        assertFalse(repo().cachedSongs("a")!!.complete)
    }

    @Test fun `a saved playlist is read again only when it changed`() = runBlocking {
        serve(row("a", songs = 1, updated = 10))
        web.answers[songsUrl("a")] = 200 to page(song(1))
        repo().songs("a", all = true)
        clock += PlaylistRepository.DIRECTORY_MAX_AGE_MS + 1
        repo().songs("a", all = true)
        assertEquals(1, web.count("/api/v1/playlists/a"))
        // The count moved.
        clock += PlaylistRepository.DIRECTORY_MAX_AGE_MS + 1
        serve(row("a", songs = 2, updated = 10))
        web.answers[songsUrl("a")] = 200 to page(song(1), song(2))
        assertEquals(2, (repo().songs("a", all = true) as PlaylistRepository.Songs.Ok).tracks.size)
        assertEquals(2, web.count("/api/v1/playlists/a"))
        // The curator's date moved.
        clock += PlaylistRepository.DIRECTORY_MAX_AGE_MS + 1
        serve(row("a", songs = 2, updated = 11))
        repo().songs("a", all = true)
        assertEquals(3, web.count("/api/v1/playlists/a"))
        // Nothing moved for a week: the safety read.
        clock += PlaylistRepository.SAFETY_REFETCH_MS + 1
        repo().songs("a", all = true)
        assertEquals(4, web.count("/api/v1/playlists/a"))
    }

    @Test fun `with the site's changed stamp, only that decides`() {
        val saved = PlaylistRepository.Stamp(updated = 10, songs = 5, changed = 100, fetchedAt = 0)
        val week = PlaylistRepository.SAFETY_REFETCH_MS
        assertTrue(PlaylistRepository.isFresh(saved, Playlist("a", "A", songs = 9, updated = 99, changed = 100), now = week * 10))
        assertFalse(PlaylistRepository.isFresh(saved, Playlist("a", "A", songs = 5, updated = 10, changed = 101), now = 1))
        // The stamp arriving for the first time reads once more.
        assertFalse(PlaylistRepository.isFresh(saved.copy(changed = null), Playlist("a", "A", songs = 5, updated = 10, changed = 100), now = 1))
        // No directory to check against: the copy stands.
        assertTrue(PlaylistRepository.isFresh(saved, null, now = week * 10))
    }

    @Test fun `a changed playlist that cannot be read again keeps the copy it had`() = runBlocking {
        serve(row("a", songs = 2))
        web.answers[songsUrl("a")] = 200 to page(song(1), song(2))
        repo().songs("a", all = true)
        clock += PlaylistRepository.DIRECTORY_MAX_AGE_MS + 1
        serve(row("a", songs = 3))
        web.answers[songsUrl("a")] = 200 to page(song(1), song(2), next = 2)
        // The second page fails: the old, whole copy stands.
        val got = repo().songs("a", all = true) as PlaylistRepository.Songs.Ok
        assertTrue(got.complete)
        assertEquals(listOf(1, 2), got.tracks.map { it.position })
        web.answers.remove(songsUrl("a"))
        assertTrue((repo().songs("a", all = false) as PlaylistRepository.Songs.Ok).complete)
    }

    @Test fun `a playlist the directory no longer lists is gone, and so is one the site answers 404 for`() = runBlocking {
        serve(row("a"), row("b"))
        web.answers[songsUrl("b")] = 404 to """{"error":"playlist not found"}"""
        assertEquals(PlaylistRepository.Songs.Gone, repo().songs("zzz", all = false))
        assertEquals(PlaylistRepository.Songs.Gone, repo().songs("b", all = true))
    }

    @Test fun `with no directory and no connection, a saved playlist still plays`() = runBlocking {
        serve(row("a", songs = 1))
        web.answers[songsUrl("a")] = 200 to page(song(1))
        repo().songs("a", all = true)
        web.answers.clear()
        java.io.File(tmp.root, "directory.json").delete()
        val got = repo().songs("a", all = true) as PlaylistRepository.Songs.Ok
        assertTrue(got.complete)
    }

    @Test fun `a new exclusion hides a song, an album and a playlist already saved on the phone`() = runBlocking {
        serve(row("a", songs = 3), row("gone-list"))
        web.answers[excludesUrl] = 200 to """{"_readme":["notes"],"shows":[],"episodes":[],"boosters":[{"pubkey":"x"}],"boosts":[{"id":"y"}]}"""
        web.answers[songsUrl("a")] = 200 to page(song(1), song(2), song(3))
        assertEquals(3, (repo().songs("a", all = true) as PlaylistRepository.Songs.Ok).tracks.size)
        assertEquals(2, repo().directory()!!.playlists.size)

        web.answers[excludesUrl] = 200 to """{"shows":[{"guid":"album2","reason":"r","added":"d","source":"s"},{"guid":"gone-list"}],"episodes":[{"guid":"item3"}]}"""
        clock += PlaylistRepository.DIRECTORY_MAX_AGE_MS + 1
        // The playlist itself did not change, so its songs are not read again; the saved copy is filtered.
        val got = repo().songs("a", all = true) as PlaylistRepository.Songs.Ok
        assertEquals(listOf(1), got.tracks.map { it.position })
        assertEquals(1, web.count("/api/v1/playlists/a"))
        assertEquals(listOf("a"), repo().directory()!!.playlists.map { it.guid })
        assertEquals(PlaylistRepository.Songs.Gone, repo().songs("gone-list", all = false))
        assertEquals(listOf(1), repo().cachedSongs("a")!!.tracks.map { it.position })
    }

    // Music only (Reed, 2026-12-20: "we just don't surface podcasts in any way").

    @Test fun `an entry that is not music is never in the answer, from the site or from the phone's copy`() = runBlocking {
        serve(row("a", songs = 4, changed = 5))
        web.answers[songsUrl("a")] = 200 to page(song(1), song(2, medium = "podcast"), song(3, medium = null), song(4, medium = "video"))
        val got = repo().songs("a", all = true) as PlaylistRepository.Songs.Ok
        // Positions are the curator's and are not renumbered; the unidentified entry stays.
        assertEquals(listOf(1, 3), got.tracks.map { it.position })
        assertTrue(got.complete)
        assertEquals(listOf(1, 3), repo().cachedSongs("a")!!.tracks.map { it.position })
        // The playlist has music, so it is still listed.
        assertEquals(listOf("a"), repo().directory()!!.playlists.map { it.guid })
        assertTrue(repo().directory()!!.noMusic.isEmpty())
    }

    @Test fun `a playlist found to hold no music leaves the directory, and comes back to be read again when it changes`() = runBlocking {
        serve(row("pods", songs = 2, changed = 5), row("b", changed = 1))
        web.answers[songsUrl("pods")] = 200 to page(song(1, medium = "podcast"), song(2, medium = "podcast"))
        assertEquals(listOf("pods", "b"), repo().directory()!!.playlists.map { it.guid })
        val got = repo().songs("pods", all = false) as PlaylistRepository.Songs.Ok
        assertTrue(got.tracks.isEmpty())
        // Read to its end with nothing but podcasts: not shown again, and named for the screens to leave out too.
        val after = repo().directory()!!
        assertEquals(listOf("b"), after.playlists.map { it.guid })
        assertEquals(setOf("pods"), after.noMusic)
        assertEquals(setOf("pods"), repo().cachedDirectory()!!.noMusic)
        assertTrue(repo().songs("pods", all = true) is PlaylistRepository.Songs.Gone)
        // The curator adds a song: the directory's stamp moves, the playlist is listed, and it is read again.
        clock += PlaylistRepository.DIRECTORY_MAX_AGE_MS + 1
        serve(row("pods", songs = 3, changed = 6), row("b", changed = 1))
        web.answers[songsUrl("pods")] = 200 to page(song(1, medium = "podcast"), song(2, medium = "podcast"), song(3))
        assertEquals(listOf("pods", "b"), repo().directory()!!.playlists.map { it.guid })
        assertEquals(listOf(3), (repo().songs("pods", all = true) as PlaylistRepository.Songs.Ok).tracks.map { it.position })
        assertTrue(repo().directory()!!.noMusic.isEmpty())
    }

    @Test fun `the site's count of what is not music sets the size shown, and hides a playlist with nothing else in it`() = runBlocking {
        serve(row("a", songs = 911, nonMusic = 15), row("pods", songs = 4, nonMusic = 4), row("old", songs = 7), row("zero", songs = 0, nonMusic = 0))
        val d = repo().directory()!!
        // Hidden before it is ever opened, with no request for its songs.
        assertEquals(listOf("a", "old", "zero"), d.playlists.map { it.guid })
        assertEquals(setOf("pods"), d.noMusic)
        assertEquals(0, web.count("/api/v1/playlists/"))
        assertEquals(896, d.playlists[0].musicSongs)
        // Until the site sends the count, the feed's own size stands.
        assertEquals(7, d.playlists[1].musicSongs)
        assertNull(d.playlists[1].nonMusic)
        assertTrue(repo().songs("pods", all = true) is PlaylistRepository.Songs.Gone)
    }

    @Test fun `a playlist is not written off before its last page is read, nor for being empty`() = runBlocking {
        serve(row("long", songs = 3, changed = 5), row("empty", songs = 0, changed = 5))
        web.answers[songsUrl("long")] = 200 to page(song(1, medium = "podcast"), song(2, medium = "podcast"), next = 2)
        web.answers[songsUrl("long", 2)] = 200 to page(song(3))
        web.answers[songsUrl("empty")] = 200 to page()
        val first = repo().songs("long", all = false) as PlaylistRepository.Songs.Ok
        assertTrue(first.tracks.isEmpty())
        assertFalse(first.complete)
        repo().songs("empty", all = true)
        assertEquals(listOf("long", "empty"), repo().directory()!!.playlists.map { it.guid })
        assertEquals(listOf(3), (repo().songs("long", all = true) as PlaylistRepository.Songs.Ok).tracks.map { it.position })
    }

    @Test fun `an exclusion list that cannot be read leaves the last one in force`() = runBlocking {
        serve(row("a"))
        web.answers[excludesUrl] = 200 to """{"shows":[{"guid":"album1"}],"episodes":[]}"""
        repo().directory()
        clock += PlaylistRepository.DIRECTORY_MAX_AGE_MS + 1
        web.answers[excludesUrl] = 200 to "<html>not json"
        repo().directory()
        assertEquals(setOf("album1"), repo().excludes().shows)
        clock += PlaylistRepository.DIRECTORY_MAX_AGE_MS + 1
        web.answers.remove(excludesUrl)
        repo().directory()
        assertEquals(setOf("album1"), repo().excludes().shows)
    }

    @Test fun `a guid is sent as one path segment`() = runBlocking {
        serve(row("a b/c"))
        web.answers["$origin/api/v1/playlists/a%20b%2Fc?limit=500"] = 200 to page(song(1))
        assertTrue(repo().songs("a b/c", all = true) is PlaylistRepository.Songs.Ok)
    }
}
