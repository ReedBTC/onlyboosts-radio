package social.onlyboosts.app.dontrecommend

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import social.onlyboosts.app.favorites.FavoritesWriter
import social.onlyboosts.app.favorites.FavoritesWriter.Status
import social.onlyboosts.app.favorites.FavoritesWriterTest.Key
import social.onlyboosts.app.favorites.FavoritesWriterTest.MemStore
import social.onlyboosts.app.favorites.Merge
import social.onlyboosts.app.nostr.NostrEvent
import social.onlyboosts.app.nostr.RelayReader
import java.util.Base64

class PrivateListWriterTest {
    private val me = Key("ob-list-test-member")
    private val d = PrivateListWriter.DONT_RECOMMEND
    private fun enc(t: String) = "T:" + Base64.getEncoder().encodeToString(t.toByteArray())
    private fun dec(c: String) = if (c.startsWith("T:")) String(Base64.getDecoder().decode(c.substring(2))) else null

    private inner class Signer(val onSign: (FavoritesWriter.Template) -> NostrEvent? = { me.sign(it) }) : FavoritesWriter.Signer {
        override val canDecrypt = true
        override suspend fun decrypt(ciphertext: String, prompt: Boolean) = dec(ciphertext)
        override suspend fun encrypt(plaintext: String) = enc(plaintext)
        override suspend fun sign(template: FavoritesWriter.Template) = onSign(template)
    }

    private var held: NostrEvent? = null
    private var trusted = true
    private val published = mutableListOf<NostrEvent>()
    private val store = MemStore()

    private fun answer() = RelayReader.Result(trusted, held, 2, if (trusted) 2 else 0, emptyList(), listOfNotNull(held))

    private fun writer(signer: FavoritesWriter.Signer = Signer()) = PrivateListWriter(
        FavoritesWriter.Deps(
            pubkey = me.pk, store = store, signer = signer,
            read = { _, _ -> error("the favorites reader must never be used for a private list") },
            writeRelays = { emptyList() },
            publish = { ev, relays ->
                published += ev; held = ev
                FavoritesWriter.PublishResult(true, relays.map { FavoritesWriter.RelayOutcome(it, FavoritesWriter.RelayStatus.OK) })
            },
            nowMs = { 10_000_000L },
        ),
        d,
        read = { _, _ -> answer() },
    )

    private fun listEvent(tags: List<List<String>>, at: Long) =
        me.sign(PrivateListWriter.KIND, listOf(listOf("d", d), listOf("alt", PrivateListWriter.ALT)), enc(Merge.encodePlaintext(tags)), at)

    private val song = PrivateList.songTag("F1", "I1")
    private fun songs(n: Int) = (1..n).map { PrivateList.songTag("F$it", "I$it") }

    @Test fun anUntrustedReadWritesNothing() = runBlocking {
        trusted = false
        assertEquals(Status.DEGRADED, writer().sync(listOf(PrivateList.Change(true, song))).status)
        assertTrue(published.isEmpty())
    }

    @Test fun aListThisSignerCannotOpenIsNeverWrittenOver() = runBlocking {
        held = me.sign(PrivateListWriter.KIND, listOf(listOf("d", d)), "not-ours", 100)
        assertEquals(Status.PRIVATE_UNREAD, writer().sync(listOf(PrivateList.Change(true, song))).status)
        assertTrue(published.isEmpty())
    }

    @Test fun anAddPublishesOnlyDAndAltWithEverythingEncrypted() = runBlocking {
        held = listEvent(listOf(PrivateList.albumTag("F9")), 100)
        val r = writer().sync(listOf(PrivateList.Change(true, song)))
        assertEquals(Status.PUBLISHED, r.status)
        val ev = published.single()
        assertEquals(listOf(listOf("d", d), listOf("alt", PrivateListWriter.ALT)), ev.tags)
        assertEquals(2, PrivateList.parse(Merge.decodePlaintext(dec(ev.content)!!)!!).entries.size)
        assertTrue(ev.createdAt > 100)
    }

    @Test fun aListThatLostMostOfItselfIsNotWrittenOverUntilKept() = runBlocking {
        held = listEvent(songs(10), 100)
        writer().read()
        held = listEvent(songs(2), 200)
        val r = writer().sync(listOf(PrivateList.Change(true, PrivateList.albumTag("X"))))
        assertEquals(Status.SHRUNK, r.status)
        assertTrue(published.isEmpty())
        val kept = writer().sync(listOf(PrivateList.Change(true, PrivateList.albumTag("X"))), FavoritesWriter.Keep("shrunk", r.eventId!!))
        assertEquals(Status.PUBLISHED, kept.status)
    }

    @Test fun theCopyIsAFloorAgainstAStaleRelay() = runBlocking {
        held = listEvent(songs(5), 100)
        writer().sync(listOf(PrivateList.Change(true, song.let { PrivateList.albumTag("Z") })))
        held = listEvent(songs(5), 100) // a relay still serving the older list
        val r = writer().sync(listOf(PrivateList.Change(true, PrivateList.albumTag("Y"))))
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(7, r.entries!!.entries.size)
    }

    @Test fun aSignerThatSignsSomethingElseIsRefused() = runBlocking {
        val r = writer(Signer { t -> me.sign(t.copy(content = t.content + "x")) }).sync(listOf(PrivateList.Change(true, song)))
        assertEquals(Status.SIGN_FAILED, r.status)
        assertTrue(published.isEmpty())
    }

    @Test fun aReadThatReturnsTheFavoritesListInsteadIsNotTakenAsEmpty() = runBlocking {
        held = me.sign(Merge.KIND, listOf(listOf("i", "podcast:guid:F1")), "", 100)
        assertEquals(Status.DEGRADED, writer().sync(listOf(PrivateList.Change(true, song))).status)
        assertTrue(published.isEmpty())
    }

    @Test fun anotherAppsListUnderTheSameKindIsNotTakenAsEmpty() = runBlocking {
        held = me.sign(PrivateListWriter.KIND, listOf(listOf("d", "some-other-app")), "x", 100)
        assertEquals(Status.DEGRADED, writer().sync(listOf(PrivateList.Change(true, song))).status)
        assertTrue(published.isEmpty())
    }

    @Test fun theRadioMatchesTheKeysTheListStores() {
        val s = social.onlyboosts.app.data.Song(itemGuid = "I1", albumGuid = "F1", title = "", artist = "", album = "", artUrl = null, audioUrl = "")
        assertTrue(ListsCache(setOf(PrivateList.keyOf(PrivateList.songTag("F1", "I1"))!!), emptyMap()).excludes(s))
        assertTrue(ListsCache(setOf(PrivateList.keyOf(PrivateList.songTag("F1", "I1"))!!), emptyMap()).excludesSong(s))
        assertTrue(ListsCache(setOf(PrivateList.keyOf(PrivateList.albumTag("F1"))!!), emptyMap()).excludes(s))
        assertTrue(!ListsCache(setOf(PrivateList.keyOf(PrivateList.albumTag("F1"))!!), emptyMap()).excludesSong(s))
        assertTrue(ListsCache(emptySet(), mapOf(PrivateList.keyOf(PrivateList.albumTag("F1"))!! to null)).lessOften(s, 0))
    }
}
