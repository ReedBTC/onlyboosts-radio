package social.onlyboosts.app.boost

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * @mentions in the boost message: the pure half of the site's `assets/js/mention-search.js`, ported rule for rule
 * (its design record is `~/onlyboosts-web/docs/mentions.md`; `BoostRulesTest` holds this to the site's own output).
 *
 * ⚠️ THE NOTE CARRIES `nostr:npub1…`, NEVER `@npub1…` AND NEVER THE LABEL (Reed's rule on the site, 2026-09-09): that
 * is the NIP-27 form, so Helipad and every Nostr client show it as a mention. The field shows `@name` because a
 * 63-character npub in a 300-byte message is unreadable; [MentionMap] holds the pubkey behind each label, and
 * [MentionMap.expand] is the message everything past the field reads: the note, the boostagram, the LNURL comment,
 * the byte counter. A message that still says `@name` publishes fine and simply mentions nobody.
 *
 * The lookup itself (Primal's cache, ranked by followers) is [social.onlyboosts.app.nostr.PrimalSearch].
 */
object Mentions {
    const val SEARCH_LIMIT = 8
    /** The longest label the trigger searches for; it also bounds what goes to Primal on every keystroke. */
    const val MAX_QUERY_CHARS = 40
    /** A lead-in may run past a space (a display name has them); three spaces is four words, and no name needs more. */
    const val MAX_QUERY_SPACES = 3
    /** Primal answers a spaced query with nothing, so it goes over spaceless, this wide, and is narrowed here. */
    const val SPACED_FETCH_LIMIT = 24
    /** What an expanded mention costs out of the 300 bytes: `nostr:` and the npub. */
    const val MENTION_BYTES = 69
    private const val KIND_FOLLOWER_COUNTS = 10000133L

    private const val SP = BoostRules.JS_SPACE
    private fun isJsSpace(c: Char) = Regex("[$SP]").matches(c.toString())
    private val SPACE_RUN = Regex("[$SP]+")

    data class Profile(
        val pubkey: String, val npub: String, val name: String, val displayName: String,
        val picture: String?, val nip05: String, val followers: Double?,
    )

    data class Range(val query: String, val start: Int, val end: Int)
    data class Edit(val text: String, val caret: Int)

    // ── ranking ─────────────────────────────────────────────────────────────────────────────────────────

    /** JavaScript's `new URL(url)` with an http or https protocol, as near as OkHttp's lenient parser reads it. */
    fun isSafeUrl(url: String?): Boolean = url != null && url.toHttpUrlOrNull() != null

    private fun num(e: kotlinx.serialization.json.JsonElement?): Double? =
        (e as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

    /** Follower counts from a `user_search` answer: the dict `{ pubkey: n }`, or `{ followers_count: n }` under a `p` tag. */
    private fun followerCounts(events: List<JsonObject>): Map<String, Double> {
        val out = HashMap<String, Double>()
        for (ev in events) {
            if (num(ev["kind"]) != KIND_FOLLOWER_COUNTS.toDouble()) continue
            val data = try { Json.parseToJsonElement((ev["content"] as? JsonPrimitive)?.content ?: "") } catch (e: Exception) { continue }
            if (data !is JsonObject) continue
            val tagged = (ev["tags"] as? JsonArray)?.firstOrNull { t -> ((t as? JsonArray)?.getOrNull(0) as? JsonPrimitive)?.content == "p" }
                ?.let { ((it as JsonArray).getOrNull(1) as? JsonPrimitive)?.content }
            if (tagged != null) { num(data["followers_count"])?.let { out[tagged] = it }; continue }
            for ((pk, v) in data) {
                val n = num(v) ?: num((v as? JsonObject)?.get("followers_count"))
                if (n != null) out[pk] = n
            }
        }
        return out
    }

    private fun str(o: JsonObject, k: String): String = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let(BoostRules::jsTrim) ?: ""

    private fun parseKind0(ev: JsonObject, pubkey: String): Profile {
        val meta = try { Json.parseToJsonElement((ev["content"] as? JsonPrimitive)?.content ?: "") as? JsonObject } catch (e: Exception) { null } ?: JsonObject(emptyMap())
        val picture = (meta["picture"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return Profile(
            pubkey = pubkey, npub = npubEncode(pubkey), name = str(meta, "name"), displayName = str(meta, "display_name"),
            picture = picture?.takeIf { isSafeUrl(it) }, nip05 = str(meta, "nip05"), followers = null,
        )
    }

    private val HEX64_ANY_CASE = Regex("^[0-9a-fA-F]{64}$")

    /** A raw `user_search` event list to the ranked rows: most followed first, Primal's order among equals, no count last. */
    fun rankSearchEvents(events: List<JsonObject>): List<Profile> {
        val counts = followerCounts(events)
        val seen = HashSet<String>()
        val rows = ArrayList<Profile>()
        for (ev in events) {
            val pk = (ev["pubkey"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: ""
            if (num(ev["kind"]) != 0.0 || !HEX64_ANY_CASE.matches(pk) || !seen.add(pk)) continue
            rows += parseKind0(ev, pk).copy(followers = counts[pk])
        }
        return rows.withIndex().sortedWith { a, b ->
            val d = (b.value.followers ?: -1.0).compareTo(a.value.followers ?: -1.0)
            if (d != 0) d else a.index - b.index
        }.map { it.value }
    }

    private fun squash(s: String?) = (s ?: "").replace(SPACE_RUN, "").lowercase()

    /** The letters of a spaced query, in order, in the handle, the display name or the NIP-05, spaces ignored. */
    fun matchesSpacedQuery(profile: Profile, query: String): Boolean {
        val q = squash(query)
        if (q.isEmpty()) return false
        return listOf(profile.name, profile.displayName, profile.nip05).any { squash(it).contains(q) }
    }

    /** 38, 2.2k, 1.5M; JavaScript's `toFixed(1)`, which rounds the exact value of the number. */
    fun formatFollowers(n: Double?): String {
        if (n == null || !n.isFinite() || n < 0) return ""
        fun oneDecimal(x: Double) = BigDecimal(x).setScale(1, RoundingMode.HALF_UP).toPlainString().removeSuffix(".0")
        if (n >= 1_000_000) return "${oneDecimal(n / 1_000_000)}M"
        if (n >= 1_000) return "${oneDecimal(n / 1_000)}k"
        return if (n == Math.floor(n)) n.toLong().toString() else n.toString()
    }

    // ── the trigger and the token ───────────────────────────────────────────────────────────────────────

    private val OPENERS = "([\"'“‘"

    /**
     * The `@` lead-in the caret sits in, or null. An `@` counts only at the start of the text or after whitespace or
     * an opening bracket or quote, so an email address never opens the menu. It runs past a space (up to three),
     * never past a line break, a second `@` or a space straight after the `@`. A lead-in that is a picked label, or
     * opens with one and a space, is the mention already made, so it does not re-open the menu.
     */
    fun mentionQueryAt(text: String, caret: Int, isPicked: ((String) -> Boolean)? = null): Range? {
        val before = text.substring(0, caret.coerceIn(0, text.length))
        val at = before.lastIndexOf('@')
        if (at < 0) return null
        val query = before.substring(at + 1)
        if (query.length > MAX_QUERY_CHARS || query.any { it == '@' || it == '\r' || it == '\n' || it == '\t' }) return null
        if (query.isNotEmpty() && isJsSpace(query[0])) return null
        if (query.count { it == ' ' } > MAX_QUERY_SPACES) return null
        if (at > 0 && !(isJsSpace(before[at - 1]) || before[at - 1] in OPENERS)) return null
        if (isPicked != null) {
            for (i in 0..query.length) {
                if (i < query.length && query[i] != ' ') continue
                val label = query.substring(0, i)
                if (label.isNotEmpty() && isPicked(label)) return null
            }
        }
        return Range(query, at, before.length)
    }

    /** The `@query` range becomes `@label` and one space, and the caret lands after the space. */
    fun insertMention(text: String, range: Range, label: String): Edit {
        val token = "@$label"
        val after = text.substring(range.end.coerceIn(0, text.length))
        val space = if (after.isNotEmpty() && isJsSpace(after[0])) "" else " "
        val out = text.substring(0, range.start.coerceIn(0, text.length)) + token + space + after
        val skip = if (space.isNotEmpty()) 1 else if (after.startsWith(" ")) 1 else 0
        return Edit(out, range.start + token.length + skip)
    }

    /** The handle first, then the display name, then the npub's first twelve characters. */
    fun mentionLabel(profile: Profile): String {
        val handle = BoostRules.jsTrim(profile.name.replace(SPACE_RUN, " "))
        if (handle.isNotEmpty()) return handle.take(MAX_QUERY_CHARS)
        val display = BoostRules.jsTrim(profile.displayName.replace(SPACE_RUN, " "))
        if (display.isNotEmpty()) return display.take(MAX_QUERY_CHARS)
        return (profile.npub.ifEmpty { npubEncode(profile.pubkey) }.ifEmpty { "npub" }).take(12)
    }

    /**
     * One message's labels and the pubkeys behind them. [label] registers a pick and answers the token to insert, made
     * unique with `_` and four npub characters when two people share a handle; one person always gets the same label
     * back. [expand] is the published form: every registered `@label`, longest first and whole-token only (so `@ann`
     * cannot eat `@anna`), becomes `nostr:npub1…`, then any `@npub1…` or bare `npub1…` pasted by hand does too.
     */
    class MentionMap(initial: List<Pair<String, String>> = emptyList()) {
        private val byLabel = LinkedHashMap<String, String>().apply { initial.forEach { (l, pk) -> put(l, pk) } }

        fun label(profile: Profile): String {
            val pubkey = profile.pubkey.lowercase()
            val npub = profile.npub.ifEmpty { npubEncode(pubkey) }
            for ((l, pk) in byLabel) if (pk == pubkey) return l
            var label = mentionLabel(profile.copy(npub = npub))
            if (byLabel.containsKey(label) && byLabel[label] != pubkey) label = "${label}_${npub.substring(5.coerceAtMost(npub.length), 9.coerceAtMost(npub.length))}"
            byLabel[label] = pubkey
            return label
        }

        fun has(label: String) = byLabel.containsKey(label)
        val size get() = byLabel.size
        /** For saving across a rotation: label and pubkey, in the order they were picked. */
        fun entries(): List<Pair<String, String>> = byLabel.map { it.key to it.value }

        fun expand(text: String): String {
            var out = text
            for (label in byLabel.keys.sortedByDescending { it.length }) {
                val npub = npubEncode(byLabel[label]!!)
                val re = Regex("(^|[^\\p{L}\\p{N}_])@${Regex.escape(label)}(?![\\p{L}\\p{N}_])")
                out = re.replace(out) { m -> "${m.groupValues[1]}nostr:$npub" }
            }
            return normaliseNpubs(out)
        }
    }

    private const val BECH32_BODY = "[023456789acdefghjklmnpqrstuvwxyz]+"
    private val LOOSE_NPUB_RE = Regex("(^|[^\\p{L}\\p{N}_:/@])@?(npub1$BECH32_BODY)(?![\\p{L}\\p{N}_])", RegexOption.IGNORE_CASE)

    /** `@npub1…` and bare `npub1…` → `nostr:npub1…` when the checksum holds; a `nostr:` URI or an npub in a URL stays. */
    fun normaliseNpubs(text: String): String =
        LOOSE_NPUB_RE.replace(text) { m -> if (pubkeyFromNpub(m.groupValues[2]) != null) "${m.groupValues[1]}nostr:${m.groupValues[2]}" else m.value }

    private val NOSTR_PERSON_RE = Regex("nostr:((?:npub|nprofile)1$BECH32_BODY)", RegexOption.IGNORE_CASE)

    /** Every person a published text mentions, as hex, in order of first appearance: the `p` tags a signed note owes. */
    fun mentionedPubkeys(text: String): List<String> {
        val out = ArrayList<String>()
        for (m in NOSTR_PERSON_RE.findAll(text)) {
            val pk = pubkeyFromNpub(m.groupValues[1])
            if (pk != null && pk !in out) out += pk
        }
        return out
    }

    // ── the smiley (Reed's ask on the site, 2026-10-22) ─────────────────────────────────────────────────

    const val SMILEY = "🙂"
    private val SMILEY_AT_END = Regex("(^|[$SP]):-?\\)\\z")

    /** `:)` or `:-)` just typed on its own becomes 🙂, the caret after it; null when the text before the caret is not one. */
    fun emoticonAt(text: String, caret: Int): Edit? {
        if (caret < 2 || caret > text.length) return null
        val before = text.substring(0, caret)
        val m = SMILEY_AT_END.find(before) ?: return null
        val start = caret - (m.value.length - m.groupValues[1].length)
        return Edit(text.substring(0, start) + SMILEY + text.substring(caret), start + SMILEY.length)
    }

    // ── bech32, both ways, for npub and nprofile (the site's own codec, so a bad string fails the same way) ──

    private const val CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    private val GEN = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)

    private fun polymod(values: List<Int>): Int {
        var chk = 1
        for (v in values) {
            val top = chk ushr 25
            chk = ((chk and 0x1ffffff) shl 5) xor v
            for (i in 0 until 5) if (((top ushr i) and 1) == 1) chk = chk xor GEN[i]
        }
        return chk
    }

    private fun hrpExpand(hrp: String): List<Int> = hrp.map { it.code shr 5 } + 0 + hrp.map { it.code and 31 }

    private fun toWords(bytes: List<Int>): List<Int> {
        val out = ArrayList<Int>()
        var acc = 0; var bits = 0
        for (b in bytes) {
            acc = (acc shl 8) or b; bits += 8
            while (bits >= 5) { bits -= 5; out += (acc shr bits) and 31 }
        }
        if (bits > 0) out += (acc shl (5 - bits)) and 31
        return out
    }

    private fun fromWords(words: List<Int>): List<Int>? {
        val out = ArrayList<Int>()
        var acc = 0; var bits = 0
        for (v in words) {
            acc = (acc shl 5) or v; bits += 5
            while (bits >= 8) { bits -= 8; out += (acc shr bits) and 0xff }
        }
        if (bits >= 5 || ((acc shl (8 - bits)) and 0xff) != 0) return null
        return out
    }

    private fun bech32Decode(str: String): Pair<String, List<Int>?>? {
        val s = str.lowercase()
        val pos = s.lastIndexOf('1')
        if (pos < 1 || pos + 7 > s.length || s.length > 1023) return null
        val hrp = s.substring(0, pos)
        val words = ArrayList<Int>()
        for (c in s.substring(pos + 1)) { val v = CHARSET.indexOf(c); if (v < 0) return null; words += v }
        if (polymod(hrpExpand(hrp) + words) != 1) return null
        return hrp to fromWords(words.subList(0, words.size - 6))
    }

    private fun toHex(bytes: List<Int>) = bytes.joinToString("") { "%02x".format(it) }
    private val HEX64 = Regex("^[0-9a-f]{64}$")

    /** hex pubkey → `npub1…`, or "" for anything that is not 32 bytes of hex. */
    fun npubEncode(hex: String): String {
        val h = hex.lowercase()
        if (!HEX64.matches(h)) return ""
        val bytes = (0 until 64 step 2).map { h.substring(it, it + 2).toInt(16) }
        val words = toWords(bytes)
        val mod = polymod(hrpExpand("npub") + words + List(6) { 0 }) xor 1
        val sb = StringBuilder("npub1")
        for (w in words) sb.append(CHARSET[w])
        for (i in 0 until 6) sb.append(CHARSET[(mod ushr (5 * (5 - i))) and 31])
        return sb.toString()
    }

    /** `npub1…` or `nprofile1…` → the hex pubkey, or null when the checksum or the shape fails. */
    fun pubkeyFromNpub(id: String): String? {
        val (hrp, bytes) = bech32Decode(id) ?: return null
        if (bytes == null) return null
        if (hrp == "npub") return if (bytes.size == 32) toHex(bytes) else null
        if (hrp == "nprofile") {
            var i = 0
            while (i + 2 <= bytes.size) {
                val type = bytes[i]; val len = bytes[i + 1]
                if (i + 2 + len > bytes.size) return null
                if (type == 0) return if (len == 32) toHex(bytes.subList(i + 2, i + 34)) else null
                i += 2 + len
            }
        }
        return null
    }

    /** The bytes a field's text sends once expanded: what the 300-byte cap counts. */
    fun sentBytes(map: MentionMap, text: String) = BoostRules.utf8Bytes(BoostRules.jsTrim(map.expand(text)))
}
