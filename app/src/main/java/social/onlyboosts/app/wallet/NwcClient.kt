package social.onlyboosts.app.wallet

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import social.onlyboosts.app.nostr.NostrEvent

/** The wallet answered with a NIP-47 error. [message] reads "CODE: wallet's message", the code verbatim. */
class NwcWalletException(val code: String, message: String) : Exception("$code: $message") {
    val walletMessage: String = message
}

/**
 * No answer arrived in time after the request may have reached the wallet. The outcome is UNKNOWN: a payment
 * may have gone through. Never treat this as a failure.
 */
class NwcReplyTimeoutException(val method: String) : Exception("no reply from the wallet to $method")

/**
 * A client for one Nostr Wallet Connect connection (NIP-47).
 *
 * Exception contract:
 * - [NwcWalletException]: the wallet answered with an error. The request is settled as failed by the wallet.
 * - [NwcReplyTimeoutException]: the request was sent and no verified answer came back. Ambiguous.
 * - [NwcTransportException]: the request never left the device (no relay took the subscription or the event).
 *   Once the event has been handed to any relay, every later problem surfaces as [NwcReplyTimeoutException].
 *
 * A request is signed once and never re-signed or re-sent. Nothing here logs the URI, the secret, payloads,
 * invoices or preimages.
 */
class NwcClient(
    private val uri: NwcUri,
    private val transport: NwcTransport = OkHttpNwcTransport(),
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    data class Info(val alias: String?, val methods: List<String>?, val encryptions: List<String>)

    /** The wallet's kind 13194 info event: its method list and its encryption tag, both space separated. */
    data class ServiceInfo(val capabilities: List<String>, val encryptions: List<String>)

    data class PayResult(val preimage: String?)

    /** A keysend TLV record; serialized as {"type": n, "value": "hex"}. */
    data class Tlv(val type: Long, val valueHex: String)

    private enum class Encryption { NIP04, NIP44 }

    private val infoMutex = Mutex()
    @Volatile private var serviceInfoCache: ServiceInfo? = null
    /** Set once every relay answered and none holds an info event: the wallet is NIP-04 only by the NIP's rule. */
    @Volatile private var noInfoEvent = false

    /**
     * Reads the wallet's info event (kind 13194). Null on a timeout or when no relay holds one. An event, or
     * every relay answering that it holds none, is cached for the life of this client; a timeout or a relay
     * that dropped is not, so the next call reads again.
     *
     * Read as the site's NWC library (@getalby/sdk 7) reads it: capabilities split on spaces, `|` or `,`; the
     * `encryption` tag split on spaces; with no `encryption` tag, nip04, plus nip44_v2 when a legacy `v` tag
     * says 1.0.
     */
    suspend fun serviceInfo(timeoutMs: Long = 4_500): ServiceInfo? {
        serviceInfoCache?.let { return it }
        if (noInfoEvent) return null
        return infoMutex.withLock {
            serviceInfoCache?.let { return@withLock it }
            if (noInfoEvent) return@withLock null
            readServiceInfo(timeoutMs)?.also { serviceInfoCache = it }
        }
    }

    private suspend fun readServiceInfo(timeoutMs: Long): ServiceInfo? {
        val events = mutableListOf<NostrEvent>()
        val finished = mutableSetOf<String>() // answered (EOSE), refused (CLOSED) or dropped
        val answered = mutableSetOf<String>() // EOSE only
        val allDone = CompletableDeferred<Unit>()
        val firstEvent = CompletableDeferred<Unit>()
        var expected: List<String>? = null // the relays the REQ went to; known once subscribe returns
        val lock = Any()
        fun checkDone() {
            val want = expected ?: return
            if (finished.containsAll(want)) allDone.complete(Unit)
        }
        fun relayDone(relay: String, eose: Boolean) = synchronized(lock) {
            finished += relay
            if (eose) answered += relay
            checkDone()
        }
        val listener = object : NwcTransport.Listener {
            override fun onEvent(relay: String, event: NostrEvent) {
                if (event.kind != KIND_INFO || event.pubkey != uri.walletPubkeyHex || !event.verify()) return
                synchronized(lock) { events += event }
                firstEvent.complete(Unit)
            }
            override fun onEose(relay: String) = relayDone(relay, eose = true)
            override fun onClosed(relay: String) = relayDone(relay, eose = false)
        }
        val filter = buildJsonObject {
            putJsonArray("kinds") { add(KIND_INFO) }
            putJsonArray("authors") { add(uri.walletPubkeyHex) }
            put("limit", 1)
        }
        val started = System.currentTimeMillis()
        val sub = try {
            withTimeoutOrNull(timeoutMs) { transport.subscribe(uri.relays, filter, listener) } ?: return null
        } catch (e: NwcTransportException) {
            return null
        }
        try {
            synchronized(lock) {
                expected = sub.relays
                checkDone()
            }
            val left = (timeoutMs - (System.currentTimeMillis() - started)).coerceAtLeast(0)
            // Every relay has answered, or one event is in hand and the others get a short grace.
            withTimeoutOrNull(left) {
                select {
                    allDone.onAwait {}
                    firstEvent.onAwait { withTimeoutOrNull(INFO_GRACE_MS) { allDone.await() } }
                }
            }
        } finally {
            sub.close()
        }
        val newest = synchronized(lock) {
            events.maxWithOrNull(compareBy<NostrEvent> { it.createdAt }.thenByDescending { it.id })
        }
        if (newest == null) {
            // Only a definite "none here" from every relay in the URI is remembered.
            if (synchronized(lock) { answered.containsAll(uri.relays) }) noInfoEvent = true
            return null
        }
        val encryptionTag = newest.tags.firstOrNull { it.size >= 2 && it[0] == "encryption" }?.get(1)
        val legacyV = newest.tags.firstOrNull { it.size >= 2 && it[0] == "v" }?.get(1)
        val encryptions = encryptionTag?.split(WS)?.filter { it.isNotEmpty() }
            ?: if (legacyV != null && "1.0" in legacyV) listOf("nip04", "nip44_v2") else listOf("nip04")
        return ServiceInfo(
            capabilities = newest.content.split(CAPABILITY_SEP).filter { it.isNotEmpty() },
            encryptions = encryptions,
        )
    }

    private suspend fun encryption(): Encryption {
        val info = serviceInfo()
        // No info event, or none read in time: NIP-04, which the NIP makes the default. A timeout is not cached.
        return if (info != null && "nip44_v2" in info.encryptions) Encryption.NIP44 else Encryption.NIP04
    }

    suspend fun getInfo(): Info {
        val r = request("get_info", JsonObject(emptyMap()), 10_000)
        val encryptions = r.stringList("encryptions") ?: serviceInfoCache?.encryptions ?: emptyList()
        return Info(alias = r.string("alias"), methods = r.stringList("methods"), encryptions = encryptions)
    }

    /** The balance in millisatoshis. */
    suspend fun getBalance(): Long {
        val r = request("get_balance", JsonObject(emptyMap()), 10_000)
        return (r["balance"] as? JsonPrimitive)?.longOrNull
            ?: throw NwcWalletException("OTHER", "balance missing from the wallet's answer")
    }

    suspend fun payInvoice(invoice: String, timeoutMs: Long = 60_000): PayResult {
        val r = request("pay_invoice", buildJsonObject { put("invoice", invoice) }, timeoutMs)
        return PayResult(r.string("preimage"))
    }

    suspend fun payKeysend(
        amountMsat: Long,
        pubkey: String,
        preimageHex: String?,
        tlvRecords: List<Tlv>,
        timeoutMs: Long = 60_000,
    ): PayResult {
        val params = buildJsonObject {
            put("amount", amountMsat)
            put("pubkey", pubkey)
            if (preimageHex != null) put("preimage", preimageHex)
            if (tlvRecords.isNotEmpty()) putJsonArray("tlv_records") {
                for (t in tlvRecords) addJsonObject {
                    put("type", t.type)
                    put("value", t.valueHex)
                }
            }
        }
        val r = request("pay_keysend", params, timeoutMs)
        return PayResult(r.string("preimage"))
    }

    /** The wallet's raw `result` for a payment hash, whatever fields it has (an outgoing keysend has no invoice). */
    suspend fun lookupInvoice(paymentHash: String, timeoutMs: Long = 10_000): JsonObject =
        request("lookup_invoice", buildJsonObject { put("payment_hash", paymentHash) }, timeoutMs)

    fun close() = transport.close()

    /**
     * Sends one request and waits for the wallet's verified answer. The reply subscription is open before the
     * request is published, so a fast wallet cannot be missed.
     */
    private suspend fun request(method: String, params: JsonObject, timeoutMs: Long): JsonObject {
        val enc = encryption()
        val body = buildJsonObject {
            put("method", method)
            put("params", params)
        }.toString()
        val content = when (enc) {
            Encryption.NIP44 -> Nip44.encrypt(uri.secretHex, uri.walletPubkeyHex, body)
            Encryption.NIP04 -> Nip04.encrypt(uri.secretHex, uri.walletPubkeyHex, body)
        }
        val createdAt = now()
        val tags = buildList {
            add(listOf("p", uri.walletPubkeyHex))
            if (enc == Encryption.NIP44) add(listOf("encryption", "nip44_v2"))
        }
        val event = WalletKeys.sign(uri.secretHex, createdAt, KIND_REQUEST, tags, content)

        val requestId = event.id
        val reply = CompletableDeferred<JsonObject>()
        val checked = object : NwcTransport.Listener {
            override fun onEvent(relay: String, event: NostrEvent) {
                if (reply.isCompleted) return
                parseResponse(event, requestId, method)?.let { reply.complete(it) }
            }
        }
        val filter = buildJsonObject {
            putJsonArray("kinds") { add(KIND_RESPONSE) }
            putJsonArray("authors") { add(uri.walletPubkeyHex) }
            putJsonArray("#e") { add(requestId) }
        }

        // Nothing has left the device until publish succeeds; a failure up to then is a transport failure.
        val sub = transport.subscribe(uri.relays, filter, checked)
        val deadline = System.currentTimeMillis() + timeoutMs
        try {
            transport.publish(uri.relays, event)
            val left = (deadline - System.currentTimeMillis()).coerceAtLeast(0)
            val answer = withTimeoutOrNull(left) { reply.await() } ?: throw NwcReplyTimeoutException(method)
            val error = answer["error"] as? JsonObject
            if (error != null) {
                throw NwcWalletException(
                    (error["code"] as? JsonPrimitive)?.contentOrNull ?: "OTHER",
                    (error["message"] as? JsonPrimitive)?.contentOrNull ?: "",
                )
            }
            return answer["result"] as JsonObject
        } finally {
            sub.close()
        }
    }

    /**
     * The decoded answer, or null for anything that is not a verified answer to this request from this wallet.
     * An answer must carry an error object or a result object; anything else is ignored.
     */
    private fun parseResponse(event: NostrEvent, requestId: String, method: String): JsonObject? {
        if (event.kind != KIND_RESPONSE || event.pubkey != uri.walletPubkeyHex) return null
        if (event.tags.none { it.size >= 2 && it[0] == "e" && it[1] == requestId }) return null
        if (!event.verify()) return null
        val plain = try {
            if (Nip04.looksLikeNip04(event.content)) Nip04.decrypt(uri.secretHex, uri.walletPubkeyHex, event.content)
            else Nip44.decrypt(uri.secretHex, uri.walletPubkeyHex, event.content)
        } catch (e: Exception) {
            return null
        }
        val obj = try { Json.parseToJsonElement(plain) as? JsonObject } catch (e: Exception) { null } ?: return null
        val resultType = (obj["result_type"] as? JsonPrimitive)?.contentOrNull
        if (resultType != null && resultType != method) return null
        val error = obj["error"].takeUnless { it is JsonNull }
        val result = obj["result"].takeUnless { it is JsonNull }
        return when {
            error is JsonObject -> obj
            result is JsonObject -> obj
            else -> null
        }
    }

    companion object {
        const val KIND_INFO = 13194
        const val KIND_REQUEST = 23194
        const val KIND_RESPONSE = 23195
        private const val INFO_GRACE_MS = 300L
        private val WS = Regex("\\s+")
        private val CAPABILITY_SEP = Regex("[\\s|,]+")
    }
}

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.stringList(key: String): List<String>? =
    (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
