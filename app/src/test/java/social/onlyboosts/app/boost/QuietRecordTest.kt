package social.onlyboosts.app.boost

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import social.onlyboosts.app.favorites.FavoritesWriter
import social.onlyboosts.app.nostr.NostrEvent
import social.onlyboosts.app.wallet.WalletKeys

/**
 * Auto boost records, kind 3369 (PC20-Nostr `nip-value-playback-events.md`, 2026-12-30; Reed, 2027-01-01): the event
 * itself, with the spec's test vectors that apply to an app that records auto boosts under the listener's key (1, 2,
 * 3, 4, 6), and the waiting, signing and sending rules (14 to 16). Fictional songs and keys.
 */
class QuietRecordTest {
    private fun leg(i: Int, sats: Long, status: LegStatus) = Leg(i, Recipient("Fictional Band $i", "node", "02" + "a$i".repeat(32), 25.0, null, null), sats, status)

    private val paid = QuietRecord.Paid(
        albumGuid = "album-guid-1", itemGuid = "item-guid-1", title = "Lantern Road", artist = "The Paper Kites Club",
        album = "Night Drives", playlistGuid = null, playlistTitle = null, msat = 33_000, settledAt = 1_798_632_005,
        heardFrom = 1_798_631_790, heardTo = 1_798_632_000, position = 210, senderName = "Pretend Listener",
    )

    // ---- The amount ----

    @Test fun oneOfFourFailsRecordsTheThreeThatSettled() {
        // Test vector 1.
        val legs = listOf(leg(1, 10, LegStatus.PAID), leg(2, 10, LegStatus.PAID), leg(3, 10, LegStatus.FAILED), leg(4, 3, LegStatus.PAID))
        assertEquals(23_000L, QuietRecord.settledMsat(legs))
    }

    @Test fun aSplitNotKnownEitherWayMeansNoRecord() {
        // Test vector 2: a wallet that never answered may have paid or not, and a record can't be corrected later.
        val legs = listOf(leg(1, 10, LegStatus.PAID), leg(2, 23, LegStatus.UNCERTAIN))
        assertNull(QuietRecord.settledMsat(legs))
    }

    @Test fun nothingSettledMeansNoRecord() {
        assertNull(QuietRecord.settledMsat(listOf(leg(1, 10, LegStatus.FAILED), leg(2, 23, LegStatus.SKIPPED))))
        assertNull(QuietRecord.settledMsat(emptyList()))
    }

    // ---- The event ----

    @Test fun aSongFromItsOwnAlbum() {
        val t = QuietRecord.template(paid)!!
        assertEquals(3369, t.kind)
        assertEquals("", t.content)
        assertEquals(1_798_632_005L, t.createdAt)
        assertEquals(
            listOf(
                listOf("i", "podcast:guid:album-guid-1"),
                listOf("i", "podcast:item:guid:item-guid-1"),
                listOf("k", "podcast:guid"),
                listOf("k", "podcast:item:guid"),
                listOf("amount", "33000"),
                listOf("action", "auto"),
                listOf("start", "1798631790"),
                listOf("end", "1798632000"),
                listOf("position", "210"),
                listOf("app", "OnlyBoosts Radio"),
                listOf("name", "Pretend Listener"),
                listOf("r", "https://onlyboosts.social/episode/item-guid-1"),
                listOf("alt", "33 sats streamed to Lantern Road by The Paper Kites Club from Night Drives via OnlyBoosts Radio"),
            ),
            t.tags,
        )
    }

    @Test fun neverAPTagNorTheBoostTags() {
        // The spec's "Left out on purpose": no `p` (it would notify the artist every song), no `t` boostagram or
        // value4value (readers would show the record as a boost), no picture, no message.
        val t = QuietRecord.template(paid.copy(playlistGuid = "playlist-guid-9", playlistTitle = "Fictional Mix"))!!
        val names = t.tags.map { it[0] }.toSet()
        for (never in listOf("p", "t", "imeta", "q", "client")) assertFalse(never, never in names)
        assertEquals("", t.content)
    }

    @Test fun aSongFromAPlaylistNamesThePlaylistAfterTheSong() {
        // Test vector 6: A, S, P; the playlist is where it was heard, never what was paid.
        val t = QuietRecord.template(paid.copy(playlistGuid = "playlist-guid-9", playlistTitle = "Fictional  Mix\n"))!!
        assertEquals(
            listOf("podcast:guid:album-guid-1", "podcast:item:guid:item-guid-1", "podcast:guid:playlist-guid-9"),
            t.tags.filter { it[0] == "i" }.map { it[1] },
        )
        assertEquals("33 sats streamed to Lantern Road by The Paper Kites Club from Fictional Mix via OnlyBoosts Radio", t.tags.last()[1])
    }

    @Test fun theIdsAreThePaymentsNotThePlayers() {
        // Test vector 4: the record is built from what was paid, handed over when the song ended, so a song that
        // started playing since can't end up in it. The template takes no "now playing" at all; this pins that.
        val t = QuietRecord.template(paid.copy(albumGuid = "paid-album", itemGuid = "paid-item"))!!
        assertEquals("podcast:guid:paid-album", t.tags[0][1])
        assertEquals("podcast:item:guid:paid-item", t.tags[1][1])
    }

    @Test fun nothingToRecord() {
        assertNull(QuietRecord.template(paid.copy(itemGuid = " ")))
        assertNull(QuietRecord.template(paid.copy(albumGuid = "")))
        assertNull(QuietRecord.template(paid.copy(msat = 0)))
        // A guid too long is left out, never cut: the paid one means no record; a playlist's is just not named.
        assertNull(QuietRecord.template(paid.copy(itemGuid = "x".repeat(QuietRecord.GUID_MAX + 1))))
        val t = QuietRecord.template(paid.copy(playlistGuid = "y".repeat(QuietRecord.GUID_MAX + 1), playlistTitle = "Too Long"))!!
        assertEquals(2, t.tags.count { it[0] == "i" })
    }

    @Test fun theSentence() {
        // N is the millisats ÷ 1000 rounded down, digits only.
        assertEquals("3333 sats streamed to Song by Band via App", QuietRecord.alt(3_333_999, "Song", "Band", "", "App"))
        // `by` is left out when it is the title; an empty part is left out with its word.
        assertEquals("21 sats streamed to Same Name from Album via App", QuietRecord.alt(21_000, "Same Name", "same name", "Album", "App"))
        assertEquals("21 sats streamed to Song via App", QuietRecord.alt(21_000, "Song", "  ", "\n", "App"))
        assertEquals("21 sats streamed via App", QuietRecord.alt(21_000, "", "Band", "Album", "App"))
        // Feed text on one line, capped.
        assertEquals("21 sats streamed to A B C via App", QuietRecord.alt(21_000, " A\n\tB  C ", "", "", "App"))
        assertEquals(QuietRecord.NAME_MAX, QuietRecord.clean("z".repeat(300)).length)
    }

    @Test fun aStartAfterItsEndIsNotWritten() {
        val t = QuietRecord.template(paid.copy(heardFrom = 1_798_632_100, heardTo = 1_798_632_000))!!
        assertEquals("1798632000", t.tags.first { it[0] == "start" }[1])
    }

    @Test fun noNameWhenThePaymentCarriedNone() {
        assertTrue(QuietRecord.template(paid.copy(senderName = null))!!.tags.none { it[0] == "name" })
    }

    // ---- Waiting, signing and sending ----

    private val me = "f1".repeat(32)
    private val secret = "7f".repeat(32)
    private val myPubkey = WalletKeys.xOnlyPubkeyHex(hex(secret))

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private class MemStore : QuietRecorder.Store {
        var text: String? = null
        override fun read() = text
        override fun write(text: String) { this.text = text }
    }

    private inner class Signer : QuietRecorder.Sink {
        var silent = true
        var answerPrompt = true
        var landed = true
        val silentCalls = mutableListOf<FavoritesWriter.Template>()
        val prompts = mutableListOf<FavoritesWriter.Template>()
        val sent = mutableListOf<NostrEvent>()
        override suspend fun sign(t: FavoritesWriter.Template, prompt: Boolean): NostrEvent? {
            if (prompt) prompts += t else silentCalls += t
            val ok = if (prompt) answerPrompt else silent
            return if (ok) WalletKeys.sign(secret, t.createdAt, t.kind, t.tags, t.content) else null
        }
        override suspend fun publish(ev: NostrEvent): Boolean { sent += ev; return landed }
    }

    private fun record(n: Int) = QuietRecord.template(paid.copy(itemGuid = "item-$n", settledAt = 1_798_632_005L + n))!!

    @Test fun signedWithNoQuestionAndSent() = runTest {
        val store = MemStore(); val r = QuietRecorder(store) { 1_798_632_100 }; val s = Signer()
        r.add(me, record(1))
        r.flush(me, s) { false }
        assertEquals(1, s.sent.size)
        assertTrue(s.sent[0].verify())
        assertEquals(myPubkey, s.sent[0].pubkey)
        assertEquals(0, r.waitingCount())
        assertTrue(s.prompts.isEmpty())
    }

    @Test fun aRecordThatDidNotLandIsSentAgainAsTheSameEvent() = runTest {
        // Rule 15: a new signature would be a second record, read as a second payment.
        val store = MemStore(); val r = QuietRecorder(store) { 1_798_632_100 }; val s = Signer()
        s.landed = false
        r.add(me, record(1))
        r.flush(me, s) { false }
        assertEquals(1, r.waitingCount())
        s.landed = true
        r.flush(me, s) { false }
        assertEquals(2, s.sent.size)
        assertEquals(s.sent[0], s.sent[1])
        assertEquals("signed once, sent twice", 1, s.silentCalls.size)
        assertEquals(0, r.waitingCount())
    }

    @Test fun neverAQuestionFromTheBackground() = runTest {
        // Rule 14: a record that needs the signer's question waits on the phone.
        val store = MemStore(); val r = QuietRecorder(store) { 1_798_632_100 }; val s = Signer()
        s.silent = false
        r.add(me, record(1))
        r.flush(me, s) { false }
        assertTrue(s.prompts.isEmpty())
        assertTrue(s.sent.isEmpty())
        assertEquals(1, r.waitingCount())
    }

    @Test fun onScreenOneQuestionASessionForAllThatWait() = runTest {
        val store = MemStore(); val r = QuietRecorder(store) { 1_798_632_100 }; val s = Signer()
        s.silent = false
        for (n in 1..3) r.add(me, record(n))
        r.flush(me, s) { true }
        assertEquals(1, s.prompts.size)
        assertEquals(1, s.sent.size)
        assertEquals(2, r.waitingCount())
        r.flush(me, s) { true }
        assertEquals("no second question this session", 1, s.prompts.size)
        // The listener allowed it always in the signer: the rest sign with no question.
        s.silent = true
        r.flush(me, s) { false }
        assertEquals(3, s.sent.size)
        assertEquals(0, r.waitingCount())
    }

    @Test fun oneNoDropsEveryRecordStillUnsignedAndAsksNothingMore() = runTest {
        val store = MemStore(); val r = QuietRecorder(store) { 1_798_632_100 }; val s = Signer()
        // One signed but not yet landed: it is kept, and still goes out.
        s.landed = false
        r.add(me, record(1))
        r.flush(me, s) { false }
        s.silent = false; s.answerPrompt = false; s.landed = true
        r.add(me, record(2)); r.add(me, record(3))
        r.flush(me, s) { true }
        assertEquals(1, s.prompts.size)
        assertTrue(r.declined)
        assertEquals(0, r.waitingCount())
        assertEquals(listOf("podcast:item:guid:item-1"), s.sent.drop(1).map { it.tags[1][1] })
        // A new one after the "no": no question, and dropped when it can't be signed without one.
        r.add(me, record(4))
        r.flush(me, s) { true }
        assertEquals(1, s.prompts.size)
        assertEquals(0, r.waitingCount())
    }

    @Test fun aRecordIsNeverAskedForTwiceEvenAfterARestart() = runTest {
        val store = MemStore(); val s = Signer()
        s.silent = false
        val first = QuietRecorder(store) { 1_798_632_100 }
        first.add(me, record(1))
        try {
            first.flush(me, object : QuietRecorder.Sink by s {
                override suspend fun sign(t: FavoritesWriter.Template, prompt: Boolean): NostrEvent? {
                    if (prompt) throw IllegalStateException("the app was killed with the question on screen")
                    return null
                }
            }) { true }
        } catch (e: IllegalStateException) { }
        // The next session: the same record is not asked for again; a new one may be.
        val next = QuietRecorder(store) { 1_798_632_100 }
        next.add(me, record(2))
        next.flush(me, s) { true }
        assertEquals(listOf("podcast:item:guid:item-2"), s.prompts.map { it.tags[1][1] })
        assertEquals(1, next.waitingCount())
    }

    @Test fun onlyUnderTheAccountThatPaid() = runTest {
        // Test vector 3's point for this app: nothing is signed by a key other than the one that paid; logged out, nothing.
        val store = MemStore(); val r = QuietRecorder(store) { 1_798_632_100 }; val s = Signer()
        r.add(me, record(1))
        r.flush("e2".repeat(32), s) { true }
        assertTrue(s.silentCalls.isEmpty() && s.prompts.isEmpty())
        assertEquals(0, r.waitingCount())
        r.add(me, record(2))
        r.flush(null, s) { true }
        assertTrue(s.silentCalls.isEmpty() && s.prompts.isEmpty())
        assertEquals(0, r.waitingCount())
    }

    @Test fun turnedOffDropsWhatWaits() = runTest {
        val store = MemStore(); val r = QuietRecorder(store) { 1_798_632_100 }; val s = Signer()
        s.silent = false
        r.add(me, record(1)); r.add(me, record(2))
        r.clear()
        r.flush(me, s) { true }
        assertEquals(0, r.waitingCount())
        assertTrue(s.prompts.isEmpty())
    }

    @Test fun tooOldIsDropped() = runTest {
        val store = MemStore(); var now = 1_798_632_100L; val r = QuietRecorder(store) { now }; val s = Signer()
        s.silent = false
        r.add(me, record(1))
        now += QuietRecorder.MAX_AGE_SEC + 1
        r.flush(me, s) { false }
        assertEquals(0, r.waitingCount())
    }

    @Test fun offlineTriesOneAndLeavesTheRest() = runTest {
        val store = MemStore(); val r = QuietRecorder(store) { 1_798_632_100 }; val s = Signer()
        s.landed = false
        for (n in 1..3) r.add(me, record(n))
        r.flush(me, s) { false }
        assertEquals(1, s.sent.size)
        assertEquals(3, r.waitingCount())
        assertNotNull(store.text)
    }
}
