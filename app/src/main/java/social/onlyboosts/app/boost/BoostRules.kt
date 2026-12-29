package social.onlyboosts.app.boost

import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/**
 * The website's pure boost rules, ported line for line (`~/onlyboosts-web` main:
 * `login-widget/src/lib/externalBoost.js`, `externalBoostagram.js`, `utils.js`, `paymentLookup.js`).
 * `docs/money-paths.md` there is the authority and the reasons live in it; this file keeps only what a
 * change here would break. `BoostRulesTest` checks every function against vectors generated from the
 * shipped JavaScript (`tools/boost-vectors/`), so a drift fails a test rather than a payment.
 */

/** A value-block recipient, as `/api/value` names it. `splitWeight` may be fractional. */
data class Recipient(
    val name: String,
    val type: String,          // "lnaddress" or "node"
    val address: String,
    val splitWeight: Double,
    val customKey: String? = null,
    val customValue: String? = null,
)

enum class LegStatus { PENDING, PAYING, PAID, FAILED, SKIPPED, UNCERTAIN }

object BoostRules {
    const val MAX_MESSAGE_BYTES = 300
    const val MAX_SENDER_NAME_CHARS = 40
    const val MIN_SATS = 21L
    const val MAX_SATS = 5_000_000L
    const val FULL_CREDIT_NUM = 9L
    const val FULL_CREDIT_DEN = 10L

    /**
     * The split with no network and no wallet, the site's `distributeSats` (one-sat-min, 174d0851).
     *
     * ⚠️ EVERY SPLIT GETS AT LEAST ONE SAT (Reed, 2026-12-27): a split whose share works out under one sat is
     * pinned at 1, and what is left (the amount less one sat per pinned split) is divided by weight over the
     * rest, again until none of the rest falls under a sat. The rest floor, then the shortfall is handed back a
     * sat at a time to the largest weights, so the legs sum to `totalSats` exactly. That identity is what a
     * pre-signed note stakes itself on; the publish step re-checks it, and that check is the guard. With fewer
     * sats than splits nothing is pinned (the old rule: a share under a sat is zero and skipped), and a split
     * of weight zero is never paid. With no share under a sat this is the old arithmetic exactly.
     */
    fun distributeSats(totalSats: Long, weights: List<Double>, totalWeight: Double): List<Long> {
        fun weightOf(i: Int) = if (weights[i] > 0) weights[i] else 0.0
        val live = weights.indices.filter { weightOf(it) > 0 }
        val pinned = LinkedHashSet<Int>()   // insertion order, as a JavaScript Set's, for the same float sums
        fun restWeight() = totalWeight - pinned.fold(0.0) { a, i -> a + weightOf(i) }
        if (live.isNotEmpty() && totalSats >= live.size) {
            while (true) {
                val rest = live.filter { it !in pinned }
                val restWeight = restWeight()
                val pool = totalSats - pinned.size
                val under = rest.filter { pool.toDouble() * weightOf(it) < restWeight }
                if (under.isEmpty() || under.size == rest.size) break
                pinned.addAll(under)
            }
        }
        val sats = LongArray(weights.size)
        for (i in pinned) sats[i] = 1
        val rest = weights.indices.filter { it !in pinned }
        val pool = totalSats - pinned.size
        val restWeight = restWeight()
        for (i in rest) sats[i] = if (restWeight > 0) floor((pool.toDouble() * weights[i]) / restWeight).toLong() else 0
        var remainder = pool - rest.sumOf { sats[it] }
        val byWeight = rest.sortedByDescending { weights[it] }   // stable, as V8's sort is
        var i = 0
        while (remainder > 0 && byWeight.isNotEmpty()) { sats[byWeight[i % byWeight.size]] += 1; remainder--; i++ }
        return sats.toList()
    }

    /** The smallest boost that can give each split a sat: the site's minimum, or the number of splits when a
     *  song has more of them than that (the site's `minBoostSats`). */
    fun minBoostSats(weights: List<Double>, siteMinimum: Long = MIN_SATS): Long = max(siteMinimum, weights.count { it > 0 }.toLong())

    /** What the boost window says to an amount under [minBoostSats], in the site's words. */
    fun minBoostMessage(minSats: Long): String =
        if (minSats > MIN_SATS) "This boost pays $minSats splits, so the minimum boost is $minSats sats: at least one for each."
        else "Minimum boost is $MIN_SATS sats."

    data class NoteFigure(
        val eligible: Boolean, val full: Boolean, val sats: Long, val short: Boolean,
        val landedSats: Long, val landedLegs: Long,
    )

    /**
     * Which figure a boost's note carries. An unconfirmed split counts beside at least one split the
     * connected wallet confirmed (or the booster's own word, `attested`); only a FAILED split lowers the
     * figure. With 90% landed the note may carry the typed amount, and then no splits line.
     */
    fun resolveNoteFigure(
        paidSats: Long, intendedSats: Long, legsPaid: Long, legsTotal: Long,
        unconfirmedSats: Long = 0, legsUnconfirmed: Long = 0, walletPaidSats: Long = paidSats,
        attested: Boolean = false, donation: Boolean = false, choice: String = "intended",
    ): NoteFigure {
        fun whole(n: Long) = max(0L, n)
        val paid = whole(paidSats)
        val intended = whole(intendedSats)
        val counts = attested || whole(walletPaidSats) > 0
        val landedSats = paid + (if (counts) whole(unconfirmedSats) else 0)
        val landedLegs = whole(legsPaid) + (if (counts) whole(legsUnconfirmed) else 0)
        val eligible = !donation && landedSats > 0 && landedSats < intended &&
            landedSats * FULL_CREDIT_DEN >= intended * FULL_CREDIT_NUM
        val full = eligible && choice != "paid"
        return NoteFigure(eligible, full, if (full) intended else landedSats, !full && landedLegs < whole(legsTotal), landedSats, landedLegs)
    }

    /** UTF-8 length as the browser's TextEncoder counts it (a lone surrogate is three bytes). */
    fun utf8Bytes(s: String): Int {
        var n = 0
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1])) { n += 4; i += 2; continue }
            n += when { c.code < 0x80 -> 1; c.code < 0x800 -> 2; else -> 3 }
            i++
        }
        return n
    }

    /** Cut to `max` bytes on a code point boundary, never inside one. */
    fun clipMessage(s: String, maxBytes: Int = MAX_MESSAGE_BYTES): String {
        if (utf8Bytes(s) <= maxBytes) return s
        var n = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val len = Character.charCount(cp)
            val b = utf8Bytes(s.substring(i, i + len))
            if (n + b > maxBytes) break
            n += b
            i += len
        }
        return s.substring(0, i)
    }

    // JavaScript's \s and String.prototype.trim set, which Kotlin's isWhitespace does not match exactly.
    internal const val JS_SPACE = "\\t\\n\\u000B\\f\\r \\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff"
    private val JS_SPACES = Regex("[$JS_SPACE]+")
    private val JS_TRIM = Regex("^[$JS_SPACE]+|[$JS_SPACE]+$")
    fun jsTrim(s: String) = s.replace(JS_TRIM, "")

    private val JS_SPACE_RUN = Regex("[$JS_SPACE]+")

    /** JavaScript's `s.replace(/\s+/g, ' ').trim()`: every run of whitespace, line breaks included, as one space. */
    fun foldSpace(s: String) = jsTrim(s.replace(JS_SPACE_RUN, " "))

    private val JS_DECIMAL = Regex("^[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?$")
    private val JS_RADIX = Regex("^0([xXoObB])([0-9a-fA-F]+)$")

    /**
     * JavaScript's `Number(text)`: trimmed, empty is 0, `0x`/`0o`/`0b` integers, signed Infinity, plain decimals;
     * anything else NaN. Kotlin's own parser differs both ways ("5d" passes it, "0x10" fails it), and a split weight
     * read differently from the site would pay a different set of recipients.
     */
    fun jsNumber(text: String): Double {
        val t = jsTrim(text)
        if (t.isEmpty()) return 0.0
        when (t) { "Infinity", "+Infinity" -> return Double.POSITIVE_INFINITY; "-Infinity" -> return Double.NEGATIVE_INFINITY }
        JS_RADIX.find(t)?.let { m ->
            val radix = when (m.groupValues[1].lowercase()) { "x" -> 16; "o" -> 8; else -> 2 }
            return m.groupValues[2].toBigIntegerOrNull(radix)?.toDouble() ?: Double.NaN
        }
        return if (JS_DECIMAL.matches(t)) t.toDouble() else Double.NaN
    }
    fun jsTrimEnd(s: String) = s.replace(Regex("[$JS_SPACE]+$"), "")

    /** A typed "From" name: no line breaks, no 📱 (the collector's `via` marker), 40 characters. */
    fun sanitizeSenderName(value: String): String {
        val s = value.replace(Regex("[\\u0000-\\u001f\\u007f\\u2028\\u2029]+"), " ")
            .replace("📱", "")
            .replace(JS_SPACES, " ")
        val t = jsTrim(s)
        return jsTrim(t.substring(0, minOf(t.length, MAX_SENDER_NAME_CHARS)))
    }

    /**
     * The wallet's own NIP-47 codes plus the prose patterns. What is NOT here is the whole of its safety:
     * TIMEOUT and ERROR say nothing about settlement. Only add a code meaning no HTLC survived. ⚠️ ONLY THE
     * WALLET'S OWN ERROR REPLY MAY BE TESTED HERE: a reply timeout or a transport failure is ambiguous
     * whatever its text says (the caller classifies by exception type first).
     */
    private val WALLET_CLEAN_FAILURE_RE = Regex("FAILURE_REASON_(NO_ROUTE|INSUFFICIENT_BALANCE|INCORRECT_PAYMENT_DETAILS)", RegexOption.IGNORE_CASE)
    private val CLEAN_PROSE_RE = Regex("rejected|denied|declined|insufficient|not enough|no funds|balance too low|expired|no route|unable to find route|route not found", RegexOption.IGNORE_CASE)
    fun isCleanPaymentDecline(msg: String) = CLEAN_PROSE_RE.containsMatchIn(msg) || WALLET_CLEAN_FAILURE_RE.containsMatchIn(msg)

    /** A wallet saying it cannot keysend at all, as opposed to declining this payment. */
    val KEYSEND_UNSUPPORTED_RE = Regex("not_implemented|not implemented|unsupported|method not found", RegexOption.IGNORE_CASE)
    fun isCleanDecline(msg: String) = isCleanPaymentDecline(msg) || KEYSEND_UNSUPPORTED_RE.containsMatchIn(msg)

    fun friendlyError(msg: String): String {
        val s = msg
        if (KEYSEND_UNSUPPORTED_RE.containsMatchIn(s)) return "Your wallet can't pay node addresses (keysend). Your own node, or Alby Hub, can."
        if (Regex("rejected|denied|declined", RegexOption.IGNORE_CASE).containsMatchIn(s)) return "Payment declined in your wallet."
        if (Regex("insufficient|not enough|no funds|balance too low", RegexOption.IGNORE_CASE).containsMatchIn(s)) return "Not enough balance in your wallet."
        if (Regex("expired", RegexOption.IGNORE_CASE).containsMatchIn(s)) return "The invoice expired before it could be paid."
        if (Regex("no route|route not found|unable to find route", RegexOption.IGNORE_CASE).containsMatchIn(s)) return "No payment route to this recipient."
        return if (s.length > 140) s.substring(0, 140) + "…" else s.ifEmpty { "Payment failed." }
    }

    fun fmt(n: Long): String = String.format(Locale.US, "%,d", n)

    /** A failure no wallet and no second attempt can change: the recipient's own published limits. */
    class Unpayable(val kind: String, message: String) : Exception(message)

    fun sendableLimit(minSendable: Double?, maxSendable: Double?, sats: Long): Unpayable? {
        val msats = sats * 1000.0
        if (maxSendable != null && (maxSendable <= 0 || (minSendable != null && maxSendable < minSendable))) {
            return Unpayable("closed", "This recipient’s Lightning address is not accepting payments right now, so this split was not sent. That is on their side; your wallet was never asked to pay it.")
        }
        if (minSendable != null && msats < minSendable) {
            return Unpayable("min", "This recipient only takes payments of ${fmt(ceil(minSendable / 1000).toLong())} sats or more, and this split came to ${fmt(sats)}. Your wallet was never asked to pay it; a larger boost would reach them.")
        }
        if (maxSendable != null && msats > maxSendable) {
            return Unpayable("max", "This recipient takes at most ${fmt(floor(maxSendable / 1000).toLong())} sats in one payment, and this split came to ${fmt(sats)}. Your wallet was never asked to pay it.")
        }
        return null
    }

    /** NIP-47 lookup_invoice answer to a state. `failed` only from the wallet's explicit word. */
    fun classifyLookup(state: String?, settledAt: Double?, preimage: String?, isObject: Boolean): String {
        if (!isObject) return "unknown"
        val st = state?.lowercase() ?: ""
        if (st == "settled") return "settled"
        if (st == "failed") return "failed"
        if (st == "pending" || st == "accepted") return "pending"
        if (settledAt != null && settledAt > 0) return "settled"
        if (preimage != null && Regex("^[0-9a-f]{64}$", RegexOption.IGNORE_CASE).matches(preimage)) return "settled"
        return "pending"
    }

    /** A lookup that threw. NOT_FOUND is `unknown`: a payment the wallet cannot find is not one it proved it never made. */
    fun classifyLookupError(code: String?, message: String?): String {
        val c = (code ?: "").uppercase()
        val m = message ?: ""
        if (c == "NOT_IMPLEMENTED" || c == "RESTRICTED" || c == "UNAUTHORIZED") return "unsupported"
        if (Regex("failed validation", RegexOption.IGNORE_CASE).containsMatchIn(m)) return "unsupported"
        if (Regex("not implemented|unsupported method|unknown method", RegexOption.IGNORE_CASE).containsMatchIn(m)) return "unsupported"
        return "unknown"
    }

    /** 'no' only on an explicit, non-empty method list without pay_keysend; nothing listed is 'unknown'. */
    fun keysendSupportOf(methods: List<String>?): String =
        if (methods.isNullOrEmpty()) "unknown" else if ("pay_keysend" in methods) "yes" else "no"
}
