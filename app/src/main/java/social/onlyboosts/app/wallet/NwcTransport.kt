package social.onlyboosts.app.wallet

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import social.onlyboosts.app.data.ChartRepository
import social.onlyboosts.app.nostr.NostrEvent
import social.onlyboosts.app.nostr.RelayReader
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * The relay side of a wallet connection, kept behind an interface so tests can put a fake wallet behind it.
 *
 * Contract the client relies on:
 * - [subscribe] returns only once the REQ has been handed to at least one open relay socket, and throws
 *   [NwcTransportException] when no relay took it.
 * - [publish] returns how many relay sockets accepted the event for sending, and throws [NwcTransportException]
 *   only when none did, which means the event certainly never left the device.
 */
interface NwcTransport {
    interface Listener {
        fun onEvent(relay: String, event: NostrEvent)
        fun onEose(relay: String) {}
        /** The relay refused or lost the subscription. */
        fun onClosed(relay: String) {}
    }

    interface Subscription {
        /** The relays the REQ was sent to. */
        val relays: List<String>
        fun close()
    }

    suspend fun subscribe(relays: List<String>, filter: JsonObject, listener: Listener): Subscription

    suspend fun publish(relays: List<String>, event: NostrEvent): Int

    fun close()
}

class NwcTransportException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * The real transport: one websocket per relay, kept open and reused across calls. A socket that fails is
 * reopened on the next call, or after [RECONNECT_DELAY_MS] while a subscription is still waiting on it, and
 * the open subscriptions are sent again. A published event is never sent again by the transport.
 */
class OkHttpNwcTransport(
    private val client: OkHttpClient = RelayReader.client,
    private val connectTimeoutMs: Long = 8_000,
) : NwcTransport {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val conns = ConcurrentHashMap<String, Conn>()
    @Volatile private var closed = false

    private class Sub(val id: String, val req: String, val listener: NwcTransport.Listener) {
        val sent = CompletableDeferred<Boolean>()
    }

    private inner class Conn(val url: String) {
        private var ws: WebSocket? = null
        private var open = false
        private var opened = CompletableDeferred<Boolean>()
        val subs = ConcurrentHashMap<String, Sub>()

        /** Starts a connection unless one is open or opening. */
        @Synchronized
        fun ensure() {
            if (closed || ws != null) return
            if (opened.isCompleted) opened = CompletableDeferred()
            val request = Request.Builder().url(url).header("User-Agent", ChartRepository.USER_AGENT).build()
            ws = client.newWebSocket(request, Listener())
        }

        @Synchronized
        fun add(sub: Sub) {
            subs[sub.id] = sub
            val socket = ws
            if (open && socket != null) sub.sent.complete(socket.send(sub.req)) else ensure()
        }

        fun remove(id: String) {
            if (subs.remove(id) == null) return
            sendIfOpen("[\"CLOSE\",\"$id\"]")
        }

        @Synchronized
        fun sendIfOpen(text: String): Boolean {
            val socket = ws ?: return false
            return open && socket.send(text)
        }

        suspend fun awaitOpen(timeoutMs: Long): Boolean {
            ensure()
            val d = synchronized(this) { opened }
            return withTimeoutOrNull(timeoutMs) { d.await() } ?: false
        }

        @Synchronized
        private fun onOpen(socket: WebSocket) {
            if (socket !== ws) return
            open = true
            opened.complete(true)
            // Sends every subscription still wanted: new ones for the first time, older ones again after a reconnect.
            for (sub in subs.values) {
                val ok = socket.send(sub.req)
                sub.sent.complete(ok)
            }
        }

        private fun onDown(socket: WebSocket) {
            val wanted: Collection<Sub>
            synchronized(this) {
                if (socket !== ws) return
                ws = null
                open = false
                opened.complete(false)
                wanted = subs.values.toList()
            }
            socket.cancel()
            for (sub in wanted) {
                sub.sent.complete(false)
                sub.listener.onClosed(url)
            }
            if (wanted.isNotEmpty() && !closed) {
                scope.launch {
                    delay(RECONNECT_DELAY_MS)
                    if (subs.isNotEmpty()) ensure()
                }
            }
        }

        @Synchronized
        fun shutdown() {
            ws?.close(1000, null)
            ws = null
            open = false
            opened.complete(false)
            subs.clear()
        }

        private inner class Listener : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = this@Conn.onOpen(webSocket)

            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = try { Json.parseToJsonElement(text) as? JsonArray } catch (e: Exception) { null } ?: return
                val type = (msg.getOrNull(0) as? JsonPrimitive)?.content
                val subId = (msg.getOrNull(1) as? JsonPrimitive)?.content ?: return
                val sub = subs[subId] ?: return
                when (type) {
                    "EVENT" -> NostrEvent.fromJson(msg.getOrNull(2))?.let { sub.listener.onEvent(url, it) }
                    "EOSE" -> sub.listener.onEose(url)
                    "CLOSED" -> sub.listener.onClosed(url)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = onDown(webSocket)

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = onDown(webSocket)

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = onDown(webSocket)
        }
    }

    private fun conn(url: String) = conns.getOrPut(url) { Conn(url) }

    override suspend fun subscribe(
        relays: List<String>,
        filter: JsonObject,
        listener: NwcTransport.Listener,
    ): NwcTransport.Subscription = coroutineScope {
        if (closed) throw NwcTransportException("transport closed")
        val id = "nwc-" + Random.nextLong().toULong().toString(36)
        val req = "[\"REQ\",\"$id\",$filter]"
        val pending = relays.distinct().map { url ->
            val sub = Sub(id, req, listener)
            conn(url).add(sub)
            url to sub
        }
        val results = pending.map { (url, sub) ->
            async { url to (withTimeoutOrNull(connectTimeoutMs) { sub.sent.await() } ?: false) }
        }.awaitAll()
        val sentTo = results.filter { it.second }.map { it.first }
        val handle = object : NwcTransport.Subscription {
            override val relays = sentTo
            override fun close() {
                for ((url, _) in pending) conns[url]?.remove(id)
            }
        }
        if (sentTo.isEmpty()) {
            handle.close()
            throw NwcTransportException("no relay reachable")
        }
        handle
    }

    override suspend fun publish(relays: List<String>, event: NostrEvent): Int = coroutineScope {
        if (closed) throw NwcTransportException("transport closed")
        val text = "[\"EVENT\",${event.toJson()}]"
        val sent = relays.distinct().map { url ->
            async {
                val c = conn(url)
                c.awaitOpen(connectTimeoutMs) && c.sendIfOpen(text)
            }
        }.awaitAll().count { it }
        if (sent == 0) throw NwcTransportException("no relay took the request")
        sent
    }

    override fun close() {
        closed = true
        for (c in conns.values) c.shutdown()
        conns.clear()
        scope.cancel()
    }

    companion object {
        const val RECONNECT_DELAY_MS = 2_000L
    }
}
