package social.onlyboosts.app.ui

import android.util.Log
import kotlinx.coroutines.delay
import social.onlyboosts.app.boost.BoostWallet
import social.onlyboosts.app.boost.Boostagram
import social.onlyboosts.app.boost.HttpGet
import social.onlyboosts.app.boost.NoteSink
import social.onlyboosts.app.boost.WalletRefused
import social.onlyboosts.app.nostr.NostrEvent

/**
 * DEBUG BUILDS ONLY, switched on by an adb extra (`debug_fake_wallet`): a pretend wallet, a pretend Lightning
 * server and a pretend signer, so the boost window's sending and done screens can be walked on the emulator.
 * Nothing here reaches a wallet, asks a real Lightning server for an invoice, or publishes anything.
 *
 * Modes: "ok" (every split pays), "fail" (the first split is declined each time, so Retry and then the QR panel
 * show), "unconfirmed" (no split confirms, so the watch runs and attest shows).
 */
class DebugBoostFakes(private val mode: String) {
    val wallet = object : BoostWallet {
        var failing: String? = null
        override suspend fun payInvoice(invoice: String): String? {
            delay(1500)
            return when (mode) {
                // The first split's invoice is declined every time it is tried, so Retry fails and the QR offer shows.
                "fail" -> if ((failing ?: invoice.also { failing = it }) == invoice) throw WalletRefused("FAILURE_REASON_NO_ROUTE") else "pre"
                "unconfirmed" -> throw IllegalStateException("no reply from the wallet")
                else -> "pre"
            }
        }
        override suspend fun payKeysend(amountMsat: Long, pubkey: String, preimageHex: String, tlv: List<Boostagram.Tlv>): String? {
            // What the recipient's node would read, so an emulator check can see the record (debug builds only).
            tlv.firstOrNull { it.type == Boostagram.TLV_BOOSTAGRAM }?.let { t ->
                val json = String(t.valueHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray(), Charsets.UTF_8)
                Log.i(TAG, "pretend keysend ${amountMsat / 1000} sats, record $json")
            }
            delay(1500)
            if (mode == "unconfirmed") throw IllegalStateException("no reply from the wallet")
            return "pre"
        }
        override suspend fun lookup(paymentHash: String) = "pending"
        override suspend fun canKeysend() = false
        override fun noteKeysendUnsupported() {}
    }

    /** Every metadata request answers for a made-up provider; every invoice request gets a made-up invoice for exactly the amount asked. */
    val http = HttpGet { url, _, _ ->
        delay(300)
        val host = url.removePrefix("https://").substringBefore('/')
        if (url.contains("/.well-known/lnurlp/")) {
            HttpGet.Response(200, """{"callback":"https://$host/debug-cb","minSendable":1000,"maxSendable":100000000000,"commentAllowed":200}""")
        } else if (url.contains("/debug-cb")) {
            val msats = Regex("[?&]amount=(\\d+)").find(url)?.groupValues?.get(1)?.toLong() ?: 0
            val comment = Regex("[?&]comment=([^&]*)").find(url)?.groupValues?.get(1)?.let { java.net.URLDecoder.decode(it, "UTF-8") }
            Log.i(TAG, "pretend invoice ${msats / 1000} sats, comment ${comment ?: "(none)"}")
            // lnbc<n>n: n × 100 msat. Junk after the separator, so no payment hash: nothing to look up.
            HttpGet.Response(200, """{"pr":"lnbc${msats / 100}n1debugfakeinvoice","verify":"https://$host/debug-verify"}""")
        } else HttpGet.Response(404, null)
    }

    private companion object { const val TAG = "OBDebugFake" }

    val notes = object : NoteSink {
        override suspend fun sign(note: Boostagram.Note): NostrEvent? {
            delay(800)
            return NostrEvent("debug", "debug", 0, 1, note.tags, note.content, "debug")
        }
        override suspend fun publish(event: NostrEvent): Boolean { delay(800); return true }
    }
}
