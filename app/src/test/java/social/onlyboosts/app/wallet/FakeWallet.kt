package social.onlyboosts.app.wallet

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import social.onlyboosts.app.nostr.NostrEvent
import social.onlyboosts.app.nostr.hexToBytes

/** An in-memory NIP-47 wallet: decrypts each request and answers through [answer]. */
class FakeWallet(val secretHex: String = "00000000000000000000000000000000000000000000000000000000000000a1") {
    val pubkeyHex = WalletKeys.xOnlyPubkeyHex(secretHex.hexToBytes())

    data class Received(val event: NostrEvent, val nip44: Boolean, val method: String, val params: JsonObject)

    val received = mutableListOf<Received>()

    /** Returns the decrypted JSON reply body for a request, or null to stay silent. */
    var answer: (Received) -> String? = { null }

    /** Extra events to deliver before the real reply (forgeries). */
    var forgeries: (Received, NostrEvent) -> List<NostrEvent> = { _, _ -> emptyList() }

    fun infoEvent(content: String, encryption: String?, createdAt: Long = 1000): NostrEvent =
        WalletKeys.sign(secretHex, createdAt, NwcClient.KIND_INFO,
            if (encryption != null) listOf(listOf("encryption", encryption)) else emptyList(), content)

    fun handle(request: NostrEvent): List<NostrEvent> {
        val nip44 = request.tags.any { it.size >= 2 && it[0] == "encryption" && it[1] == "nip44_v2" }
        val plain = if (nip44) Nip44.decrypt(secretHex, request.pubkey, request.content)
        else Nip04.decrypt(secretHex, request.pubkey, request.content)
        val body = Json.parseToJsonElement(plain).jsonObject
        val r = Received(request, nip44, body["method"]!!.jsonPrimitive.content, body["params"]!!.jsonObject)
        received += r
        val reply = answer(r) ?: return emptyList()
        val real = reply(request, reply, nip44)
        return forgeries(r, real) + real
    }

    fun reply(request: NostrEvent, body: String, nip44: Boolean, signer: String = secretHex): NostrEvent {
        val content = if (nip44) Nip44.encrypt(signer, request.pubkey, body) else Nip04.encrypt(signer, request.pubkey, body)
        return WalletKeys.sign(signer, request.createdAt, NwcClient.KIND_RESPONSE,
            listOf(listOf("e", request.id), listOf("p", request.pubkey)), content)
    }
}

/** A transport that delivers synchronously, and only to subscriptions already open: no buffering. */
class FakeTransport(private val wallet: FakeWallet) : NwcTransport {
    var info: NostrEvent? = null
    /** Info reads never finish (no EOSE): simulates hung relays. */
    var infoHangs = false
    var failSubscribe = false
    var failPublish = false
    /** Relays that are down: they report CLOSED during subscribe and never get the REQ. */
    var deadRelays: Set<String> = emptySet()
    val log = mutableListOf<String>()
    var closed = false

    private class Sub(val filter: JsonObject, val listener: NwcTransport.Listener, val relays: List<String>) {
        var open = true
    }
    private val subs = mutableListOf<Sub>()

    override suspend fun subscribe(relays: List<String>, filter: JsonObject, listener: NwcTransport.Listener): NwcTransport.Subscription {
        if (failSubscribe) throw NwcTransportException("down")
        val kinds = (filter["kinds"] as JsonArray).map { it.jsonPrimitive.content.toInt() }
        log += "sub:" + kinds.joinToString(",")
        for (r in relays.filter { it in deadRelays }) listener.onClosed(r)
        val live = relays.filter { it !in deadRelays }
        if (live.isEmpty()) throw NwcTransportException("down")
        val sub = Sub(filter, listener, live)
        synchronized(subs) { subs += sub }
        if (NwcClient.KIND_INFO in kinds && !infoHangs) {
            for (r in live) {
                info?.let { listener.onEvent(r, it) }
                listener.onEose(r)
            }
        }
        return object : NwcTransport.Subscription {
            override val relays = live
            override fun close() { sub.open = false }
        }
    }

    override suspend fun publish(relays: List<String>, event: NostrEvent): Int {
        if (failPublish) throw NwcTransportException("down")
        log += "pub:${event.kind}"
        for (out in wallet.handle(event)) deliver(out)
        return relays.size
    }

    fun deliver(ev: NostrEvent) {
        val targets = synchronized(subs) { subs.filter { it.open && matches(it.filter, ev) } }
        for (s in targets) for (r in s.relays) s.listener.onEvent(r, ev)
    }

    /** Late info: the event, then EOSE, from every live relay to every open info subscription. */
    fun deliverInfo(ev: NostrEvent?) {
        val targets = synchronized(subs) { subs.filter { it.open && matches(it.filter, infoProbe) } }
        for (s in targets) for (r in s.relays) {
            ev?.let { s.listener.onEvent(r, it) }
            s.listener.onEose(r)
        }
    }
    private val infoProbe = NostrEvent("", wallet.pubkeyHex, 0, NwcClient.KIND_INFO, emptyList(), "", "")

    /** Hands an event to every open subscription, as a misbehaving relay might. */
    fun deliverUnfiltered(ev: NostrEvent) {
        val targets = synchronized(subs) { subs.filter { it.open } }
        for (s in targets) s.listener.onEvent(s.relays.first(), ev)
    }

    private fun matches(f: JsonObject, ev: NostrEvent): Boolean {
        fun list(k: String) = (f[k] as? JsonArray)?.map { (it as JsonPrimitive).contentOrNull }
        list("kinds")?.let { if (ev.kind.toString() !in it) return false }
        list("authors")?.let { if (ev.pubkey !in it) return false }
        list("#e")?.let { ids -> if (ev.tags.none { it.size >= 2 && it[0] == "e" && it[1] in ids }) return false }
        return true
    }

    override fun close() { closed = true }
}
