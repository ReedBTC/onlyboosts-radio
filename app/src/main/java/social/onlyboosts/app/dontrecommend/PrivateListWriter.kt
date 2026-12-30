package social.onlyboosts.app.dontrecommend

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import social.onlyboosts.app.favorites.FavoritesWriter
import social.onlyboosts.app.favorites.FavoritesWriter.Status
import social.onlyboosts.app.favorites.Merge
import social.onlyboosts.app.nostr.NostrEvent
import social.onlyboosts.app.nostr.RelayReader

/**
 * Writes one always-private kind-30078 list (Don't Recommend or Play Less Often; docs/dont-recommend.md), with
 * the favorites writer's guards where they apply: a trusted read waiting when empty, this device's copy as a
 * floor, a shrink refused until kept, a content this signer cannot open never overwritten, a pre-sign check,
 * the 60,000-byte cap, the timestamp rule, a signed event checked against its template, and the baseline and
 * copy recorded only on a relay's OK.
 */
class PrivateListWriter(
    private val deps: FavoritesWriter.Deps,
    val dTag: String,
    /** Reads kind 30078 with this d tag (never deps.read, which is the favorites reader). */
    private val read: suspend (pubkey: String, extra: List<String>) -> RelayReader.Result = { p, extra ->
        RelayReader.readNewest(p, KIND, extraRelays = extra, dTag = dTag, waitWhenEmpty = true)
    },
) {

    data class Result(
        val status: Status,
        val entries: PrivateList.Parsed? = null,
        val shrunkFrom: Int? = null,
        val shrunkTo: Int? = null,
        val eventId: String? = null,
        val count: Int? = null,
    )

    private val pk get() = deps.pubkey
    private fun key(name: String) = "ob-list-$name:$dTag:$pk"

    private fun get(k: String) = try { deps.store.get(k) } catch (e: Exception) { null }
    private fun put(k: String, v: String?) { try { deps.store.put(k, v) } catch (e: Exception) {} }

    private fun loadBaseline(): Set<String> = try {
        (Json.parseToJsonElement(get(key("baseline")) ?: return emptySet()) as JsonArray).map { (it as JsonPrimitive).content }.toSet()
    } catch (e: Exception) {
        emptySet()
    }

    private fun saveBaseline(keys: Set<String>) = put(key("baseline"), JsonArray(keys.map(::JsonPrimitive)).toString())

    /** [expiries]: the expiry of each counted entry that has one, so the count can be taken again at any time. */
    private data class Copy(val event: NostrEvent, val count: Int, val expiries: List<Long>) {
        fun liveAt(nowS: Long) = count - expiries.count { it <= nowS }
    }

    /** Entries still in force: an expired Play Less Often entry was never lost, it ran out. */
    private fun live(p: PrivateList.Parsed, nowS: Long) = p.keys.count { k -> p.until[k]?.let { it > nowS } ?: true }
    private fun liveExpiries(p: PrivateList.Parsed, nowS: Long) = p.keys.mapNotNull { k -> p.until[k]?.takeIf { it > nowS } }

    private fun loadCopy(): Copy? = try {
        val o = Json.parseToJsonElement(get(key("copy")) ?: return null).jsonObject
        val ev = NostrEvent.fromJson(o["event"])!!
        val expiries = (o["expiries"] as? JsonArray)?.map { (it as JsonPrimitive).content.toLong() } ?: emptyList()
        if (!accepts(ev)) null else Copy(ev, (o["count"] as JsonPrimitive).content.toInt(), expiries)
    } catch (e: Exception) {
        null
    }

    private fun saveCopy(ev: NostrEvent, list: PrivateList.Parsed, nowS: Long) = put(key("copy"), buildJsonObject {
        put("event", Json.parseToJsonElement(ev.toJson()))
        put("count", live(list, nowS))
        put("expiries", JsonArray(liveExpiries(list, nowS).map(::JsonPrimitive)))
    }.toString())

    private fun accepts(ev: NostrEvent?) = ev != null && ev.kind == KIND && ev.pubkey == pk &&
        ev.tags.any { it.size >= 2 && it[0] == "d" && it[1] == dTag } && try { deps.verify(ev) } catch (e: Exception) { false }

    /**
     * Reads the list (opening it through the signer) without changing it. [prompt]: the member pressed for it, so the
     * signer may ask on screen; a read in the background never puts it there.
     */
    suspend fun read(keep: FavoritesWriter.Keep? = null, prompt: Boolean = false): Result = sync(emptyList(), keep, readOnly = true, prompt = prompt)

    /** True for a read in the background: the signer is never put on screen without a press. */
    private var quiet = false

    suspend fun sync(changes: List<PrivateList.Change>, keep: FavoritesWriter.Keep? = null, readOnly: Boolean = false, prompt: Boolean = false): Result =
        cycle.withLock {
            quiet = readOnly && !prompt
            try { run(changes, keep, readOnly) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Result(Status.ERROR) }
        }

    private suspend fun run(changes: List<PrivateList.Change>, keep: FavoritesWriter.Keep?, readOnly: Boolean): Result {
        if (pk.isEmpty()) return Result(Status.SIGNED_OUT)
        val signer = deps.signer?.takeIf { it.canDecrypt } ?: return Result(Status.NO_NIP44)
        val extra = try { deps.writeRelays(pk) } catch (e: Exception) { emptyList() }
        val r = read(pk, extra)
        if (!r.trusted) return Result(Status.DEGRADED)
        // Something came back that is not this list: the read is not what it claims, so it is not a read at all.
        if (r.event != null && !accepts(r.event)) return Result(Status.DEGRADED)
        val nowS = deps.nowMs() / 1000
        val copy = loadCopy()?.takeIf { it.event.createdAt <= nowS + FavoritesWriter.FUTURE_SLACK_S }
        var event = r.event
        if (copy != null && (event == null || RelayReader.newest(listOf(event, copy.event)) == copy.event)) event = copy.event

        // A content this signer cannot open is never written over, and never read as empty.
        val tags: List<PrivateList.Tag> = if (event == null || event.content.isEmpty()) emptyList() else {
            val plain = try {
                withTimeout(deps.signerTimeoutMs) { signer.decrypt(event.content, prompt = !quiet) }
            } catch (e: TimeoutCancellationException) {
                return Result(Status.SIGNER_TIMEOUT)
            } catch (e: Exception) {
                null
            } ?: return Result(Status.PRIVATE_UNREAD)
            Merge.decodePlaintext(plain) ?: return Result(Status.PRIVATE_UNREAD)
        }
        val read = PrivateList.parse(tags)

        // The floor: a list that lost most of itself since this device's copy is not written over until kept.
        val liveRead = live(read, nowS)
        if (event != null && copy != null && event.id != copy.event.id && FavoritesWriter.isShrink(copy.liveAt(nowS), liveRead)) {
            val kept = keep != null && keep.kind == "shrunk" && keep.id == event.id
            if (!kept) return Result(Status.SHRUNK, read, copy.liveAt(nowS), liveRead, event.id)
        }
        if (event != null && (copy == null || copy.event.id != event.id) && event.createdAt <= nowS + FavoritesWriter.FUTURE_SLACK_S) {
            saveCopy(event, read, nowS)
        }
        if (readOnly || changes.isEmpty()) return Result(Status.UNCHANGED, read, eventId = event?.id)

        val merged = PrivateList.merge(read, loadBaseline(), changes, nowS)
        val after = PrivateList.parse(merged)
        // Pre-sign: everything read is still there unless removed here or expired; every change happened.
        val removed = changes.filter { !it.add }.mapNotNull { PrivateList.keyOf(it.tag) }.toSet()
        val expired = read.until.filterValues { it <= nowS }.keys
        val dropped = read.keys.count { it !in after.keys && it !in removed && it !in expired }
        if (dropped > 0) return Result(Status.WOULD_DROP, count = dropped)
        val missed = changes.count { c -> PrivateList.keyOf(c.tag)?.let { (it in after.keys) != c.add } ?: true }
        if (missed > 0) return Result(Status.NOT_APPLIED, count = missed)
        // Unchanged compares parsed entries, never bytes or order (another writer's order is as good as ours).
        if (event != null && after.entries == read.entries && after.until == read.until && after.foreign == read.foreign) {
            return Result(Status.UNCHANGED, after, eventId = event.id)
        }

        val plaintext = Merge.encodePlaintext(merged)
        if (Merge.plaintextBytes(plaintext) > Merge.PRIVATE_PLAINTEXT_MAX) return Result(Status.TOO_LARGE)
        val createdAt = maxOf(nowS, (event?.createdAt ?: 0) + 1)
        if (createdAt - nowS > FavoritesWriter.FUTURE_SLACK_S) return Result(Status.FUTURE_LIST)

        val content = try {
            withTimeout(deps.signerTimeoutMs) { signer.encrypt(plaintext) }
        } catch (e: TimeoutCancellationException) {
            return Result(Status.SIGNER_TIMEOUT)
        } catch (e: Exception) {
            null
        } ?: return Result(Status.NO_NIP44)
        if (!FavoritesWriter.sealsExactly(signer, content, plaintext, deps.signerTimeoutMs)) return Result(Status.NO_NIP44)
        val template = FavoritesWriter.Template(KIND, listOf(listOf("d", dTag), listOf("alt", ALT)), content, createdAt)
        val signed = try {
            withTimeout(deps.signerTimeoutMs) { signer.sign(template) }
        } catch (e: TimeoutCancellationException) {
            return Result(Status.SIGNER_TIMEOUT)
        } catch (e: Exception) {
            null
        }
        if (signed == null || !accepts(signed) || signed.tags != template.tags || signed.content != content || signed.createdAt != createdAt) {
            return Result(Status.SIGN_FAILED)
        }
        val sent = deps.publish(signed, RelayReader.relaySet(deps.publishRelays, extra))
        if (!sent.landed) return Result(Status.NOT_LANDED)
        saveBaseline(after.keys)
        saveCopy(signed, after, nowS)
        return Result(Status.PUBLISHED, after, eventId = signed.id)
    }

    companion object {
        const val KIND = 30078
        const val DONT_RECOMMEND = "onlyboosts:dont-recommend"
        const val ALT = "OnlyBoosts private list (encrypted)"
        private val cycle = Mutex()
    }
}
