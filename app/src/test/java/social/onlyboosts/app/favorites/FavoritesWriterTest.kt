package social.onlyboosts.app.favorites

import fr.acinq.secp256k1.Secp256k1
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import social.onlyboosts.app.favorites.FavoritesWriter.Change
import social.onlyboosts.app.favorites.FavoritesWriter.Keep
import social.onlyboosts.app.favorites.FavoritesWriter.RelayOutcome
import social.onlyboosts.app.favorites.FavoritesWriter.RelayStatus
import social.onlyboosts.app.favorites.FavoritesWriter.Status
import social.onlyboosts.app.favorites.FavoritesWriter.Template
import social.onlyboosts.app.nostr.NostrEvent
import social.onlyboosts.app.nostr.RelayReader
import social.onlyboosts.app.nostr.hexToBytes
import social.onlyboosts.app.nostr.toHex
import java.security.MessageDigest
import java.util.Base64

/**
 * A port of the website's writer suite (onlyboosts-web `scripts/test-favorites-sync.mjs`) to the app's
 * [FavoritesWriter]: the shipped cycle driven against scripted relays, an in-memory store, a real key signing
 * real events, and a stand-in codec for the private half (NIP-44-shaped bytes holding the plaintext; TEST ONLY).
 * Each test names the site check it came from. Nothing here touches the network.
 *
 * A test that fails here is a place where the app's writer behaves differently from what the site asserts;
 * those stay failing on purpose, with a comment saying so.
 */
class FavoritesWriterTest {

    // -- A real member --------------------------------------------------------------------------------------------

    class Key(seed: String) {
        val sk: ByteArray = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray())
        val pk: String = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(sk)).copyOfRange(1, 33).toHex()

        fun sign(kind: Int, tags: List<List<String>>, content: String, createdAt: Long): NostrEvent {
            val id = NostrEvent("", pk, createdAt, kind, tags, content, "").computeId()
            val sig = Secp256k1.signSchnorr(id.hexToBytes(), sk, ByteArray(32)).toHex()
            return NostrEvent(id, pk, createdAt, kind, tags, content, sig)
        }

        fun sign(t: Template) = sign(t.kind, t.tags, t.content, t.createdAt)
    }

    private val member = Key("ob-writer-test-member")
    private val pk = member.pk

    // -- The stand-in codec (TEST ONLY): reversible, not encryption --------------------------------------------------

    private fun encrypt(text: String): String {
        val t = text.toByteArray(Charsets.UTF_8)
        val body = ByteArray(maxOf(32, t.size)).also { t.copyInto(it) }
        val out = byteArrayOf(2) + ByteArray(32) + byteArrayOf((t.size shr 8).toByte(), t.size.toByte()) + body + ByteArray(32)
        return Base64.getEncoder().encodeToString(out)
    }
    private fun decrypt(ct: String): String {
        val b = try { Base64.getDecoder().decode(ct) } catch (e: IllegalArgumentException) { throw IllegalArgumentException("not ours") }
        if (b.size < 99 || b[0] != 2.toByte()) throw IllegalArgumentException("not ours")
        val n = ((b[33].toInt() and 0xff) shl 8) or (b[34].toInt() and 0xff)
        return String(b, 35, n, Charsets.UTF_8)
    }

    inner class FakeSigner(
        override val canDecrypt: Boolean = true,
        val key: Key = member,
        val onDecrypt: suspend (String) -> String? = { decrypt(it) },
        val onEncrypt: suspend (String) -> String? = { encrypt(it) },
        val onSign: suspend (Template) -> NostrEvent? = { key.sign(it) },
    ) : FavoritesWriter.Signer {
        var decrypts = 0
        var encrypts = 0
        var signs = 0
        override suspend fun decrypt(ciphertext: String, prompt: Boolean): String? { decrypts++; return onDecrypt(ciphertext) }
        override suspend fun encrypt(plaintext: String): String? { encrypts++; return onEncrypt(plaintext) }
        override suspend fun sign(template: Template): NostrEvent? { signs++; return onSign(template) }
    }

    /** The site's `blind`: a signer with no NIP-44 (it still signs). */
    private fun blind() = FakeSigner(canDecrypt = false)

    // -- A fake localStorage -----------------------------------------------------------------------------------------

    class MemStore : FavoritesWriter.Store {
        val m = LinkedHashMap<String, String>()
        override fun get(key: String): String? = m[key]
        override fun put(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value }
    }

    // -- Scripted relays ---------------------------------------------------------------------------------------------

    class FakeRelay(val mode: String = "ok", val reject: String? = null) {
        val held = LinkedHashMap<Int, NostrEvent>()
        val published = mutableListOf<NostrEvent>()
        fun hold(ev: NostrEvent) { held[ev.kind] = ev }
    }

    class World(val relays: Map<String, FakeRelay>) {
        operator fun get(url: String) = relays.getValue(url)

        /** As RelayReader.readNewest answers, from what each relay holds. */
        fun read(readRelays: List<String>, pubkey: String, kind: Int, extra: List<String>): RelayReader.Result {
            val urls = RelayReader.relaySet(readRelays, extra)
            val rows = urls.map { url ->
                val r = relays[url]
                when {
                    r == null || r.mode == "unreachable" -> RelayReader.RelayRow(url, RelayReader.Status.UNREACHABLE, emptyList())
                    r.mode == "hang" -> RelayReader.RelayRow(url, RelayReader.Status.HUNG, emptyList())
                    else -> RelayReader.RelayRow(
                        url, RelayReader.Status.ANSWERED,
                        listOfNotNull(r.held[kind]?.takeIf { RelayReader.accepts(it, pubkey, kind, null) }),
                    )
                }
            }
            val all = rows.flatMap { it.events }
            val reached = rows.count { it.status == RelayReader.Status.ANSWERED || it.status == RelayReader.Status.HUNG }
            val answered = rows.count { it.status == RelayReader.Status.ANSWERED }
            return RelayReader.Result(
                trusted = RelayReader.isTrustworthy(reached, answered, urls.size),
                event = RelayReader.newest(all),
                reached = reached, answered = answered, relays = rows,
                seen = all.distinctBy { it.id }.sortedWith(compareByDescending<NostrEvent> { it.createdAt }.thenBy { it.id }),
            )
        }

        /** As RelayReader.writeRelays filters a kind 10002. */
        fun writeRelays(readRelays: List<String>, pubkey: String): List<String> {
            val ev = read(readRelays, pubkey, 10002, emptyList()).event ?: return emptyList()
            return RelayReader.relaySet(
                ev.tags.filter { it.size >= 2 && it[0] == "r" && (it.size < 3 || it[2].isEmpty() || it[2] == "write") }.map { it[1] },
            ).take(16)
        }

        val publishCalls = mutableListOf<List<String>>()

        fun publish(signed: NostrEvent, urls: List<String>): FavoritesWriter.PublishResult {
            publishCalls += urls
            val out = urls.map { url ->
                val r = relays[url]
                when {
                    r == null || r.mode == "unreachable" -> RelayOutcome(url, RelayStatus.UNREACHABLE)
                    r.mode == "hang-publish" -> RelayOutcome(url, RelayStatus.TIMEOUT)
                    r.reject != null -> RelayOutcome(url, RelayStatus.REJECTED, r.reject)
                    else -> {
                        r.published += signed
                        val cur = r.held[signed.kind]
                        if (cur == null || signed.createdAt >= cur.createdAt) r.held[signed.kind] = signed
                        RelayOutcome(url, RelayStatus.OK)
                    }
                }
            }
            return FavoritesWriter.PublishResult(out.any { it.status == RelayStatus.OK }, out)
        }

        fun publishedCount() = relays.values.sumOf { it.published.size }
    }

    private fun world(vararg urls: String) = World(urls.associateWith { FakeRelay() })
    private fun twoRelays() = world(A, B)
    private fun threeRelays() = world(A, B, C)
    private fun hold(w: World, ev: NostrEvent) = w.relays.values.forEach { it.hold(ev) }

    // -- Deps --------------------------------------------------------------------------------------------------------

    private var clock = 5000L

    private fun writer(
        w: World,
        store: FavoritesWriter.Store = MemStore(),
        signer: FavoritesWriter.Signer? = FakeSigner(),
        rel: List<String> = listOf(A, B),
        pubkey: String = pk,
        signerTimeoutMs: Long = FavoritesWriter.SIGNER_TIMEOUT_MS,
        breakPublish: ((Merge.Publish) -> Merge.Publish)? = null,
    ) = FavoritesWriter(
        FavoritesWriter.Deps(
            pubkey = pubkey, store = store, signer = signer,
            read = { p, extra -> w.read(rel, p, Merge.KIND, extra) },
            writeRelays = { p -> w.writeRelays(rel, p) },
            publish = { ev, urls -> w.publish(ev, urls) },
            nowMs = { clock * 1000 },
            publishRelays = rel,
            signerTimeoutMs = signerTimeoutMs,
            plan = { read, local, baseline, mode, canRead, userChose, readPrivate ->
                val r = Merge.plan(read, local, baseline, mode, canRead, userChose, readPrivate)
                if (breakPublish != null && r.publish != null) r.copy(publish = breakPublish(r.publish!!)) else r
            },
        ),
    )

    private fun go(block: suspend CoroutineScope.() -> Unit) = runBlocking(block = block)

    /** What a real device has after using the app on a list: the copy and the baseline, from one ordinary cycle. */
    private suspend fun visit(w: World, store: MemStore, signer: FavoritesWriter.Signer? = FakeSigner(), rel: List<String> = listOf(A, B)): FavoritesWriter.Result {
        val r = writer(w, store, signer, rel).sync(emptyList())
        assertTrue(r.toString().take(200), r.status == Status.UNCHANGED || r.status == Status.PUBLISHED)
        return r
    }

    /** The site's `S.saveCopy(store, pk, ev, total)`: written straight to storage (no high-water mark raised). */
    private fun saveCopy(store: MemStore, ev: NostrEvent, total: Int? = null) {
        store.put("ob-fav-copy:$pk", "{\"event\":${ev.toJson()},\"total\":${total ?: "null"}}")
    }

    private fun copyOf(store: MemStore) = writer(twoRelays(), store).loadCopy()

    @Before fun forget() = FavoritesWriter.forgetOpenedHalves()

    // -- Fixtures ----------------------------------------------------------------------------------------------------

    private fun addFeed(id: String = FEED, medium: String = "podcast") = Change(add = true, kind = "feed", id = id, medium = medium)
    private fun removeFeed(id: String = FEED) = Change(add = false, kind = "feed", id = id)
    private fun iTags(ev: NostrEvent) = ev.tags.filter { it.getOrNull(0) == "i" }
    private fun list(tags: List<List<String>>, content: String = "", createdAt: Long = 1000, key: Key = member) =
        key.sign(Merge.KIND, tags, content, createdAt)

    private fun fid(n: Int) = "podcast:guid:00000000-0000-4000-8000-" + n.toString().padStart(12, '0')
    private fun range(a: Int, b: Int) = (a..b).toList()
    private fun feedsList(ns: List<Int>, createdAt: Long, extra: List<List<String>> = emptyList()) = list(
        listOf(listOf("alt", ALT), listOf("visibility", "public"), listOf("medium", "podcast")) +
            ns.map { listOf("i", fid(it)) } + extra + listOf(listOf("k", "podcast:guid")),
        "", createdAt,
    )
    private fun idsOf(ev: NostrEvent) = iTags(ev).map { it.last() }
    private fun pubWith(ns: List<Int>, content: String, createdAt: Long) =
        list(listOf(listOf("alt", ALT), listOf("visibility", "public")) + ns.map { listOf("i", fid(it)) }, content, createdAt)
    private fun enc(tags: List<List<String>>) = encrypt(Merge.encodePlaintext(tags))

    // =================================================================================================================
    // Refusals that need no relay
    // =================================================================================================================

    @Test fun `signed out publishes nothing`() = go {
        assertEquals(Status.SIGNED_OUT, writer(twoRelays(), pubkey = "").sync(listOf(addFeed())).status)
    }

    @Test fun `a change naming the wrong kind of identifier is refused`() = go {
        val w = twoRelays()
        assertEquals(Status.BAD_CHANGE, writer(w).sync(listOf(Change(true, "feed", id = ITEM))).status)
        assertEquals(Status.BAD_CHANGE, writer(w).sync(listOf(Change(true, "item", feedId = FEED, itemId = FEED))).status)
        // The site's third case is `op: 'nope'`; Change.add is a Boolean here, so the nearest is an unknown kind.
        assertEquals(Status.BAD_CHANGE, writer(w).sync(listOf(Change(true, "nope", id = FEED))).status)
        assertEquals(0, w.publishedCount())
    }

    @Test fun `an item favorite publishes the three-element entry, feed first, with its k tag`() = go {
        val w = twoRelays()
        val r = writer(w).sync(listOf(Change(true, "item", feedId = FEED, itemId = ITEM, medium = "podcast")))
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(listOf(listOf("i", FEED, ITEM)), iTags(r.event!!))
        assertTrue(r.event!!.tags.any { it[0] == "k" && it[1] == "podcast:item:guid" })
        assertEquals(1, w[A].published.size)
    }

    @Test fun `a favorited playlist survives a write, in its own musicL run`() = go {
        val w = twoRelays()
        val playlist = "podcast:guid:dddddddd-0000-4000-8000-000000000004"
        hold(w, list(listOf(listOf("alt", ALT), listOf("visibility", "public"),
            listOf("medium", "musicL"), listOf("i", playlist), listOf("k", "podcast:guid"))))
        val r = writer(w).sync(listOf(Change(true, "item", feedId = FEED, itemId = ITEM, medium = "music")))
        assertEquals(Status.PUBLISHED, r.status)
        val tags = r.event!!.tags
        val pl = tags.indexOfFirst { it.getOrNull(0) == "i" && it.getOrNull(1) == playlist }
        val song = tags.indexOfFirst { it.getOrNull(0) == "i" && it.getOrNull(2) == ITEM }
        assertTrue(pl >= 0 && song >= 0)
        fun runOf(i: Int) = tags.subList(0, i).lastOrNull { it.getOrNull(0) == "medium" }?.getOrNull(1)
        assertEquals("musicL", runOf(pl))
        assertEquals("music", runOf(song))
    }

    // =================================================================================================================
    // A playlist favorite: the site's vectors, ported (~/onlyboosts-web/scripts/test-favorites-sync.mjs, "[playlists]";
    // docs/favorites.md, A Playlist Favorite). Boost Me Bitch writes a feed entry in a ["medium","musicL"] run. The
    // merge and this writer must carry it untouched, public and private: the run kept, its medium's case kept (a
    // lowered "musicl" would open a second run beside Boost Me Bitch's), every other entry byte for byte. The site's
    // fourth vector is Put back, which the app does not offer.
    // =================================================================================================================

    private val PL1 = "podcast:guid:8a9e6834-f8cc-4b85-ac85-2cc718f6d04f"
    private val PL2 = "podcast:guid:c4194418-e8f0-4737-bfd3-ea31e3e170b7"
    private val ALB = "podcast:guid:cccccccc-0000-0000-0000-000000000003"
    private fun bmbShaped() = listOf(
        listOf("alt", "PC 2.0 Favorites"),
        listOf("medium", "podcast"), listOf("i", FEED), listOf("i", FEED, ITEM),
        listOf("medium", "musicL"), listOf("i", PL1),
        listOf("medium", "music"), listOf("i", ALB),
    )
    /** The medium run a feed entry (a two-element i tag) sits in; null when the list does not hold it. */
    private fun runOf(tags: List<List<String>>, id: String): String? {
        var medium: String? = null
        for (t in tags) {
            if (t[0] == "medium") medium = t[1]
            else if (t[0] == "i" && t[1] == id && t.size == 2) return medium ?: "(no medium)"
        }
        return null
    }
    private fun mediums(tags: List<List<String>>) = tags.filter { it[0] == "medium" }.map { it[1] }

    @Test fun `playlists - a public musicL entry survives a merge - one musicL run, its case kept, every other entry unchanged`() = go {
        val w = twoRelays()
        hold(w, list(bmbShaped(), "", 1000))
        val r = writer(w, MemStore()).sync(listOf(addFeed(FEED2)))
        assertEquals(r.toString().take(200), Status.PUBLISHED, r.status)
        val tags = r.event!!.tags
        assertEquals("the playlist stays in its musicL run", "musicL", runOf(tags, PL1))
        assertEquals("one run each, no \"musicl\"", listOf("music", "musicL"), mediums(tags).filter { it.startsWith("music", ignoreCase = true) }.sorted())
        for (t in bmbShaped().filter { it[0] == "i" }) assertTrue("${t.joinToString(" ")} unchanged", tags.any { it == t })
        assertEquals("music", runOf(tags, ALB))
    }

    @Test fun `playlists - the heart adds a playlist INTO the existing musicL run, and removes it cleanly`() = go {
        val w = twoRelays()
        hold(w, list(bmbShaped(), "", 1000))
        val store = MemStore()
        val add = writer(w, store).sync(listOf(Change(add = true, kind = "feed", id = PL2, medium = "musicL")))
        assertEquals(add.toString().take(200), Status.PUBLISHED, add.status)
        assertEquals("musicL", runOf(add.event!!.tags, PL2))
        assertEquals("one musicL run, not a second", 1, mediums(add.event!!.tags).count { it == "musicL" })
        clock += 10
        val rm = writer(w, store).sync(listOf(Change(add = false, kind = "feed", id = PL2, medium = "musicL")))
        assertEquals(rm.toString().take(200), Status.PUBLISHED, rm.status)
        assertEquals(null, runOf(rm.event!!.tags, PL2))
        assertEquals("the other playlist stays", "musicL", runOf(rm.event!!.tags, PL1))
    }

    @Test fun `playlists - the heart's own change, as the app builds it, lands in the musicL run with the medium spelled as given`() = go {
        val w = twoRelays()
        hold(w, list(bmbShaped(), "", 1000))
        val guid = PL2.removePrefix("podcast:guid:")
        val change = social.onlyboosts.app.ui.AccountViewModel.playlistChange(guid, add = true)
        assertEquals(Change(add = true, kind = "feed", id = PL2, medium = "musicL"), change)
        val r = writer(w, MemStore()).sync(listOf(change))
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals("musicL", runOf(r.event!!.tags, PL2))
        assertTrue(mediums(r.event!!.tags).none { it == "musicl" })
        // On a list with no playlist yet, the heart opens the run itself, spelled musicL.
        val fresh = twoRelays()
        hold(fresh, list(listOf(listOf("alt", ALT), listOf("visibility", "public"), listOf("medium", "music"), listOf("i", ALB), listOf("k", "podcast:guid"))))
        val first = writer(fresh, MemStore()).sync(listOf(change))
        assertEquals(Status.PUBLISHED, first.status)
        assertEquals("musicL", runOf(first.event!!.tags, PL2))
        assertEquals("music", runOf(first.event!!.tags, ALB))
    }

    // An album favorite (PLAN.md Albums, The Heart On An Album): a feed entry in the list's music run, the website's
    // album card heart (docs/favorites.md). It joins the existing music run, never opens a second, and leaves the
    // playlist's musicL run and every other entry as they were.
    private val ALB2 = "podcast:guid:eeeeeeee-0000-4000-8000-000000000005"

    @Test fun `albums - the heart's own change, as the app builds it, joins the music run and removes cleanly`() = go {
        val w = twoRelays()
        hold(w, list(bmbShaped(), "", 1000))
        val store = MemStore()
        val guid = ALB2.removePrefix("podcast:guid:")
        val change = social.onlyboosts.app.ui.AccountViewModel.albumChange(guid, add = true)
        assertEquals(Change(add = true, kind = "feed", id = ALB2, medium = "music"), change)
        val add = writer(w, store).sync(listOf(change))
        assertEquals(add.toString().take(200), Status.PUBLISHED, add.status)
        val tags = add.event!!.tags
        assertEquals("music", runOf(tags, ALB2))
        assertEquals("one music run, not a second", 1, mediums(tags).count { it == "music" })
        assertEquals("the playlist stays in its musicL run", "musicL", runOf(tags, PL1))
        for (t in bmbShaped().filter { it[0] == "i" }) assertTrue("${t.joinToString(" ")} unchanged", tags.any { it == t })
        clock += 10
        val rm = writer(w, store).sync(listOf(social.onlyboosts.app.ui.AccountViewModel.albumChange(guid, add = false)))
        assertEquals(rm.toString().take(200), Status.PUBLISHED, rm.status)
        assertEquals(null, runOf(rm.event!!.tags, ALB2))
        assertEquals("the other album stays", "music", runOf(rm.event!!.tags, ALB))
        assertEquals("musicL", runOf(rm.event!!.tags, PL1))
    }

    // OB-web's review (2026-12-20) asked for these two: a remove finds the album entry by its key alone.
    @Test fun `albums - a remove takes the album off the PRIVATE half and discloses nothing`() = go {
        val w = twoRelays()
        val inside = Merge.encodePlaintext(listOf(listOf("medium", "music"), listOf("i", ALB2), listOf("i", ALB)))
        hold(w, list(listOf(listOf("alt", "PC 2.0 Favorites"), listOf("visibility", "private")), encrypt(inside), 1000))
        val r = writer(w, MemStore()).sync(listOf(social.onlyboosts.app.ui.AccountViewModel.albumChange(ALB2.removePrefix("podcast:guid:"), add = false)))
        assertEquals(r.toString().take(200), Status.PUBLISHED, r.status)
        assertEquals("nothing disclosed into the public half", emptyList<List<String>>(), iTags(r.event!!))
        val after = Merge.decodePlaintext(decrypt(r.event!!.content))!!.map { t -> t.map { it ?: "" } }
        assertEquals(null, runOf(after, ALB2))
        assertEquals("the other album stays", "music", runOf(after, ALB))
    }

    @Test fun `albums - a remove takes the album off whatever medium run another app filed it under`() = go {
        val w = twoRelays()
        hold(w, list(listOf(listOf("alt", ALT), listOf("visibility", "public"), listOf("medium", "podcast"), listOf("i", FEED), listOf("i", ALB2), listOf("k", "podcast:guid"))))
        val r = writer(w, MemStore()).sync(listOf(social.onlyboosts.app.ui.AccountViewModel.albumChange(ALB2.removePrefix("podcast:guid:"), add = false)))
        assertEquals(r.toString().take(200), Status.PUBLISHED, r.status)
        assertEquals(null, runOf(r.event!!.tags, ALB2))
        assertEquals("podcast", runOf(r.event!!.tags, FEED))
    }

    @Test fun `albums - the heart on a list with no music yet opens the music run`() = go {
        val w = twoRelays()
        hold(w, list(listOf(listOf("alt", ALT), listOf("visibility", "public"), listOf("medium", "podcast"), listOf("i", FEED), listOf("k", "podcast:guid"))))
        val r = writer(w, MemStore()).sync(listOf(social.onlyboosts.app.ui.AccountViewModel.albumChange(ALB2.removePrefix("podcast:guid:"), add = true)))
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals("music", runOf(r.event!!.tags, ALB2))
        assertEquals("podcast", runOf(r.event!!.tags, FEED))
    }

    @Test fun `playlists - a PRIVATE musicL entry survives a merge, inside the encrypted half, case kept`() = go {
        val w = twoRelays()
        val inside = Merge.encodePlaintext(bmbShaped().filter { it[0] != "alt" })
        hold(w, list(listOf(listOf("alt", "PC 2.0 Favorites"), listOf("visibility", "private")), encrypt(inside), 1000))
        val r = writer(w, MemStore()).sync(listOf(addFeed(FEED2)))
        assertEquals(r.toString().take(200), Status.PUBLISHED, r.status)
        assertEquals("nothing disclosed into the public half", emptyList<List<String>>(), iTags(r.event!!))
        val after = Merge.decodePlaintext(decrypt(r.event!!.content))!!.map { t -> t.map { it ?: "" } }
        assertEquals("musicL", runOf(after, PL1))
        assertTrue("musicl" !in mediums(after))
    }

    // =================================================================================================================
    // The read gate
    // =================================================================================================================

    @Test fun `a degraded read publishes nothing and records nothing`() = go {
        val w = World(mapOf(A to FakeRelay(), B to FakeRelay(mode = "hang")))
        val store = MemStore()
        assertEquals(Status.DEGRADED, writer(w, store).sync(listOf(addFeed())).status)
        assertEquals(0, w[A].published.size)
        assertEquals(emptyMap<String, String>(), store.m)
    }

    // =================================================================================================================
    // The first favorite
    // =================================================================================================================

    @Test fun `first favorite on an empty untagged list with no stored choice is public by rule, no tag, no question`() = go {
        val w = twoRelays()
        val store = MemStore()
        val wr = writer(w, store)
        val r = wr.sync(listOf(addFeed()))
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(listOf(listOf("i", FEED)), iTags(r.event!!))
        assertFalse(r.event!!.tags.any { it[0] == "visibility" })
        assertEquals("", r.event!!.content)
        assertNull(wr.loadMode())
    }

    @Test fun `a list holding entries that cannot say which half it lives in asks, publishes nothing`() = go {
        val w = twoRelays()
        val both = list(
            listOf(listOf("alt", ALT), listOf("medium", "podcast"), listOf("i", FEED2), listOf("k", "podcast:guid")),
            encrypt("""[["medium","podcast"],["i","$ARTIST"]]"""),
        )
        hold(w, both)
        assertEquals(Status.NEEDS_MODE, writer(w).sync(listOf(addFeed())).status)
        assertEquals(0, w[A].published.size)
    }

    @Test fun `first favorite, Public chosen - visibility tag, k tag, landed on both relays, baseline recorded`() = go {
        val w = twoRelays()
        val store = MemStore()
        val wr = writer(w, store)
        val r = wr.sync(listOf(addFeed()), mode = "public", userChose = true)
        assertEquals(Status.PUBLISHED, r.status)
        val ev = r.event!!
        assertTrue(ev.verify())
        assertEquals(pk, ev.pubkey)
        assertEquals(10333, ev.kind)
        assertEquals(listOf("alt", ALT), ev.tags[0])
        assertTrue(ev.tags.any { it[0] == "visibility" && it[1] == "public" })
        assertEquals(listOf(listOf("i", FEED)), iTags(ev))
        assertTrue(ev.tags.any { it[0] == "k" && it[1] == "podcast:guid" })
        assertEquals("", ev.content)
        assertEquals(1, w[A].published.size)
        assertEquals(1, w[B].published.size)
        assertEquals(Merge.Baseline(listOf(FEED), emptyList()), wr.loadBaseline())
        assertEquals(listOf(RelayStatus.OK, RelayStatus.OK), r.relays.map { it.status })
    }

    @Test fun `the same favorite again is unchanged - no publish, baseline kept`() = go {
        val w = twoRelays()
        val store = MemStore()
        writer(w, store).sync(listOf(addFeed()), mode = "public", userChose = true)
        clock += 10
        val r = writer(w, store).sync(listOf(addFeed()), mode = "public")
        assertEquals(Status.UNCHANGED, r.status)
        assertEquals(1, w[A].published.size)
        assertEquals(Merge.Baseline(listOf(FEED), emptyList()), writer(w, store).loadBaseline())
    }

    @Test fun `toggle off - the feed leaves the list and the baseline`() = go {
        val w = twoRelays()
        val store = MemStore()
        writer(w, store).sync(listOf(addFeed()), mode = "public", userChose = true)
        clock += 10
        val r = writer(w, store).sync(listOf(removeFeed()), mode = "public")
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(emptyList<List<String>>(), iTags(r.event!!))
        assertEquals(Merge.Baseline(emptyList(), emptyList()), writer(w, store).loadBaseline())
    }

    @Test fun `hearts pressed together - an add and a remove go in one publish, both applied`() = go {
        // Reed, 2026-12-22: presses made within two seconds are saved together, one signature, so one save may add
        // one album and remove another.
        val w = twoRelays()
        val store = MemStore()
        val other = "podcast:guid:cccccccc-0000-4000-8000-000000000003"
        writer(w, store).sync(listOf(addFeed(other, "music")), mode = "public", userChose = true)
        clock += 10
        val before = w[A].published.size
        val r = writer(w, store).sync(listOf(addFeed(FEED, "music"), removeFeed(other)), mode = "public")
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(before + 1, w[A].published.size)
        assertEquals(listOf(FEED), idsOf(r.event!!))
    }

    @Test fun `a single held as its song and its album - one heart's remove takes both off in one publish`() = go {
        val w = twoRelays()
        val other = "podcast:guid:cccccccc-0000-4000-8000-000000000003"
        hold(w, list(listOf(listOf("alt", ALT), listOf("visibility", "public"), listOf("medium", "music"),
            listOf("i", FEED), listOf("i", FEED, ITEM), listOf("i", other), listOf("k", "podcast:guid"))))
        val album = FEED.removePrefix("podcast:guid:")
        val item = ITEM.removePrefix("podcast:item:guid:")
        val changes = social.onlyboosts.app.ui.AccountViewModel.favoriteChanges(album, item, add = false, itemHeld = true, albumHeld = true)
        val r = writer(w).sync(changes)
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(1, w[A].published.size)
        // Only the single's two entries left; the other album is untouched.
        assertEquals(listOf(listOf("i", other)), iTags(r.event!!))
    }

    @Test fun `a single held as its album alone - the remove takes the album entry off and adds nothing`() = go {
        val w = twoRelays()
        hold(w, list(listOf(listOf("alt", ALT), listOf("visibility", "public"), listOf("medium", "music"),
            listOf("i", FEED), listOf("k", "podcast:guid"))))
        val changes = social.onlyboosts.app.ui.AccountViewModel.favoriteChanges(
            FEED.removePrefix("podcast:guid:"), ITEM.removePrefix("podcast:item:guid:"), add = false, itemHeld = false, albumHeld = true,
        )
        val r = writer(w).sync(changes)
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(emptyList<List<String>>(), iTags(r.event!!))
    }

    // =================================================================================================================
    // Adopting another app's list
    // =================================================================================================================

    @Test fun `unfavoriting an entry another app wrote sticks on FIRST contact`() = go {
        val w = twoRelays()
        hold(w, list(listOf(listOf("alt", ALT), listOf("visibility", "public"), listOf("medium", "podcast"), listOf("i", FEED), listOf("i", FEED2), listOf("k", "podcast:guid"))))
        val store = MemStore()
        val r = writer(w, store).sync(listOf(removeFeed(FEED2)))
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(listOf(listOf("i", FEED)), iTags(r.event!!))
        assertEquals(Merge.Baseline(listOf(FEED), emptyList()), writer(w, store).loadBaseline())
        assertEquals("public", r.mode)
    }

    @Test fun `adding to another app's list keeps everything it holds, artists included, in band order`() = go {
        val w = twoRelays()
        hold(w, list(listOf(
            listOf("alt", ALT), listOf("visibility", "public"), listOf("medium", "music"), listOf("i", ARTIST), listOf("i", FEED2),
            listOf("k", "podcast:guid"), listOf("k", "podcast:publisher:guid"),
        )))
        val r = writer(w).sync(listOf(addFeed(FEED, "music")))
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(listOf(listOf("i", ARTIST), listOf("i", FEED2), listOf("i", FEED)), iTags(r.event!!))
        assertTrue(r.event!!.tags.any { it[0] == "k" && it[1] == "podcast:publisher:guid" })
    }

    @Test fun `an artist heart adds the publisher entry with its k tag, and takes it off again`() = go {
        val w = twoRelays()
        val change = social.onlyboosts.app.ui.AccountViewModel.artistChange(ARTIST.removePrefix("podcast:publisher:guid:"), add = true)
        val r = writer(w).sync(listOf(change))
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(listOf(listOf("i", ARTIST)), iTags(r.event!!))
        assertTrue(r.event!!.tags.any { it[0] == "k" && it[1] == "podcast:publisher:guid" })
        hold(w, r.event!!)
        val off = writer(w).sync(listOf(change.copy(add = false)))
        assertTrue(off.event == null || iTags(off.event!!).none { it == listOf("i", ARTIST) })
    }

    @Test fun `a list holding a legacy two-element item is rewritten on the next publish`() = go {
        val w = twoRelays()
        hold(w, list(listOf(listOf("alt", ALT), listOf("visibility", "public"), listOf("medium", "podcast"), listOf("i", FEED2), listOf("i", ITEM), listOf("k", "podcast:guid"), listOf("k", "podcast:item:guid"))))
        val r = writer(w).sync(listOf(addFeed()))
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(listOf(listOf("i", FEED2), listOf("i", FEED), listOf("i", FEED2, ITEM)), iTags(r.event!!))
    }

    // =================================================================================================================
    // The private half
    // =================================================================================================================

    @Test fun `Private chosen - the entry goes into content through the codec, the public half stays empty`() = go {
        val w = twoRelays()
        val store = MemStore()
        val r = writer(w, store).sync(listOf(addFeed()), mode = "private", userChose = true)
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(emptyList<List<String>>(), iTags(r.event!!))
        assertTrue(r.event!!.tags.any { it[0] == "visibility" && it[1] == "private" })
        assertTrue(FavoritesWriter.looksLikeNip44(r.event!!.content))
        val inside = Merge.decodePlaintext(decrypt(r.event!!.content))!!
        assertEquals(listOf(listOf("i", FEED)), inside.filter { it[0] == "i" })
        assertEquals(Merge.Baseline(emptyList(), listOf(FEED)), writer(w, store).loadBaseline())
        // fetchFavorites' entries are not exposed by the app's writer; the read-only cycle is what it has.
        assertEquals(Status.UNCHANGED, writer(w, store).check().status)
        assertEquals(Status.UNCHANGED, writer(w, store, blind()).check().status)
    }

    @Test fun `unfavoriting a PRIVATE entry another app wrote sticks on first contact too`() = go {
        val w = twoRelays()
        hold(w, list(listOf(listOf("alt", ALT), listOf("visibility", "private"), listOf("k", "podcast:guid")),
            enc(listOf(listOf("medium", "podcast"), listOf("i", FEED), listOf("i", FEED2)))))
        val store = MemStore()
        val r = writer(w, store).sync(listOf(removeFeed(FEED2)))
        assertEquals(r.toString(), Status.PUBLISHED, r.status)
        assertEquals(emptyList<List<String>>(), iTags(r.event!!))
        assertEquals(listOf(listOf("i", FEED)), Merge.decodePlaintext(decrypt(r.event!!.content))!!.filter { it[0] == "i" })
        assertEquals(Merge.Baseline(emptyList(), listOf(FEED)), writer(w, store).loadBaseline())
    }

    @Test fun `a signer without NIP-44 cannot write the private half, and says so`() = go {
        val w = twoRelays()
        val r = writer(w, signer = blind()).sync(listOf(addFeed()), mode = "private", userChose = true)
        assertEquals(Status.NO_NIP44, r.status)
        assertEquals(0, w[A].published.size)
    }

    @Test fun `an opaque private half is carried byte for byte by a signer that cannot open it, an add beside it is refused`() = go {
        val w = twoRelays()
        val opaque = "AkQBsomeone-elses-nip44-bytes"
        hold(w, list(listOf(listOf("alt", ALT), listOf("visibility", "public"), listOf("medium", "podcast"), listOf("i", FEED2), listOf("i", FEED), listOf("k", "podcast:guid")), opaque))
        assertEquals(Status.PRIVATE_UNREAD, writer(w, signer = blind()).sync(listOf(addFeed("podcast:guid:dddddddd-0000-0000-0000-000000000004"))).status)
        val r = writer(w, signer = blind()).sync(listOf(removeFeed(FEED)))
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(opaque, r.event!!.content)
        assertEquals(listOf(listOf("i", FEED2)), iTags(r.event!!))
    }

    // =================================================================================================================
    // Landing
    // =================================================================================================================

    @Test fun `no relay accepts - not-landed, and the baseline is NOT recorded`() = go {
        val w = World(mapOf(A to FakeRelay(reject = "blocked: no"), B to FakeRelay(mode = "hang-publish")))
        val store = MemStore()
        val r = writer(w, store).sync(listOf(addFeed()), mode = "public", userChose = true)
        assertEquals(Status.NOT_LANDED, r.status)
        assertEquals(listOf(RelayStatus.REJECTED, RelayStatus.TIMEOUT), r.relays.map { it.status }.sorted())
        assertEquals("blocked: no", r.relays.first { it.status == RelayStatus.REJECTED }.reason)
        assertEquals(Merge.Baseline(emptyList(), emptyList()), writer(w, store).loadBaseline())
        assertNull("nor the copy", copyOf(store))
    }

    @Test fun `one relay accepting is enough to land`() = go {
        val w = World(mapOf(A to FakeRelay(), B to FakeRelay(reject = "kinds not supported")))
        val store = MemStore()
        assertEquals(Status.PUBLISHED, writer(w, store).sync(listOf(addFeed()), mode = "public", userChose = true).status)
        assertEquals(Merge.Baseline(listOf(FEED), emptyList()), writer(w, store).loadBaseline())
    }

    @Test fun `the member's NIP-65 write relays are read and published to as well`() = go {
        val mine = FakeRelay()
        val w = World(mapOf(A to FakeRelay(), B to FakeRelay(), "wss://mine" to mine))
        val relayList = member.sign(10002, listOf(listOf("r", "wss://mine"), listOf("r", "wss://read-only.example", "read")), "", 1)
        w[A].hold(relayList); w[B].hold(relayList)
        val r = writer(w).sync(listOf(addFeed()), mode = "public", userChose = true)
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(1, mine.published.size)
        assertFalse(r.relays.any { it.url == "wss://read-only.example" })
    }

    @Test fun `an event the signer returns under another key is refused before it is sent`() = go {
        val w = twoRelays()
        val other = Key("someone-else")
        val r = writer(w, signer = FakeSigner(onSign = { other.sign(it) })).sync(listOf(addFeed()), mode = "public", userChose = true)
        assertEquals(Status.SIGN_FAILED, r.status)
        assertEquals(0, w[A].published.size)
    }

    // =================================================================================================================
    // Protecting the list: the copy, the shrink check, the timestamp
    // =================================================================================================================

    @Test fun `the copy is a floor - relays holding an OLDER list cannot take a heart backwards`() = go {
        val w = twoRelays()
        val store = MemStore()
        hold(w, feedsList(range(1, 3), 1000))
        val mine = feedsList(range(1, 6), 2000)
        saveCopy(store, mine, 6)
        val r = writer(w, store).sync(listOf(addFeed(fid(7))))
        assertEquals(r.toString(), Status.PUBLISHED, r.status)
        assertEquals(range(1, 7).map(::fid).sorted(), idsOf(r.event!!).sorted())
        assertTrue(r.event!!.createdAt > mine.createdAt)
        assertEquals(r.event!!.id, copyOf(store)!!.event.id)
        assertEquals(7, copyOf(store)!!.total)
    }

    @Test fun `no list is not believed while the copy holds one`() = go {
        val w = twoRelays()
        val store = MemStore()
        saveCopy(store, feedsList(range(1, 40), 2000))
        val r = writer(w, store).sync(listOf(addFeed(fid(41))))
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(41, iTags(r.event!!).size)
    }

    @Test fun `a tampered copy is no copy`() {
        val store = MemStore()
        val ev = feedsList(range(1, 5), 2000)
        store.put("ob-fav-copy:$pk", "{\"event\":${ev.copy(tags = ev.tags.take(4)).toJson()},\"total\":5}")
        assertNull(copyOf(store))
        store.put("ob-fav-copy:$pk", "{not json")
        assertNull(copyOf(store))
    }

    @Test fun `a copy saved before counts were kept still loads`() {
        // DIVERGENCE (site check 'a tampered copy is no copy; a copy saved before counts were kept still loads',
        // its last assertion): the site's loadCopy accepts a bare event (`v.event ? v.event : v`) with total null.
        // FavoritesWriter.loadCopy reads only `o["event"]`, so a bare event is no copy. Expected to fail.
        val store = MemStore()
        val ev = feedsList(range(1, 5), 2000)
        store.put("ob-fav-copy:$pk", ev.toJson())
        assertEquals(FavoritesWriter.Copy(ev, null), copyOf(store))
    }

    @Test fun `shrunk - a newer list with most of the copy gone publishes nothing and leaves the copy`() = go {
        val w = twoRelays()
        val store = MemStore()
        val before = feedsList(range(1, 81), 1000)
        hold(w, before)
        visit(w, store)
        assertEquals(before.id, copyOf(store)!!.event.id)
        val wiped = feedsList(listOf(1, 2), 2000)
        hold(w, wiped)
        val r = writer(w, store).sync(listOf(addFeed(fid(90))))
        assertEquals(Status.SHRUNK, r.status)
        val s = r.shrunk!!
        assertEquals(listOf<Any?>(81, 2, true, 1000L, 2000L), listOf(s.from, s.to, s.whole, s.fromAt, s.at))
        assertEquals(before.id, s.reference?.id)
        assertEquals(wiped.id, s.current.id)
        assertEquals(0, w[A].published.size)
        assertEquals(before.id, copyOf(store)!!.event.id)
        val f = writer(w, store).check()
        assertEquals(Status.SHRUNK, f.status)
        assertEquals(81, f.shrunk!!.from)
    }

    @Test fun `shrunk on a device with no copy - a stale relay's older version is the reference`() = go {
        val w = twoRelays()
        w[A].hold(feedsList(range(1, 20), 1000)); w[B].hold(feedsList(listOf(1), 2000))
        val store = MemStore()
        val r = writer(w, store).sync(listOf(addFeed(fid(30))))
        assertEquals(Status.SHRUNK, r.status)
        assertEquals(20, r.shrunk!!.from)
        assertNull(copyOf(store))
    }

    @Test fun `not a shrink - two gone, or under half, moves the copy along and publishes`() = go {
        for ((from, to) in listOf(range(1, 10) to range(1, 8), range(1, 10) to range(1, 6))) {
            val w = twoRelays()
            val store = MemStore()
            hold(w, feedsList(from, 1000))
            visit(w, store)
            hold(w, feedsList(to, 2000))
            val r = writer(w, store).sync(listOf(addFeed(fid(50))))
            assertEquals("${from.size} -> ${to.size}", Status.PUBLISHED, r.status)
            assertEquals(to.size + 1, iTags(r.event!!).size)
        }
        assertTrue(FavoritesWriter.isShrink(10, 4))
        assertFalse(FavoritesWriter.isShrink(10, 7))
        assertFalse(FavoritesWriter.isShrink(10, 5))
        assertTrue(FavoritesWriter.isShrink(4, 1))
        assertFalse(FavoritesWriter.isShrink(2, 0))
        assertFalse(FavoritesWriter.isShrink(null, 1))
    }

    @Test fun `keep - the member keeps that shorter list by its id, the heart goes on it, and the card does not return`() = go {
        val w = twoRelays()
        val store = MemStore()
        hold(w, feedsList(range(1, 81), 1000))
        visit(w, store)
        val wiped = feedsList(listOf(1, 2), 2000)
        hold(w, wiped)
        val kept = writer(w, store).sync(listOf(addFeed(fid(90))), keep = listOf(Keep("shrunk", "some-other-id", 1_000_000)))
        assertEquals(Status.SHRUNK, kept.status)
        val r = writer(w, store).sync(listOf(addFeed(fid(90))), keep = listOf(Keep("shrunk", wiped.id, kept.shrunk!!.from)))
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(listOf(1, 2, 90).map(::fid).sorted(), idsOf(r.event!!).sorted())
        clock += 10
        assertEquals("the kept list is the copy now", Status.PUBLISHED, writer(w, store).sync(listOf(addFeed(fid(91)))).status)
    }

    @Test fun `keep works with storage blocked - the id travels in the call, not in the copy`() = go {
        // DIVERGENCE (site check '[review] keep works with storage blocked'): the site's store writes are each in a
        // try/catch, so a store that throws on write still lets the kept list publish. FavoritesWriter's store
        // writes (setHighWater/saveCopy/saveBaseline) are not guarded, the exception reaches sync's catch, and the
        // cycle returns Status.ERROR: nothing is published. Expected to fail at the second assertion.
        val w = twoRelays()
        val blocked = object : FavoritesWriter.Store {
            override fun get(key: String): String? = null
            override fun put(key: String, value: String?) = throw IllegalStateException("blocked")
        }
        w[A].hold(feedsList(range(1, 20), 1000))
        val wiped = feedsList(listOf(1), 2000)
        w[B].hold(wiped)
        val shr = writer(w, blocked).sync(listOf(addFeed(fid(30))))
        assertEquals(Status.SHRUNK, shr.status)
        val r = writer(w, blocked).sync(listOf(addFeed(fid(30))), keep = listOf(Keep("shrunk", wiped.id, shr.shrunk!!.from)))
        assertEquals(r.toString(), Status.PUBLISHED, r.status)
    }

    @Test fun `review 2 - a private half that changed and cannot be opened is uncheckable, the copy stays`() = go {
        val w = twoRelays()
        val store = MemStore()
        hold(w, feedsList(range(1, 8), 1000))
        visit(w, store)
        hold(w, list(listOf(listOf("alt", ALT), listOf("i", fid(1)), listOf("i", fid(2))), "OPAQUE-not-ours", 2000))
        val r = writer(w, store).sync(listOf(addFeed(fid(9))))
        assertEquals(Status.UNCHECKABLE, r.status)
        assertEquals(0, w[A].published.size)
        assertEquals(8, copyOf(store)!!.total)
    }

    @Test fun `review 2 - the same private bytes compare by the public halves, and a carried half saves the copy uncounted`() = go {
        val w = twoRelays()
        val store = MemStore()
        val opaque = "OPAQUE-not-ours"
        hold(w, pubWith(range(1, 4), opaque, 1000))
        val r = writer(w, store).sync(listOf(removeFeed(fid(4))))
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(opaque, r.event!!.content)
        assertEquals(r.event!!.id, copyOf(store)!!.event.id)
        assertNull(copyOf(store)!!.total)
    }

    @Test fun `review 2 Q2 - after a carried-half publish, a wipe is uncheckable without the key and shrunk with it`() = go {
        val w = twoRelays()
        val store = MemStore()
        val secret = enc(listOf(listOf("medium", "podcast")) + range(10, 90).map { listOf("i", fid(it)) })
        hold(w, pubWith(range(1, 4), secret, 1000))
        val first = writer(w, store, blind()).sync(listOf(removeFeed(fid(4))))
        assertEquals(first.toString().take(160), Status.PUBLISHED, first.status)
        assertNull(copyOf(store)!!.total)
        clock += 10
        hold(w, feedsList(listOf(1, 2), clock - 5))
        val blindR = writer(w, store, blind()).sync(listOf(addFeed(fid(5))))
        assertEquals(blindR.toString().take(160), Status.UNCHECKABLE, blindR.status)
        val seeing = writer(w, store).sync(listOf(addFeed(fid(5))))
        assertEquals(Status.SHRUNK, seeing.status)
        assertEquals(listOf<Any>(84, 2, true), listOf(seeing.shrunk!!.from, seeing.shrunk!!.to, seeing.shrunk!!.whole))
    }

    @Test fun `review 2 Q3 - a private list wiped by a public one, older half unopenable - uncheckable`() = go {
        val w = twoRelays()
        val secret = enc(listOf(listOf("medium", "podcast")) + range(1, 81).map { listOf("i", fid(it)) })
        w[A].hold(list(listOf(listOf("alt", ALT), listOf("visibility", "private")), secret, 1000))
        w[B].hold(feedsList(listOf(1, 2), 2000))
        for (signer in listOf(blind(), FakeSigner(onDecrypt = { throw IllegalStateException("rejected") }))) {
            FavoritesWriter.forgetOpenedHalves()
            val r = writer(w, MemStore(), signer).sync(listOf(addFeed(fid(3))))
            assertEquals(r.toString().take(120), Status.UNCHECKABLE, r.status)
        }
        assertEquals(0, w.publishedCount())
    }

    @Test fun `review 2 Q6 - a stale relay's drop between the copy and the wipe is not the version before, the copy is`() = go {
        val w = threeRelays()
        val store = MemStore()
        hold(w, feedsList(range(1, 81), 1000))
        visit(w, store, rel = R3)
        w[A].hold(feedsList(range(1, 10), 2000))
        w[B].hold(feedsList(listOf(1, 2), 3000)); w[C].hold(feedsList(listOf(1, 2), 3000))
        val shr = writer(w, store, rel = R3).sync(emptyList())
        assertEquals(Status.SHRUNK, shr.status)
        assertEquals(listOf<Any?>(81, 1000L), listOf(shr.shrunk!!.from, shr.shrunk!!.fromAt))
        assertEquals(copyOf(store)!!.event.id, shr.shrunk!!.reference?.id)
        assertEquals(81, copyOf(store)!!.total)
    }

    @Test fun `review 3 - uncheckable has a way out - Keep that version, and the next press goes through`() = go {
        val w = twoRelays()
        val store = MemStore()
        hold(w, pubWith(range(1, 4), "SEALED-1", 1000))
        visit(w, store, blind())
        val resealed = pubWith(range(1, 4), "SEALED-2", 2000)
        hold(w, resealed)
        val r = writer(w, store, blind()).sync(listOf(removeFeed(fid(4))))
        assertEquals(Status.UNCHECKABLE, r.status)
        assertEquals(resealed.id, r.uncheckable!!.current.id)
        val kept = writer(w, store, blind()).sync(listOf(removeFeed(fid(4))), keep = listOf(Keep("uncheckable", resealed.id)))
        assertEquals(Status.PUBLISHED, kept.status)
        assertEquals(kept.event!!.id, copyOf(store)!!.event.id)
        clock += 10
        assertEquals(Status.PUBLISHED, writer(w, store, blind()).sync(listOf(removeFeed(fid(3)))).status)
    }

    @Test fun `review 3 - an import beside an unopened private half is refused, never written public`() = go {
        val w = twoRelays()
        hold(w, pubWith(listOf(1), "SEALED", 1000))
        val r = writer(w, signer = blind()).sync(listOf(addFeed(fid(50)), addFeed(fid(51))))
        assertEquals(Status.PRIVATE_UNREAD, r.status)
        assertEquals(0, w[A].published.size)
    }

    @Test fun `review 3 - a mode switch plan cannot make is never reported as done`() = go {
        val w = twoRelays()
        hold(w, pubWith(listOf(1), "SEALED", 1000))
        val c1 = writer(w, signer = blind()).sync(emptyList(), mode = "private", userChose = true)
        assertNotEquals(Status.UNCHANGED, c1.status)
        assertNotEquals(Status.PUBLISHED, c1.status)
        val w2 = twoRelays()
        val big = mutableListOf<String>()
        var n = 1
        while (Merge.plaintextBytes(Merge.encodePlaintext(big.map { listOf("i", it) })) <= Merge.PRIVATE_PLAINTEXT_MAX + 500) big += fid(n++)
        hold(w2, list(listOf(listOf("alt", ALT), listOf("visibility", "public")) + big.map { listOf("i", it) }, "", 1000))
        val c2 = writer(w2).sync(emptyList(), mode = "private", userChose = true)
        assertEquals(Status.TOO_LARGE, c2.status)
        assertEquals(0, w2[A].published.size)
    }

    @Test fun `review 4 - a list stated public that holds private entries is the member's question`() = go {
        suspend fun mk(): World {
            val w = twoRelays()
            hold(w, list(listOf(listOf("alt", ALT), listOf("visibility", "public"), listOf("medium", "podcast"), listOf("i", fid(1)), listOf("i", fid(2))),
                enc(listOf(listOf("medium", "podcast"), listOf("i", fid(10)), listOf("i", fid(11)))), 1000))
            return w
        }
        val synced = MemStore()
        writer(twoRelays(), synced).saveMode("public")
        val w = mk()
        val r = writer(w, synced).sync(listOf(removeFeed(fid(2))))
        assertEquals(r.toString().take(160), Status.MIXED_LIST, r.status)
        assertEquals(2, r.count)
        assertEquals(0, w[A].published.size)
        val pub = writer(mk(), synced).sync(listOf(removeFeed(fid(2))), mode = "public", userChose = true)
        assertEquals(Status.PUBLISHED, pub.status)
        assertEquals(listOf(1, 10, 11).map(::fid).sorted(), idsOf(pub.event!!).sorted())
        val priv = writer(mk(), synced).sync(listOf(removeFeed(fid(2))), mode = "private", userChose = true)
        assertEquals(Status.PUBLISHED, priv.status)
        assertEquals(emptyList<List<String>>(), iTags(priv.event!!))
    }

    @Test fun `review 4 - the card offers the FULLEST earlier version, not the one that tripped the check`() = go {
        val w = threeRelays()
        val store = MemStore()
        hold(w, feedsList(range(1, 81), 1000))
        visit(w, store, rel = R3)
        w[A].hold(feedsList(range(1, 41), 1500))
        w[B].hold(feedsList(listOf(1, 2), 2000)); w[C].hold(feedsList(listOf(1, 2), 2000))
        val r = writer(w, store, rel = R3).sync(emptyList())
        assertEquals(Status.SHRUNK, r.status)
        assertEquals(listOf<Any?>(81, 1000L, 81), listOf(r.shrunk!!.from, r.shrunk!!.fromAt, r.shrunk!!.reference?.let { iTags(it).size }))
    }

    @Test fun `review 4 - an uncheckable Keep never waves a shrink through`() = go {
        val w = twoRelays()
        val store = MemStore()
        hold(w, feedsList(range(1, 81), 1000))
        visit(w, store)
        val wiped = feedsList(listOf(1, 2), 2000)
        hold(w, wiped)
        assertEquals(Status.SHRUNK, writer(w, store).sync(listOf(addFeed(fid(90))), keep = listOf(Keep("uncheckable", wiped.id))).status)
    }

    @Test fun `review 4 - a fresh device sees a drop two versions back among the public versions`() = go {
        val w = threeRelays()
        w[A].hold(feedsList(range(1, 81), 1000))
        w[B].hold(feedsList(listOf(1, 2), 2000))
        w[C].hold(feedsList(listOf(1, 2, 3), 2100))
        val store = MemStore()
        val r = writer(w, store, rel = R3).sync(listOf(addFeed(fid(4))))
        assertEquals(Status.SHRUNK, r.status)
        assertEquals(81, r.shrunk!!.from)
        assertNull(copyOf(store))
    }

    @Test fun `review 4 - the copy never moves down except by the member's own removals`() = go {
        val w = twoRelays()
        val store = MemStore()
        val ev = feedsList(range(1, 4), 1000)
        hold(w, ev)
        saveCopy(store, ev, 100)
        val r = writer(w, store).sync(listOf(addFeed(fid(5))))
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(ev.id, copyOf(store)!!.event.id)
    }

    @Test fun `review 3 - a cycle the page stopped waiting on publishes nothing`() = go {
        val w = twoRelays()
        var live = true
        val r = writer(w, signer = FakeSigner(onSign = { live = false; member.sign(it) })).sync(listOf(addFeed()), isLive = { live })
        assertEquals(Status.SUPERSEDED, r.status)
        assertEquals(0, w[A].published.size)
        val s2 = FakeSigner()
        assertEquals(Status.SUPERSEDED, writer(twoRelays(), signer = s2).sync(listOf(addFeed()), isLive = { false }).status)
        assertEquals("checked before the signer is asked", 0, s2.signs)
        val s3 = FakeSigner()
        assertEquals(Status.SUPERSEDED, writer(twoRelays(), signer = s3).sync(listOf(addFeed()), mode = "private", userChose = true, isLive = { false }).status)
        assertEquals("nor asked to encrypt", 0, s3.encrypts)
        var committed = 0
        assertEquals(Status.PUBLISHED, writer(twoRelays()).sync(listOf(addFeed()), onCommit = { committed++ }).status)
        assertEquals(1, committed)
    }

    @Test fun `review 3 - the member's own batch of removals moves the copy, and the next heart is not a false card`() = go {
        val w = twoRelays()
        val store = MemStore()
        hold(w, feedsList(range(1, 6), 1000))
        visit(w, store)
        val r = writer(w, store).sync(listOf(3, 4, 5, 6).map { removeFeed(fid(it)) })
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(r.event!!.id, copyOf(store)!!.event.id)
        clock += 60
        assertEquals(Status.PUBLISHED, writer(w, store).sync(listOf(addFeed(fid(9)))).status)
    }

    @Test fun `review 5 - an answer is tied to the list it was asked about`() = go {
        val w = twoRelays()
        val asked = list(listOf(listOf("alt", ALT), listOf("visibility", "public"), listOf("i", fid(1))), enc(listOf(listOf("i", fid(10)), listOf("i", fid(11)))), 1000)
        hold(w, asked)
        val q = writer(w).sync(listOf(removeFeed(fid(1))))
        assertEquals(Status.MIXED_LIST, q.status)
        assertEquals(asked.id, q.event?.id)
        hold(w, list(listOf(listOf("alt", ALT), listOf("visibility", "private")), enc(range(1, 50).map { listOf("i", fid(it)) }), 1500))
        val r = writer(w).sync(listOf(removeFeed(fid(1))), mode = "public", userChose = true, expectEvent = q.event?.id)
        assertEquals(Status.LIST_CHANGED, r.status)
        assertEquals(0, w[A].published.size)
    }

    @Test fun `review 5 - the drop is found over an uncounted copy (downloads not ported)`() = go {
        val w = threeRelays()
        val store = MemStore()
        val secret = enc(range(10, 79).map { listOf("i", fid(it)) })
        saveCopy(store, pubWith(range(1, 5), secret, 1000), null)
        w[A].hold(feedsList(range(1, 41), 1500))
        w[B].hold(feedsList(listOf(1, 2), 2000)); w[C].hold(feedsList(listOf(1, 2), 2000))
        val f = writer(w, store, blind(), rel = R3).check()
        assertNotNull("the drop is found", f.shrunk)
    }

    @Test fun `review 5 - a list both shrunk and uncheckable says both`() = go {
        val w = threeRelays()
        val store = MemStore()
        saveCopy(store, pubWith(range(1, 40), "SEALED-B", 1000), null)
        w[A].hold(pubWith(range(1, 30), "SEALED-A", 1500))
        val now = pubWith(listOf(1, 2), "SEALED-B", 2000)
        w[B].hold(now); w[C].hold(now)
        val r = writer(w, store, blind(), R3).sync(listOf(removeFeed(fid(1))))
        assertEquals(r.toString().take(200), Status.SHRUNK, r.status)
        assertTrue(r.shrunk!!.alsoUncheckable)
        val after = writer(w, store, blind(), R3).sync(listOf(removeFeed(fid(1))), keep = listOf(Keep("shrunk", now.id, r.shrunk!!.from)))
        assertEquals(Status.UNCHECKABLE, after.status)
        val both = writer(w, store, blind(), R3).sync(listOf(removeFeed(fid(1))), keep = listOf(Keep("shrunk", now.id, r.shrunk!!.from), Keep("uncheckable", now.id)))
        assertEquals(Status.PUBLISHED, both.status)
    }

    @Test fun `review 6 - an old public-only version against a sealed half is uncheckable, Keep is its way out`() = go {
        val w = threeRelays()
        w[A].hold(feedsList(range(1, 3), 800))
        w[B].hold(pubWith(range(1, 3), "SEALED", 900))
        val now = pubWith(range(1, 4), "SEALED", 1000)
        w[C].hold(now)
        assertEquals(Status.UNCHECKABLE, writer(w, MemStore(), blind(), R3).sync(listOf(removeFeed(fid(4)))).status)
        assertEquals(Status.PUBLISHED, writer(w, MemStore(), blind(), R3).sync(listOf(removeFeed(fid(4))), keep = listOf(Keep("uncheckable", now.id))).status)
    }

    @Test fun `review 6 f_nonfirm - a public list sealed away on a fresh device is uncheckable, not published over`() = go {
        val w = threeRelays()
        w[A].hold(feedsList(range(1, 81), 800))
        w[B].hold(pubWith(listOf(1), "SEALED", 900))
        w[C].hold(pubWith(listOf(1, 2), "SEALED", 1000))
        assertEquals(Status.UNCHECKABLE, writer(w, MemStore(), blind(), R3).sync(listOf(removeFeed(fid(2)))).status)
        assertEquals(0, w[A].published.size)
    }

    @Test fun `review 6 - a shrink Keep answers the drop it saw - a larger drop is asked about again`() = go {
        val w = twoRelays()
        val store = MemStore()
        hold(w, feedsList(range(1, 81), 1000))
        visit(w, store)
        val wiped = feedsList(listOf(1, 2), 2000)
        hold(w, wiped)
        assertEquals(Status.SHRUNK, writer(w, store).sync(listOf(addFeed(fid(90))), keep = listOf(Keep("shrunk", wiped.id, 40))).status)
        assertEquals(Status.PUBLISHED, writer(w, store).sync(listOf(addFeed(fid(90))), keep = listOf(Keep("shrunk", wiped.id, 81))).status)
    }

    @Test fun `review 6 a_content_keep_wave - a Keep of one sealed version is not a Keep of another with the same bytes`() = go {
        val w = twoRelays()
        val store = MemStore()
        hold(w, pubWith(range(1, 40), "SEALED-1", 1000))
        visit(w, store, blind())
        val resealed = pubWith(range(1, 40), "SEALED-2", 2000)
        hold(w, resealed)
        val keep = listOf(Keep("uncheckable", resealed.id))
        assertEquals(Status.UNCHANGED, writer(w, store, blind()).sync(emptyList(), keep = keep).status)
        hold(w, pubWith(listOf(1, 2), "SEALED-2", 3000))
        val r = writer(w, store, blind()).sync(listOf(removeFeed(fid(1))), keep = keep)
        assertEquals(Status.SHRUNK, r.status)
        assertEquals(0, w[A].published.size)
    }

    @Test fun `review 6 - the needs-mode answer is tied to its list`() = go {
        val w = twoRelays()
        val both = list(listOf(listOf("alt", ALT), listOf("medium", "podcast"), listOf("i", FEED2), listOf("k", "podcast:guid")),
            encrypt("""[["medium","podcast"],["i","$ARTIST"]]"""), 1000)
        hold(w, both)
        val q = writer(w).sync(listOf(addFeed()))
        assertEquals(Status.NEEDS_MODE, q.status)
        assertEquals(both.id, q.event?.id)
        hold(w, list(listOf(listOf("alt", ALT), listOf("visibility", "private")), enc(range(1, 50).map { listOf("i", fid(it)) }), 1500))
        val r = writer(w).sync(listOf(addFeed()), mode = "public", userChose = true, expectEvent = q.event?.id)
        assertEquals(Status.LIST_CHANGED, r.status)
        assertEquals(0, w[A].published.size)
    }

    @Test fun `review 6 - too-large into an empty private half`() = go {
        val w = twoRelays()
        hold(w, list(listOf(listOf("alt", ALT), listOf("visibility", "private")), "", 1000))
        val r = writer(w).sync(range(1, 1100).map { addFeed(fid(it)) })
        assertEquals(r.toString().take(120), Status.TOO_LARGE, r.status)
    }

    @Test fun `review 5 - too-large counts what a batch adds`() = go {
        val w = twoRelays()
        val tags = mutableListOf<List<String>>()
        var n = 1
        while (Merge.plaintextBytes(Merge.encodePlaintext(tags + listOf(listOf("i", fid(n))))) <= 56_978) { tags += listOf("i", fid(n)); n++ }
        hold(w, list(listOf(listOf("alt", ALT), listOf("visibility", "private")), enc(tags), 1000))
        val r = writer(w).sync(range(100001, 100060).map { addFeed(fid(it)) })
        assertEquals(r.toString().take(120), Status.TOO_LARGE, r.status)
    }

    @Test fun `review 7 - p6 and p1 statuses (downloads not ported)`() = go {
        val w = threeRelays()
        w[A].hold(pubWith(range(1, 40), "SEALED-S", 1000))
        w[B].hold(feedsList(listOf(1, 2), 1500))
        w[C].hold(pubWith(listOf(1, 2), "SEALED-S", 2000))
        val r = writer(w, MemStore(), blind(), R3).sync(listOf(removeFeed(fid(1))))
        assertTrue(r.status.toString(), r.status == Status.UNCHECKABLE || r.status == Status.SHRUNK)
        val w2 = threeRelays()
        w2[A].hold(feedsList(range(1, 3), 500))
        val sealed = pubWith(range(1, 5), "SEALED-T", 2000)
        w2[B].hold(sealed); w2[C].hold(sealed)
        assertEquals(Status.UNCHECKABLE, writer(w2, MemStore(), blind(), R3).sync(listOf(removeFeed(fid(1)))).status)
    }

    @Test fun `review 7 p2 - an uncounted copy and a provably fuller version with the same sealed half (status and from)`() = go {
        val w = threeRelays()
        val store = MemStore()
        saveCopy(store, pubWith(range(1, 5), "SEALED-S", 1000), null)
        w[A].hold(pubWith(range(1, 40), "SEALED-S", 1500))
        val n = pubWith(listOf(1, 2), "SEALED-S", 2000)
        w[B].hold(n); w[C].hold(n)
        val r = writer(w, store, blind(), R3).sync(listOf(removeFeed(fid(1))))
        assertEquals(Status.SHRUNK, r.status)
        assertEquals(40, r.shrunk!!.from)
    }

    @Test fun `review 8 - a near-wipe never hides the 81 the card names (status and reference)`() = go {
        val w = threeRelays()
        val store = MemStore()
        val c = feedsList(range(1, 81), 1000)
        hold(w, c)
        visit(w, store, blind(), R3)
        w[A].hold(pubWith(range(1, 3), "SEALED", 1500))
        val n = feedsList(listOf(1, 2), 2000)
        w[B].hold(n); w[C].hold(n)
        val r = writer(w, store, blind(), R3).sync(listOf(removeFeed(fid(1))))
        assertEquals(Status.SHRUNK, r.status)
        assertEquals(c.id, r.shrunk!!.reference?.id)
    }

    @Test fun `review 8 - a 20 behind a sealed near-wipe is still found (downloads not ported)`() = go {
        val w = threeRelays()
        w[A].hold(feedsList(range(1, 20), 500))
        w[B].hold(pubWith(listOf(1, 2), "EMPTY-SEALED", 900))
        w[C].hold(feedsList(listOf(1, 2), 1000))
        val r = writer(w, MemStore(), blind(), R3).sync(listOf(removeFeed(fid(1))))
        assertTrue(r.status.toString(), r.status == Status.SHRUNK || r.status == Status.UNCHECKABLE)
        assertEquals(0, w.publishedCount())
    }

    @Test fun `review 8 p8a - a version with the same opened private half counts whole - no false card over 104`() = go {
        val w = threeRelays()
        val secret = enc(range(1, 100).map { listOf("i", fid(it)) })
        fun v(ns: List<Int>, at: Long) = list(listOf(listOf("alt", ALT), listOf("visibility", "private")) + ns.map { listOf("i", fid(it)) }, secret, at)
        w[A].hold(v(range(101, 110), 800))
        w[B].hold(v(range(101, 108), 900))
        w[C].hold(v(range(101, 104), 1000))
        val f = writer(w, MemStore(), rel = R3).check()
        assertNull(f.toString().take(200), f.shrunk)
        assertNotEquals(Status.SHRUNK, f.status)
    }

    // =================================================================================================================
    // Signer timeouts
    // =================================================================================================================

    @Test fun `review 2-3 - a signer that never answers times out, and is said as that`() = go {
        val t0 = System.currentTimeMillis()
        val r = writer(twoRelays(), signer = FakeSigner(onSign = { awaitCancellation() }), signerTimeoutMs = 50).sync(listOf(addFeed()))
        assertEquals(Status.SIGNER_TIMEOUT, r.status)
        assertTrue(System.currentTimeMillis() - t0 < 2000)
        val r2 = writer(twoRelays(), signer = FakeSigner(onEncrypt = { awaitCancellation() }), signerTimeoutMs = 50)
            .sync(listOf(addFeed()), mode = "private", userChose = true)
        assertEquals(Status.SIGNER_TIMEOUT, r2.status)
        val w3 = twoRelays()
        val store = MemStore()
        hold(w3, list(listOf(listOf("alt", ALT), listOf("visibility", "private")), enc(listOf(listOf("i", fid(1)), listOf("i", fid(2)))), 1000))
        visit(w3, store)
        hold(w3, list(listOf(listOf("alt", ALT), listOf("visibility", "private")), enc(listOf(listOf("i", fid(1)), listOf("i", fid(2)), listOf("i", fid(3)))), 2000))
        FavoritesWriter.forgetOpenedHalves()
        val r3 = writer(w3, store, FakeSigner(onDecrypt = { awaitCancellation() }), signerTimeoutMs = 50).sync(listOf(addFeed(fid(4))))
        assertEquals(Status.SIGNER_TIMEOUT, r3.status)
    }

    @Test fun `review 2 Q7 - a private list at the size limit says so`() = go {
        val w = twoRelays()
        val tags = mutableListOf(listOf("medium", "podcast"))
        var n = 1
        while (Merge.plaintextBytes(Merge.encodePlaintext(tags + listOf(listOf("i", fid(n))))) <= Merge.PRIVATE_PLAINTEXT_MAX) { tags += listOf("i", fid(n)); n++ }
        hold(w, list(listOf(listOf("alt", ALT), listOf("visibility", "private")), enc(tags), 1000))
        val r = writer(w).sync(listOf(addFeed(fid(99999))))
        assertEquals(r.toString().take(120), Status.TOO_LARGE, r.status)
    }

    @Test fun `review 2 Q8 - an opened private half is remembered per member, never across accounts`() = go {
        val secret = enc(listOf(listOf("i", fid(13))))
        val w = twoRelays()
        hold(w, list(listOf(listOf("alt", ALT), listOf("visibility", "private")), secret, 1000))
        assertEquals(Status.UNCHANGED, writer(w).check().status)
        val k2 = Key("someone-else-2")
        val w2 = twoRelays()
        hold(w2, k2.sign(Merge.KIND, listOf(listOf("visibility", "private")), secret, 1000))
        // Observable here: had B been handed A's opened half, the add would go through instead of PRIVATE_UNREAD.
        val b = writer(w2, MemStore(), FakeSigner(key = k2, onDecrypt = { throw IllegalStateException("not yours") }), pubkey = k2.pk)
        assertEquals(Status.UNCHANGED, b.check().status)
        assertEquals(Status.PRIVATE_UNREAD, b.sync(listOf(addFeed())).status)
    }

    @Test fun `after Keep, the older fuller versions a relay still stores do not raise the card again`() = go {
        val w = twoRelays()
        val store = MemStore()
        w[A].hold(feedsList(range(1, 81), 1000))
        val pruned = feedsList(range(1, 30), 2000)
        w[B].hold(pruned)
        val shr = writer(w, store).sync(emptyList())
        assertEquals(Status.SHRUNK, shr.status)
        val kept = writer(w, store).sync(emptyList(), keep = listOf(Keep("shrunk", pruned.id, shr.shrunk!!.from)))
        assertEquals(Status.UNCHANGED, kept.status)
        assertEquals(pruned.id, copyOf(store)!!.event.id)
        assertEquals("nothing older than the copy counts", Status.PUBLISHED, writer(w, store).sync(listOf(addFeed(fid(99)))).status)
    }

    @Test fun `a private list wiped on a device with no copy is caught by opening the older version`() = go {
        val w = twoRelays()
        val secret = Merge.encodePlaintext(listOf(listOf("medium", "podcast")) + range(1, 10).map { listOf("i", fid(it)) })
        w[A].hold(list(listOf(listOf("alt", ALT), listOf("visibility", "private")), encrypt("$secret  "), 1000))
        w[B].hold(feedsList(listOf(1), 2000))
        val r = writer(w).sync(listOf(addFeed(fid(2))))
        assertEquals(Status.SHRUNK, r.status)
        assertEquals(listOf<Any>(10, 1, true), listOf(r.shrunk!!.from, r.shrunk!!.to, r.shrunk!!.whole))
    }

    @Test fun `a future-dated list never becomes the copy, so it cannot lock the member out later`() = go {
        val w = twoRelays()
        val store = MemStore()
        val f = feedsList(listOf(1, 2), clock + 86400)
        hold(w, f)
        assertEquals(Status.FUTURE_LIST, writer(w, store).sync(listOf(addFeed(fid(3)))).status)
        assertNull(copyOf(store))
        saveCopy(store, f, 2)
        val w2 = twoRelays()
        hold(w2, feedsList(listOf(1, 2), 1000))
        val r2 = writer(w2, store).sync(listOf(addFeed(fid(3))))
        assertEquals(r2.toString().take(160), Status.PUBLISHED, r2.status)
    }

    @Test fun `the timestamp - one past the newest read when this clock is behind, refused past fifteen minutes ahead`() = go {
        val w = twoRelays()
        val ahead = feedsList(listOf(1), clock + 100)
        hold(w, ahead)
        val r = writer(w).sync(listOf(addFeed(fid(2))))
        assertEquals(Status.PUBLISHED, r.status)
        assertEquals(ahead.createdAt + 1, r.event!!.createdAt)
        val w2 = twoRelays()
        hold(w2, feedsList(listOf(1), clock + 2000))
        assertEquals(Status.FUTURE_LIST, writer(w2).sync(listOf(addFeed(fid(2)))).status)
        assertEquals(0, w2[A].published.size)
    }

    @Test fun `NIP-73 hint forms - an add or remove beside a hinted tag is not would-drop`() = go {
        val hinted = listOf(listOf("i", "podcast:item:guid:yyyy", "https://example.com/ep"), listOf("i", FEED, ITEM, "https://example.com/x"), listOf("i", FEED2, ""))
        suspend fun run(c: Change): FavoritesWriter.Result {
            val w = twoRelays()
            hold(w, list(listOf(listOf("alt", ALT), listOf("visibility", "public"), listOf("medium", "podcast")) + hinted, "", 1000))
            return writer(w).sync(listOf(c))
        }
        val add = run(addFeed(fid(1)))
        assertEquals(add.toString().take(200), Status.PUBLISHED, add.status)
        val rmItem = run(Change(false, "item", feedId = FEED, itemId = ITEM))
        assertEquals(rmItem.toString().take(200), Status.PUBLISHED, rmItem.status)
        assertFalse(iTags(rmItem.event!!).any { it.getOrNull(2) == ITEM })
        val rmFeed = run(removeFeed(FEED2))
        assertEquals(rmFeed.toString().take(200), Status.PUBLISHED, rmFeed.status)
        assertFalse(iTags(rmFeed.event!!).any { it.getOrNull(1) == FEED2 })
    }

    // =================================================================================================================
    // The stores and the publish set
    // =================================================================================================================

    @Test fun `the baseline store - malformed is empty, the mode is only ever public, private or null`() {
        val store = MemStore()
        val wr = writer(twoRelays(), store)
        store.put("ob-fav-baseline:$pk", "{not json")
        assertEquals(Merge.Baseline(emptyList(), emptyList()), wr.loadBaseline())
        store.put("ob-fav-baseline:$pk", """{"public":["x",5],"private":"no"}""")
        assertEquals(Merge.Baseline(listOf("x"), emptyList()), wr.loadBaseline())
        wr.saveMode("private"); assertEquals("private", wr.loadMode())
        wr.saveMode("whatever"); assertNull(wr.loadMode())
    }

    @Test fun `the publish set covers every relay BMB and StableKraft read that accepts the kind`() {
        assertEquals(
            listOf(
                "wss://relay.onlyboosts.social",
                "wss://nos.lol", "wss://relay.damus.io", "wss://relay.primal.net", "wss://relay.ditto.pub", "wss://relay.snort.social",
            ),
            FavoritesWriter.PUBLISH_RELAYS,
        )
        assertFalse("wss://theforest.nostr1.com" in FavoritesWriter.PUBLISH_RELAYS)
        assertFalse("wss://relay.fountain.fm" in FavoritesWriter.PUBLISH_RELAYS)
        assertFalse("wss://relay.mostr.pub" in FavoritesWriter.PUBLISH_RELAYS)
    }

    @Test fun `the publish goes to the publish set plus the member's write relays, normalized and deduplicated`() = go {
        val mine = FakeRelay()
        val w = World(mapOf(A to FakeRelay(), B to FakeRelay(), "wss://mine" to mine))
        val relayList = member.sign(10002, listOf(listOf("r", "wss://Mine/"), listOf("r", "wss://a")), "", 1)
        w[A].hold(relayList); w[B].hold(relayList)
        assertEquals(Status.PUBLISHED, writer(w).sync(listOf(addFeed())).status)
        assertEquals(listOf(listOf(A, B, "wss://mine")), w.publishCalls)
    }

    // =================================================================================================================
    // Coordinator review (2026-12-12): the floor comes from what the screen showed; the signer's answers are checked
    // =================================================================================================================

    /**
     * The display's read handed to [FavoritesWriter.observe], as refreshFavorites does after FavoritesRepository.load
     * (which needs Android and the network, so the hand-off is driven here with the same RelayReader.Result).
     */
    private suspend fun display(w: World, store: MemStore, rel: List<String> = R3, signer: FavoritesWriter.Signer? = FakeSigner(), opened: Map<String, String> = emptyMap()) =
        writer(w, store, signer, rel).observe(w.read(rel, pk, Merge.KIND, emptyList()), emptyList(), opened)

    /** A signer that fails the test if it is ever put on screen. */
    private fun noPrompts() = object : FavoritesWriter.Signer {
        override val canDecrypt = true
        override suspend fun decrypt(ciphertext: String, prompt: Boolean): String? { assertFalse("a display read prompted", prompt); return null }
        override suspend fun encrypt(plaintext: String): String? = error("a display read encrypted")
        override suspend fun sign(template: Template): NostrEvent? = error("a display read signed")
    }

    private suspend fun wipeAfterDisplay(): Pair<FavoritesWriter.Result, World> {
        val a = FakeRelay(); val b = FakeRelay()
        val full = feedsList(range(1, 40), 1000)
        a.hold(full); b.hold(full)
        val store = MemStore()
        assertEquals(Status.UNCHANGED, display(World(mapOf(A to a, B to b, C to FakeRelay().also { it.hold(full) })), store).status)
        val wiped = feedsList(listOf(1, 2), 2000)
        a.hold(wiped); b.hold(wiped)
        val press = World(mapOf(A to a, B to b, C to FakeRelay(mode = "hang")))
        return writer(press, store, rel = R3).sync(listOf(addFeed(fid(90)))) to press
    }

    @Test fun `review floor - the first press after the list was displayed is refused over a wipe`() = go {
        val (r, w) = wipeAfterDisplay()
        assertEquals(Status.SHRUNK, r.status)
        assertEquals(40, r.shrunk!!.from)
        assertEquals(0, w[A].published.size)
    }

    @Test fun `review floor - a stale press read keeps the newer entry the phone displayed`() = go {
        val a = FakeRelay(); val b = FakeRelay(); val c = FakeRelay()
        a.hold(feedsList(range(1, 10), 1000)); b.hold(feedsList(range(1, 10), 1000))
        c.hold(feedsList(range(1, 11), 2000))
        val store = MemStore()
        display(World(mapOf(A to a, B to b, C to c)), store)
        val press = World(mapOf(A to a, B to b, C to FakeRelay(mode = "hang")))
        val r = writer(press, store, rel = R3).sync(listOf(addFeed(fid(12))))
        assertEquals(Status.PUBLISHED, r.status)
        assertTrue(idsOf(r.event!!).contains(fid(11)))
    }

    @Test fun `review floor - a display read never prompts, and a private half it could not open is kept uncounted`() = go {
        val w = threeRelays()
        hold(w, pubWith(range(1, 3), enc(listOf(listOf("i", fid(9)))), 1000))
        val store = MemStore()
        display(w, store, signer = noPrompts())
        val copy = copyOf(store)!!
        assertNull(copy.total)
        assertNull(writer(w, store).highWater())
    }

    @Test fun `review floor - a private half the display opened is counted and raises the high-water mark`() = go {
        val w = threeRelays()
        val content = enc(listOf(listOf("i", fid(8)), listOf("i", fid(9))))
        hold(w, pubWith(range(1, 3), content, 1000))
        val store = MemStore()
        display(w, store, signer = noPrompts(), opened = mapOf(content to Merge.encodePlaintext(listOf(listOf("i", fid(8)), listOf("i", fid(9))))))
        assertEquals(5, copyOf(store)!!.total)
        assertEquals(5, writer(w, store).highWater())
    }

    @Test fun `review floor - a display read that is shrunk against the copy does not move it`() = go {
        val w = threeRelays()
        hold(w, feedsList(range(1, 20), 1000))
        val store = MemStore()
        display(w, store)
        hold(w, feedsList(listOf(1), 2000))
        assertEquals(Status.SHRUNK, display(w, store).status)
        assertEquals(1000, copyOf(store)!!.event.createdAt)
    }

    @Test fun `review floor - an untrusted display read saves nothing`() = go {
        val w = World(mapOf(A to FakeRelay().also { it.hold(feedsList(range(1, 3), 1000)) }, B to FakeRelay(mode = "unreachable"), C to FakeRelay(mode = "unreachable")))
        val store = MemStore()
        assertEquals(Status.DEGRADED, display(w, store).status)
        assertNull(copyOf(store))
    }

    @Test fun `review signer - an error message in place of ciphertext is never published`() = go {
        val w = twoRelays()
        hold(w, pubWith(range(1, 2), enc(listOf(listOf("i", fid(9)))), 1000))
        val signer = FakeSigner(onEncrypt = { "Could not decrypt the message" })
        val r = writer(w, MemStore(), signer).sync(listOf(Change(add = true, kind = "feed", id = fid(10), medium = "podcast")), mode = "private", userChose = true)
        assertEquals(Status.NO_NIP44, r.status)
        assertEquals(0, signer.signs)
        assertEquals(0, w[A].published.size)
    }

    @Test fun `review signer - ciphertext of something else is never published`() = go {
        val w = twoRelays()
        hold(w, pubWith(range(1, 2), enc(listOf(listOf("i", fid(9)))), 1000))
        val signer = FakeSigner(onEncrypt = { encrypt("[]") })
        val r = writer(w, MemStore(), signer).sync(listOf(Change(add = true, kind = "feed", id = fid(10), medium = "podcast")), mode = "private", userChose = true)
        assertEquals(Status.NO_NIP44, r.status)
        assertEquals(0, w[A].published.size)
    }

    @Test fun `review signer - after a timeout nothing more is asked of the signer in that cycle`() = go {
        val w = twoRelays()
        hold(w, pubWith(range(1, 2), enc(listOf(listOf("i", fid(9)))), 1000))
        val signer = FakeSigner(onDecrypt = { awaitCancellation() })
        val r = writer(w, MemStore(), signer, signerTimeoutMs = 50).sync(listOf(removeFeed(fid(1))))
        assertEquals(Status.SIGNER_TIMEOUT, r.status)
        assertEquals(1, signer.decrypts)
        assertEquals(0, signer.encrypts)
        assertEquals(0, signer.signs)
    }

    @Test fun `review signer - the shape check`() {
        assertFalse(FavoritesWriter.looksLikeNip44("Could not decrypt the message"))
        assertFalse(FavoritesWriter.looksLikeNip44(""))
        assertFalse(FavoritesWriter.looksLikeNip44(Base64.getEncoder().encodeToString(ByteArray(120) { 1 })))
        assertFalse(FavoritesWriter.looksLikeNip44(Base64.getEncoder().encodeToString(byteArrayOf(2) + ByteArray(60))))
        assertTrue(FavoritesWriter.looksLikeNip44(Base64.getEncoder().encodeToString(byteArrayOf(2) + ByteArray(98))))
    }

    private companion object {
        const val A = "wss://a"
        const val B = "wss://b"
        const val C = "wss://c"
        val R3 = listOf(A, B, C)
        const val ALT = "PC 2.0 Favorites"
        const val FEED = "podcast:guid:aaaaaaaa-0000-0000-0000-000000000001"
        const val FEED2 = "podcast:guid:bbbbbbbb-0000-0000-0000-000000000002"
        const val ITEM = "podcast:item:guid:aaaaaaaa-1111-0000-0000-000000000001"
        const val ARTIST = "podcast:publisher:guid:cccccccc-0000-0000-0000-000000000003"
    }

    // -- The site's brokenWriter checks: a merge that breaks on purpose, under the shipped writer ------------------

    @Test fun `review 2 the disclosure check is wired - a merge that moves a private entry public gets nothing signed`() = go {
        val w = twoRelays()
        val secret = enc(listOf(listOf("medium", "podcast"), listOf("i", fid(77)), listOf("i", fid(78))))
        hold(w, list(listOf(listOf("alt", "PC 2.0 Favorites"), listOf("visibility", "private")), secret, 1000))
        val signer = FakeSigner()
        val r = writer(w, MemStore(), signer, breakPublish = { it.copy(tags = it.tags + listOf(listOf("i", fid(77)))) }).sync(listOf(addFeed(fid(79))))
        assertEquals(Status.WOULD_DISCLOSE, r.status)
        assertEquals(0, signer.signs)
        assertEquals(0, w[A].published.size)
    }

    @Test fun `the pre-sign check is wired - a merge that drops an entry gets nothing signed`() = go {
        val w = twoRelays()
        hold(w, feedsList(range(1, 5), 1000))
        val signer = FakeSigner()
        val r = writer(w, MemStore(), signer, breakPublish = { p ->
            val i = p.tags.indexOfFirst { it.getOrNull(0) == "i" }
            p.copy(tags = p.tags.filterIndexed { j, _ -> j != i })
        }).sync(listOf(addFeed(fid(6))))
        assertEquals(Status.WOULD_DROP, r.status)
        assertEquals(1, r.count)
        assertEquals(0, signer.signs)
        assertEquals(0, w[A].published.size)
    }

    @Test fun `review the other half - a merge that drops the ADD gets nothing signed either`() = go {
        val w = twoRelays()
        hold(w, feedsList(range(1, 5), 1000))
        val store = MemStore()
        val r = writer(w, store, breakPublish = { p -> p.copy(tags = p.tags.filter { it.getOrNull(1) != fid(6) }) }).sync(listOf(addFeed(fid(6))))
        assertEquals(Status.NOT_APPLIED, r.status)
        assertEquals(0, w[A].published.size)
        assertEquals(5, copyOf(store)!!.event.tags.count { it.getOrNull(0) == "i" })
    }

    @Test fun `a store that fails after the publish landed still reports PUBLISHED with the event`() = go {
        val w = twoRelays()
        hold(w, feedsList(range(1, 3), 1000))
        var landed = false
        val store = object : FavoritesWriter.Store {
            val m = MemStore()
            override fun get(key: String) = m.get(key)
            override fun put(key: String, value: String?) { if (landed) error("disk full") else m.put(key, value) }
        }
        val wr = FavoritesWriter(
            FavoritesWriter.Deps(
                pubkey = pk, store = store, signer = FakeSigner(),
                read = { p, extra -> w.read(listOf(A, B), p, Merge.KIND, extra) },
                writeRelays = { p -> w.writeRelays(listOf(A, B), p) },
                publish = { ev, urls -> w.publish(ev, urls).also { landed = it.landed } },
                nowMs = { clock * 1000 }, publishRelays = listOf(A, B),
            ),
        )
        val r = wr.sync(listOf(addFeed(fid(4))))
        assertEquals(Status.PUBLISHED, r.status)
        assertTrue(r.event != null)
    }
}
