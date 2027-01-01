package social.onlyboosts.app.boost

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import social.onlyboosts.app.nostr.NostrEvent

/** Signs and posts the member's boost note. Null from [sign] is a declined or failed prompt, never fatal. */
interface NoteSink {
    suspend fun sign(note: Boostagram.Note): NostrEvent?
    /** True when at least one relay took it. */
    suspend fun publish(event: NostrEvent): Boolean
}

enum class BoostPhase { FORM, SENDING, DONE }
enum class ShareState { IDLE, SIGNING, SHARED, ERROR }

/** Who the note is from: the member (signed in, as themselves, not private) or nobody. The app has no bot route. */
enum class NoteRoute { DONOR, NONE }

data class BoostState(
    val phase: BoostPhase = BoostPhase.FORM,
    val legs: List<Leg?> = emptyList(),
    val checking: Set<Int> = emptySet(),
    val watchSettled: Boolean = false,
    val attested: Boolean = false,
    /** Which total a partial boost's note carries, when it may choose: "intended" (the default) or "paid". */
    val noteChoice: String = "intended",
    val shareState: ShareState = ShareState.IDLE,
    val shareError: String = "",
    val postedSats: Long? = null,
    val retried: Set<Int> = emptySet(),
    val qrBusy: Set<Int> = emptySet(),
    val repaying: Set<Int> = emptySet(),
    val error: String = "",
)

/** What the done screen reads, all derived from [BoostState] the way the website's modal derives it. */
class BoostFigures(s: BoostState, val donation: Boolean = false) {
    val visible = s.legs.withIndex().filter { (_, l) -> l != null && l.status != LegStatus.SKIPPED }.map { it.index to it.value!! }
    val activeCount = visible.size.toLong()
    val paidCount = s.legs.count { it?.status == LegStatus.PAID }.toLong()
    val paidSats = s.legs.sumOf { if (it?.status == LegStatus.PAID) it.sats else 0 }
    val walletPaidSats = s.legs.sumOf { if (it?.status == LegStatus.PAID && !it.viaQr) it.sats else 0 }
    val unconfirmedCount = visible.count { it.second.status == LegStatus.UNCERTAIN }.toLong()
    val unconfirmedSats = visible.sumOf { if (it.second.status == LegStatus.UNCERTAIN) it.second.sats else 0 }
    val intendedSats = visible.sumOf { it.second.sats }
    val credit = BoostRules.resolveNoteFigure(paidSats, intendedSats, paidCount, activeCount, unconfirmedSats, unconfirmedCount,
        walletPaidSats, s.attested, donation, s.noteChoice)
    val landedSats get() = credit.landedSats
    val landedCount get() = credit.landedLegs
    val unconfirmedCounted get() = landedCount > paidCount
    val stillChecking = s.checking.isNotEmpty()
    val allPaid = s.phase == BoostPhase.DONE && activeCount > 0 && paidCount == activeCount && s.legs.none { it?.status == LegStatus.PAID && it.selfReported }
    val allSent = s.phase == BoostPhase.DONE && !allPaid && s.watchSettled && !stillChecking && activeCount > 0 && landedCount == activeCount
}

/**
 * One boost, from the press to the note: the website's `ExternalBoostModal` state machine, without its
 * screen. It lives in the app's scope, not the screen's, so a rotation or a trip to Amber never interrupts a
 * payment; the screen only reads [state] and calls the handlers.
 *
 * Every rule here is the site's, and the comments name the ones that protect money:
 * - Retry is for FAILED alone, never once an invoice for that split went to another wallet, never for a split
 *   whose recipient's own limits exclude the amount.
 * - The note's signature is asked for at the press. The pre-signed note is published only if every split
 *   landed exactly as planned; otherwise a fresh note is signed from what actually happened.
 * - One note per boost, ever.
 */
class BoostSession(
    private val engine: BoostEngine,
    private val notes: NoteSink,
    val recipients: List<Recipient>,
    val totalWeight: Double,
    val meta: BoostMeta,
    /** Who the note is from; read by the status line shown while the boost window is closed. */
    val noteRoute: NoteRoute,
    private val message: String,
    private val gif: Boostagram.Gif?,
    private val senderName: String,
    private val senderPubkey: String,
    private val lnurlCache: Map<String, Lnurl.Meta?> = emptyMap(),
    private val journal: (BoostIdentity, List<Leg?>) -> Unit = { _, _ -> },
    /**
     * ⚠️ ONE THREAD. The site's rules assume one event loop (check-then-act in share, the QR lock, the press
     * guard), so every handler and every coroutine here runs on the main thread; the network waits suspend.
     */
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val log: (String) -> Unit = { Log.i(TAG, it) },
) {
    /** Watches and the note: cancelled by [close]. */
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    /** The payment pass and Retry: NEVER cancelled. A pass that started finishes and records every split. */
    private val payScope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _state = MutableStateFlow(BoostState())
    val state: StateFlow<BoostState> = _state

    @Volatile var boost: BoostIdentity? = null; private set
    private var payStarted = false
    /** Brought back from the journal after the app was killed: look only, never pay (the message is gone too). */
    var recovered = false; private set
    private var autoShared = false
    private val qrLock = HashSet<Int>()
    private class Presigned(val event: NostrEvent, val sats: Long, val legs: Long)
    @Volatile private var presigned: Presigned? = null
    private var cancelled = false

    fun figures(s: BoostState = _state.value) = BoostFigures(s)

    fun noteRouteValue(): NoteRoute = noteRoute

    private fun ctx() = BoostEngine.Context(message, senderName, senderPubkey, meta, boost!!, lnurlCache)

    /** Always recorded, closed or not: a split's outcome is never dropped. Only the note stops at [close]. */
    private fun updateLeg(i: Int, f: (Leg) -> Leg) {
        _state.update { s ->
            val cur = s.legs.getOrNull(i) ?: return@update s
            s.copy(legs = s.legs.toMutableList().also { it[i] = f(cur) })
        }
        record()
        maybeAutoShare()
    }

    /**
     * The journal write. A failed write (disk full) never stops or freezes a boost: the site has no journal at
     * all, and a pass that throws halfway is the worse outcome.
     */
    private fun record() {
        val b = boost ?: return
        try { journal(b, _state.value.legs) } catch (e: Exception) { log("journal write failed: ${e.javaClass.simpleName}") }
    }

    private fun setLeg(leg: Leg) = updateLeg(leg.index) { leg }

    /**
     * The boost the journal held when the app was killed, shown as it stood: splits that were going out are
     * UNCERTAIN (never re-payable), and the watch asks the wallet about each one. No note: the pre-signed one
     * died with the process, and a recovered boost may be hours old.
     */
    fun restore(rec: BoostJournal.Record) {
        if (payStarted) return
        payStarted = true
        recovered = true
        boost = BoostIdentity(rec.uuid, rec.totalSats, totalWeight)
        val legs = rec.legs.sortedBy { it.index }.map { e ->
            Leg(e.index, recipients[e.index], e.sats, LegStatus.valueOf(e.status), paymentHash = e.paymentHash, verifyUrl = e.verifyUrl,
                viaQr = e.viaQr, selfReported = e.selfReported, noInvoice = e.noInvoice,
                error = if (e.status == LegStatus.UNCERTAIN.name) "The app closed while this was being paid. Check your wallet before sending anything again; this may already have gone through." else null)
        }
        _state.update { it.copy(phase = BoostPhase.DONE, legs = legs) }
        scope.launch { watchUnconfirmed() }
    }

    // ── The press ───────────────────────────────────────────────────────────────────────────────────────

    /** Pay `sats`. Called once; a second press, or one while the first is running, does nothing. */
    fun start(sats: Long): Job? {
        if (payStarted) return null
        val minSats = BoostRules.minBoostSats(recipients.map { it.splitWeight })
        if (sats < minSats) { _state.update { it.copy(error = BoostRules.minBoostMessage(minSats)) }; return null }
        if (sats > BoostRules.MAX_SATS) { _state.update { it.copy(error = "Max ${BoostRules.fmt(BoostRules.MAX_SATS)} sats per boost.") }; return null }
        payStarted = true
        _state.update { it.copy(error = "") }
        return payScope.launch {
            // ⚠️ BEFORE THE PAYMENT, AND AWAITED: the signer asks at the press, never after the sats have gone.
            // It cannot fail the boost.
            presign(sats)
            if (cancelled) return@launch
            boost = BoostIdentity(BoostEngine.newBoostUuid(), sats, totalWeight)
            // ⚠️ A SPLIT OWED NOTHING IS NEVER ON THE LIST (the site's seed, Reed 2026-12-28): a weight of zero (the
            // show's side under a 100% song) starts SKIPPED, the state the payer gives it anyway, so it never shows
            // as a pending row that then vanishes. A small share is not zero; it gets a sat.
            _state.update { it.copy(phase = BoostPhase.SENDING, legs = recipients.indices.map { i ->
                Leg(i, recipients[i], 0, status = if (recipients[i].splitWeight > 0) LegStatus.PENDING else LegStatus.SKIPPED)
            }) }
            try {
                val shares = BoostRules.distributeSats(sats, recipients.map { it.splitWeight }, totalWeight)
                _state.update { s -> s.copy(legs = s.legs.mapIndexed { i, l -> l?.copy(sats = shares[i]) }) }
                engine.pay(recipients, totalWeight, sats, ctx()) { setLeg(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("boost pass threw: ${e.javaClass.simpleName}")
                // ⚠️ BACK TO THE FORM ONLY IF NO SPLIT EVER LEFT PENDING. Once one did, a second press would pay it
                // again: the pass ends here, and a split caught mid-payment is UNCERTAIN, never re-paid.
                // A split seeded SKIPPED (weight zero) was never attempted either.
                if (_state.value.legs.all { it == null || it.status == LegStatus.PENDING || it.status == LegStatus.SKIPPED }) {
                    payStarted = false
                    _state.update { it.copy(phase = BoostPhase.FORM, error = e.message ?: "Boost failed to start") }
                    return@launch
                }
                _state.update { s -> s.copy(legs = s.legs.map { l ->
                    when (l?.status) {
                        LegStatus.PAYING -> l.copy(status = LegStatus.UNCERTAIN, error = "Not confirmed yet. Don’t send it again; it may already be on its way.")
                        LegStatus.PENDING -> l.copy(status = LegStatus.FAILED, error = "This split was never attempted.", noInvoice = true)
                        else -> l
                    }
                }) }
                record()
            }
            _state.update { it.copy(phase = BoostPhase.DONE) }
            if (cancelled) return@launch
            scope.launch { watchUnconfirmed() }
        }
    }

    /**
     * The note for the case where every split pays, signed now. `distributeSats` floors and hands back the
     * remainder, so the splits it attempts sum to exactly the typed amount; a full note with no shortfall line
     * is therefore correct in exactly one case, and the publish step checks that case before using it.
     */
    private suspend fun presign(sats: Long) {
        presigned = null
        if (noteRoute != NoteRoute.DONOR) return
        val projected = BoostRules.distributeSats(sats, recipients.map { it.splitWeight }, totalWeight).count { it > 0 }.toLong()
        if (projected == 0L) return
        try {
            val signed = notes.sign(noteFor(sats, projected, projected)) ?: return
            presigned = Presigned(signed, sats, projected)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("pre-sign declined or failed; the note falls back to a press")
        }
    }

    private fun noteFor(sats: Long, legsPaid: Long, legsTotal: Long) = Boostagram.note(
        sats = sats, legsPaid = legsPaid, legsTotal = legsTotal, message = message,
        episodeTitle = meta.episodeTitle, podcastGuid = meta.podcastGuid, itemGuid = meta.itemGuid,
        gif = gif, playlistGuid = meta.playlistGuid,
        // NIP-27: the note tags each person its text mentions (`nostr:npub1…`, Mentions.kt). Only a note the member
        // signs carries them; the site keeps them off its bot route, which the app does not have.
        mentionPubkeys = if (noteRoute == NoteRoute.DONOR) Mentions.mentionedPubkeys(message) else emptyList(),
    )

    // ── After the pass: the watch, Check again, Retry, QR ───────────────────────────────────────────────

    private fun checkable(l: Leg?) = l != null && l.status == LegStatus.UNCERTAIN && l.paymentHash != null

    private suspend fun watchUnconfirmed() {
        val targets = _state.value.legs.withIndex().filter { checkable(it.value) }.map { it.index }
        if (targets.isEmpty()) { _state.update { it.copy(watchSettled = true) }; maybeAutoShare(); return }
        _state.update { it.copy(checking = it.checking + targets) }
        targets.map { i ->
            scope.launch {
                val leg = _state.value.legs[i]!!
                val res = try { engine.confirmLegSettled(leg.paymentHash, leg.verifyUrl, WATCH_MS, 3000) } catch (e: CancellationException) { throw e } catch (e: Exception) { "unknown" }
                applyCheck(i, res)
                _state.update { it.copy(checking = it.checking - i) }
                maybeAutoShare()
            }
        }.joinAll()
        _state.update { it.copy(watchSettled = true) }
        maybeAutoShare()
    }

    private fun applyCheck(i: Int, res: String) = when (res) {
        "settled" -> updateLeg(i) { it.copy(status = LegStatus.PAID, error = null) }
        "failed" -> updateLeg(i) { it.copy(status = LegStatus.FAILED, error = "Your wallet reports this payment failed.") }
        else -> updateLeg(i) { it.copy(error = "Still unconfirmed. Check your wallet before sending anything again; this may already have gone through.") }
    }

    private fun noteLocked() = _state.value.shareState.let { it == ShareState.SHARED || it == ShareState.SIGNING }

    /** ⚠️ FAILED ONLY. Not once an invoice for it is, or may be, in another wallet; not when its own limits refuse the amount. */
    fun canRetry(i: Int): Boolean {
        val l = _state.value.legs.getOrNull(i) ?: return false
        return !recovered && l.status == LegStatus.FAILED && l.qr == null && l.unpayable == null && !noteLocked() &&
            i !in _state.value.repaying && i !in qrLock
    }

    fun canCheck(i: Int) = checkable(_state.value.legs.getOrNull(i)) && i !in _state.value.checking && !noteLocked()

    fun retry(i: Int) {
        if (!canRetry(i)) return
        val leg = _state.value.legs[i]!!
        val recipient = recipients[i]
        _state.update { it.copy(repaying = it.repaying + i) }
        updateLeg(i) { it.copy(status = LegStatus.PAYING, error = null, qrError = null) }
        payScope.launch {
            try {
                engine.pay(listOf(recipient), recipient.splitWeight.takeIf { it > 0 } ?: 1.0, leg.sats, ctx(), indexes = listOf(i)) { l ->
                    // Marked as being checked BEFORE the status lands, so the note cannot go out before the watch starts.
                    if (l.status == LegStatus.UNCERTAIN) _state.update { it.copy(checking = it.checking + i) }
                    setLeg(l.copy(sats = leg.sats))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // ⚠️ Never downgrade a split that already reported in: UNCERTAIN turned FAILED gets a re-pay button.
                val cur = _state.value.legs[i]?.status
                if (cur != LegStatus.PAID && cur != LegStatus.UNCERTAIN) updateLeg(i) { it.copy(status = LegStatus.FAILED, error = e.message ?: "Retry failed") }
            } finally {
                _state.update { it.copy(repaying = it.repaying - i) }
            }
            val status = _state.value.legs[i]?.status
            if (status == LegStatus.FAILED) _state.update { it.copy(retried = it.retried + i) }
            if (status == LegStatus.UNCERTAIN && !cancelled) {
                val l = _state.value.legs[i]!!
                val res = if (l.paymentHash != null) try { engine.confirmLegSettled(l.paymentHash, l.verifyUrl, WATCH_MS, 3000) } catch (e: CancellationException) { throw e } catch (e: Exception) { "unknown" } else "unknown"
                applyCheck(i, res)
                if (res == "failed") _state.update { it.copy(retried = it.retried + i) }
                _state.update { it.copy(checking = it.checking - i) }
            }
            maybeAutoShare()
        }
    }

    /** Check again: looks, never pays. */
    fun check(i: Int) {
        if (!canCheck(i)) return
        val leg = _state.value.legs[i]!!
        _state.update { it.copy(checking = it.checking + i) }
        scope.launch {
            try {
                applyCheck(i, engine.confirmLegSettled(leg.paymentHash, leg.verifyUrl, RECHECK_MS, 3000))
            } finally {
                _state.update { it.copy(checking = it.checking - i) }
                maybeAutoShare()
            }
        }
    }

    /** The other-wallet offer: shown for a split that failed again on Retry, with an address, and an invoice was ever possible. */
    fun canOfferQr(i: Int): Boolean {
        if (recovered) return false
        val l = _state.value.legs.getOrNull(i) ?: return false
        return l.status == LegStatus.FAILED && i in _state.value.retried && !l.noInvoice && recipients[i].type == "lnaddress" && l.unpayable == null
    }

    /**
     * Ask a failed split's recipient for an invoice another wallet can pay. Pays nothing.
     * ⚠️ FROM HERE ON THIS SPLIT CAN NEVER BE RETRIED: the app cannot know whether a wallet it never saw paid it.
     */
    fun requestQr(i: Int) {
        if (recovered) return
        val leg = _state.value.legs.getOrNull(i) ?: return
        if (recipients[i].type != "lnaddress" || leg.status != LegStatus.FAILED || leg.qr != null) return
        if (noteLocked() || i in _state.value.repaying || i in qrLock) return
        qrLock += i
        _state.update { it.copy(qrBusy = it.qrBusy + i) }
        updateLeg(i) { it.copy(qrError = null) }
        scope.launch {
            try {
                val got = engine.requestLegInvoice(recipients[i], leg.sats, ctx())
                if (!Regex("^ln[a-z0-9]+$", RegexOption.IGNORE_CASE).matches(got.invoice)) throw Exception("That didn’t come back as a Lightning invoice.")
                updateLeg(i) { it.copy(qr = got, error = null, qrError = null) }
                watchQr(i, QR_WATCH_MS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                qrLock -= i
                updateLeg(i) { it.copy(qrError = e.message ?: "No invoice came back.") }
            } finally {
                _state.update { it.copy(qrBusy = it.qrBusy - i) }
            }
        }
    }

    private val qrWatches = HashMap<Int, Job>()
    val qrWatching = MutableStateFlow<Set<Int>>(emptySet())

    /** The recipient's LUD-21 alone (the connected wallet never saw this invoice), for ten minutes, then on request. */
    fun watchQr(i: Int, deadlineMs: Long = RECHECK_MS) {
        val qr = _state.value.legs.getOrNull(i)?.qr ?: return
        if (qr.paymentHash == null || qr.verifyUrl?.startsWith("https://", ignoreCase = true) != true) return
        if (noteLocked() || qrWatches[i]?.isActive == true) return
        qrWatching.update { it + i }
        qrWatches[i] = scope.launch {
            try {
                val res = engine.confirmLegSettled(qr.paymentHash, qr.verifyUrl, deadlineMs, QR_POLL_MS, useWallet = false)
                val l = _state.value.legs[i]
                if (res == "settled" && l?.status == LegStatus.FAILED && !noteLocked()) {
                    updateLeg(i) { it.copy(status = LegStatus.PAID, viaQr = true, selfReported = false, error = null, paymentHash = qr.paymentHash, verifyUrl = qr.verifyUrl) }
                }
            } finally {
                qrWatching.update { it - i }
            }
        }
    }

    /** "I paid this invoice": the booster's word, counted as theirs (viaQr, selfReported). */
    fun selfReport(i: Int) {
        val leg = _state.value.legs.getOrNull(i) ?: return
        if (leg.status != LegStatus.FAILED || leg.qr == null || noteLocked()) return
        updateLeg(i) { it.copy(status = LegStatus.PAID, viaQr = true, selfReported = true, error = null, paymentHash = leg.qr.paymentHash, verifyUrl = leg.qr.verifyUrl) }
    }

    /** "It went through in my wallet": nothing changes status, nothing is paid; the unconfirmed splits count. */
    fun canAttest(): Boolean {
        val s = _state.value; val f = figures(s)
        return s.phase == BoostPhase.DONE && noteRoute != NoteRoute.NONE && s.watchSettled && !f.stillChecking && !s.attested &&
            f.unconfirmedCount > 0 && !f.unconfirmedCounted && !noteLocked()
    }

    fun attest() { if (canAttest()) { _state.update { it.copy(attested = true) }; maybeAutoShare() } }

    fun attestLabel(): String {
        val f = figures()
        val claim = if (f.unconfirmedCount == 1L) "It went through in my wallet" else "All ${f.unconfirmedCount} went through in my wallet"
        return if (f.paidCount + f.unconfirmedCount == f.activeCount) "$claim, post my boost" else claim
    }

    fun selfReportLabel(): String {
        val s = _state.value; val f = figures(s)
        val posts = s.phase == BoostPhase.DONE && noteRoute != NoteRoute.NONE && s.shareState == ShareState.IDLE && !autoShared &&
            s.watchSettled && !f.stillChecking && f.landedCount + 1 == f.activeCount
        return if (posts) "I paid this invoice, post my boost" else "I paid this invoice"
    }

    fun chooseFigure(choice: String) { if (choice == "intended" || choice == "paid") _state.update { it.copy(noteChoice = choice) } }

    // ── The note ────────────────────────────────────────────────────────────────────────────────────────

    /**
     * A clean boost posts its note by itself, once: no split failed, the watch has had its turn, nothing is
     * still being checked, and every split landed. A failed split is the state in which the booster may still
     * change what the note should say, so that one gets the button instead.
     */
    @Synchronized private fun maybeAutoShare() {
        val s = _state.value
        if (cancelled || s.phase != BoostPhase.DONE || noteRoute == NoteRoute.NONE) return
        if (autoShared || s.shareState != ShareState.IDLE) return
        val f = figures(s)
        if (!s.watchSettled || f.stillChecking || f.landedSats <= 0) return
        if (f.activeCount == 0L || f.landedCount != f.activeCount) return
        autoShared = true
        // ⚠️ THE IDENTITY IS RE-CHECKED, NOT ASSUMED: the right count with a different figure is not the case
        // the pre-signed note describes.
        val pre = presigned
        if (pre != null && pre.sats == f.landedSats && pre.legs == f.activeCount) {
            scope.launch { publishPresigned(pre) }
            return
        }
        presigned = null
        share()
    }

    private suspend fun publishPresigned(pre: Presigned) {
        _state.update { it.copy(shareState = ShareState.SIGNING, shareError = "") }
        val ok = try { notes.publish(pre.event) } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
        if (cancelled) return
        if (ok) _state.update { it.copy(shareState = ShareState.SHARED, postedSats = pre.sats) }
        else {
            // Dropped, so the button signs a FRESH note from where the splits are by then.
            presigned = null
            _state.update { it.copy(shareState = ShareState.ERROR, shareError = "Couldn’t post the note. Your boost still went through.") }
        }
    }

    fun canShare(): Boolean {
        val s = _state.value
        return noteRoute == NoteRoute.DONOR && s.phase == BoostPhase.DONE && s.shareState != ShareState.SIGNING && s.shareState != ShareState.SHARED && figures(s).landedSats > 0
    }

    /** "Post to Nostr": a fresh note from live split state. */
    fun share() {
        if (!canShare()) return
        val f = figures()
        val figSats = f.credit.sats; val figShort = f.credit.short
        _state.update { it.copy(shareState = ShareState.SIGNING, shareError = "") }
        scope.launch {
            try {
                val signed = notes.sign(noteFor(figSats, if (figShort) f.landedCount else f.activeCount, f.activeCount))
                if (cancelled) return@launch
                if (signed == null) {
                    _state.update { it.copy(shareState = ShareState.ERROR, shareError = "The note wasn’t signed. Your boost still went through.") }
                    return@launch
                }
                // A last look: a split that moved while the signer was open must not be posted over.
                val now = figures()
                if (now.credit.sats < figSats || (now.credit.short && !figShort)) {
                    _state.update { it.copy(shareState = ShareState.ERROR, shareError = "A split changed while the note was being signed. Check the figure and post again.") }
                    return@launch
                }
                if (!notes.publish(signed)) throw Exception("Couldn’t post the note. Your boost still went through.")
                _state.update { it.copy(shareState = ShareState.SHARED, postedSats = figSats) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(shareState = ShareState.ERROR, shareError = e.message ?: "Couldn’t post the note. Your boost still went through.") }
            }
        }
    }

    /** Closed: watches stop, nothing more is posted. A payment in flight is not cancelled (the screen asks first). */
    fun close() {
        cancelled = true
        scope.cancel()
    }

    /** True while a payment is going out: the screen asks before it lets the booster leave. */
    fun paying(): Boolean = _state.value.phase == BoostPhase.SENDING || _state.value.repaying.isNotEmpty()

    companion object {
        private const val TAG = "OBBoost"
        const val WATCH_MS = 90_000L
        const val RECHECK_MS = 30_000L
        const val QR_WATCH_MS = 600_000L
        const val QR_POLL_MS = 5_000L

        private val PAY_STAGES: List<Pair<Int, ((String) -> String)?>> = listOf(
            0 to null,
            12 to { n -> "Still waiting on your wallet for $n. That happens when a route is slow." },
            30 to { n -> "Still trying to reach $n. Nothing has failed; some destinations take longer than others." },
            60 to { n -> "Still going. If $n doesn’t answer shortly we’ll move on and tell you exactly where it stands." },
        )
        fun payStageText(seconds: Long, name: String): String? =
            PAY_STAGES.lastOrNull { seconds >= it.first }?.second?.invoke(name.ifEmpty { "this recipient" })

        private val CHECK_STAGES = listOf(
            0 to "Waiting for their wallet to confirm this one.",
            15 to "Still waiting. Some wallets take a minute to confirm, and nothing has failed.",
            35 to "Still working on it. Hang tight; the sats may already be on their way.",
            60 to "Still going. We’ll stop checking shortly and tell you exactly where it stands.",
        )
        fun checkStageText(seconds: Long): String = CHECK_STAGES.last { seconds >= it.first }.second
    }
}
