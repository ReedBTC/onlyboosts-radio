package social.onlyboosts.app.favorites

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import social.onlyboosts.app.nostr.NostrEvent
import social.onlyboosts.app.nostr.RelayReader

/**
 * The writer: one favorite toggled in the app becomes one publish of the member's kind-10333 list, through
 * read, merge, publish, and recording the baseline only when a relay took it. A port of the website's
 * `assets/js/favorites-sync.js` (`syncFavorites` and `readList`, onlyboosts-web main 1617217c) with its five
 * guards, plus what OB-web's review (docs/favorites-writer.md) adds: a high-water mark, an uncheckable Keep that
 * leaves it alone, opening older private versions on a fresh install when the signer allows it without a prompt,
 * a signed event checked against its template, and one cycle at a time.
 *
 * LOSING A MEMBER'S FAVORITES LIST IS THE WORST THING THIS APP CAN DO. Every exit below that is not
 * [Status.PUBLISHED] or [Status.UNCHANGED] publishes nothing.
 *
 * Pure apart from its injected dependencies, so the tests drive the shipped cycle against scripted relays, an
 * in-memory store and a real key.
 */
class FavoritesWriter(val deps: Deps) {

    /** What the writer needs from the world. */
    class Deps(
        val pubkey: String,
        val store: Store,
        val signer: Signer?,
        /** The read: the member's kind 10333 over the read set plus [extraRelays], waiting when empty. */
        val read: suspend (pubkey: String, extraRelays: List<String>) -> RelayReader.Result,
        /** The member's NIP-65 write relays; empty on any failure. */
        val writeRelays: suspend (pubkey: String) -> List<String>,
        val publish: suspend (signed: NostrEvent, relays: List<String>) -> PublishResult,
        val nowMs: () -> Long = System::currentTimeMillis,
        val verify: (NostrEvent) -> Boolean = { it.verify() },
        val publishRelays: List<String> = PUBLISH_RELAYS,
        val signerTimeoutMs: Long = SIGNER_TIMEOUT_MS,
        /** The merge. Only the tests replace it, with a merge that breaks on purpose, to prove the guards catch it. */
        val plan: (Merge.Read?, List<Merge.LocalGroup>, Merge.Baseline?, String?, Boolean, Boolean, List<List<String?>>?) -> Merge.PlanResult =
            { read, local, baseline, mode, canRead, userChose, readPrivate -> Merge.plan(read, local, baseline, mode, canRead, userChose, readPrivate) },
    )

    /** The signer, NIP-55 in the app. Every call is bounded by [Deps.signerTimeoutMs] here. */
    interface Signer {
        /** NIP-44 to self is available. False means read-and-carry: a private half is never written. */
        val canDecrypt: Boolean
        /** The plaintext, or null when it cannot be opened ([prompt] false: only if no prompt is needed). */
        suspend fun decrypt(ciphertext: String, prompt: Boolean): String?
        suspend fun encrypt(plaintext: String): String?
        suspend fun sign(template: Template): NostrEvent?
    }

    data class Template(val kind: Int, val tags: List<List<String>>, val content: String, val createdAt: Long)

    /** Key-value storage for this device's state. The app's is excluded from backup and never logged. */
    interface Store {
        fun get(key: String): String?
        fun put(key: String, value: String?)
    }

    data class Change(
        val add: Boolean,
        /** "feed", "artist" or "item". */
        val kind: String,
        val id: String? = null,
        val feedId: String? = null,
        val itemId: String? = null,
        val medium: String? = null,
    )

    /** The member's answer to a card: Keep this list as it is. */
    data class Keep(val kind: String, val id: String, val from: Int? = null)

    enum class RelayStatus { OK, REJECTED, TIMEOUT, UNREACHABLE, PENDING }
    data class RelayOutcome(val url: String, val status: RelayStatus, val reason: String? = null)
    data class PublishResult(val landed: Boolean, val relays: List<RelayOutcome>)

    enum class Status {
        SIGNED_OUT, BAD_CHANGE, DEGRADED, NEEDS_MODE, NO_NIP44, SHRUNK, UNCHECKABLE, LIST_CHANGED, MIXED_LIST,
        PRIVATE_UNREAD, SIGNER_TIMEOUT, SUPERSEDED, WOULD_DROP, NOT_APPLIED, TOO_LARGE, WOULD_DISCLOSE, FUTURE_LIST,
        UNCHANGED, SIGN_FAILED, NOT_LANDED, PUBLISHED,
        /** Something unexpected went wrong inside the cycle. Nothing was published unless [Result.event] is set. */
        ERROR,
    }

    /** A version of the list and how many favorites it holds ([total] null: a private half not opened). */
    data class Count(val pub: Int, val total: Int?)
    data class Version(val event: NostrEvent, val count: Count)

    data class Shrunk(
        val from: Int, val to: Int, val whole: Boolean, val fromAt: Long?, val at: Long,
        /** The earlier version, or null when the finding is against this device's high-water mark. */
        val reference: NostrEvent?, val current: NostrEvent, val alsoUncheckable: Boolean = false,
    )
    data class Uncheckable(val reference: NostrEvent, val current: NostrEvent)

    data class Result(
        val status: Status,
        val event: NostrEvent? = null,
        val shrunk: Shrunk? = null,
        val uncheckable: Uncheckable? = null,
        val count: Int? = null,
        val reason: String? = null,
        val relays: List<RelayOutcome> = emptyList(),
        val mode: String? = null,
    )

    // -- Device state ------------------------------------------------------------------------------------------

    private val pk get() = deps.pubkey

    /** Every store read and write, guarded as the site guards localStorage: storage failing never fails a cycle. */
    private val store = object : Store {
        override fun get(key: String): String? = try { deps.store.get(key) } catch (e: Exception) { null }
        override fun put(key: String, value: String?) { try { deps.store.put(key, value) } catch (e: Exception) {} }
    }

    fun loadBaseline(): Merge.Baseline = try {
        val o = Json.parseToJsonElement(store.get(BASELINE + pk) ?: return Merge.Baseline()).jsonObject
        fun half(k: String) = (o[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()
        Merge.Baseline(half("public"), half("private"))
    } catch (e: Exception) {
        Merge.Baseline()
    }

    private fun saveBaseline(b: Merge.Baseline) = store.put(BASELINE + pk, buildJsonObject {
        put("public", JsonArray(b.public.map(::JsonPrimitive)))
        put("private", JsonArray(b.private.map(::JsonPrimitive)))
    }.toString())

    fun loadMode(): String? = store.get(MODE + pk)?.takeIf { it == "public" || it == "private" }

    fun saveMode(mode: String?) = store.put(MODE + pk, mode?.takeIf { it == "public" || it == "private" })

    data class Copy(val event: NostrEvent, val total: Int?)

    /** This device's copy of the list (the floor), checked again on the way out of storage. */
    fun loadCopy(): Copy? = try {
        val o = Json.parseToJsonElement(store.get(COPY + pk) ?: return null).jsonObject
        // A bare event is a copy saved before counts were kept (the site's older format): it loads uncounted.
        val ev = NostrEvent.fromJson(o["event"] ?: o) ?: return null
        if (!accepts(ev)) null else Copy(ev, (o["total"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toIntOrNull())
    } catch (e: Exception) {
        null
    }

    private fun saveCopy(ev: NostrEvent, total: Int?, raise: Boolean = true) {
        if (ev.pubkey != pk || ev.kind != Merge.KIND) return
        store.put(COPY + pk, buildJsonObject {
            put("event", Json.parseToJsonElement(ev.toJson()))
            if (total != null) put("total", total)
        }.toString())
        if (total != null && raise) raiseHighWater(total)
    }

    /** The largest counted list this device has seen (OB-web's known gap: many small steps down still add up). */
    fun highWater(): Int? = store.get(HIGH + pk)?.toIntOrNull()

    private fun raiseHighWater(total: Int) {
        val h = highWater()
        if (h == null || total > h) store.put(HIGH + pk, total.toString())
    }

    private fun setHighWater(total: Int) = store.put(HIGH + pk, total.toString())

    private fun accepts(ev: NostrEvent?): Boolean =
        ev != null && ev.kind == Merge.KIND && ev.pubkey == pk && try { deps.verify(ev) } catch (e: Exception) { false }

    // -- Counting ----------------------------------------------------------------------------------------------

    private fun countOf(ev: NostrEvent?, privateTags: List<List<String?>>?): Count {
        if (ev == null) return Count(0, 0)
        val pub = ev.tags.count { it.getOrNull(0) == "i" }
        if (ev.content.isEmpty()) return Count(pub, pub)
        if (privateTags == null) return Count(pub, null)
        return Count(pub, pub + privateTags.count { it.getOrNull(0) == "i" })
    }

    private data class Relation(val unknown: Boolean = false, val shrink: Boolean = false, val whole: Boolean = false, val from: Int = 0, val to: Int = 0)

    private fun relate(from: Version, to: Version): Relation {
        if (from.count.total != null && to.count.total != null) {
            return Relation(shrink = isShrink(from.count.total, to.count.total), whole = true, from = from.count.total, to = to.count.total)
        }
        if (from.event.content == to.event.content) {
            return Relation(shrink = isShrink(from.count.pub, to.count.pub), from = from.count.pub, to = to.count.pub)
        }
        return Relation(unknown = true)
    }

    // -- Opening private halves --------------------------------------------------------------------------------

    private class TimedOut : Exception()

    private var signerTimedOut = false

    /** False for a display read: nothing then puts the signer on screen (Coordinator's review, 2026-12-12). */
    private var promptsAllowed = true

    /** `[]` for no content, the tags when opened, null when not (no NIP-44, refused, not a tag array). */
    private suspend fun openPrivateHalf(content: String, prompt: Boolean = true): List<List<String?>>? {
        if (content.isEmpty()) return emptyList()
        val signer = deps.signer?.takeIf { it.canDecrypt } ?: return null
        val memo = pk + "\n" + content
        opened[memo]?.let { return it }
        val text = try {
            // After a timeout the signer may still be on screen: no further prompt in this cycle.
            withTimeout(deps.signerTimeoutMs) { signer.decrypt(content, prompt && promptsAllowed && !signerTimedOut) }
        } catch (e: TimeoutCancellationException) {
            signerTimedOut = true
            null
        } catch (e: Exception) {
            null
        } ?: return null
        val tags = Merge.decodePlaintext(text) ?: return null
        synchronized(opened) {
            opened[memo] = tags
            if (opened.size > 16) opened.remove(opened.keys.first())
        }
        return tags
    }

    // -- The read every cycle starts from ----------------------------------------------------------------------

    private data class Listed(
        val trusted: Boolean,
        val event: NostrEvent? = null,
        val read: Merge.Read = Merge.Read(emptyList(), ""),
        val readPrivate: List<List<String?>>? = emptyList(),
        val fromCopy: Boolean = false,
        val shrunk: Shrunk? = null,
        val uncheckable: Uncheckable? = null,
        val copy: Copy? = null,
        val extra: List<String> = emptyList(),
        val total: Int? = null,
    )

    private suspend fun readList(keep: List<Keep>, isLive: () -> Boolean, given: Pair<RelayReader.Result, List<String>>? = null): Listed {
        val extra = given?.second ?: try { deps.writeRelays(pk) } catch (e: Exception) { emptyList() }
        val r = given?.first ?: deps.read(pk, extra)
        val nowS = deps.nowMs() / 1000
        fun notFuture(ev: NostrEvent) = ev.createdAt <= nowS + FUTURE_SLACK_S
        val copy = loadCopy()?.takeIf { notFuture(it.event) }
        if (!r.trusted) return Listed(trusted = false, event = r.event, copy = copy, extra = extra)

        var event = r.event?.takeIf { accepts(it) }
        var fromCopy = false
        if (copy != null && copy.event.id != event?.id && (event == null || RelayReader.newest(listOf(event, copy.event)) == copy.event)) {
            event = copy.event
            fromCopy = true
        }
        val read = event?.let { Merge.Read(it.tags, it.content) } ?: Merge.Read(emptyList(), "")
        val readPrivate = openPrivateHalf(read.content)
        val now = Version(event ?: NostrEvent("", pk, 0, Merge.KIND, emptyList(), "", ""), countOf(event, readPrivate))

        var shrunk: Shrunk? = null
        var uncheckable: Uncheckable? = null
        if (event != null && !fromCopy) {
            val floorT = copy?.event?.createdAt ?: Long.MIN_VALUE
            val older = r.seen.filter { accepts(it) && it.id != event.id && it.id != copy?.event?.id && it.createdAt <= event.createdAt && it.createdAt >= floorT }
            val cands = mutableListOf<Version>()
            older.firstOrNull()?.let { prior -> cands += Version(prior, countOf(prior, openPrivateHalf(prior.content))) }
            // A fresh install has no copy to compare against: open up to two more older private versions, but only
            // where the signer needs no prompt (OB-web's review). Elsewhere, as the site: free counts only.
            var quietOpens = if (copy == null) 2 else 0
            for (ev in older.drop(1)) {
                when {
                    ev.content.isEmpty() -> cands += Version(ev, countOf(ev, emptyList()))
                    event.content.isNotEmpty() && ev.content == event.content -> cands += Version(ev, countOf(ev, readPrivate))
                    quietOpens > 0 -> {
                        quietOpens--
                        openPrivateHalf(ev.content, prompt = false)?.let { cands += Version(ev, countOf(ev, it)) }
                    }
                }
            }
            if (copy != null && copy.event.id != event.id) {
                val cnt = if (copy.total != null) Count(countOf(copy.event, emptyList()).pub, copy.total)
                else countOf(copy.event, openPrivateHalf(copy.event.content))
                cands += Version(copy.event, cnt)
            }
            for (c in cands) {
                val rel = relate(c, now)
                if (rel.unknown) {
                    if (uncheckable == null) uncheckable = Uncheckable(c.event, event)
                    continue
                }
                if (rel.shrink && (shrunk == null || rel.from > shrunk.from)) {
                    shrunk = Shrunk(rel.from, rel.to, rel.whole, c.event.createdAt, event.createdAt, c.event, event)
                }
            }
        }
        // The high-water mark: a counted list under half of the largest this device has seen, by three or more,
        // is a shrink even when every step down was small.
        val high = highWater()
        val total = now.count.total
        if (event != null && high != null && total != null && isShrink(high, total) && (shrunk == null || high > shrunk.from)) {
            shrunk = Shrunk(high, total, true, null, event.createdAt, null, event)
        }

        if (event != null && shrunk != null && keep.any { it.kind == "shrunk" && it.id == event.id && it.from != null && shrunk.from <= it.from }) {
            // Kept: this is the member's list now, and the high-water mark comes down to it.
            if (total != null && isLive()) setHighWater(total)
            shrunk = null
        }
        var uncheckableKept = false
        if (event != null && uncheckable != null && keep.any { it.kind == "uncheckable" && it.id == event.id }) {
            uncheckable = null
            uncheckableKept = true
        }
        if (shrunk != null && uncheckable != null) shrunk = shrunk.copy(alsoUncheckable = true)

        if (isLive() && event != null && !fromCopy && event.id != copy?.event?.id && shrunk == null && uncheckable == null && notFuture(event)) {
            // An uncheckable Keep moves the copy but leaves the high-water mark alone (OB-web's review).
            saveCopy(event, total, raise = !uncheckableKept)
        }
        return Listed(true, event, read, readPrivate, fromCopy, shrunk, uncheckable, copy, extra, total)
    }

    // -- Guard 3 helpers ---------------------------------------------------------------------------------------

    private fun keysOf(tags: List<List<String?>>?): List<String> {
        val p = Merge.parseTags(tags ?: emptyList())
        return p.entries.map { it.key } + p.foreign.filter { it.tag.getOrNull(0) == "i" }.map { "tag:" + Merge.jsStringify(listOf(it.tag)) }
    }

    private fun keyOfChange(c: Change): String =
        if (c.kind == "item") Merge.itemClaim(c.itemId!!, Merge.feedGuidOf(c.feedId)) else c.id!!

    private fun publishPrivateTags(p: Merge.Publish, readContent: String, readPrivate: List<List<String?>>?): List<List<String?>> {
        p.privatePlaintext?.let { return Merge.decodePlaintext(it) ?: emptyList() }
        if (!p.content.isNullOrEmpty() && p.content == readContent) return readPrivate ?: emptyList()
        return emptyList()
    }

    private fun publishKeys(p: Merge.Publish, readContent: String, readPrivate: List<List<String?>>?): Set<String> =
        (keysOf(p.tags) + keysOf(publishPrivateTags(p, readContent, readPrivate))).toSet()

    // -- Adopting the list, and changing it --------------------------------------------------------------------

    private fun adoptLocal(parsed: Merge.Parsed, parsedPrivate: Merge.Parsed?): List<Merge.LocalGroup> {
        data class G(val id: String, var medium: String?, val items: MutableList<String> = mutableListOf(), var favorited: Boolean = false)
        val groups = LinkedHashMap<String, G>()
        fun group(id: String, medium: String?) = groups.getOrPut(id) { G(id, medium) }
        for (e in parsed.entries + (parsedPrivate?.entries ?: emptyList())) {
            when (e.kind) {
                "podcast:publisher:guid", "podcast:guid" -> group(e.id, e.medium).favorited = true
                "podcast:item:guid" -> {
                    val feed = e.feed ?: continue
                    val g = group(Merge.feedIdOf(feed), e.medium)
                    if (e.id !in g.items) g.items += e.id
                }
            }
        }
        return groups.values.map { Merge.LocalGroup(it.id, it.medium, it.items.toList(), it.favorited) }
    }

    private fun applyChange(local: List<Merge.LocalGroup>, c: Change): List<Merge.LocalGroup> {
        val out = local.map { it.copy(items = it.items.toList()) }.toMutableList()
        fun idx(id: String?) = out.indexOfFirst { it.id == id }
        if (c.kind == "feed" || c.kind == "artist") {
            val i = idx(c.id)
            if (c.add) {
                if (i < 0) out += Merge.LocalGroup(c.id!!, c.medium, emptyList(), true)
                else out[i] = out[i].copy(favorited = true, medium = if (c.medium != null && out[i].medium == null) c.medium else out[i].medium)
            } else if (i >= 0) {
                out[i] = out[i].copy(favorited = false)
            }
        } else if (c.kind == "item") {
            val i = idx(c.feedId)
            if (c.add) {
                if (i < 0) out += Merge.LocalGroup(c.feedId!!, c.medium, listOf(c.itemId!!), false)
                else out[i] = out[i].copy(
                    items = if (c.itemId!! in out[i].items) out[i].items else out[i].items + c.itemId,
                    medium = if (c.medium != null && out[i].medium == null) c.medium else out[i].medium,
                )
            } else if (i >= 0) {
                out[i] = out[i].copy(items = out[i].items.filter { it != c.itemId })
            }
        }
        return out.filter { it.favorited || it.items.isNotEmpty() }
    }

    private fun validate(c: Change): String? = when (c.kind) {
        "feed" -> if (Merge.kindOf(c.id) == "podcast:guid") null else "bad-id"
        "artist" -> if (Merge.kindOf(c.id) == "podcast:publisher:guid") null else "bad-id"
        "item" -> if (Merge.kindOf(c.feedId) == "podcast:guid" && Merge.kindOf(c.itemId) == "podcast:item:guid") null else "bad-id"
        else -> "bad-kind"
    }

    // -- The cycle ---------------------------------------------------------------------------------------------

    /**
     * The list the screen just showed, read by the display ([read] with [extra] relays): kept as this device's
     * copy and high-water mark under the read's own rules (not shrunk, not uncheckable, not future-dated), as the
     * site saves its copy on every page-load read. Never puts the signer on screen; a private half the display
     * opened is passed in [openedPlaintext] (ciphertext to plaintext). Without this, a press on a fresh install has
     * no floor (Coordinator's review, 2026-12-12).
     */
    suspend fun observe(read: RelayReader.Result, extra: List<String>, openedPlaintext: Map<String, String> = emptyMap()): Result =
        cycle.withLock {
            signerTimedOut = false
            promptsAllowed = false
            try {
                if (pk.isEmpty()) return@withLock Result(Status.SIGNED_OUT)
                for ((ct, plain) in openedPlaintext) {
                    val tags = Merge.decodePlaintext(plain) ?: continue
                    synchronized(opened) { opened[pk + "\n" + ct] = tags }
                }
                val L = readList(emptyList(), { true }, read to extra)
                when {
                    !L.trusted -> Result(Status.DEGRADED)
                    L.shrunk != null -> Result(Status.SHRUNK, event = L.event, shrunk = L.shrunk, uncheckable = L.uncheckable)
                    L.uncheckable != null -> Result(Status.UNCHECKABLE, event = L.event, uncheckable = L.uncheckable)
                    else -> Result(Status.UNCHANGED, event = L.event)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Result(Status.ERROR, reason = e::class.simpleName)
            } finally {
                promptsAllowed = true
            }
        }

    /** Reads the list for display, with the same guards, without changing anything. */
    suspend fun check(keep: List<Keep> = emptyList()): Result = sync(emptyList(), keep = keep, readOnly = true)

    /**
     * One change (or several, published once), start to finish. Never throws; every status but PUBLISHED
     * publishes nothing. [mode] defaults to this device's stored choice; [userChose] is a Public/Private answer
     * made in this cycle; [expectEvent] is the list a question was asked about.
     */
    suspend fun sync(
        changes: List<Change>,
        mode: String? = loadMode(),
        userChose: Boolean = false,
        keep: List<Keep> = emptyList(),
        expectEvent: String? = null,
        isLive: () -> Boolean = { true },
        onCommit: () -> Unit = {},
        readOnly: Boolean = false,
    ): Result = cycle.withLock {
        signerTimedOut = false
        promptsAllowed = true
        try {
            runCycle(changes, mode, userChose, keep, expectEvent, isLive, onCommit, readOnly)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result(Status.ERROR, reason = e::class.simpleName)
        }
    }

    private suspend fun runCycle(
        changes: List<Change>, mode: String?, userChose: Boolean, keep: List<Keep>, expectEvent: String?,
        isLive: () -> Boolean, onCommit: () -> Unit, readOnly: Boolean,
    ): Result {
        if (pk.isEmpty()) return Result(Status.SIGNED_OUT)
        for (c in changes) validate(c)?.let { return Result(Status.BAD_CHANGE, reason = it) }

        val L = readList(keep, isLive)
        if (!L.trusted) return Result(Status.DEGRADED)
        // A signer that timed out may still be on screen: nothing more is asked of it in this cycle.
        if (signerTimedOut && changes.isNotEmpty()) return Result(Status.SIGNER_TIMEOUT)
        if (expectEvent != null && L.event?.id != expectEvent) return Result(Status.LIST_CHANGED)
        L.shrunk?.let { return Result(Status.SHRUNK, event = L.event, shrunk = it, uncheckable = L.uncheckable) }
        L.uncheckable?.let {
            return if (signerTimedOut) Result(Status.SIGNER_TIMEOUT) else Result(Status.UNCHECKABLE, event = L.event, uncheckable = it)
        }

        val read = L.read
        val readPrivate = L.readPrivate
        val canReadPrivate = deps.signer?.canDecrypt == true
        val parsed = Merge.parseTags(read.tags)
        val parsedPrivate = readPrivate?.let { Merge.parseTags(it) }
        val adopted = adoptLocal(parsed, parsedPrivate)

        if (readPrivate == null && read.content.isNotEmpty() && changes.any { it.add }) {
            return Result(if (signerTimedOut) Status.SIGNER_TIMEOUT else Status.PRIVATE_UNREAD)
        }

        val stated = Merge.statedVisibility(read.tags)
        val hasPublic = read.tags.any { it.getOrNull(0) == "i" }
        val hasPrivate = (readPrivate ?: emptyList()).any { it.getOrNull(0) == "i" }
        val listMode = stated ?: when {
            hasPublic && !hasPrivate -> "public"
            hasPrivate && !hasPublic -> "private"
            else -> null
        }
        val listEmpty = !hasPublic && read.content.isEmpty()
        if (mode == null && listMode == null && !listEmpty) return Result(Status.NEEDS_MODE, event = L.event)

        fun plan(local: List<Merge.LocalGroup>, baseline: Merge.Baseline) =
            deps.plan(read, local, baseline, mode, canReadPrivate, userChose, readPrivate)

        // HYDRATE: adopt what is there; the change pass builds on its baseline even when the bytes disagree.
        var baseline = loadBaseline()
        val hydrate = plan(adopted, baseline)
        baseline = hydrate.baselineIfLanded
        if (hydrate.publish == null && isLive()) saveBaseline(baseline)
        if (readOnly) return Result(Status.UNCHANGED, event = L.event, count = L.total)
        if (changes.isEmpty() && !userChose && hydrate.publish == null) return Result(Status.UNCHANGED, event = L.event, count = L.total)

        val local = changes.fold(adopted) { acc, c -> applyChange(acc, c) }
        val result = plan(local, baseline)
        val p = result.publish
        if (p == null) {
            val now = (keysOf(read.tags) + keysOf(readPrivate)).toSet()
            val missed = changes.count { it.add != (keyOfChange(it) in now) }
            val switchMissed = userChose && (mode == "public" || mode == "private") && !listEmpty && (stated ?: listMode) != mode
            if (missed > 0 || switchMissed) {
                val added = changes.filter { it.add }.map { if (it.kind == "item") listOf("i", it.feedId, it.itemId) else listOf("i", it.id) }
                val toPrivate = if (switchMissed) mode == "private" else (listMode ?: mode) == "private"
                val moving = if (switchMissed && mode == "private" && readPrivate != null)
                    read.tags.filter { it.getOrNull(0) == "i" } + readPrivate else (readPrivate ?: emptyList())
                val full = toPrivate && (moving.isNotEmpty() || added.isNotEmpty()) &&
                    Merge.plaintextBytes(Merge.encodePlaintext(moving + added)) > Merge.PRIVATE_PLAINTEXT_MAX - 500
                if (full) return Result(Status.TOO_LARGE)
                return if (readPrivate == null && read.content.isNotEmpty()) {
                    Result(if (signerTimedOut) Status.SIGNER_TIMEOUT else Status.PRIVATE_UNREAD)
                } else {
                    Result(Status.NOT_APPLIED, count = missed)
                }
            }
            if (isLive()) saveBaseline(result.baselineIfLanded)
            return Result(Status.UNCHANGED, event = L.event, count = L.total)
        }

        // Guard 3: nothing the read held leaves unless this change removed it, and every change happened.
        val after = publishKeys(p, read.content, readPrivate)
        val removed = changes.filter { !it.add }.map(::keyOfChange).toSet()
        val opaqueLost = readPrivate == null && read.content.isNotEmpty() && p.content != read.content
        val before = (keysOf(read.tags) + keysOf(readPrivate)).toSet()
        val dropped = if (opaqueLost) 1 else before.count { it !in after && it !in removed }
        if (dropped > 0) return Result(Status.WOULD_DROP, count = dropped)
        val missed = changes.count { it.add != (keyOfChange(it) in after) }
        if (missed > 0) return Result(Status.NOT_APPLIED, count = missed)

        // Nothing private goes public except by the member's Public choice made in this cycle.
        val keepPrivate = keysOf(readPrivate).toSet()
        val publicNow = keysOf(read.tags).toSet()
        val publicAfter = keysOf(p.tags).toSet()
        val disclosed = keepPrivate.count { it in publicAfter && it !in publicNow }
        if (disclosed > 0 && !(userChose && mode == "public")) {
            return if (stated == "public" && hasPrivate) Result(Status.MIXED_LIST, event = L.event, count = keepPrivate.size)
            else Result(Status.WOULD_DISCLOSE, count = disclosed)
        }

        // Guard 5: newer than anything read.
        val nowS = deps.nowMs() / 1000
        val createdAt = maxOf(nowS, (L.event?.createdAt ?: 0) + 1)
        if (createdAt - nowS > FUTURE_SLACK_S) return Result(Status.FUTURE_LIST, event = L.event)

        val signer = deps.signer ?: return Result(Status.SIGN_FAILED, reason = "no signer")
        var content = p.content
        if (content == null) {
            if (!isLive()) return Result(Status.SUPERSEDED)
            if (!signer.canDecrypt) return Result(Status.NO_NIP44)
            content = try {
                withTimeout(deps.signerTimeoutMs) { signer.encrypt(p.privatePlaintext!!) }
            } catch (e: TimeoutCancellationException) {
                return Result(Status.SIGNER_TIMEOUT)
            } catch (e: Exception) {
                return Result(Status.NO_NIP44, reason = e.message)
            }
            if (content.isNullOrEmpty()) return Result(Status.NO_NIP44)
            // The answer must be NIP-44 ciphertext of exactly this plaintext: a signer can answer an error message
            // in its place (Amber does), and publishing that would empty the private half for every client.
            if (!sealsExactly(signer, content, p.privatePlaintext!!)) return Result(Status.NO_NIP44, reason = "not ciphertext")
        }

        if (!isLive()) return Result(Status.SUPERSEDED)
        @Suppress("UNCHECKED_CAST")
        val template = Template(Merge.KIND, p.tags as List<List<String>>, content, createdAt)
        if (p.tags.any { t -> t.any { it == null } }) return Result(Status.SIGN_FAILED, reason = "a tag holds a null")
        val signed = try {
            withTimeout(deps.signerTimeoutMs) { signer.sign(template) }
        } catch (e: TimeoutCancellationException) {
            return Result(Status.SIGNER_TIMEOUT)
        } catch (e: Exception) {
            return Result(Status.SIGN_FAILED, reason = e.message)
        }
        // The signer must have signed exactly this, under this member's key (Amber holds several accounts).
        if (signed == null || !accepts(signed) || signed.tags != template.tags || signed.content != template.content ||
            signed.createdAt != template.createdAt
        ) {
            return Result(Status.SIGN_FAILED, reason = "the signer returned an event this member did not sign as asked")
        }
        if (!isLive()) return Result(Status.SUPERSEDED)
        onCommit()

        val relays = RelayReader.relaySet(deps.publishRelays, L.extra)
        val sent = deps.publish(signed, relays)
        if (!sent.landed) return Result(Status.NOT_LANDED, event = signed, relays = sent.relays)

        saveBaseline(result.baselineIfLanded)
        val carriedOpaque = readPrivate == null && read.content.isNotEmpty() && p.content == read.content
        val total = if (carriedOpaque) null else countOf(signed, publishPrivateTags(p, read.content, readPrivate)).total
        val removedHere = changes.count { !it.add }
        val down = L.copy?.total != null && total != null && isShrink(L.copy.total, total + removedHere)
        if (!down) {
            saveCopy(signed, total)
            // The member's own removals bring the high-water mark down with them.
            val high = highWater()
            if (total != null && high != null && removedHere > 0) setHighWater(maxOf(total, high - removedHere))
        }
        return Result(Status.PUBLISHED, event = signed, relays = sent.relays, mode = mode ?: listMode)
    }

    companion object {
        /**
         * OnlyBoosts' own relay first (OB-back, 2026-12-13; it takes kind 10333 and kind 30078 under an `onlyboosts:`
         * d tag), then the site's set. Publish only: the read set and its quorum stay the site's.
         */
        val PUBLISH_RELAYS = listOf(
            RelayReader.ONLYBOOSTS_RELAY,
            "wss://nos.lol", "wss://relay.damus.io", "wss://relay.primal.net", "wss://relay.ditto.pub", "wss://relay.snort.social",
        )
        const val SHRINK_MIN = 3
        const val FUTURE_SLACK_S = 900L
        const val SIGNER_TIMEOUT_MS = 60_000L
        private const val BASELINE = "ob-fav-baseline:"
        private const val MODE = "ob-fav-mode:"
        private const val COPY = "ob-fav-copy:"
        private const val HIGH = "ob-fav-high:"

        /** One cycle at a time across the app. */
        private val cycle = Mutex()
        private val opened = LinkedHashMap<String, List<List<String?>>>()

        fun forgetOpenedHalves() = synchronized(opened) { opened.clear() }

        /**
         * A NIP-44 v2 payload by its shape, as the site's isNip44Payload (favorites-sync.js, boost-amounts): standard
         * padded base64, at least 132 characters (99 bytes: version, nonce, padded text, MAC), version byte 2.
         */
        fun looksLikeNip44(payload: String): Boolean {
            if (payload.length < 132 || payload.length % 4 != 0) return false
            if (!NIP44_SHAPE.matches(payload)) return false
            val bytes = try { java.util.Base64.getDecoder().decode(payload) } catch (e: IllegalArgumentException) { return false }
            return bytes.size >= 99 && bytes[0] == 2.toByte()
        }

        private val NIP44_SHAPE = Regex("^[A-Za-z0-9+/]+={0,2}$")

        /**
         * [ciphertext] is NIP-44 and, where the signer opens it without a prompt, opens back to [plaintext].
         * A signer that needs a prompt to open is trusted on the shape alone (no second prompt for a press).
         */
        suspend fun sealsExactly(signer: Signer, ciphertext: String, plaintext: String, timeoutMs: Long = SIGNER_TIMEOUT_MS): Boolean {
            if (!looksLikeNip44(ciphertext)) return false
            val back = try {
                withTimeout(timeoutMs) { signer.decrypt(ciphertext, prompt = false) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                if (e is TimeoutCancellationException) null else throw e
            } catch (e: Exception) {
                null
            }
            return back == null || back == plaintext
        }

        fun isShrink(from: Int?, to: Int?): Boolean {
            if (from == null || to == null) return false
            val lost = from - to
            return lost >= SHRINK_MIN && lost * 2 > from
        }
    }
}
