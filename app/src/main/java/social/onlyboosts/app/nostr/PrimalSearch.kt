package social.onlyboosts.app.nostr

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import social.onlyboosts.app.boost.BoostRules
import social.onlyboosts.app.boost.Mentions
import social.onlyboosts.app.data.ChartRepository
import java.util.concurrent.TimeUnit

/**
 * The @mention lookup: `user_search` on Primal's cache, the site's own (`assets/js/mention-search.js`, docs/mentions.md).
 * One round trip answers both halves: the kind-0 profiles and a kind 10000133 holding each one's follower count. It
 * never touches the OnlyBoosts API or D1.
 *
 * The socket is shared, with a thirty-second idle close, since a typeahead asks every few hundred milliseconds and a
 * handshake per keystroke spends the whole wait on TLS. Identical queries in flight share one answer: Primal answers a
 * duplicate REQ on the same socket with an empty EOSE. A dead cache is an empty menu, never a broken message field.
 */
object PrimalSearch {
    private const val URL = "wss://cache1.primal.net/v1"
    private const val CONNECT_TIMEOUT_MS = 8000L
    private const val QUERY_TIMEOUT_MS = 6000L
    private const val IDLE_CLOSE_MS = 30_000L

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS).build()
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var opening: CompletableDeferred<WebSocket>? = null
    private var socket: WebSocket? = null
    private var seq = 0
    private var idle: Job? = null

    private class Pending(val events: MutableList<JsonObject> = ArrayList(), val done: CompletableDeferred<List<JsonObject>> = CompletableDeferred())
    private val pending = HashMap<String, Pending>()
    private val inflight = HashMap<String, Deferred<List<JsonObject>>>()

    private fun armIdleClose() {
        synchronized(lock) {
            idle?.cancel()
            idle = scope.launch {
                delay(IDLE_CLOSE_MS)
                val (busy, open) = synchronized(lock) { pending.isNotEmpty() to socket }
                if (busy) armIdleClose() else open?.close(1000, null)
            }
        }
    }

    private fun failAll(err: Exception) {
        val all = synchronized(lock) { pending.values.toList().also { pending.clear() } }
        for (p in all) p.done.completeExceptionally(err)
    }

    /** The open socket, or the one being opened. */
    private fun ensureSocket(): CompletableDeferred<WebSocket> = synchronized(lock) {
        opening?.let { return it }
        val d = CompletableDeferred<WebSocket>()
        opening = d
        val req = Request.Builder().url(URL).header("User-Agent", ChartRepository.USER_AGENT).build()
        client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                synchronized(lock) { socket = webSocket }
                d.complete(webSocket)
                armIdleClose()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = try { Json.parseToJsonElement(text) as? JsonArray } catch (e: Exception) { null } ?: return
                val type = (msg.getOrNull(0) as? JsonPrimitive)?.content
                val id = (msg.getOrNull(1) as? JsonPrimitive)?.content ?: return
                val p = synchronized(lock) { pending[id] } ?: return
                when (type) {
                    "EVENT" -> (msg.getOrNull(2) as? JsonObject)?.let { synchronized(lock) { p.events += it } }
                    "EOSE", "NOTICE", "CLOSED" -> {
                        val events = synchronized(lock) { pending.remove(id); p.events.toList() }
                        p.done.complete(events)
                        armIdleClose()
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = gone(webSocket, d)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = gone(webSocket, d)
        })
        d
    }

    private fun gone(webSocket: WebSocket, d: CompletableDeferred<WebSocket>) {
        synchronized(lock) {
            if (socket === webSocket) socket = null
            if (opening === d) opening = null
        }
        d.completeExceptionally(IllegalStateException("Primal socket closed"))
        failAll(IllegalStateException("Primal socket closed"))
    }

    private suspend fun run(op: String, params: JsonObject): List<JsonObject> {
        val d = ensureSocket()
        val sock = try {
            withTimeout(CONNECT_TIMEOUT_MS) { d.await() }
        } catch (e: TimeoutCancellationException) {
            // A socket stuck connecting answers nothing for minutes; drop it so the next keystroke starts afresh.
            synchronized(lock) { if (opening === d) opening = null }
            throw IllegalStateException("Primal connect timed out")
        }
        val subId = synchronized(lock) { "ob_${op}_${++seq}" }
        val p = Pending()
        synchronized(lock) { pending[subId] = p }
        val req = buildJsonArray { add("REQ"); add(subId); addJsonObject { put("cache", buildJsonArray { add(op); add(params) }) } }
        if (!sock.send(req.toString())) { synchronized(lock) { pending.remove(subId) }; throw IllegalStateException("Primal socket closed") }
        return try {
            withTimeout(QUERY_TIMEOUT_MS) { p.done.await() }
        } catch (e: TimeoutCancellationException) {
            synchronized(lock) { pending.remove(subId) }
            sock.send(buildJsonArray { add("CLOSE"); add(subId) }.toString())
            throw IllegalStateException("Primal \"$op\" timed out")
        }
    }

    /** One cache op, one list of events; identical ops in flight share it. Throws on a timeout or a dead socket. */
    suspend fun query(op: String, params: JsonObject): List<JsonObject> {
        val key = "$op:$params"
        val job = synchronized(lock) {
            inflight[key] ?: scope.async { run(op, params) }.also { j ->
                inflight[key] = j
                j.invokeOnCompletion { synchronized(lock) { if (inflight[key] === j) inflight.remove(key) } }
            }
        }
        return job.await()
    }

    /** `@quer` → the people it might mean, most followed first. Never throws (a cancelled caller still cancels). */
    suspend fun searchUsers(query: String, limit: Int = Mentions.SEARCH_LIMIT): List<Mentions.Profile> {
        val q = BoostRules.jsTrim(query).take(Mentions.MAX_QUERY_CHARS)
        if (q.isEmpty()) return emptyList()
        val spaced = Regex("[${BoostRules.JS_SPACE}]").containsMatchIn(q)
        return try {
            val events = query("user_search", buildJsonObject {
                put("query", if (spaced) q.replace(Regex("[${BoostRules.JS_SPACE}]+"), "") else q)
                put("limit", if (spaced) maxOf(limit, Mentions.SPACED_FETCH_LIMIT) else limit)
            })
            val rows = Mentions.rankSearchEvents(events)
            (if (spaced) rows.filter { Mentions.matchesSpacedQuery(it, q) } else rows).take(limit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }
}
