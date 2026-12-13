package social.onlyboosts.app.nostr

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import social.onlyboosts.app.data.ChartRepository
import social.onlyboosts.app.favorites.FavoritesWriter.PublishResult
import social.onlyboosts.app.favorites.FavoritesWriter.RelayOutcome
import social.onlyboosts.app.favorites.FavoritesWriter.RelayStatus
import java.util.concurrent.ConcurrentHashMap

/**
 * Sends one signed event to each relay and waits for its OK: the website's `publishEvent`. Landed is at least
 * one `OK true` from a relay not in [UNREAD_RELAYS]. Once such a relay has said OK, the rest get [GRACE_MS] more
 * and no longer; a relay still pending is reported PENDING and its socket finishes on its own timer.
 */
object RelayPublisher {
    const val TIMEOUT_MS = 8_000L
    const val GRACE_MS = 1_500L

    /**
     * ⚠️ RELAYS WHOSE OK ALONE DOES NOT LAND A PUBLISH: written to, read by no app yet (the site's UNREAD_RELAYS,
     * OB-web 2026-12-13). OnlyBoosts' own relay answers in about 200 ms, so as an ordinary member its OK would land
     * nearly every publish (the favorites baseline is recorded) and start the grace period before the relays other
     * apps read had answered; a list only it held would then read back from the others as shrunk. Its OK is still
     * reported and its socket kept, so every outcome is what it was without it. Lift this only when the site does.
     */
    val UNREAD_RELAYS = listOf(RelayReader.ONLYBOOSTS_RELAY)

    private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun publish(
        signed: NostrEvent,
        relays: List<String>,
        unread: List<String> = UNREAD_RELAYS,
        timeoutMs: Long = TIMEOUT_MS,
        graceMs: Long = GRACE_MS,
        connect: (Request, WebSocketListener) -> WebSocket = { r, l -> RelayReader.client.newWebSocket(r, l) },
    ): PublishResult = coroutineScope {
        val uncounted = unread.mapNotNull { RelayReader.normalize(it) }.toSet()
        fun counts(url: String) = RelayReader.normalize(url) !in uncounted
        val rows = ConcurrentHashMap<String, RelayOutcome>()
        val firstOk = CompletableDeferred<Unit>()
        val allDone = CompletableDeferred<Unit>()
        var remaining = relays.size
        val lock = Any()
        fun finish(url: String, row: RelayOutcome) {
            if (rows.putIfAbsent(url, row) != null) return
            if (row.status == RelayStatus.OK && counts(url)) firstOk.complete(Unit)
            synchronized(lock) { if (--remaining == 0) allDone.complete(Unit) }
        }
        if (relays.isEmpty()) allDone.complete(Unit)
        val message = "[\"EVENT\",${signed.toJson()}]"
        val sockets = relays.map { url ->
            var opened = false
            val request = Request.Builder().url(url).header("User-Agent", ChartRepository.USER_AGENT).build()
            val ws = connect(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    opened = true
                    webSocket.send(message)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val msg = try { Json.parseToJsonElement(text) as? JsonArray } catch (e: Exception) { null } ?: return
                    if ((msg.getOrNull(0) as? JsonPrimitive)?.content != "OK") return
                    if ((msg.getOrNull(1) as? JsonPrimitive)?.content != signed.id) return
                    val ok = (msg.getOrNull(2) as? JsonPrimitive)?.booleanOrNull == true
                    finish(url, RelayOutcome(url, if (ok) RelayStatus.OK else RelayStatus.REJECTED,
                        if (ok) null else (msg.getOrNull(3) as? JsonPrimitive)?.content))
                    webSocket.close(1000, null)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    finish(url, RelayOutcome(url, if (opened) RelayStatus.TIMEOUT else RelayStatus.UNREACHABLE))
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    finish(url, RelayOutcome(url, if (opened) RelayStatus.TIMEOUT else RelayStatus.UNREACHABLE))
                }
            })
            url to (ws to { opened })
        }
        // The timer runs outside this call, so a socket still pending after an early return still closes.
        cleanup.launch {
            delay(timeoutMs)
            for ((url, s) in sockets) {
                finish(url, RelayOutcome(url, if (s.second()) RelayStatus.TIMEOUT else RelayStatus.UNREACHABLE))
                s.first.cancel()
            }
        }
        select<Unit> {
            allDone.onAwait {}
            firstOk.onAwait { withTimeoutOrNull(graceMs) { allDone.await() } }
        }
        // Sockets still pending finish on their own; they are not waited for.
        val out = relays.map { rows[it] ?: RelayOutcome(it, RelayStatus.PENDING) }
        PublishResult(out.any { it.status == RelayStatus.OK && counts(it.url) }, out)
    }
}
