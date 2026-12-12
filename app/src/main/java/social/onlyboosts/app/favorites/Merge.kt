package social.onlyboosts.app.favorites

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/**
 * The kind:10333 PC 2.0 Favorites merge: a line-for-line port of the website's
 * `assets/js/favorites-merge.js` (onlyboosts-web main at 1617217c, itself the spec's reference at PC20-Nostr
 * ca652a9 plus the issue #37 fix). See PROVENANCE beside the conformance tests. The site's file is the
 * authority and carries the reasoning for every rule; comments here only name the rule so the two can be read
 * side by side. Change this only by re-porting from the site's file at a SHA OB-web names.
 *
 * Pure: no clock, no network, no signer. It decides a publish; something else reads, encrypts, signs and sends.
 * The private half crosses the seam as plaintext: [plan] takes it decrypted and hands back the exact plaintext
 * to encrypt-to-self.
 */
object Merge {
    const val KIND = 10333
    const val ALT = "PC 2.0 Favorites"
    const val VISIBILITY = "visibility"
    const val PRIVATE_PLAINTEXT_MAX = 60_000

    private const val FEED_PREFIX = "podcast:guid:"
    private val KNOWN_KINDS = listOf("podcast:publisher:guid", "podcast:item:guid", "podcast:guid")

    data class Entry(
        val id: String,
        val kind: String,
        val medium: String?,
        val index: Int,
        val feed: String?,
        /** Set on item entries only (true for the two-element legacy form). */
        val legacy: Boolean? = null,
        /** Set on feed and artist entries only. */
        val favorited: Boolean? = null,
    ) {
        val key: String get() = keyOf(id, feed)
    }

    data class Foreign(val index: Int, val tag: List<String?>)

    data class Parsed(
        val entries: List<Entry>,
        val kinds: List<String?>,
        val foreign: List<Foreign>,
        val favorited: Map<String, Boolean>,
    )

    data class LocalGroup(val id: String, val medium: String?, val items: List<String> = emptyList(), val favorited: Boolean = false)

    data class Baseline(val public: List<String> = emptyList(), val private: List<String> = emptyList())

    data class Read(val tags: List<List<String?>>, val content: String)

    /** [content] is null when [privatePlaintext] must be encrypted-to-self and put in its place. */
    data class Publish(val tags: List<List<String?>>, val content: String?, val privatePlaintext: String?)

    data class PlanResult(val publish: Publish?, val baselineIfLanded: Baseline)

    // -- Identifiers -------------------------------------------------------------------------------------------

    fun feedGuidOf(identifier: String?): String? =
        if (identifier != null && identifier.startsWith(FEED_PREFIX)) identifier.substring(FEED_PREFIX.length) else null

    fun feedIdOf(guid: String): String = FEED_PREFIX + guid

    fun itemIdOf(tag: List<String?>?): String? {
        val g = tag?.getOrNull(2)
        return if (g != null && kindOf(g) == "podcast:item:guid") g else null
    }

    fun keyOf(id: String, feed: String?): String = if (feed == null) id else itemClaim(id, feed)

    fun itemClaim(itemId: String, feedGuid: String?): String = "$itemId @ $feedGuid"

    fun kindOf(identifier: String?): String? {
        if (identifier == null) return null
        for (k in KNOWN_KINDS) if (identifier.startsWith("$k:")) return k
        return null
    }

    private fun isFeedKind(k: String?) = k == "podcast:guid"
    private fun isStandaloneKind(k: String?) = k == "podcast:publisher:guid"

    fun kindOfTag(tag: List<String?>?): String? {
        val item = itemIdOf(tag)
        if (item != null && isFeedKind(kindOf(tag?.getOrNull(1)))) return kindOf(item)
        return kindOf(tag?.getOrNull(1))
    }

    // -- Parsing -----------------------------------------------------------------------------------------------

    fun parseTags(tags: List<List<String?>>?): Parsed {
        var medium: String? = null
        var openFeed: String? = null // legacy only
        val entries = mutableListOf<Entry>()
        val kinds = mutableListOf<String?>()
        val foreign = mutableListOf<Foreign>()

        (tags ?: emptyList()).forEachIndexed { index, tag ->
            val name = tag.getOrNull(0)
            val value = tag.getOrNull(1)
            if (name == "medium") {
                medium = value
                openFeed = null
                return@forEachIndexed
            }
            if (name == "k") {
                kinds += value
                return@forEachIndexed
            }
            if (name == "alt") return@forEachIndexed
            if (name != "i") {
                foreign += Foreign(index, tag)
                return@forEachIndexed
            }
            val kind = kindOf(value)
            if (kind == null) {
                foreign += Foreign(index, tag)
                return@forEachIndexed
            }
            val itemId = itemIdOf(tag)
            val slot2 = tag.getOrNull(2)
            if (isFeedKind(kind)) {
                if (itemId == null && slot2 != null && slot2 != "") {
                    foreign += Foreign(index, tag)
                    return@forEachIndexed
                }
                if (itemId == null) {
                    openFeed = feedGuidOf(value)
                    entries += Entry(value!!, kind, medium, index, feed = null, favorited = true)
                } else {
                    entries += Entry(itemId, "podcast:item:guid", medium, index, feed = feedGuidOf(value), legacy = false)
                }
            } else if (isStandaloneKind(kind)) {
                entries += Entry(value!!, kind, medium, index, feed = null, favorited = true)
            } else {
                entries += Entry(value!!, kind, medium, index, feed = openFeed, legacy = true)
            }
        }
        val favorited = LinkedHashMap<String, Boolean>()
        for (e in entries) if (isFeedKind(e.kind)) favorited[e.id] = true
        return Parsed(entries, kinds, foreign, favorited)
    }

    // -- The private list --------------------------------------------------------------------------------------

    /** UTF-8 byte length as TextEncoder counts it (a lone surrogate is U+FFFD, three bytes). */
    fun plaintextBytes(text: String): Int {
        var n = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c.code < 0x80 -> n += 1
                c.code < 0x800 -> n += 2
                Character.isHighSurrogate(c) && i + 1 < text.length && Character.isLowSurrogate(text[i + 1]) -> { n += 4; i++ }
                else -> n += 3
            }
            i++
        }
        return n
    }

    /** JSON.stringify of the tag array, with `?` as its six-character escape. */
    fun encodePlaintext(tags: List<List<String?>>?): String = jsStringify(tags ?: emptyList()).replace("?", "\\u003f")

    /** The plaintext back into a tag array, or null when it is not an array of string arrays. */
    fun decodePlaintext(text: String): List<List<String>>? {
        val parsed = try {
            Json.parseToJsonElement(text)
        } catch (e: Exception) {
            return null
        }
        if (parsed !is JsonArray) return null
        return parsed.map { tag ->
            if (tag !is JsonArray) return null
            tag.map { v -> if (v is JsonPrimitive && v.isString) v.content else return null }
        }
    }

    /** JSON.stringify for an array of string arrays, byte for byte as V8 writes it. */
    fun jsStringify(tags: List<List<String?>>): String = buildString {
        append('[')
        tags.forEachIndexed { i, tag ->
            if (i > 0) append(',')
            append('[')
            tag.forEachIndexed { j, v ->
                if (j > 0) append(',')
                if (v == null) append("null") else appendJsString(v)
            }
            append(']')
        }
        append(']')
    }

    private fun StringBuilder.appendJsString(s: String) {
        append('"')
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\b' -> append("\\b")
                c == '\u000C' -> append("\\f")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                c.code < 0x20 -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
                Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1]) -> {
                    append(c).append(s[i + 1]); i++
                }
                Character.isSurrogate(c) -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> append(c)
            }
            i++
        }
        append('"')
    }

    // -- The merge ---------------------------------------------------------------------------------------------

    private fun dedupeEntries(tags: List<List<String?>>): List<List<String?>> {
        val keyAt = parseTags(tags).entries.associate { it.index to it.key }
        val seen = HashSet<String>()
        val out = mutableListOf<List<String?>>()
        tags.forEachIndexed { index, tag ->
            val key = keyAt[index]
            if (key != null) {
                if (key in seen) return@forEachIndexed
                seen += key
            }
            out += tag
        }
        return out
    }

    private fun keysOf(localGroups: List<LocalGroup>?): Set<String> {
        val out = LinkedHashSet<String>()
        for (g in localGroups ?: emptyList()) {
            if (isStandaloneKind(kindOf(g.id))) {
                out += g.id
                continue
            }
            if (g.favorited) out += g.id
            val feed = feedGuidOf(g.id)
            for (item in g.items) out += "$item @ $feed"
        }
        return out
    }

    private fun itemTag(itemId: String, feedGuid: String?): List<String?> =
        if (feedGuid == null) listOf("i", itemId) else listOf("i", feedIdOf(feedGuid), itemId)

    private fun nextMediumIndex(tags: List<List<String?>>, index: Int): Int {
        for (i in index + 1 until tags.size) if (tags[i].getOrNull(0) == "medium") return i
        return -1
    }

    private fun pruneEmptyRuns(tags: List<List<String?>>): List<List<String?>> =
        tags.filterIndexed { index, tag ->
            if (tag.getOrNull(0) != "medium") return@filterIndexed true
            val next = nextMediumIndex(tags, index)
            val end = if (next == -1) tags.size else next
            (index + 1 until end).any { tags[it].getOrNull(0) == "i" }
        }

    private fun mergeHalf(
        readTags: List<List<String?>>,
        localGroups: List<LocalGroup>,
        baselineIds: List<String>,
        append: Boolean = true,
    ): List<List<String?>> {
        val held = keysOf(localGroups)
        val claimed = baselineIds.toHashSet()
        fun keep(key: String) = key in held || key !in claimed

        val parsed = parseTags(readTags)
        val decision = HashMap<Int, Boolean>()
        val entryAt = HashMap<Int, Entry>()
        for (e in parsed.entries) {
            decision[e.index] = keep(e.key)
            entryAt[e.index] = e
        }

        val out = mutableListOf<List<String?>>()
        readTags.forEachIndexed { index, tag ->
            val name = tag.getOrNull(0)
            if (name == "alt" || name == "k") return@forEachIndexed
            if (name == "medium") {
                val next = nextMediumIndex(readTags, index)
                val end = if (next == -1) readTags.size else next
                val anyKept = (index + 1 until end).any { i ->
                    decision[i] == true || (decision[i] == null && readTags[i].getOrNull(0) == "i")
                }
                if (anyKept) out += tag
                return@forEachIndexed
            }
            if (decision.containsKey(index)) {
                if (decision[index] == true) {
                    val e = entryAt[index]
                    if (e != null && e.legacy == true && e.feed != null) out += itemTag(e.id, e.feed) else out += tag
                }
                return@forEachIndexed
            }
            out += tag
        }

        // Pass 2: add what we hold that was not on the list, at the end of its own medium run.
        val onList = parsed.entries.mapTo(HashSet()) { it.key }
        fun appendInRun(medium: String?, tags: List<List<String?>>) {
            if (tags.isEmpty()) return
            var run: String? = null
            var lastOfRun = -1
            for (i in out.indices) {
                if (out[i].getOrNull(0) == "medium") run = out[i].getOrNull(1)
                if (run == medium) lastOfRun = i
            }
            if (lastOfRun == -1) {
                if (medium != null) out += listOf("medium", medium)
                out += tags
                return
            }
            out.addAll(lastOfRun + 1, tags)
        }

        for (g in if (append) localGroups else emptyList()) {
            val standalone = isStandaloneKind(kindOf(g.id))
            val feed = if (standalone) null else feedGuidOf(g.id)
            val wantsFeed = standalone || g.favorited
            val feedIsNew = wantsFeed && g.id !in onList && g.id !in claimed
            val newItems = if (standalone) emptyList() else g.items.filter { id ->
                val key = itemClaim(id, feed)
                key !in onList && key !in claimed
            }
            if (!feedIsNew && newItems.isEmpty()) continue
            val fresh = mutableListOf<List<String?>>()
            if (feedIsNew) fresh += listOf("i", g.id)
            for (id in newItems) fresh += itemTag(id, feed)
            appendInRun(g.medium, fresh)
        }

        return orderRun(out)
    }

    private fun bandOf(e: Entry): Int = when {
        e.kind == "podcast:publisher:guid" -> 1
        e.kind == "podcast:item:guid" -> if (e.feed == null) 0 else 3
        else -> 2
    }

    private fun orderRun(tags: List<List<String?>>): List<List<String?>> {
        val parsed = parseTags(tags)
        val entryAt = parsed.entries.associateBy { it.index }
        val foreignAt = parsed.foreign.mapTo(HashSet()) { it.index }

        class Run(val header: List<String?>?, val idx: MutableList<Int> = mutableListOf())
        val runs = mutableListOf<Run>()
        var current = Run(null)
        tags.forEachIndexed { index, tag ->
            if (tag.getOrNull(0) == "medium") {
                runs += current
                current = Run(tag)
                return@forEachIndexed
            }
            current.idx += index
        }
        runs += current

        val out = mutableListOf<List<String?>>()
        for (run in runs) {
            run.header?.let { out += it }
            if (run.idx.isEmpty()) continue
            if (run.idx.any { it in foreignAt || it !in entryAt }) {
                for (i in run.idx) out += tags[i]
                continue
            }
            val bands = List(4) { mutableListOf<Int>() }
            for (i in run.idx) bands[bandOf(entryAt.getValue(i))] += i
            val groups = LinkedHashMap<String?, MutableList<Int>>()
            for (i in bands[3]) groups.getOrPut(entryAt.getValue(i).feed) { mutableListOf() } += i
            bands[3].clear()
            bands[3].addAll(groups.values.flatten())
            for (band in bands) for (i in band) out += tags[i]
        }
        return out
    }

    private fun frame(entryTags: List<List<String?>>, carried: List<String?>, visibility: String?): List<List<String?>> {
        val kinds = mutableListOf<String>()
        for (t in entryTags) {
            if (t.getOrNull(0) != "i") continue
            val k = kindOfTag(t)
            if (k != null && k !in kinds) kinds += k
        }
        for (k in carried) if (k != null && k !in kinds) kinds += k
        val head = if (!visibility.isNullOrEmpty()) listOf(listOf("alt", ALT), listOf(VISIBILITY, visibility)) else listOf(listOf("alt", ALT))
        return head + entryTags + kinds.map { listOf("k", it) }
    }

    private fun stripFrame(tags: List<List<String?>>): List<List<String?>> =
        tags.filter { val n = it.getOrNull(0); n != "alt" && n != "k" && n != VISIBILITY }

    fun statedVisibility(tags: List<List<String?>>?): String? {
        for (t in tags ?: emptyList()) {
            if (t.getOrNull(0) != VISIBILITY) continue
            val v = t.getOrNull(1)
            if (v == "public" || v == "private") return v
        }
        return null
    }

    private fun foreignKinds(tags: List<List<String?>>): List<String?> =
        tags.filter { it.getOrNull(0) == "k" }.map { it.getOrNull(1) }.filter { it !in KNOWN_KINDS }

    // -- One publish cycle -------------------------------------------------------------------------------------

    /**
     * Decides a cycle without sending it. [read] null means the read is not trustworthy. [readPrivate] is the
     * private half decrypted and decoded by the caller, or null when the signer cannot open it. [mode] null is a
     * writer with no stored preference.
     */
    fun plan(
        read: Read?,
        local: List<LocalGroup> = emptyList(),
        baseline: Baseline?,
        mode: String? = "public",
        canReadPrivate: Boolean = true,
        userChose: Boolean = false,
        readPrivate: List<List<String?>>? = null,
    ): PlanResult {
        val base = Baseline(baseline?.public?.toList() ?: emptyList(), baseline?.private?.toList() ?: emptyList())

        // Rule 1.
        if (read == null) return PlanResult(null, base)

        val readTags = stripFrame(read.tags)
        val readContent = read.content
        val decoded: List<List<String?>>? =
            if (canReadPrivate || readContent == "") (if (readContent == "") emptyList() else readPrivate) else null

        val stated = statedVisibility(read.tags)
        val opaque = decoded == null
        val hasPublicEntries = readTags.any { it.getOrNull(0) == "i" }
        val hasPrivateEntries = (decoded ?: emptyList()).any { it.getOrNull(0) == "i" }
        val inferred = when {
            hasPublicEntries && !hasPrivateEntries -> "public"
            hasPrivateEntries && !hasPublicEntries -> "private"
            else -> null
        }
        val listEmpty = !hasPublicEntries && readContent == ""

        val listMode = stated ?: inferred
        if (mode == null && listMode == null && !listEmpty) return PlanResult(null, base)
        val wanted = mode ?: listMode ?: "public"

        val mayChange = userChose && !opaque
        val effective = if (listMode != null && listMode != wanted && !mayChange) listMode else wanted
        val mayState = userChose || stated != null
        val licensedPublic = effective == "public" && (stated == "public" || (mayChange && wanted == "public"))

        val goingPrivate = effective == "private"
        val activeReadTags = if (goingPrivate) (decoded ?: emptyList()) else readTags
        val inactiveReadTags = if (goingPrivate) readTags else (decoded ?: emptyList())
        val activeBaseline = if (goingPrivate) base.private else base.public
        val inactiveBaseline = if (goingPrivate) base.public else base.private
        val privateIsOpaque = opaque

        val mergedActive: List<List<String?>>?
        val mergedInactive: List<List<String?>>?

        if (goingPrivate && privateIsOpaque) {
            mergedActive = null
            mergedInactive = readTags
        } else if (goingPrivate) {
            val moving = mergeHalf(inactiveReadTags, local, inactiveBaseline, append = false)
            mergedActive = dedupeEntries(mergeHalf(activeReadTags + moving, local, activeBaseline))
            mergedInactive = emptyList()
        } else if (licensedPublic && inactiveReadTags.any { it.getOrNull(0) == "i" }) {
            val moving = mergeHalf(inactiveReadTags, local, inactiveBaseline, append = false)
            mergedActive = dedupeEntries(mergeHalf(activeReadTags + moving, local, activeBaseline))
            mergedInactive = emptyList()
        } else {
            var active = mergeHalf(activeReadTags, local, activeBaseline)
            if (privateIsOpaque) {
                mergedInactive = null
            } else {
                val returning = base.private.toHashSet()
                val heldHere = keysOf(local)
                val inactiveKeyAt = parseTags(inactiveReadTags).entries.associate { it.index to it.key }
                mergedInactive = pruneEmptyRuns(
                    inactiveReadTags.filterIndexed { i, t -> t.getOrNull(0) != "i" || inactiveKeyAt[i] !in returning },
                )
                val already = parseTags(active).entries.mapTo(HashSet()) { it.key }
                val claimedBack = inactiveReadTags.filterIndexed { i, t ->
                    val key = inactiveKeyAt[i]
                    t.getOrNull(0) == "i" && key in returning && key in heldHere && key !in already
                }
                active = mergeHalf(active + claimedBack, local, activeBaseline)
            }
            mergedActive = active
        }

        val carriedKinds = foreignKinds(read.tags)
        val publicTags = frame(
            (if (goingPrivate) mergedInactive else mergedActive) ?: emptyList(),
            carriedKinds,
            if (mayState) effective else stated,
        )
        val privateTags = if (goingPrivate) mergedActive else mergedInactive

        val privatePlaintext = if (privateTags == null || privateTags.isEmpty()) null else encodePlaintext(privateTags)
        val content = when {
            privateTags == null -> readContent
            privateTags.isEmpty() -> ""
            else -> null
        }

        // Rule 5, against the read put back through frame, private half compared decoded.
        val unchanged = publicTags == frame(readTags, carriedKinds, stated) && (privateTags ?: decoded) == decoded

        // The NIP-44 v2 cliff.
        if (!unchanged && privateTags != null && privateTags.any { it.getOrNull(0) == "i" } &&
            plaintextBytes(encodePlaintext(privateTags)) > PRIVATE_PLAINTEXT_MAX
        ) {
            return PlanResult(null, base)
        }

        val publish = if (unchanged) null else Publish(publicTags, content, privatePlaintext)

        // Rule 2, per place.
        val activeTags = if (goingPrivate) privateTags ?: emptyList() else publicTags
        val heldLocally = keysOf(local)
        val activeClaims = parseTags(activeTags).entries.map { it.key }
            .filter { it in heldLocally || it in activeBaseline }
        val inactiveTags = if (goingPrivate) publicTags else privateTags
        val inactiveStillHas = inactiveTags?.let { t -> parseTags(t).entries.mapTo(HashSet()) { it.key } }
        val carriedInactive = inactiveBaseline.filter { id ->
            id !in activeClaims && (inactiveStillHas == null || id in inactiveStillHas || id in heldLocally)
        }
        val baselineIfLanded = if (goingPrivate) Baseline(carriedInactive, activeClaims) else Baseline(activeClaims, carriedInactive)
        return PlanResult(publish, baselineIfLanded)
    }
}
