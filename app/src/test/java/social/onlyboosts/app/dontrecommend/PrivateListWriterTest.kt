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
    private fun enc(text: String): String {
        val t = text.toByteArray(Charsets.UTF_8)
        val body = ByteArray(maxOf(32, t.size)).also { t.copyInto(it) }
        return Base64.getEncoder().encodeToString(byteArrayOf(2) + ByteArray(32) + byteArrayOf((t.size shr 8).toByte(), t.size.toByte()) + body + ByteArray(32))
    }
    private fun dec(c: String): String? {
        val b = try { Base64.getDecoder().decode(c) } catch (e: IllegalArgumentException) { return null }
        if (b.size < 99 || b[0] != 2.toByte()) return null
        return String(b, 35, ((b[33].toInt() and 0xff) shl 8) or (b[34].toInt() and 0xff), Charsets.UTF_8)
    }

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
        assertTrue(ListsCache(setOf(PrivateList.keyOf(PrivateList.songTag("F1", "I1"))!!)).excludes(s))
        assertTrue(ListsCache(setOf(PrivateList.keyOf(PrivateList.songTag("F1", "I1"))!!)).excludesSong(s))
        assertTrue(ListsCache(setOf(PrivateList.keyOf(PrivateList.albumTag("F1"))!!)).excludes(s))
        assertTrue(!ListsCache(setOf(PrivateList.keyOf(PrivateList.albumTag("F1"))!!)).excludesSong(s))
    }

    @Test fun aListsFileSavedBeforePlayLessOftenWentStillGivesTheRadioDontRecommend() {
        // Written by an older app, with Play Less Often's part beside Don't Recommend's: the radio must still read it,
        // or it would quietly stop leaving Don't Recommend songs out.
        val old = """{"dont":["k1","k2"],"less":{"k3":null,"k4":1766000000}}"""
        assertEquals(setOf("k1", "k2"), ListsCache.parse(old).dontRecommend)
        assertEquals(setOf("k5"), ListsCache.parse("""{"dont":["k5"]}""").dontRecommend)
        assertEquals(ListsCache.EMPTY, ListsCache.parse("not json"))
    }

    @Test fun thePhonesCopyShowsTheWholeListToItsOwnMemberOnly() {
        // Saved after a good read: the list comes back whole for that member, and the radio's keys with it.
        val list = PrivateList.parse(listOf(song, PrivateList.albumTag("F2")))
        val saved = ListsCache.parse(ListsCache.encode(ListsCache.EMPTY, list, "pk-a"))
        assertEquals(list.entries, saved.listFor("pk-a")?.entries)
        assertEquals(list.keys, saved.dontRecommend)
        // Another member on this phone never sees it; nor does anyone from a file saved before the copy kept its entries.
        assertEquals(null, saved.listFor("pk-b"))
        assertEquals(null, ListsCache.parse("""{"dont":["k5"]}""").listFor("pk-a"))
        // A failed read keeps what was saved.
        assertEquals(list.entries, ListsCache.parse(ListsCache.encode(saved, null, "pk-a")).listFor("pk-a")?.entries)
    }

    @Test fun aBackgroundReadNeverPutsTheSignerOnScreenAndAPressedOneMay() = runBlocking {
        held = listEvent(listOf(song), 100)
        val asked = mutableListOf<Boolean>()
        val signer = object : FavoritesWriter.Signer {
            override val canDecrypt = true
            override suspend fun decrypt(ciphertext: String, prompt: Boolean): String? { asked += prompt; return dec(ciphertext) }
            override suspend fun encrypt(plaintext: String) = enc(plaintext)
            override suspend fun sign(template: FavoritesWriter.Template) = me.sign(template)
        }
        assertEquals(Status.UNCHANGED, writer(signer).read().status)
        assertEquals(Status.UNCHANGED, writer(signer).read(prompt = true).status)
        assertEquals(listOf(false, true), asked)
        assertTrue(published.isEmpty())
    }

    @Test fun anErrorMessageInPlaceOfCiphertextIsNeverPublished() = runBlocking {
        held = listEvent(listOf(PrivateList.albumTag("F9")), 100)
        val bad = object : FavoritesWriter.Signer {
            override val canDecrypt = true
            override suspend fun decrypt(ciphertext: String, prompt: Boolean) = dec(ciphertext)
            override suspend fun encrypt(plaintext: String) = "Could not decrypt the message"
            override suspend fun sign(template: FavoritesWriter.Template) = me.sign(template)
        }
        assertEquals(Status.NO_NIP44, writer(bad).sync(listOf(PrivateList.Change(true, song))).status)
        assertTrue(published.isEmpty())
    }

    @Test fun aBackgroundReadNeverPrompts() = runBlocking {
        held = listEvent(listOf(PrivateList.albumTag("F9")), 100)
        val quiet = object : FavoritesWriter.Signer {
            override val canDecrypt = true
            override suspend fun decrypt(ciphertext: String, prompt: Boolean): String? { assertTrue("a background read prompted", !prompt); return null }
            override suspend fun encrypt(plaintext: String): String? = error("no")
            override suspend fun sign(template: FavoritesWriter.Template): NostrEvent? = error("no")
        }
        assertEquals(Status.PRIVATE_UNREAD, writer(quiet).read().status)
    }

    @Test fun aShrunkListCanBeKeptAndThenWritten() = runBlocking {
        held = listEvent(songs(5), 100)
        writer().read()
        held = listEvent(songs(1), 200)
        val r = writer().sync(listOf(PrivateList.Change(true, PrivateList.albumTag("X"))))
        assertEquals(Status.SHRUNK, r.status)
        assertEquals(Status.PUBLISHED, writer().sync(listOf(PrivateList.Change(true, PrivateList.albumTag("X"))), FavoritesWriter.Keep("shrunk", r.eventId!!, r.shrunkFrom)).status)
        assertEquals(Status.PUBLISHED, writer().sync(listOf(PrivateList.Change(true, PrivateList.albumTag("Y")))).status)
    }

    @Test fun entriesThatRanOutAreNotCountedAsLost() = runBlocking {
        val s = songs(5)
        held = listEvent(s + s.take(4).map { listOf("until", "10001") + it.drop(1) }, 100)
        writer().read() // seen at 10,000 s: five in force, four of them until 10,001 s
        held = listEvent(s.drop(4), 200) // another device dropped the four once they ran out
        val later = PrivateListWriter(
            FavoritesWriter.Deps(pubkey = me.pk, store = store, signer = Signer(), read = { _, _ -> error("unused") },
                writeRelays = { emptyList() },
                publish = { ev, relays -> published += ev; held = ev; FavoritesWriter.PublishResult(true, relays.map { FavoritesWriter.RelayOutcome(it, FavoritesWriter.RelayStatus.OK) }) },
                nowMs = { 20_000_000L }),
            d, read = { _, _ -> answer() },
        )
        assertEquals(Status.PUBLISHED, later.sync(listOf(PrivateList.Change(true, PrivateList.albumTag("B")))).status)
    }
}
