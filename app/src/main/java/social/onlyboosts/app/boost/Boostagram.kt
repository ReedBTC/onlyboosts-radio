package social.onlyboosts.app.boost

import social.onlyboosts.app.nostr.appendQuoted

/**
 * What a boost says: the boostagram each split carries, the LNURL comment, and the Nostr note. Ported from
 * the website's `externalBoostagram.js` and `gif.js` (main); `BoostRulesTest` holds them to the shipped
 * output. The app differs from the site in exactly three strings, all agreed with OB-web on 2026-12-12: the
 * note's `client` tag, its "📱 via" line, and the boostagram's `app_name`.
 */
object Boostagram {
    const val TLV_BOOSTAGRAM = 7629169L
    /** The app's name, in the note's `client` tag and "via" line (Reed's OK, 2026-12-12). */
    const val CLIENT_NAME = "OnlyBoosts Radio"
    /** What the recipient's Helipad shows as the sending app. */
    const val APP_NAME = "OnlyBoosts Radio"
    /** The boostagram's `sender_name` when nobody is named, as the site's. */
    const val DEFAULT_SENDER_NAME = "onlyboosts.social user"

    class Args(
        val legMsats: Long, val totalMsats: Long,
        val message: String = "", val senderName: String = "", val senderPubkey: String = "",
        val showTitle: String = "", val episodeTitle: String = "",
        val podcastGuid: String = "", val itemGuid: String = "",
        val feedUrl: String = "", val boostLink: String = "",
        val recipientName: String = "", val boostUuid: String = "", val ts: Double? = null,
        /**
         * bLIP-10's `action`: "boost" for every boost the listener sends, "auto" for an auto boost (Reed,
         * 2026-12-29), which Helipad marks with its clock ("Automated boost"). The site sends only "boost".
         */
        val action: String = ACTION_BOOST,
    )

    const val ACTION_BOOST = "boost"
    const val ACTION_AUTO = "auto"

    /** One split's boostagram JSON, keys in the site's order (it is measured in bytes against the onion). */
    fun build(a: Args, appName: String = APP_NAME): String {
        val sb = StringBuilder("{")
        var first = true
        fun key(k: String) { if (!first) sb.append(','); first = false; sb.appendQuoted(k); sb.append(':') }
        fun str(k: String, v: String) { key(k); sb.appendQuoted(v) }
        fun num(k: String, v: Long) { key(k); sb.append(v) }
        str("action", a.action)
        str("app_name", appName)
        num("value_msat", a.legMsats)
        num("value_msat_total", a.totalMsats)
        num("ts", a.ts?.takeIf { it.isFinite() && it > 0 }?.let { kotlin.math.floor(it).toLong() } ?: 0)
        val msg = BoostRules.jsTrim(a.message)
        if (msg.isNotEmpty()) str("message", BoostRules.clipMessage(msg))
        if (a.senderName.isNotEmpty()) str("sender_name", a.senderName)
        if (a.senderPubkey.isNotEmpty()) str("sender_id", a.senderPubkey)
        if (a.showTitle.isNotEmpty()) str("podcast", a.showTitle)
        if (a.episodeTitle.isNotEmpty()) str("episode", a.episodeTitle)
        if (a.podcastGuid.isNotEmpty()) str("guid", a.podcastGuid)
        if (a.itemGuid.isNotEmpty()) str("episode_guid", a.itemGuid)
        if (a.feedUrl.isNotEmpty()) str("url", a.feedUrl)
        if (a.boostLink.isNotEmpty()) str("boost_link", a.boostLink)
        if (a.recipientName.isNotEmpty()) str("name", a.recipientName)
        if (a.boostUuid.isNotEmpty()) str("uuid", a.boostUuid)
        sb.append('}')
        return sb.toString()
    }

    fun hexEncode(s: String): String = s.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }

    data class Tlv(val type: Long, val valueHex: String)

    /** NIP-47 pay_keysend records: the boostagram, and the routing pair when it is whole. */
    fun toTlv(boostagramJson: String, customKey: String?, customValue: String?): List<Tlv> {
        val out = mutableListOf(Tlv(TLV_BOOSTAGRAM, hexEncode(boostagramJson)))
        if (!customKey.isNullOrEmpty() && !customValue.isNullOrEmpty()) {
            // JavaScript's Number(customKey): digits only here, since the keysend parser and fromApiValue
            // pass the published string through. A non-numeric key is dropped, as Number() gives NaN.
            customKey.trim().toLongOrNull()?.let { out += Tlv(it, hexEncode(customValue)) }
        }
        return out
    }

    // ── GIFs (gif.js) ──────────────────────────────────────────────────────────────────────────────────
    const val GIF_HOST = "https://gifs.nostr.build"
    private val GIF_URL_RE = Regex("^https://gifs\\.nostr\\.build/[A-Za-z0-9][A-Za-z0-9._-]{0,199}\\.(?:gif|webp)$")
    fun isGifUrl(url: String?) = url != null && GIF_URL_RE.matches(url)

    data class Gif(val url: String, val width: Int, val height: Int, val format: String, val title: String = "", val animated: String = "", val still: String = "", val mp4: String = "")

    fun withGif(text: String, url: String?): String {
        val t = BoostRules.jsTrim(text)
        if (!isGifUrl(url)) return t
        return if (t.isNotEmpty()) "$t\n$url" else url!!
    }

    fun splitGif(message: String): Pair<String, String> {
        val m = BoostRules.jsTrim(message)
        val at = m.lastIndexOf('\n')
        val last = if (at < 0) m else m.substring(at + 1)
        if (!isGifUrl(last)) return m to ""
        return (if (at < 0) "" else BoostRules.jsTrimEnd(m.substring(0, at))) to last
    }

    fun gifImetaTag(gif: Gif?, url: String): List<String>? {
        if (gif == null || !isGifUrl(url) || gif.url != url) return null
        if (!(gif.width in 1..99999 && gif.height in 1..99999)) return null
        return listOf("imeta", "url $url", "m image/${if (gif.format == "webp") "webp" else "gif"}", "dim ${gif.width}x${gif.height}")
    }

    /**
     * Cut to `max` characters, dropping a link the cut would land in rather than shortening it. A `nostr:` URI (a
     * mention, docs/mentions.md, since 2026-12-21) is held to the same rule, since a cut inside one names nobody.
     * The link ends at JavaScript's `\s`, so any Unicode space ends it too.
     */
    fun sliceWholeUrls(text: String, max: Int): String {
        if (max <= 0) return ""
        if (text.length <= max) return text
        for (m in WHOLE_LINK.findAll(text)) {
            if (m.range.first >= max) break
            if (m.range.first + m.value.length > max) return BoostRules.jsTrimEnd(text.substring(0, m.range.first))
        }
        return text.substring(0, max)
    }

    private val WHOLE_LINK = Regex("(?:https?://|nostr:)[^${BoostRules.JS_SPACE}]+")

    private val VOICE_URL_RE = Regex("^https://blossom\\.primal\\.net/([0-9a-f]{64})\\.mp3$")
    private fun splitVoice(message: String): Pair<String, String> {
        val m = BoostRules.jsTrim(message)
        val at = m.lastIndexOf('\n')
        val last = if (at < 0) m else m.substring(at + 1)
        if (!VOICE_URL_RE.matches(last)) return m to ""
        return (if (at < 0) "" else BoostRules.jsTrimEnd(m.substring(0, at))) to last
    }

    private fun sliceKeepingVoice(text: String, max: Int): String {
        if (max <= 0) return ""
        if (text.length <= max) return text
        val (rest, voiceUrl) = splitVoice(text)
        if (voiceUrl.isEmpty() || voiceUrl.length > max) return sliceWholeUrls(text, max)
        val head = BoostRules.jsTrimEnd(sliceWholeUrls(rest, max - voiceUrl.length - 1))
        return if (head.isNotEmpty()) "$head\n$voiceUrl" else voiceUrl
    }

    /**
     * The LNURL comment an lnaddress split sends. The app has no BoostBox descriptor (OB-web, 2026-12-12:
     * the key is the site's), so this is the bare message within the recipient's `commentAllowed`.
     */
    fun lnurlComment(message: String, commentAllowed: Int): String {
        if (commentAllowed <= 0) return ""
        return sliceKeepingVoice(BoostRules.clipMessage(BoostRules.jsTrim(message)), commentAllowed)
    }

    class Note(val content: String, val tags: List<List<String>>)

    /**
     * The song's page on the site, which a boost note links to: the `/episode/` branch of the site's
     * `episode-link.js#episodeBoostLink`. A published note keeps this URL forever, so the shape is the site's
     * exactly. The app never writes the site's Boost Me Bitch fallback: with no title (the site's test for a
     * page) or no item guid, there is no link.
     */
    fun episodeLink(itemGuid: String, title: String): String? {
        val ep = BoostRules.jsTrim(itemGuid)
        if (ep.isEmpty() || BoostRules.jsTrim(title).isEmpty()) return null
        return "$SITE_ORIGIN/episode/${encodeURIComponent(ep)}"
    }

    private const val SITE_ORIGIN = "https://onlyboosts.social"
    private const val URI_UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.!~*'()"

    /** JavaScript's `encodeURIComponent`: UTF-8, every byte outside its unreserved set as %XX. */
    internal fun encodeURIComponent(s: String): String {
        val out = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xff
            if (c < 0x80 && URI_UNRESERVED.indexOf(c.toChar()) >= 0) out.append(c.toChar())
            else out.append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
        }
        return out.toString()
    }

    /**
     * The kind 1 boost note for a song, in the standard format the site, the Boostbot and the app share (Reed,
     * 2026-12-28, by way of OB-web): blocks with a blank line between them, and a block left out when it is empty.
     *
     * ```
     * ⚡Boosted <n> sats 📱 via OnlyBoosts Radio · <paid> of <total> splits paid
     *
     * <message, plain>
     * <GIF or voice link>
     *
     * <the song's page>
     * ```
     *
     * No banner, no "Just", no 🎙️ or 🎵 line: the link's preview names the song. `sats` is the one figure
     * `resolveNoteFigure` returned, in the text and the `amount` tag alike; the splits count rides the headline only on
     * a note whose figure is the lesser one (the caller passes equal counts otherwise), on the same line and with no
     * warning sign (Reed, 2026-12-29). The format's 👤 From line is for a note
     * signed by someone other than the booster; the app's notes are signed by the member, so it never writes one. Its
     * 🎵 line is for a song inside a podcast episode, which the app, music only, never boosts.
     */
    fun note(
        sats: Long, legsPaid: Long, legsTotal: Long, message: String,
        episodeTitle: String, podcastGuid: String, itemGuid: String,
        gif: Gif? = null, mentionPubkeys: List<String> = emptyList(),
        client: String = CLIENT_NAME, via: String = CLIENT_NAME,
        /** The playlist the song was playing from, when it was: named in the tags only (see below). */
        playlistGuid: String = "",
    ): Note {
        val (rest, voiceUrl) = splitVoice(message)
        val (msg, gifUrl) = splitGif(rest)
        val splits = if (legsTotal > 0 && legsPaid < legsTotal) " · $legsPaid of $legsTotal splits paid" else ""
        val head = listOf("⚡Boosted ${BoostRules.fmt(sats)} sats 📱 via $via$splits")
        val said = listOf(BoostRules.clipMessage(msg), gifUrl, voiceUrl).filter { it.isNotEmpty() }
        val link = episodeLink(itemGuid, episodeTitle)
        val content = listOf(head, said, listOfNotNull(link)).filter { it.isNotEmpty() }.joinToString("\n\n") { it.joinToString("\n") }
        val tags = mutableListOf(
            listOf("t", "boost"), listOf("t", "podcast"), listOf("t", "boostagram"), listOf("t", "value4value"),
            listOf("client", client),
        )
        if (link != null) tags += listOf("r", link)
        if (podcastGuid.isNotEmpty()) { tags += listOf("i", "podcast:guid:$podcastGuid"); tags += listOf("k", "podcast:guid") }
        if (itemGuid.isNotEmpty()) { tags += listOf("i", "podcast:item:guid:$itemGuid"); tags += listOf("k", "podcast:item:guid") }
        // A song boosted while it plays from a playlist names the playlist, after the song (Reed, 2026-12-20; the
        // site's shape, externalBoostagram.js and docs/money-paths.md "Boosting A Playlist", which is Boost Me
        // Bitch's): the song's own feed and item, each with its `k`, then the playlist's `podcast:guid` with no `k`
        // of its own. The song's feed keeps the feed position, where every other app credits the boost. Tags only:
        // the text is the song's, and what is paid is the song's own block.
        if (playlistGuid.isNotEmpty() && podcastGuid.isNotEmpty() && itemGuid.isNotEmpty() && playlistGuid != podcastGuid) {
            tags += listOf("i", "podcast:guid:$playlistGuid")
        }
        tags += listOf("amount", (sats * 1000).toString())
        gifImetaTag(gif, gifUrl)?.let { tags += it }
        val seen = mutableSetOf<String>()
        for (pk in mentionPubkeys) {
            val hex = pk.lowercase()
            if (Regex("^[0-9a-f]{64}$").matches(hex) && seen.add(hex)) tags += listOf("p", hex)
        }
        return Note(content, tags)
    }
}

/** bolt11 helpers (boostagram.js): the payment hash, and the amount the invoice demands. */
object Bolt11 {
    private const val CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"

    fun paymentHash(invoice: String): String? {
        val str = invoice.lowercase()
        val sep = str.lastIndexOf('1')
        if (sep < 0) return null
        val end = str.length - 6
        if (end < sep + 1) return null
        val words = ArrayList<Int>()
        for (c in str.substring(sep + 1, end)) { val v = CHARSET.indexOf(c); if (v < 0) break; words += v }
        var i = 7
        while (i + 2 < words.size) {
            val tag = words[i]
            val len = (words[i + 1] shl 5) or words[i + 2]
            i += 3
            if (i + len > words.size) break
            if (tag == 1 && len == 52) {
                val bytes = ArrayList<Int>()
                var acc = 0; var bits = 0
                for (w in words.subList(i, i + 52)) {
                    acc = (acc shl 5) or w; bits += 5
                    if (bits >= 8) { bits -= 8; bytes += (acc shr bits) and 0xff }
                    acc = acc and 0xffff   // JavaScript's 32-bit shift would carry the same low bits
                }
                val hex = bytes.joinToString("") { "%02x".format(it) }
                return if (Regex("^[0-9a-f]{64}$").matches(hex)) hex else null
            }
            i += len
        }
        return null
    }

    /** The amount in msats, or null if unreadable (an unreadable amount is allowed through, as on the site). */
    fun amountMsats(invoice: String): Long? {
        val m = Regex("^lnbc(\\d+)([munp])?1", RegexOption.IGNORE_CASE).find(invoice.lowercase()) ?: return null
        val value = m.groupValues[1].toLongOrNull() ?: return null
        if (value <= 0 || value > 9_007_199_254_740_991L) return null
        // An amount too large to hold is never "unreadable" (that would let it through): it is a
        // mismatch with any split, which is refused.
        fun times(k: Long) = try { Math.multiplyExact(value, k) } catch (e: ArithmeticException) { Long.MAX_VALUE }
        return when (m.groupValues[2]) {
            "m" -> times(100_000_000L)
            "u" -> times(100_000L)
            "n" -> times(100L)
            "p" -> if (value % 10 == 0L) value / 10 else null
            "" -> times(100_000_000_000L)
            else -> null
        }
    }
}

/** The keysend upgrade's pure half (keysendLookup.js). */
object KeysendRules {
    private val NODE_PUBKEY = Regex("^0[23][0-9a-f]{64}$", RegexOption.IGNORE_CASE)
    /** Providers that drop the boostagram TLV at their end. Knowledge, never a probe. */
    private val LNURL_ONLY_DOMAINS = listOf("fountain.fm")
    val LUD16_RE = Regex("^[a-zA-Z0-9_.+-]+@([a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\\.)+[a-zA-Z]{2,}$")

    fun isLnurlOnlyAddress(address: String): Boolean {
        val parts = address.split('@')
        if (parts.size < 2) return false
        val domain = BoostRules.jsTrim(parts[1]).lowercase().removeSuffix(".")
        if (domain.isEmpty()) return false
        return LNURL_ONLY_DOMAINS.any { domain == it || domain.endsWith(".$it") }
    }

    /** A node address may be its whole connection string; the wallet gets only the pubkey. */
    fun nodePubkeyOf(address: String): String? {
        val head = BoostRules.jsTrim(BoostRules.jsTrim(address).split('@')[0])
        return if (NODE_PUBKEY.matches(head)) head.lowercase() else null
    }

    data class Target(val pubkey: String, val customKey: String?, val customValue: String?)

    /** One entry of a keysend document, as its JSON primitives' text (a number's digits, as String() gives). */
    class Entry(val customKey: String?, val customValue: String?)

    fun parse(status: String?, pubkeyRaw: String?, customData: List<Entry>?, top: Entry): Target? {
        if (status != null && status.uppercase() == "ERROR") return null
        val pubkey = pubkeyRaw?.let { BoostRules.jsTrim(it) } ?: ""
        if (!NODE_PUBKEY.matches(pubkey)) return null
        for (e in (customData ?: emptyList()) + top) {
            val k = e.customKey ?: continue
            val v = e.customValue ?: continue
            val ck = BoostRules.jsTrim(k)
            val cv = BoostRules.jsTrim(v)
            if (ck.isEmpty() || cv.isEmpty() || !Regex("^\\d+$").matches(ck)) continue
            return Target(pubkey.lowercase(), ck, cv)
        }
        return Target(pubkey.lowercase(), null, null)
    }
}
