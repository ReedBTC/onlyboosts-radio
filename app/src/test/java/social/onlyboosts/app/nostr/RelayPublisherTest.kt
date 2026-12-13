package social.onlyboosts.app.nostr

import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import social.onlyboosts.app.favorites.FavoritesWriter.RelayStatus
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The publisher's landed rule, ported from the site's test-favorites-sync.mjs ("OnlyBoosts' own relay: its OK alone
 * lands nothing and starts no grace period", OB-web 2026-12-13). Relays are fakes on a timer; no socket opens.
 */
class RelayPublisherTest {
    private val timer = Executors.newSingleThreadScheduledExecutor()
    private val ev = NostrEvent("e".repeat(64), "p".repeat(64), 1, 10333, emptyList(), "", "s".repeat(128))

    /** A relay that opens at once and answers the EVENT after [okDelayMs]: OK true, or OK false with [reject]. */
    private class FakeRelay(val okDelayMs: Long = 0, val reject: String? = null)

    private fun world(relays: Map<String, FakeRelay>): (Request, WebSocketListener) -> WebSocket = { req, listener ->
        val relay = relays.entries.first { sameUrl(it.key, req.url.toString()) }.value
        val ws = object : WebSocket {
            override fun request() = req
            override fun queueSize() = 0L
            override fun send(text: String): Boolean {
                timer.schedule({
                    val ok = relay.reject == null
                    val reason = relay.reject?.let { ",\"$it\"" } ?: ",\"\""
                    listener.onMessage(this, "[\"OK\",\"${ev.id}\",$ok$reason]")
                }, relay.okDelayMs, TimeUnit.MILLISECONDS)
                return true
            }
            override fun send(bytes: ByteString) = false
            override fun close(code: Int, reason: String?) = true
            override fun cancel() {}
        }
        val response = Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(101).message("Switching Protocols").build()
        timer.execute { listener.onOpen(ws, response) }
        ws
    }

    /** OkHttp turns wss:// into https:// and lowercases the host; the fake finds its relay through the same. */
    private fun sameUrl(key: String, okhttpUrl: String) =
        RelayReader.normalize(key)?.removePrefix("wss://") == okhttpUrl.lowercase().removePrefix("https://").trimEnd('/')

    @Test fun `our own relay's OK alone lands nothing and starts no grace period`() = runBlocking {
        val ob = "wss://relay.onlyboosts.social"
        assertEquals(listOf(ob), RelayPublisher.UNREAD_RELAYS)

        // Only it took the event: not landed, so no baseline is recorded. Its OK is still reported.
        var w = world(mapOf(ob to FakeRelay(), "wss://b.example" to FakeRelay(reject = "no")))
        var r = RelayPublisher.publish(ev, listOf(ob, "wss://b.example"), timeoutMs = 2000, graceMs = 10, connect = w)
        assertFalse(r.landed)
        assertEquals(listOf(RelayStatus.OK, RelayStatus.REJECTED), r.relays.map { it.status })

        // It answers first and a read relay answers past the grace period: the grace starts on the read relay's OK,
        // so the publish lands and both rows are OK (with the grace started by our relay, b would be PENDING).
        w = world(mapOf(ob to FakeRelay(), "wss://b.example" to FakeRelay(okDelayMs = 300)))
        r = RelayPublisher.publish(ev, listOf(ob, "wss://b.example"), timeoutMs = 4000, graceMs = 10, connect = w)
        assertTrue(r.landed)
        assertEquals(listOf(RelayStatus.OK, RelayStatus.OK), r.relays.map { it.status })

        // The same URL in another spelling (a member's NIP-65 entry) is still it.
        val spelled = "wss://Relay.OnlyBoosts.social/"
        w = world(mapOf(spelled to FakeRelay()))
        r = RelayPublisher.publish(ev, listOf(spelled), timeoutMs = 2000, graceMs = 10, connect = w)
        assertFalse(r.landed)
        assertEquals(listOf(RelayStatus.OK), r.relays.map { it.status })
    }

    @Test fun `a boost note our relay alone took is posted, since the collector scans that relay`() = runBlocking {
        assertEquals(emptyList<String>(), social.onlyboosts.app.ui.AmberNoteSink.UNREAD)
        val ob = "wss://relay.onlyboosts.social"
        val w = world(mapOf(ob to FakeRelay(), "wss://b.example" to FakeRelay(reject = "no")))
        val r = RelayPublisher.publish(ev, listOf(ob, "wss://b.example"), unread = social.onlyboosts.app.ui.AmberNoteSink.UNREAD,
            timeoutMs = 2000, graceMs = 10, connect = w)
        assertTrue(r.landed)
    }

    @Test fun `any other relay's OK still lands and starts the grace period`() = runBlocking {
        val w = world(mapOf("wss://a.example" to FakeRelay(), "wss://b.example" to FakeRelay(okDelayMs = 1500)))
        val r = RelayPublisher.publish(ev, listOf("wss://a.example", "wss://b.example"), timeoutMs = 4000, graceMs = 10, connect = w)
        assertTrue(r.landed)
        assertEquals(listOf(RelayStatus.OK, RelayStatus.PENDING), r.relays.map { it.status })
    }
}
