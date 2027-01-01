package social.onlyboosts.app.boost

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import social.onlyboosts.app.favorites.FavoritesWriter
import social.onlyboosts.app.nostr.NostrEvent

/**
 * Signs and sends the listener's auto boost records ([QuietRecord]) by the spec's rules 14 to 16:
 *
 * - **A signer is never put on screen from the background.** A record is signed with no question when it can be (a
 *   key held in the app, or Amber told to always allow kind 3369). Otherwise it waits on the phone, and the signer is
 *   asked only while the app is on screen: at most once for each record, and at most once a session, so a pile of
 *   waiting records is never a pile of questions. One "no" drops every record still waiting to be signed, and
 *   nothing more is asked that session.
 * - **A record that didn't reach a relay is sent again as the same signed event**, never signed anew: a new
 *   signature would be a second record, read as a second payment.
 * - **A record goes out only under the account that paid.** A record for any other account is dropped, as is one
 *   waiting too long or sent too often without landing.
 * - **A record never touches a payment.** Nothing here reads or changes the day's sats; a failure costs the record.
 */
class QuietRecorder(
    private val store: Store,
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    interface Store {
        fun read(): String?
        fun write(text: String)
    }

    interface Sink {
        /** Signed by the account's own key and checked against [t], or null. [prompt] false: never a signer on screen. */
        suspend fun sign(t: FavoritesWriter.Template, prompt: Boolean): NostrEvent?
        /** True once a relay kept it. */
        suspend fun publish(ev: NostrEvent): Boolean
    }

    @Serializable
    data class Waiting(
        /** The account that paid. */
        val pubkey: String,
        val createdAt: Long,
        val tags: List<List<String>>,
        /** The signed event, once it is signed: what every later try sends, unchanged. */
        val signed: String? = null,
        /** The signer was asked for this one already. */
        val asked: Boolean = false,
        /** Sends that didn't land. */
        val tries: Int = 0,
        val addedAt: Long = 0,
    )

    private val lock = Mutex()
    /** The listener said no this session: nothing more is asked, and nothing new waits to be. */
    @Volatile var declined = false
        private set
    @Volatile private var askedThisSession = false

    suspend fun add(pubkey: String, t: FavoritesWriter.Template) = lock.withLock {
        val list = read() + Waiting(pubkey, t.createdAt, t.tags, addedAt = now())
        write(list.takeLast(MAX_WAITING))
    }

    /** Records turned off, or the account gone: every waiting record dropped. A new choice starts a new session. */
    suspend fun clear() = lock.withLock {
        write(emptyList())
        declined = false
        askedThisSession = false
    }

    fun waitingCount(): Int = read().size

    /**
     * Signs what can be signed and sends what is signed. [account] is the pubkey logged in now, or null; [sink] null
     * means nothing can be signed or sent for it now. [mayAsk] says, just before the question would go, whether the
     * app is on screen and the signer may be asked.
     */
    suspend fun flush(account: String?, sink: Sink?, mayAsk: () -> Boolean) = lock.withLock {
        val t = now()
        val list = read().filter { it.pubkey == account && t - it.addedAt <= MAX_AGE_SEC && it.tries < MAX_TRIES }.toMutableList()
        if (sink == null) { write(list); return@withLock }
        var offline = false
        var i = 0
        while (i < list.size) {
            var w = list[i]
            if (w.signed == null) {
                val template = FavoritesWriter.Template(QuietRecord.KIND, w.tags, "", w.createdAt)
                // Without a question first: after a "no", one that still signs this way (the listener allowed it in
                // the signer since) goes out; one that doesn't is dropped.
                var ev = sink.sign(template, prompt = false)
                if (ev == null && declined) { list.removeAt(i); continue }
                if (ev == null && !w.asked && !askedThisSession && mayAsk()) {
                    askedThisSession = true
                    // On disk before the question, so a record is never asked for twice, even across a restart.
                    w = w.copy(asked = true); list[i] = w; write(list)
                    ev = sink.sign(template, prompt = true)
                    if (ev == null) {
                        // A "no": this one and every other still unsigned is dropped (below, once the loop is done).
                        declined = true
                        list.removeAt(i)
                        continue
                    }
                }
                if (ev == null) { i++; continue }
                w = w.copy(signed = ev.toJson()); list[i] = w
                // Kept signed before it is sent: every later try is this same event.
                write(list)
            }
            if (offline) { i++; continue }
            val ev = parse(w.signed)
            if (ev == null) { list.removeAt(i); continue }
            if (sink.publish(ev)) { list.removeAt(i); continue }
            // One that didn't land: the rest wait for the next try rather than each waiting out the relays.
            list[i] = w.copy(tries = w.tries + 1)
            offline = true
            i++
        }
        if (declined) list.removeAll { it.signed == null }
        write(list)
    }

    private fun parse(signed: String?): NostrEvent? =
        try { signed?.let { NostrEvent.fromJson(Json.parseToJsonElement(it)) } } catch (e: Exception) { null }

    private fun read(): List<Waiting> = try {
        store.read()?.let { json.decodeFromString(serializer, it) } ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    private fun write(list: List<Waiting>) = store.write(json.encodeToString(serializer, list))

    companion object {
        /** About five days of songs with auto boost on all day; the oldest goes first. */
        const val MAX_WAITING = 500
        const val MAX_AGE_SEC = 14L * 24 * 3600
        const val MAX_TRIES = 50
        private val json = Json { ignoreUnknownKeys = true }
        private val serializer = ListSerializer(Waiting.serializer())
    }
}
