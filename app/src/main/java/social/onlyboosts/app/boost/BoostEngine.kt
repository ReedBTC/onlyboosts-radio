package social.onlyboosts.app.boost

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.security.SecureRandom
import java.util.UUID

/**
 * The connected wallet, as the boost engine sees it. Implemented over NWC by `NwcBoostWallet`; faked in
 * tests.
 *
 * ⚠️ THE EXCEPTION TYPE IS THE FIRST CLASSIFIER. Only [WalletRefused], the wallet's own error reply, may be
 * read as a clean decline (and then only if its text says so). Any other throw from a pay call (a reply
 * timeout, a relay fault) means the payment may be in flight, whatever its message says.
 */
interface BoostWallet {
    /** The preimage, or null for an answer without one. */
    suspend fun payInvoice(invoice: String): String?
    suspend fun payKeysend(amountMsat: Long, pubkey: String, preimageHex: String, tlv: List<Boostagram.Tlv>): String?
    /** NIP-47 lookup_invoice, classified: settled, failed, pending, unknown or unsupported. Never throws. */
    suspend fun lookup(paymentHash: String): String
    /** The wallet's advertised `pay_keysend`, cached; every uncertainty is false. */
    suspend fun canKeysend(): Boolean
    /** A capability error out of a real attempt: no later leg is upgraded (until the wallet changes). */
    fun noteKeysendUnsupported()
}

class WalletRefused(message: String) : Exception(message)

/** One split of one boost, as the screen and the note read it. Immutable; every change is a new copy. */
data class Leg(
    val index: Int,
    val recipient: Recipient,
    val sats: Long,
    val status: LegStatus = LegStatus.PENDING,
    val error: String? = null,
    val paymentHash: String? = null,
    val verifyUrl: String? = null,
    val startedAt: Long? = null,
    /** Failed before any invoice existed: the recipient's side, so a second wallet would get the same answer. */
    val noInvoice: Boolean = false,
    /** The recipient's own limits exclude this amount: 'closed', 'min' or 'max'. No Retry. */
    val unpayable: String? = null,
    val keysendUpgrade: Boolean = false,
    val keysendFellBack: Boolean = false,
    /** Paid from another wallet by QR; not evidence the connected wallet was alive. */
    val viaQr: Boolean = false,
    val selfReported: Boolean = false,
    val qr: QrInvoice? = null,
    val qrError: String? = null,
)

data class QrInvoice(val invoice: String, val verifyUrl: String?, val paymentHash: String?)

/** What every split's boostagram says about the whole boost: its id, its total as typed, its weight sum. */
data class BoostIdentity(val uuid: String, val totalSats: Long, val totalWeight: Double)

data class BoostMeta(
    val showTitle: String, val episodeTitle: String, val podcastGuid: String, val itemGuid: String, val feedUrl: String,
    /** The album feed's author, for the note's 🎵 line; empty when unknown. Every song the app plays is music. */
    val artist: String = "",
    /**
     * The playlist the song was playing from, when it was one; empty otherwise. It reaches the boost note's tags and
     * nothing else: no split, no invoice and no boostagram reads it.
     */
    val playlistGuid: String = "",
)

/**
 * The website's `externalBoost.js#payExternalBoost`, ported. Legs run one at a time, each in its own
 * try/catch; one failing leg never stops the others; nothing here throws on a partial failure.
 *
 * The rules that keep a recipient from being paid twice, all from `docs/money-paths.md`:
 * - FAILED only from the wallet's clean decline, a lookup's explicit `failed`, or an error before any
 *   invoice existed. Everything else after an invoice was handed over is UNCERTAIN, and nothing re-pays
 *   UNCERTAIN, anywhere.
 * - The payment hash is on the leg (and so persisted by the caller) before the wallet is asked.
 * - An upgraded keysend the wallet cleanly declined falls back to the invoice, once, with its hash cleared.
 */
class BoostEngine(
    private val wallet: BoostWallet,
    private val lnurl: Lnurl = Lnurl(),
    private val keysend: KeysendLookup = KeysendLookup(),
    private val now: () -> Long = System::currentTimeMillis,
    /** Never handed a secret, an invoice or a message: counts, types and outcomes only. */
    private val log: (String) -> Unit = { Log.i(TAG, it) },
) {
    class Context(
        val message: String,
        val senderName: String,
        val senderPubkey: String,
        val meta: BoostMeta,
        val boost: BoostIdentity,
        /** Prefetched LNURL metadata by address; a miss or a null is fetched live. */
        val lnurlCache: Map<String, Lnurl.Meta?> = emptyMap(),
        /** The boostagram's `action`: "boost", or "auto" for an auto boost. */
        val action: String = Boostagram.ACTION_BOOST,
        /** The boostagram's `ts`, seconds into the song; an auto boost's is where the song ended. */
        val ts: Double? = null,
    )

    /**
     * Pay `recipients` their share of `totalSats`. On a Retry the caller passes one recipient with its own
     * sats and weight, and `ctx.boost` still carries the whole boost's id and total.
     * `onLeg` is called synchronously on every change; the caller persists there.
     */
    suspend fun pay(
        recipients: List<Recipient>, totalWeight: Double, totalSats: Long, ctx: Context,
        indexes: List<Int> = recipients.indices.toList(),
        onLeg: (Leg) -> Unit,
    ): List<Leg> {
        val shares = BoostRules.distributeSats(totalSats, recipients.map { it.splitWeight }, totalWeight)
        val legs = recipients.mapIndexed { i, r -> Leg(indexes[i], r, shares[i]) }.toMutableList()
        for (i in legs.indices) {
            var leg = legs[i]
            fun update(next: Leg) { leg = next; legs[i] = next; onLeg(next) }
            if (leg.sats <= 0) { update(leg.copy(status = LegStatus.SKIPPED)); continue }
            val started = now()
            try {
                val upgraded = if (leg.recipient.type == "lnaddress") resolveKeysendUpgrade(leg.recipient) else null
                if (upgraded != null) update(leg.copy(keysendUpgrade = true))
                var result = if (leg.recipient.type == "lnaddress" && upgraded == null) payLnaddress(leg, ctx, ::update)
                else payKeysend(leg, ctx, ::update, upgraded)
                // ⚠️ A CLEANLY DECLINED UPGRADE GOES BACK TO THE INVOICE. FAILED can only have come from a clean
                // decline here; UNCERTAIN must never reach this branch.
                if (upgraded != null && result.status == LegStatus.FAILED) {
                    // Back to PENDING: the keysend provably sent nothing, and the invoice has not been asked for yet.
                    update(leg.copy(status = LegStatus.PENDING, keysendFellBack = true, paymentHash = null, verifyUrl = null))
                    result = payLnaddress(leg, ctx, ::update)
                }
                update(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val detail = legErrorDetail(e)
                // Past an invoice, an exception is ignorance, not evidence: UNCERTAIN, never a re-pay.
                // PAYING counts as past the invoice even without a readable hash: the wallet may have it.
                update(if (leg.paymentHash != null || leg.status == LegStatus.PAYING) leg.copy(status = LegStatus.UNCERTAIN, error = detail)
                else leg.copy(status = LegStatus.FAILED, error = detail, noInvoice = true, unpayable = (e as? BoostRules.Unpayable)?.kind))
            }
            log("leg ${leg.index + 1}/${legs.size} ${leg.recipient.type}" +
                (if (leg.keysendUpgrade) (if (leg.keysendFellBack) "→keysend→invoice" else "→keysend") else "") +
                " ${leg.sats} sats → ${leg.status} in ${now() - started}ms" +
                // Why, when it did not pay: the wallet's or the recipient's own words (Reed, 2026-12-29, after a
                // wallet had to say why three splits failed). The same words the boost window shows on that split.
                (if (leg.status == LegStatus.PAID || leg.error.isNullOrBlank()) "" else ": ${leg.error}"))
        }
        return legs
    }

    private suspend fun resolveKeysendUpgrade(r: Recipient): Recipient? {
        val target = try {
            if (wallet.canKeysend()) keysend.lookup(r.address) else null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            ?: return null
        // ⚠️ Built field by field, never copied from the original: a value block's own routing pair belongs
        // to the node IT named, not this one.
        return Recipient(name = r.name, type = "node", address = target.pubkey, splitWeight = r.splitWeight,
            customKey = target.customKey, customValue = target.customValue)
    }

    /** Everything before a wallet is asked: metadata, limits, comment, invoice. Throws only pre-payment. */
    private suspend fun lnaddressInvoice(leg: Leg, ctx: Context): Triple<String, String?, String?> {
        val meta = ctx.lnurlCache[leg.recipient.address] ?: lnurl.fetchMeta(leg.recipient.address)
        BoostRules.sendableLimit(meta.minSendable, meta.maxSendable, leg.sats)?.let { throw it }
        val comment = Boostagram.lnurlComment(ctx.message, meta.commentAllowed)
        val inv = lnurl.fetchInvoice(meta.callback, leg.sats * 1000, comment)
        return Triple(inv.pr, inv.verify, Bolt11.paymentHash(inv.pr))
    }

    private suspend fun payLnaddress(leg0: Leg, ctx: Context, update: (Leg) -> Unit): Leg {
        val (pr, verify, hash) = lnaddressInvoice(leg0, ctx)
        var leg = leg0.copy(verifyUrl = verify, paymentHash = hash)
        update(leg)
        leg = leg.copy(status = LegStatus.PAYING, startedAt = now())
        update(leg)   // persisted with its hash before the wallet sees the invoice
        var preimage: String? = null
        var refused: WalletRefused? = null
        var other: Exception? = null
        try { preimage = wallet.payInvoice(pr) }
        catch (e: CancellationException) { throw e }
        catch (e: WalletRefused) { refused = e }
        catch (e: Exception) { other = e }
        if (preimage != null) return leg.copy(status = LegStatus.PAID, error = null)
        val msg = refused?.message ?: ""
        if (refused != null && BoostRules.isCleanDecline(msg)) return leg.copy(status = LegStatus.FAILED, error = BoostRules.friendlyError(msg))
        val settled = confirmLegSettled(leg.paymentHash, leg.verifyUrl, 8000, 1500)
        if (settled == "settled") return leg.copy(status = LegStatus.PAID, error = null)
        if (settled == "failed") return leg.copy(status = LegStatus.FAILED, error = "Your wallet reports this payment failed.")
        if (other != null) log("pay reply ambiguous: ${other.javaClass.simpleName}")
        return leg.copy(status = LegStatus.UNCERTAIN, error = "Not confirmed yet. Don’t send it again; it may already be on its way.")
    }

    private suspend fun payKeysend(leg0: Leg, ctx: Context, update: (Leg) -> Unit, upgraded: Recipient?): Leg {
        val dest = upgraded ?: leg0.recipient
        val pubkey = KeysendRules.nodePubkeyOf(dest.address)
            ?: return leg0.copy(status = LegStatus.FAILED, error = "This recipient’s node address isn’t a valid pubkey (${dest.address.take(24)}…).")
        val boostagram = Boostagram.build(Boostagram.Args(
            legMsats = leg0.sats * 1000, totalMsats = ctx.boost.totalSats * 1000, message = ctx.message,
            senderName = ctx.senderName, senderPubkey = ctx.senderPubkey, recipientName = leg0.recipient.name,
            boostUuid = ctx.boost.uuid, showTitle = ctx.meta.showTitle, episodeTitle = ctx.meta.episodeTitle,
            podcastGuid = ctx.meta.podcastGuid, itemGuid = ctx.meta.itemGuid, feedUrl = ctx.meta.feedUrl,
            // The note's link, as the site's boostagram carries it (OB-web, 2026-12-15). None without a title.
            boostLink = Boostagram.episodeLink(ctx.meta.itemGuid, ctx.meta.episodeTitle).orEmpty(),
            ts = ctx.ts, action = ctx.action,
        ))
        // ⚠️ THE HASH IS KNOWN BEFORE THE WALLET IS ASKED, because the app chooses the preimage, so a reply
        // that never arrives still leaves something to look up.
        val preimage = randomPreimageHex()
        val hash = Lnurl.sha256Hex(preimage)
        var leg = leg0.copy(paymentHash = hash, status = LegStatus.PAYING, startedAt = now())
        update(leg)
        var res: String? = null
        var refused: WalletRefused? = null
        var other: Exception? = null
        try { res = wallet.payKeysend(leg.sats * 1000, pubkey, preimage, Boostagram.toTlv(boostagram, dest.customKey, dest.customValue)) }
        catch (e: CancellationException) { throw e }
        catch (e: WalletRefused) { refused = e }
        catch (e: Exception) { other = e }
        if (res != null) return leg.copy(status = LegStatus.PAID, error = null)
        if (refused != null) {
            val msg = refused.message ?: ""
            if (BoostRules.KEYSEND_UNSUPPORTED_RE.containsMatchIn(msg)) wallet.noteKeysendUnsupported()
            if (BoostRules.isCleanDecline(msg)) return leg.copy(status = LegStatus.FAILED, error = BoostRules.friendlyError(msg))
        }
        val settled = confirmLegSettled(hash, null, 8000, 1500)
        if (settled == "settled") return leg.copy(status = LegStatus.PAID, error = null)
        if (settled == "failed") return leg.copy(status = LegStatus.FAILED, error = "Your wallet reports this payment failed.")
        val why = refused?.message ?: other?.let { "Your wallet didn’t answer in time." }
        return leg.copy(status = LegStatus.UNCERTAIN, error = why?.let { BoostRules.friendlyError(it) } ?: "Couldn’t confirm this keysend. Check your wallet.")
    }

    /**
     * Did it settle? The wallet's lookup and the recipient's LUD-21 run side by side under one deadline;
     * the first definite answer wins. `failed` only ever comes from the wallet's explicit word.
     */
    suspend fun confirmLegSettled(paymentHash: String?, verifyUrl: String?, deadlineMs: Long, intervalMs: Long, useWallet: Boolean = true): String {
        if (paymentHash == null) return "unknown"
        return coroutineScope {
            val answers = Channel<String>(2)
            val a = launch { answers.send(if (useWallet) confirmViaWallet(paymentHash, deadlineMs, intervalMs) else "unknown") }
            val b = launch {
                answers.send(if (verifyUrl != null) (if (lnurl.confirmSettled(verifyUrl, paymentHash, deadlineMs, intervalMs, now = now) == "settled") "settled" else "unknown") else "unknown")
            }
            var result = "unknown"
            for (n in 0 until 2) {
                val r = answers.receive()
                if (r == "settled" || r == "failed") { result = r; a.cancel(); b.cancel(); break }
            }
            result
        }
    }

    private suspend fun confirmViaWallet(paymentHash: String, deadlineMs: Long, intervalMs: Long): String {
        val until = now() + maxOf(0, deadlineMs)
        while (true) {
            val state = try { wallet.lookup(paymentHash) } catch (e: CancellationException) { throw e } catch (e: Exception) { "unknown" }
            if (state == "settled" || state == "failed" || state == "unsupported") return state
            if (now() + intervalMs > until) return "unknown"
            delay(intervalMs)
        }
    }

    /** An invoice for ONE failed split, for another wallet to pay (QR). Pays nothing itself. */
    suspend fun requestLegInvoice(recipient: Recipient, sats: Long, ctx: Context): QrInvoice {
        if (recipient.type != "lnaddress") throw Exception("This split has no Lightning address to ask for an invoice.")
        if (sats <= 0) throw Exception("Nothing to pay on this split.")
        try {
            val (pr, verify, hash) = lnaddressInvoice(Leg(0, recipient, sats), ctx)
            return QrInvoice(pr, verify, hash)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            throw Exception(legErrorDetail(e))
        }
    }

    companion object {
        private const val TAG = "OBBoost"
        private val random = SecureRandom()

        fun newBoostUuid(): String = UUID.randomUUID().toString()

        fun randomPreimageHex(): String = ByteArray(32).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }

        /** A pre-payment failure in the booster's words; a recipient's own reason verbatim and attributed. */
        fun legErrorDetail(e: Exception): String = when {
            e is BoostRules.Unpayable -> e.message ?: ""
            e is Lnurl.LnurlException && e.reason != null -> "Their Lightning provider said: ${e.reason}"
            else -> BoostRules.friendlyError(e.message ?: "")
        }
    }
}
