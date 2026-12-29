package social.onlyboosts.app.boost

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import social.onlyboosts.app.nostr.NostrEvent

/**
 * The boost window's rules after the press: one note per boost, the pre-signed note only when it is still
 * true, Retry only where nothing went out. A fake wallet and a fake Lightning server; virtual time.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BoostSessionTest {
    private val inv100k = "lnbc1m1reegwtcdq2m0h53lq6hspp5vpmc2zhv3ee5kdqhrx40cj09l6l2l0w94hv6787ksh2wf8ms5j9csp5g6felf99uee8gzt0pzjw7eg7qf4l0mztmmt7u7ts460xxkmafd5q4fn6x6xrt282fe3klgejnznfwfhyc567gpmlnewh8jasapumnvfxmeltlcvpfx3vp4a4eh0maxu239k25cckxu8883ajfw0xzgzpl6e2245ddv"

    private class Wallet : BoostWallet {
        /** Per address host: what paying its invoice does. Default: paid. */
        var answer: (Int) -> String? = { "pre" }
        var lookupAnswer = "unknown"
        var calls = 0
        override suspend fun payInvoice(invoice: String): String? = answer(calls++)
        override suspend fun payKeysend(amountMsat: Long, pubkey: String, preimageHex: String, tlv: List<Boostagram.Tlv>) = "pre"
        override suspend fun lookup(paymentHash: String) = lookupAnswer
        override suspend fun canKeysend() = false
        override fun noteKeysendUnsupported() {}
    }

    private class Notes : NoteSink {
        val signed = mutableListOf<Boostagram.Note>()
        val published = mutableListOf<NostrEvent>()
        var signs = true
        override suspend fun sign(note: Boostagram.Note): NostrEvent? {
            signed += note
            return if (signs) NostrEvent("id${signed.size}", "pk", 0, 1, note.tags, note.content, "sig") else null
        }
        override suspend fun publish(event: NostrEvent): Boolean { published += event; return true }
    }

    /** Every address host answers with the same 100,000-sat invoice; a host named "bad" answers 404. */
    private val http = HttpGet { url, _, _ ->
        val host = url.removePrefix("https://").substringBefore('/')
        when {
            host.startsWith("bad") -> HttpGet.Response(404, null)
            url.contains("/.well-known/lnurlp/") ->
                HttpGet.Response(200, """{"callback":"https://$host/cb","minSendable":1000,"maxSendable":1000000000000,"commentAllowed":0}""")
            url.startsWith("https://$host/cb") -> HttpGet.Response(200, """{"pr":"$inv100k"}""")
            else -> HttpGet.Response(404, null)
        }
    }

    private val meta = BoostMeta("Album", "Song", "fg", "ig", "https://feed.example/rss")
    private fun r(host: String) = Recipient(host, "lnaddress", "artist@$host.example.com", 50.0, null, null)

    private class Rig(val session: BoostSession, val wallet: Wallet, val notes: Notes)

    private fun TestScope.rig(
        recipients: List<Recipient> = listOf(r("a"), r("b")),
        route: NoteRoute = NoteRoute.DONOR,
        wallet: Wallet = Wallet(),
        notes: Notes = Notes(),
        journal: (BoostIdentity, List<Leg?>) -> Unit = { _, _ -> },
    ): Rig {
        val now = { testScheduler.currentTime }
        val engine = BoostEngine(wallet, Lnurl(http), KeysendLookup(http, now), now = now, log = {})
        val s = BoostSession(engine, notes, recipients, recipients.sumOf { it.splitWeight }, meta, route,
            message = "nice", gif = null, senderName = "", senderPubkey = "", journal = journal,
            dispatcher = StandardTestDispatcher(testScheduler), log = {})
        return Rig(s, wallet, notes)
    }

    @Test fun aCleanBoostPublishesThePreSignedNoteOnceAndSignsNothingAfter() = runTest {
        val g = rig()
        g.session.start(200_000); advanceUntilIdle()
        val s = g.session.state.value
        assertEquals(BoostPhase.DONE, s.phase)
        assertEquals(ShareState.SHARED, s.shareState)
        assertEquals(1, g.notes.signed.size)        // the press, and only the press
        assertEquals(1, g.notes.published.size)
        assertTrue(g.notes.signed[0].content.contains("Just boosted 200,000 sats"))
        g.session.share(); advanceUntilIdle()
        assertEquals(1, g.notes.published.size)    // one note per boost, ever
    }

    @Test fun aSplitOwedNothingIsNeverListedOrPaid() = runTest {
        val zero = Recipient("z", "lnaddress", "artist@z.example.com", 0.0, null, null)
        val seen = mutableListOf<LegStatus?>()
        val g = rig(recipients = listOf(r("a"), zero), journal = { _, legs -> seen += legs[1]?.status })
        g.session.start(100_000); advanceUntilIdle()
        val s = g.session.state.value
        assertEquals(LegStatus.PAID, s.legs[0]!!.status)
        assertEquals(LegStatus.SKIPPED, s.legs[1]!!.status)
        assertTrue(seen.toString(), seen.none { it == LegStatus.PENDING || it == LegStatus.PAYING })
    }

    @Test fun aSongWithMoreSplitsThanTheMinimumNeedsASatForEach() = runTest {
        val g = rig(recipients = (1..30).map { r("h$it") })
        assertEquals(null, g.session.start(25))
        assertEquals("This boost pays 30 splits, so the minimum boost is 30 sats: at least one for each.", g.session.state.value.error)
        assertEquals(BoostPhase.FORM, g.session.state.value.phase)
    }

    @Test fun aFailedSplitHoldsTheNoteAndThePressSignsAFreshShortOne() = runTest {
        val g = rig(recipients = listOf(r("a"), r("bad")))
        g.session.start(200_000); advanceUntilIdle()
        val s = g.session.state.value
        assertEquals(LegStatus.FAILED, s.legs[1]!!.status)
        assertEquals(ShareState.IDLE, s.shareState)   // a failed split gets the button, not an auto-post
        assertTrue(g.notes.published.isEmpty())
        g.session.chooseFigure("paid")
        g.session.share(); advanceUntilIdle()
        assertEquals(2, g.notes.signed.size)          // the pre-signed full note was not used
        val posted = g.notes.signed[1].content
        assertTrue(posted, posted.contains("Just boosted 100,000 sats"))
        assertTrue(posted, posted.contains("⚠️ 1 of 2 splits paid"))
        assertEquals(1, g.notes.published.size)
    }

    @Test fun retryIsForFailedAloneAndNeverAfterAQrInvoice() = runTest {
        val w = Wallet().apply { answer = { n -> if (n == 0) throw WalletRefused("FAILURE_REASON_NO_ROUTE") else throw RuntimeException("timeout") } }
        val g = rig(recipients = listOf(r("a"), r("b")), wallet = w)
        g.session.start(200_000); advanceUntilIdle()
        val s = g.session.state.value
        assertEquals(LegStatus.FAILED, s.legs[0]!!.status)
        assertEquals(LegStatus.UNCERTAIN, s.legs[1]!!.status)
        assertTrue(g.session.canRetry(0))
        assertFalse(g.session.canRetry(1))           // ⚠️ no re-pay out of UNCERTAIN
        g.session.retry(1); advanceUntilIdle()
        assertEquals(2, w.calls)
        // Retry 0 fails cleanly again, which opens the other-wallet offer; once an invoice is out, no Retry.
        w.answer = { throw WalletRefused("FAILURE_REASON_NO_ROUTE") }
        g.session.retry(0); advanceUntilIdle()
        assertTrue(g.session.canOfferQr(0))
        g.session.requestQr(0); advanceUntilIdle()
        assertNotNull(g.session.state.value.legs[0]!!.qr)
        assertFalse(g.session.canRetry(0))
    }

    @Test fun nothingConfirmedPostsNothingUntilTheBoosterSaysItWentThrough() = runTest {
        val w = Wallet().apply { answer = { throw RuntimeException("timeout") } }
        val g = rig(wallet = w)
        g.session.start(200_000); advanceUntilIdle()
        assertEquals(BoostPhase.DONE, g.session.state.value.phase)
        assertTrue(g.session.state.value.watchSettled)
        assertTrue(g.notes.published.isEmpty())
        assertTrue(g.session.canAttest())
        assertEquals("All 2 went through in my wallet, post my boost", g.session.attestLabel())
        g.session.attest(); advanceUntilIdle()
        assertEquals(1, g.notes.published.size)
    }

    @Test fun aWalletThatConfirmsDuringTheWatchCounts() = runTest {
        // The wallet's lookup says pending through the inline confirm (8 s), then settled at 20 s: the
        // done-phase watch (90 s) is what finds it.
        val w = object : BoostWallet by Wallet().apply({ answer = { throw RuntimeException("timeout") } }) {
            override suspend fun lookup(paymentHash: String) = if (testScheduler.currentTime >= 20_000) "settled" else "pending"
        }
        val notes = Notes()
        val now = { testScheduler.currentTime }
        val engine = BoostEngine(w, Lnurl(http), KeysendLookup(http, now), now = now, log = {})
        val s = BoostSession(engine, notes, listOf(r("a")), 50.0, meta, NoteRoute.DONOR, "nice", null, "", "",
            dispatcher = StandardTestDispatcher(testScheduler), log = {})
        s.start(100_000)
        testScheduler.advanceTimeBy(15_000); testScheduler.runCurrent()
        assertEquals(LegStatus.UNCERTAIN, s.state.value.legs[0]!!.status)
        assertTrue(notes.published.isEmpty())
        advanceUntilIdle()
        assertEquals(LegStatus.PAID, s.state.value.legs[0]!!.status)
        assertEquals(1, notes.published.size)
    }

    @Test fun anAnonymousBoostNeverAsksTheSigner() = runTest {
        val g = rig(route = NoteRoute.NONE)
        g.session.start(200_000); advanceUntilIdle()
        assertTrue(g.session.state.value.legs.all { it!!.status == LegStatus.PAID })
        assertTrue(g.notes.signed.isEmpty())
        assertTrue(g.notes.published.isEmpty())
    }

    @Test fun aDeclinedPreSignNeverStopsTheBoost() = runTest {
        val notes = Notes().apply { signs = false }
        val g = rig(notes = notes)
        g.session.start(200_000); advanceUntilIdle()
        assertTrue(g.session.state.value.legs.all { it!!.status == LegStatus.PAID })
        // The auto-post tried a fresh signature, the signer declined again: the button comes back.
        assertEquals(ShareState.ERROR, g.session.state.value.shareState)
        assertTrue(g.notes.published.isEmpty())
    }

    @Test fun aJournalThatCannotWriteNeverStopsOrFreezesTheBoost() = runTest {
        val g = rig(journal = { _, _ -> throw IllegalStateException("disk full") })
        g.session.start(200_000); advanceUntilIdle()
        val s = g.session.state.value
        assertEquals(BoostPhase.DONE, s.phase)
        assertTrue(s.legs.all { it!!.status == LegStatus.PAID })
        assertTrue(g.session.start(200_000) == null)  // a second press never pays it again
    }

    @Test fun closingDuringThePassLetsItFinish() = runTest {
        val g = rig(route = NoteRoute.NONE)
        g.session.start(200_000)
        testScheduler.runCurrent()
        g.session.close()
        advanceUntilIdle()
        assertTrue(g.session.state.value.legs.all { it!!.status == LegStatus.PAID })
    }

    @Test fun theJournalBringsAnInFlightSplitBackUncertain() {
        val f = java.io.File.createTempFile("journal", ".json").apply { delete() }
        val j = BoostJournal(f)
        val legs = listOf(
            Leg(0, r("a"), 100, LegStatus.PAID, paymentHash = "h0"),
            Leg(1, r("b"), 100, LegStatus.PAYING, paymentHash = null),
            Leg(2, r("c"), 100, LegStatus.PENDING),
        )
        assertTrue(j.write(BoostIdentity("u", 300, 150.0), meta, legs))
        val rec = j.recover()!!
        assertEquals(listOf("PAID", "UNCERTAIN", "FAILED"), rec.legs.map { it.status })
        f.delete()
    }
}
