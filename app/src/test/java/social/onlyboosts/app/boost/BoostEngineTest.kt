package social.onlyboosts.app.boost

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rules that keep a recipient from being paid twice, against a fake wallet and a fake Lightning server.
 * Nothing here reaches the network.
 */
class BoostEngineTest {
    // A real-shaped invoice for 100,000 sats (from boost-vectors.json), and its payment hash.
    private val inv100k = "lnbc1m1reegwtcdq2m0h53lq6hspp5vpmc2zhv3ee5kdqhrx40cj09l6l2l0w94hv6787ksh2wf8ms5j9csp5g6felf99uee8gzt0pzjw7eg7qf4l0mztmmt7u7ts460xxkmafd5q4fn6x6xrt282fe3klgejnznfwfhyc567gpmlnewh8jasapumnvfxmeltlcvpfx3vp4a4eh0maxu239k25cckxu8883ajfw0xzgzpl6e2245ddv"
    private val hash100k = "6077850aec8e734b341719aafc49e5febeafbdc5add9af1fd685d4e49f70a48b"
    private val node = "02" + "ab".repeat(32)

    private class FakeWallet : BoostWallet {
        var invoiceAnswer: suspend () -> String? = { "pre" }
        var keysendAnswer: suspend () -> String? = { "pre" }
        var lookupAnswer = "unknown"
        var keysend = false
        val invoicesPaid = mutableListOf<String>()
        var keysendCalls = 0
        var unsupportedNoted = false
        val seenAtPay = mutableListOf<Leg?>()
        var lastLeg: Leg? = null
        var lastTlv: List<Boostagram.Tlv>? = null
        override suspend fun payInvoice(invoice: String): String? { seenAtPay += lastLeg; invoicesPaid += invoice; return invoiceAnswer() }
        override suspend fun payKeysend(amountMsat: Long, pubkey: String, preimageHex: String, tlv: List<Boostagram.Tlv>): String? {
            seenAtPay += lastLeg; keysendCalls++; lastTlv = tlv; return keysendAnswer()
        }
        override suspend fun lookup(paymentHash: String) = lookupAnswer
        override suspend fun canKeysend() = keysend
        override fun noteKeysendUnsupported() { unsupportedNoted = true }
    }

    private fun server(invoice: String = inv100k, callback: String = "https://ln.example.com/cb", keysendDoc: String? = null) = HttpGet { url, _, _ ->
        when {
            url.startsWith("https://ln.example.com/.well-known/lnurlp/") ->
                HttpGet.Response(200, """{"callback":"$callback","minSendable":1000,"maxSendable":1000000000000,"commentAllowed":100,"tag":"payRequest"}""")
            url.startsWith("https://ln.example.com/.well-known/keysend/") ->
                if (keysendDoc != null) HttpGet.Response(200, keysendDoc) else HttpGet.Response(404, null)
            url.startsWith(callback) -> HttpGet.Response(200, """{"pr":"$invoice","routes":[]}""")
            else -> HttpGet.Response(404, null)
        }
    }

    private fun engine(w: FakeWallet, http: HttpGet = server()) =
        BoostEngine(w, Lnurl(http), KeysendLookup(http), log = {})

    private val ctx = BoostEngine.Context(
        message = "great song", senderName = "tester", senderPubkey = "",
        meta = BoostMeta("Album", "Song", "feedguid", "itemguid", "https://feed.example/rss"),
        boost = BoostIdentity("uuid-1", 100_000, 100.0),
    )
    private val addr = Recipient("Artist", "lnaddress", "artist@ln.example.com", 100.0, null, null)

    private suspend fun pay(w: FakeWallet, http: HttpGet = server(), recipients: List<Recipient> = listOf(addr), total: Long = 100_000): List<Leg> =
        engine(w, http).pay(recipients, recipients.sumOf { it.splitWeight }, total, ctx) { w.lastLeg = it }

    @Test fun anInvoicePaidIsPaidAndItsHashWasOnTheLegBeforeTheWalletSawIt() = runBlocking {
        val w = FakeWallet()
        val legs = pay(w)
        assertEquals(LegStatus.PAID, legs[0].status)
        assertEquals(listOf(inv100k), w.invoicesPaid)
        val atPay = w.seenAtPay.single()!!
        assertEquals(LegStatus.PAYING, atPay.status)
        assertEquals(hash100k, atPay.paymentHash)
    }

    @Test fun aReplyTimeoutIsUncertainEvenIfItsTextLooksLikeADecline() = runBlocking {
        val w = FakeWallet().apply { invoiceAnswer = { throw RuntimeException("FAILURE_REASON_NO_ROUTE (reply timeout)") } }
        val legs = pay(w)
        assertEquals(LegStatus.UNCERTAIN, legs[0].status)
        assertEquals(1, w.invoicesPaid.size)
    }

    @Test fun theWalletsOwnCleanDeclineIsFailed() = runBlocking {
        val w = FakeWallet().apply { invoiceAnswer = { throw WalletRefused("FAILURE_REASON_NO_ROUTE") } }
        assertEquals(LegStatus.FAILED, pay(w)[0].status)
    }

    @Test fun aFailedSplitsLogLineSaysWhy() = runBlocking {
        val w = FakeWallet().apply { invoiceAnswer = { throw WalletRefused("FAILURE_REASON_NO_ROUTE") } }
        val lines = mutableListOf<String>()
        val http = server()
        BoostEngine(w, Lnurl(http), KeysendLookup(http), log = { lines += it }).pay(listOf(addr), 100.0, 100_000, ctx) { w.lastLeg = it }
        val line = lines.single { it.startsWith("leg 1/1") }
        assertTrue(line, line.contains("→ FAILED in ") && line.endsWith(": FAILURE_REASON_NO_ROUTE"))
        // A paid split's line is as before, with no reason.
        val paid = mutableListOf<String>()
        BoostEngine(FakeWallet(), Lnurl(http), KeysendLookup(http), log = { paid += it }).pay(listOf(addr), 100.0, 100_000, ctx) { }
        assertTrue(paid.toString(), paid.single { it.startsWith("leg 1/1") }.substringAfter("→ ").let { it.startsWith("PAID") && ':' !in it })
    }

    @Test fun anUncleanRefusalAsksTheWalletAndBelievesOnlyAnExplicitAnswer() = runBlocking {
        val w = FakeWallet().apply { invoiceAnswer = { throw WalletRefused("internal error") }; lookupAnswer = "settled" }
        assertEquals(LegStatus.PAID, pay(w)[0].status)
        val w2 = FakeWallet().apply { invoiceAnswer = { throw WalletRefused("internal error") }; lookupAnswer = "failed" }
        assertEquals(LegStatus.FAILED, pay(w2)[0].status)
        val w3 = FakeWallet().apply { invoiceAnswer = { throw WalletRefused("internal error") }; lookupAnswer = "pending" }
        assertEquals(LegStatus.UNCERTAIN, pay(w3)[0].status)
    }

    @Test fun anInvoiceForTheWrongAmountIsNeverPaid() = runBlocking {
        val w = FakeWallet()
        val legs = pay(w, total = 21)
        assertEquals(LegStatus.FAILED, legs[0].status)
        assertTrue(legs[0].noInvoice)
        assertTrue(w.invoicesPaid.isEmpty())
    }

    @Test fun aCallbackOnAnotherDomainIsRefusedBeforeAnyPayment() = runBlocking {
        val w = FakeWallet()
        val legs = pay(w, server(callback = "https://evil.example.net/cb"))
        assertEquals(LegStatus.FAILED, legs[0].status)
        assertTrue(w.invoicesPaid.isEmpty())
    }

    @Test fun oneFailingSplitNeverStopsTheOthers() = runBlocking {
        val w = FakeWallet()
        val bad = Recipient("Nobody", "lnaddress", "x@nowhere.example.org", 50.0, null, null)
        val legs = pay(w, recipients = listOf(bad, addr.copy(splitWeight = 50.0)), total = 200_000)
        assertEquals(LegStatus.FAILED, legs[0].status)
        assertEquals(LegStatus.PAID, legs[1].status)
    }

    @Test fun aKeysendSplitCarriesItsBoostagramAndHashFirst() = runBlocking {
        val w = FakeWallet()
        val legs = pay(w, recipients = listOf(Recipient("Node", "node", node, 100.0, "696969", "abc")))
        assertEquals(LegStatus.PAID, legs[0].status)
        assertEquals(1, w.keysendCalls)
        assertNotNull(w.seenAtPay.single()!!.paymentHash)
    }

    /** The site's boostagram carries the note's link as `boost_link` (OB-web, 2026-12-15); with no title, neither has one. */
    @Test fun aKeysendBoostagramCarriesTheSongsPageOnlyWhenTheSongHasATitle() = runBlocking {
        fun json(w: FakeWallet): String {
            val hex = w.lastTlv!!.single { it.type == Boostagram.TLV_BOOSTAGRAM }.valueHex
            return String(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray(), Charsets.UTF_8)
        }
        val node1 = listOf(Recipient("Node", "node", node, 100.0, null, null))
        val w = FakeWallet()
        engine(w).pay(node1, 100.0, 100_000, ctx) { w.lastLeg = it }
        assertTrue(json(w), json(w).contains("\"boost_link\":\"https://onlyboosts.social/episode/itemguid\""))
        val untitled = FakeWallet()
        engine(untitled).pay(node1, 100.0, 100_000, BoostEngine.Context(ctx.message, ctx.senderName, ctx.senderPubkey, ctx.meta.copy(episodeTitle = ""), ctx.boost)) { untitled.lastLeg = it }
        assertFalse(json(untitled), json(untitled).contains("boost_link"))
    }

    private val ksDoc = """{"status":"OK","tag":"keysend","pubkey":"$node","customData":[{"customKey":"696969","customValue":"xyz"}]}"""

    @Test fun aCleanlyDeclinedUpgradeFallsBackToTheInvoiceOnce() = runBlocking {
        val w = FakeWallet().apply { keysend = true; keysendAnswer = { throw WalletRefused("pay_keysend: method not implemented") } }
        val legs = pay(w, server(keysendDoc = ksDoc))
        assertEquals(LegStatus.PAID, legs[0].status)
        assertTrue(legs[0].keysendFellBack)
        assertTrue(w.unsupportedNoted)
        assertEquals(1, w.keysendCalls)
        assertEquals(1, w.invoicesPaid.size)
    }

    @Test fun anAmbiguousUpgradeIsUncertainAndNeverFallsBack() = runBlocking {
        val w = FakeWallet().apply { keysend = true; keysendAnswer = { throw RuntimeException("reply timeout") } }
        val legs = pay(w, server(keysendDoc = ksDoc))
        assertEquals(LegStatus.UNCERTAIN, legs[0].status)
        assertTrue(w.invoicesPaid.isEmpty())
        assertFalse(legs[0].keysendFellBack)
    }

    @Test fun aWalletWithoutKeysendIsNeverUpgraded() = runBlocking {
        val w = FakeWallet().apply { keysend = false }
        val legs = pay(w, server(keysendDoc = ksDoc))
        assertEquals(LegStatus.PAID, legs[0].status)
        assertEquals(0, w.keysendCalls)
    }

    @Test fun fountainAddressesAreNeverUpgraded() {
        assertTrue(KeysendRules.isLnurlOnlyAddress("someone@fountain.fm"))
    }
}
