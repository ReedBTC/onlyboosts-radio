package social.onlyboosts.app.boost

import androidx.media3.common.Player
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.doubleOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import social.onlyboosts.app.playback.AutoBoostTrigger
import java.io.File

/**
 * Auto boost (Reed, 2026-12-29): only a song that played to its end pays; the checks before the one `/api/value` read;
 * the day's ledger; the record's `action` "auto" and the line the artist reads. A fake wallet; fictional songs.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AutoBoostTest {
    private val nodeA = "02" + "a1".repeat(32)
    private val nodeB = "03" + "b2".repeat(32)
    private fun node(name: String, key: String, w: Double) = Recipient(name, "node", key, w, null, null)
    private val twoNodes = ValueApi.Splits(listOf(node("Fictional Band", nodeA, 90.0), node("Pretend Producer", nodeB, 10.0)), 100.0, "item")
    private val song = FinishedSong("album-guid-1\nitem-guid-1", "Lantern Road", "The Paper Kites Club", "Night Drives", "https://feed.example/rss", 212.4)

    private class Wallet : BoostWallet {
        val keysends = mutableListOf<Pair<Long, String>>()  // sats, boostagram json
        var answer: (Int) -> String? = { "pre" }
        var onPay: suspend () -> Unit = {}
        override suspend fun payInvoice(invoice: String): String? = "pre"
        override suspend fun payKeysend(amountMsat: Long, pubkey: String, preimageHex: String, tlv: List<Boostagram.Tlv>): String? {
            onPay()
            val hex = tlv.first { it.type == Boostagram.TLV_BOOSTAGRAM }.valueHex
            keysends += amountMsat / 1000 to String(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray(), Charsets.UTF_8)
            return answer(keysends.size - 1)
        }
        override suspend fun lookup(paymentHash: String) = "pending"
        override suspend fun canKeysend() = false
        override fun noteKeysendUnsupported() {}
    }

    private class Days : AutoBoostLedger.Store {
        var day: AutoBoostLedger.Day? = null
        override fun read() = day
        override fun write(day: AutoBoostLedger.Day) { this.day = day }
    }

    private class Rig(val runner: AutoBoostRunner, val wallet: Wallet, val days: Days, val fetches: () -> Int, val ledger: AutoBoostLedger)

    private fun TestScope.rig(
        settings: AutoBoostSettings = AutoBoostSettings(enabled = true, introduced = true),
        wallet: Wallet? = Wallet(),
        splits: suspend () -> ValueApi.Splits? = { twoNodes },
        manual: Boolean = false,
        excluded: Boolean = false,
        sender: AutoBoostRunner.Sender = AutoBoostRunner.Sender("Listener Name", "ab".repeat(32)),
        days: Days = Days(),
        today: () -> String = { "2026-12-29" },
        favorite: (String) -> Boolean = { false },
    ): Rig {
        var fetches = 0
        val now = { testScheduler.currentTime }
        val ledger = AutoBoostLedger(days, today)
        val w = wallet ?: Wallet()
        val runner = AutoBoostRunner(
            settings = { settings },
            wallet = { wallet },
            manualBoostPaying = { manual },
            excluded = { _, _ -> excluded },
            fetchSplits = { _, _, _ -> fetches++; splits() },
            engineFor = { BoostEngine(it, Lnurl { _, _, _ -> HttpGet.Response(404, null) }, KeysendLookup({ _, _, _ -> HttpGet.Response(404, null) }, now), now = now, log = {}) },
            ledger = ledger,
            sender = { sender },
            isFavorite = favorite,
            newUuid = { "00000000-0000-4000-8000-000000000001" },
        )
        return Rig(runner, w, days, { fetches }, ledger)
    }

    // ── When a song counts as finished ─────────────────────────────────────────────────────────────────────

    @Test fun theLimitsShowOnlyToANumberPastThem() {
        assertEquals(null, AutoBoostRules.satsProblem(null))
        assertEquals(null, AutoBoostRules.satsProblem(33))
        assertEquals("The minimum is 10 sats.", AutoBoostRules.satsProblem(9))
        assertEquals("The maximum is 10,000 sats.", AutoBoostRules.satsProblem(10_001))
        assertEquals(null, AutoBoostRules.limitProblem(3_333, 33))
        assertEquals("The minimum is 33 sats, one song's worth.", AutoBoostRules.limitProblem(32, 33))
        assertEquals("The maximum is 1,000,000 sats.", AutoBoostRules.limitProblem(1_000_001, 33))
    }

    @Test fun onlyASongThatPlayedToItsEndPays() {
        assertTrue(AutoBoostTrigger.finishedByTransition(Player.DISCONTINUITY_REASON_AUTO_TRANSITION))
        // A skip or a seek; a song taken out because it would not play (the service's error path) or is not a song.
        for (r in listOf(Player.DISCONTINUITY_REASON_SEEK, Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT, Player.DISCONTINUITY_REASON_SKIP,
            Player.DISCONTINUITY_REASON_REMOVE, Player.DISCONTINUITY_REASON_INTERNAL, Player.DISCONTINUITY_REASON_SILENCE_SKIP)) {
            assertFalse("reason $r", AutoBoostTrigger.finishedByTransition(r))
        }
    }

    @Test fun aListsLastSongEndingPaysOnceAndALateEventNever() {
        val latch = AutoBoostTrigger.EndLatch()
        assertFalse(latch.onState(Player.STATE_READY, Player.STATE_READY))
        assertTrue(latch.onState(Player.STATE_ENDED, Player.STATE_ENDED))
        assertFalse(latch.onState(Player.STATE_ENDED, Player.STATE_ENDED))       // once per end
        assertFalse(latch.onState(Player.STATE_BUFFERING, Player.STATE_BUFFERING))
        assertTrue(latch.onState(Player.STATE_ENDED, Player.STATE_ENDED))        // the next end
        val late = AutoBoostTrigger.EndLatch()
        // The event says ENDED but the player has already moved on (a list put back to its top): nothing.
        assertFalse(late.onState(Player.STATE_ENDED, Player.STATE_READY))
        // An error leaves the player IDLE; it never reads as an end.
        assertFalse(late.onState(Player.STATE_IDLE, Player.STATE_IDLE))
    }

    // ── The checks before anything is read or paid ─────────────────────────────────────────────────────────

    @Test fun switchOffNoWalletExcludedLimitOrABoostPayingFetchNothingAndPayNothing() = runTest {
        val cases = listOf(
            AutoBoostRunner.Skip.OFF to rig(settings = AutoBoostSettings(enabled = false)),
            AutoBoostRunner.Skip.NO_WALLET to rig(wallet = null),
            AutoBoostRunner.Skip.EXCLUDED to rig(excluded = true),
            AutoBoostRunner.Skip.BUSY to rig(manual = true),
            AutoBoostRunner.Skip.LIMIT to rig(days = Days().also { it.day = AutoBoostLedger.Day("2026-12-29", 3_320) }),
        )
        for ((why, g) in cases) {
            val out = g.runner.songFinished(song)
            assertEquals(why, out.skip)
            assertEquals("$why fetched", 0, g.fetches())
            assertTrue("$why paid", g.wallet.keysends.isEmpty())
        }
        val notASong = rig()
        assertEquals(AutoBoostRunner.Skip.NOT_A_SONG, notASong.runner.songFinished(song.copy(id = "just-one-guid")).skip)
        assertEquals(0, notASong.fetches())
    }

    @Test fun onlyMyFavoritesPaysAFavoriteAndNothingElse() = runTest {
        val onlyFavorites = AutoBoostSettings(enabled = true, introduced = true, favoritesOnly = true)
        // Not a favorite: nothing read, nothing paid, nothing counted toward the day.
        val other = rig(settings = onlyFavorites, favorite = { false })
        assertEquals(AutoBoostRunner.Skip.NOT_A_FAVORITE, other.runner.songFinished(song).skip)
        assertEquals(0, other.fetches())
        assertTrue(other.wallet.keysends.isEmpty())
        assertNull(other.days.day)
        // A favorite (its heart or its album's, as the store's check answers) pays as any song would.
        val asked = mutableListOf<String>()
        val fav = rig(settings = onlyFavorites, favorite = { asked += it; true })
        assertNull(fav.runner.songFinished(song).skip)
        assertEquals(listOf(song.id), asked)
        assertEquals(AutoBoostLedger.Day("2026-12-29", 33), fav.days.day)
        // With the switch off (the default), favorites are never asked about.
        assertNull(rig(favorite = { error("asked with Only My Favorites off") }).runner.songFinished(song).skip)
    }

    @Test fun yesterdaysSpendingDoesNotCountToday() = runTest {
        val g = rig(days = Days().also { it.day = AutoBoostLedger.Day("2026-12-28", 3_333) })
        assertNull(g.runner.songFinished(song).skip)
        assertEquals(AutoBoostLedger.Day("2026-12-29", 33), g.days.day)
    }

    @Test fun anotherAutoBoostStillPayingMeansThisOneIsSkipped() = runTest {
        val gate = CompletableDeferred<Unit>()
        val w = Wallet().also { it.onPay = { gate.await() } }
        val g = rig(wallet = w)
        val first = async { g.runner.songFinished(song) }
        runCurrent()
        assertEquals(AutoBoostRunner.Skip.BUSY, g.runner.songFinished(song.copy(id = "album-guid-2\nitem-guid-2")).skip)
        assertEquals(1, g.fetches())
        gate.complete(Unit)
        assertNull(first.await().skip)
    }

    @Test fun aFailedReadPaysNothingAndIsNotTriedAgain() = runTest {
        val g = rig(splits = { throw Exception("Couldn’t load who this boost pays (503).") })
        assertEquals(AutoBoostRunner.Skip.FETCH_FAILED, g.runner.songFinished(song).skip)
        advanceUntilIdle()
        assertEquals(1, g.fetches())
        assertTrue(g.wallet.keysends.isEmpty())
        assertNull(g.days.day)   // nothing reserved
        val none = rig(splits = { null })
        assertEquals(AutoBoostRunner.Skip.NO_SPLITS, none.runner.songFinished(song).skip)
    }

    @Test fun moreSplitsThanSatsIsSkippedNeverRaised() = runTest {
        val twelve = ValueApi.Splits((1..12).map { node("Split $it", "02" + "%02x".format(it).repeat(32), 1.0) }, 12.0, "item")
        val g = rig(settings = AutoBoostSettings(enabled = true, sats = 10, introduced = true), splits = { twelve })
        assertEquals(AutoBoostRunner.Skip.TOO_MANY_SPLITS, g.runner.songFinished(song).skip)
        assertTrue(g.wallet.keysends.isEmpty())
        assertNull(g.days.day)
        // Ten sats for ten splits: a sat each.
        val ten = ValueApi.Splits(twelve.recipients.take(10), 10.0, "item")
        val h = rig(settings = AutoBoostSettings(enabled = true, sats = 10, introduced = true), splits = { ten })
        assertNull(h.runner.songFinished(song).skip)
        assertEquals(List(10) { 1L }, h.wallet.keysends.map { it.first })
    }

    // ── Paying, and the day's ledger ───────────────────────────────────────────────────────────────────────

    @Test fun theAmountIsReservedBeforeTheWalletIsAsked() = runTest {
        val w = Wallet()
        val days = Days()
        val seen = mutableListOf<Long?>()
        w.onPay = { seen += days.day?.sats }
        val g = rig(wallet = w, days = days)
        val out = g.runner.songFinished(song)
        assertEquals(listOf<Long?>(33, 33), seen)
        assertEquals(33L, out.landedSats)
        assertEquals(listOf(30L, 3L), w.keysends.map { it.first })   // 90/10 of 33, one-sat rule untouched
        assertEquals(33L, g.ledger.spentToday())
    }

    @Test fun aFailedSplitGivesItsSatsBackAndAnUncertainOneKeepsThem() = runTest {
        val w = Wallet().also { it.answer = { i -> if (i == 0) throw WalletRefused("FAILURE_REASON_NO_ROUTE") else "pre" } }
        val g = rig(wallet = w)
        val out = g.runner.songFinished(song)
        assertEquals(listOf(LegStatus.FAILED, LegStatus.PAID), out.legs.map { it.status })
        assertEquals(3L, out.landedSats)
        assertEquals(3L, g.ledger.spentToday())     // the failed 30 came back
        assertEquals(2, w.keysends.size)            // tried once each; nothing again

        val u = Wallet().also { it.answer = { i -> if (i == 0) throw IllegalStateException("no reply from the wallet") else "pre" } }
        val h = rig(wallet = u)
        val out2 = h.runner.songFinished(song)
        assertEquals(LegStatus.UNCERTAIN, out2.legs[0].status)
        assertEquals(30L, out2.uncertainSats)
        assertEquals(33L, h.ledger.spentToday())    // an unconfirmed split may have gone: it stays counted
        assertEquals(2, u.keysends.size)            // never re-paid
    }

    @Test fun theLedgerRefusesPastTheLimitAndAPaymentPastMidnightKeepsItsSats() {
        var today = "2026-12-29"
        val days = Days()
        val l = AutoBoostLedger(days) { today }
        assertEquals("2026-12-29", l.reserve(33, 66))
        assertEquals("2026-12-29", l.reserve(33, 66))
        assertNull(l.reserve(33, 66))
        assertEquals(66L, l.spentToday())
        today = "2026-12-30"
        l.giveBack("2026-12-29", 33)               // yesterday's give-back never lowers today
        assertEquals(0L, l.spentToday())
        assertEquals("2026-12-30", l.reserve(33, 66))
    }

    @Test fun theManualBoostsJournalIsNeverTouched() = runTest {
        val file = File.createTempFile("journal", ".json").also { it.deleteOnExit() }
        val journal = BoostJournal(file)
        journal.write(BoostIdentity("manual-uuid", 100, 1.0), BoostMeta("Album", "Song", "fg", "ig", ""), listOf(Leg(0, node("A", nodeA, 1.0), 100, LegStatus.PAYING)))
        val before = file.readBytes()
        rig().runner.songFinished(song)
        assertTrue(before.contentEquals(file.readBytes()))
    }

    // ── The record and the line ────────────────────────────────────────────────────────────────────────────

    @Test fun everySplitsRecordSaysAutoAndCarriesTheLine() = runTest {
        val g = rig()
        g.runner.songFinished(song)
        for ((_, json) in g.wallet.keysends) {
            val o = Json.parseToJsonElement(json).jsonObject
            assertEquals("auto", o["action"]!!.jsonPrimitive.content)
            assertEquals("Auto boost from Listener Name for \"Lantern Road\" by The Paper Kites Club sent from OnlyBoosts Radio", o["message"]!!.jsonPrimitive.content)
            assertEquals("Listener Name", o["sender_name"]!!.jsonPrimitive.content)
            assertEquals("ab".repeat(32), o["sender_id"]!!.jsonPrimitive.content)
            assertEquals(33L, o["value_msat_total"]!!.jsonPrimitive.long / 1000)
            assertEquals(212L, o["ts"]!!.jsonPrimitive.long)
            assertEquals("Night Drives", o["podcast"]!!.jsonPrimitive.content)
            assertEquals("Lantern Road", o["episode"]!!.jsonPrimitive.content)
        }
        val anon = rig(sender = AutoBoostRunner.Sender(null, ""))
        anon.runner.songFinished(song)
        val o = Json.parseToJsonElement(anon.wallet.keysends[0].second).jsonObject
        assertEquals(Boostagram.DEFAULT_SENDER_NAME, o["sender_name"]!!.jsonPrimitive.content)
        assertNull(o["sender_id"])
        assertEquals("Auto boost for \"Lantern Road\" by The Paper Kites Club sent from OnlyBoosts Radio", o["message"]!!.jsonPrimitive.content)
    }

    @Test fun theArtistsLine() {
        assertEquals("Auto boost from Listener for \"Song\" by Artist sent from OnlyBoosts Radio", AutoBoostRules.message("Listener", "Song", "Artist"))
        assertEquals("Auto boost for \"Song\" by Artist sent from OnlyBoosts Radio", AutoBoostRules.message(null, "Song", "Artist"))
        assertEquals("Auto boost for \"Song\" by Artist sent from OnlyBoosts Radio", AutoBoostRules.message("  ", "Song", "Artist"))
        assertEquals("Auto boost from Listener for \"Song\" sent from OnlyBoosts Radio", AutoBoostRules.message("Listener", "Song", " "))
        // A long title is clipped to what a boostagram carries, as every message is.
        val long = AutoBoostRules.message("Listener", "x".repeat(400), "Artist")
        val clipped = Json.parseToJsonElement(Boostagram.build(Boostagram.Args(legMsats = 1000, totalMsats = 1000, message = long, action = Boostagram.ACTION_AUTO)))
            .jsonObject["message"]!!.jsonPrimitive.content
        assertTrue(BoostRules.utf8Bytes(clipped) <= BoostRules.MAX_MESSAGE_BYTES)
    }

    /** The site's own boostagram vectors, with only `action` changed: every other byte is the same. */
    @Test fun anAutoRecordIsTheSitesBoostagramWithOnlyTheActionChanged() {
        val v = Json.parseToJsonElement(javaClass.classLoader!!.getResource("boost-vectors.json")!!.readText()).jsonObject
        for (c in v["boostagram"]!!.jsonArray.map { it.jsonObject }) {
            val a = c["args"]!!.jsonObject
            fun s(k: String) = (a[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content ?: ""
            fun args(action: String) = Boostagram.Args(
                legMsats = a["legMsats"]!!.jsonPrimitive.long, totalMsats = a["totalMsats"]!!.jsonPrimitive.long,
                message = s("message"), senderName = s("senderName"), senderPubkey = s("senderPubkey"),
                showTitle = s("showTitle"), episodeTitle = s("episodeTitle"), podcastGuid = s("podcastGuid"),
                itemGuid = s("itemGuid"), feedUrl = s("feedUrl"), boostLink = s("boostLink"),
                recipientName = s("recipientName"), boostUuid = s("boostUuid"), ts = a["ts"]?.jsonPrimitive?.doubleOrNull, action = action,
            )
            val site = (c["json"] as kotlinx.serialization.json.JsonPrimitive).content
            assertTrue(site.startsWith("{\"action\":\"boost\","))
            assertEquals(site, Boostagram.build(args(Boostagram.ACTION_BOOST), appName = "OnlyBoosts"))
            assertEquals("{\"action\":\"auto\"," + site.removePrefix("{\"action\":\"boost\","), Boostagram.build(args(Boostagram.ACTION_AUTO), appName = "OnlyBoosts"))
        }
    }

    @Test fun theSettingsRanges() {
        assertEquals(33L, AutoBoostSettings().sats)
        assertEquals(3_333L, AutoBoostSettings().dailyLimit)
        assertFalse(AutoBoostSettings().enabled)
        assertNull(AutoBoostRules.validSats(9))
        assertEquals(10L, AutoBoostRules.validSats(10))
        assertNull(AutoBoostRules.validSats(10_001))
        assertNull(AutoBoostRules.validLimit(32, 33))
        assertEquals(33L, AutoBoostRules.validLimit(33, 33))
    }
}
