package social.onlyboosts.app.nostr

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import social.onlyboosts.app.data.ChartRepository
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * Reads the newest replaceable event of a kind for one pubkey, and says whether the answer can be believed.
 *
 * A port of the website's `assets/js/favorites-read.js` (docs/favorites-writer.md, Reading). A relay is REACHED
 * when its socket opened; it ANSWERED when it sent EOSE in the window; a CLOSED is a refusal and counts for
 * neither. Trusted when at least [MIN_ANSWERS] answered. Once that quorum is in, the rest get [GRACE_MS]; with
 * [waitWhenEmpty] and no event in hand, the read waits for every relay to the timeout instead, because "nobody
 * holds a list" is the answer that can cost a member everything.
 */
object RelayReader {
    val READ_RELAYS = listOf("wss://nos.lol", "wss://relay.primal.net", "wss://relay.ditto.pub")

    /**
     * OnlyBoosts' own relay (strfry, run by OB-back). Publish lists only, as on the site (OB-web, 2026-12-13): it
     * holds no kind 0, 10002 or 10333 yet, so its fast empty answer would count toward the read quorum without being
     * evidence of anything, and its OK alone lands nothing ([RelayPublisher.UNREAD_RELAYS]). It joins a read set
     * only once the site's reader reads it, measured to hold the lists.
     */
    const val ONLYBOOSTS_RELAY = "wss://relay.onlyboosts.social"
    const val TIMEOUT_MS = 6000L
    const val MIN_ANSWERS = 2
    const val GRACE_MS = 1500L

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    enum class Status { ANSWERED, HUNG, CLOSED, REFUSED, UNREACHABLE }

    data class RelayRow(val url: String, val status: Status, val events: List<NostrEvent>)

    data class Result(
        val trusted: Boolean,
        /** The newest verified event, or null. On an untrusted read, null does NOT mean "no event exists". */
        val event: NostrEvent?,
        val reached: Int,
        val answered: Int,
        val relays: List<RelayRow>,
        /** Every distinct verified version seen, newest first. */
        val seen: List<NostrEvent>,
    )

    fun normalize(url: String): String? = try {
        val u = URI(url.trim())
        if (u.scheme != "wss" && u.scheme != "ws") null
        else URI(u.scheme, u.userInfo, u.host, u.port, u.path, u.query, null).toString().trimEnd('/').lowercase()
            .takeIf { u.userInfo == null && u.host != null }
    } catch (e: Exception) {
        null
    }

    fun relaySet(base: List<String>, extra: List<String> = emptyList()): List<String> =
        (base + extra).mapNotNull { normalize(it) }.distinct()

    fun isTrustworthy(reached: Int, answered: Int, relayCount: Int): Boolean {
        val need = maxOf(1, minOf(MIN_ANSWERS, relayCount))
        return reached > 0 && answered >= need
    }

    /** NIP-01 for a replaceable event: newest created_at wins, a tie goes to the lowest id. */
    fun newest(events: Collection<NostrEvent>): NostrEvent? = events.fold(null as NostrEvent?) { best, ev ->
        when {
            best == null -> ev
            ev.createdAt > best.createdAt -> ev
            ev.createdAt == best.createdAt && ev.id < best.id -> ev
            else -> best
        }
    }

    suspend fun readNewest(
        pubkey: String,
        kind: Int,
        relays: List<String> = READ_RELAYS,
        extraRelays: List<String> = emptyList(),
        dTag: String? = null,
        waitWhenEmpty: Boolean = false,
    ): Result = read(pubkey, kind, relays, extraRelays, dTag?.let { listOf(it) }, waitWhenEmpty)

    /** What [readNewestEach] found: the newest verified event for each `d` asked for that any relay holds. */
    data class Each(val trusted: Boolean, val events: Map<String, NostrEvent>)

    /**
     * The newest event of a kind for each of [dTags] (addressable events, one request to each relay), with the same
     * rule for believing the answer as [readNewest].
     */
    suspend fun readNewestEach(
        pubkey: String,
        kind: Int,
        dTags: List<String>,
        relays: List<String> = READ_RELAYS,
        extraRelays: List<String> = emptyList(),
        waitWhenEmpty: Boolean = true,
    ): Each {
        val r = read(pubkey, kind, relays, extraRelays, dTags.distinct(), waitWhenEmpty)
        val byD = r.seen.groupBy { ev -> ev.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1).orEmpty() }
        return Each(r.trusted, byD.mapValues { (_, evs) -> newest(evs)!! }.filterKeys { it in dTags })
    }

    private suspend fun read(
        pubkey: String,
        kind: Int,
        relays: List<String>,
        extraRelays: List<String>,
        dTags: List<String>?,
        waitWhenEmpty: Boolean,
    ): Result = coroutineScope {
        val urls = relaySet(relays, extraRelays)
        val need = maxOf(1, minOf(MIN_ANSWERS, urls.size))
        val stopSignal = CompletableDeferred<Unit>()
        val answers = AtomicInteger(0)
        val anyEvent = AtomicBoolean(false)
        val graceOver = AtomicBoolean(false)
        var graceJob: Job? = null
        var lateJob: Job? = null

        val onAnswer: () -> Unit = {
            if (answers.incrementAndGet() == need && graceJob == null) {
                graceJob = launch {
                    delay(GRACE_MS)
                    graceOver.set(true)
                    if (anyEvent.get() || !waitWhenEmpty) stopSignal.complete(Unit)
                }
            }
        }
        val onEvent: () -> Unit = {
            if (anyEvent.compareAndSet(false, true) && graceOver.get()) {
                lateJob = launch { delay(GRACE_MS); stopSignal.complete(Unit) }
            }
        }

        val rows = urls.map { url -> async { readOne(url, pubkey, kind, dTags, stopSignal, onAnswer, onEvent) } }.awaitAll()
        graceJob?.cancel()
        lateJob?.cancel()

        val all = rows.flatMap { it.events }
        val reached = rows.count { it.status == Status.ANSWERED || it.status == Status.HUNG || it.status == Status.CLOSED }
        val answered = rows.count { it.status == Status.ANSWERED }
        Result(
            trusted = isTrustworthy(reached, answered, urls.size),
            event = newest(all),
            reached = reached,
            answered = answered,
            relays = rows,
            seen = all.distinctBy { it.id }.sortedWith(compareByDescending<NostrEvent> { it.createdAt }.thenBy { it.id }),
        )
    }

    private suspend fun readOne(
        url: String,
        pubkey: String,
        kind: Int,
        dTags: List<String>?,
        stop: CompletableDeferred<Unit>,
        onAnswer: () -> Unit,
        onEvent: () -> Unit,
    ): RelayRow = coroutineScope {
        val subId = "ob-" + Random.nextLong().toULong().toString(36)
        val events = mutableListOf<NostrEvent>()
        val opened = AtomicBoolean(false)
        val verdict = CompletableDeferred<Status>()
        val req = buildJsonArray {
            add("REQ"); add(subId)
            add(buildJsonObject {
                putJsonArray("kinds") { add(kind) }
                putJsonArray("authors") { add(pubkey) }
                if (dTags != null) putJsonArray("#d") { dTags.forEach { add(it) } }
            })
        }.toString()

        val ws = client.newWebSocket(
            Request.Builder().url(url).header("User-Agent", ChartRepository.USER_AGENT).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    opened.set(true)
                    if (!webSocket.send(req)) verdict.complete(Status.HUNG)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val msg = try { Json.parseToJsonElement(text) as? JsonArray } catch (e: Exception) { null } ?: return
                    val type = (msg.getOrNull(0) as? JsonPrimitive)?.content
                    val id = (msg.getOrNull(1) as? JsonPrimitive)?.content
                    when {
                        type == "EVENT" && id == subId -> {
                            val ev = NostrEvent.fromJson(msg.getOrNull(2))
                            if (ev != null && acceptsAny(ev, pubkey, kind, dTags)) {
                                synchronized(events) { events.add(ev) }
                                onEvent()
                            }
                        }
                        type == "EOSE" && id == subId -> if (verdict.complete(Status.ANSWERED)) onAnswer()
                        type == "CLOSED" && id == subId -> verdict.complete(Status.REFUSED)
                        type == "NOTICE" && id != null &&
                            Regex("not supported|blocked|restricted", RegexOption.IGNORE_CASE).containsMatchIn(id) ->
                            verdict.complete(Status.REFUSED)
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    verdict.complete(if (opened.get()) Status.CLOSED else Status.UNREACHABLE)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    verdict.complete(if (opened.get()) Status.CLOSED else Status.UNREACHABLE)
                }
            },
        )
        val stopper = launch {
            stop.await()
            verdict.complete(if (opened.get()) Status.HUNG else Status.UNREACHABLE)
        }
        val status = withTimeoutOrNull(TIMEOUT_MS) { verdict.await() }
            ?: (if (opened.get()) Status.HUNG else Status.UNREACHABLE)
        stopper.cancel()
        ws.cancel()
        RelayRow(url, status, synchronized(events) { events.toList() })
    }

    /** Only the right kind, by the right author, with a real signature (and the right d tag, when addressable). */
    fun accepts(ev: NostrEvent, pubkey: String, kind: Int, dTag: String?): Boolean = acceptsAny(ev, pubkey, kind, dTag?.let { listOf(it) })

    /** The same, for any of [dTags]: the event's own `d` (its first) is one of them. */
    fun acceptsAny(ev: NostrEvent, pubkey: String, kind: Int, dTags: List<String>?): Boolean {
        if (ev.kind != kind || ev.pubkey != pubkey) return false
        if (dTags != null && ev.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1) !in dTags) return false
        return ev.verify()
    }

    /** The member's NIP-65 write relays (kind 10002), best effort, capped at 16. */
    suspend fun writeRelays(pubkey: String): List<String> {
        val ev = readNewest(pubkey, 10002).event ?: return emptyList()
        return relaySet(
            ev.tags.filter { it.size >= 2 && it[0] == "r" && (it.size < 3 || it[2].isEmpty() || it[2] == "write") }
                .map { it[1] },
        ).take(16)
    }
}
