package social.onlyboosts.app.boost

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import social.onlyboosts.app.ui.AmberNoteSink

/**
 * Every pure boost rule, against vectors the website's SHIPPED JavaScript produced
 * (`tools/boost-vectors/gen.mjs` over `~/onlyboosts-web` main). The site is the authority on money, so a
 * difference here is the port's bug.
 */
class BoostRulesTest {
    private val v: JsonObject = Json.parseToJsonElement(
        javaClass.classLoader!!.getResource("boost-vectors.json")!!.readText(),
    ).jsonObject

    private fun arr(k: String) = v[k]!!.jsonArray.map { it.jsonObject }
    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
    private fun JsonObject.s(k: String) = this[k].str() ?: ""

    @Test fun distributeMatchesTheSite() {
        for (c in arr("distribute")) {
            val weights = c["weights"]!!.jsonArray.map { it.jsonPrimitive.double }
            val got = BoostRules.distributeSats(c["total"]!!.jsonPrimitive.long, weights, c["totalWeight"]!!.jsonPrimitive.double)
            assertEquals(c.toString(), c["sats"]!!.jsonArray.map { it.jsonPrimitive.long }, got)
            assertEquals(c["total"]!!.jsonPrimitive.long, got.sum())
        }
    }

    @Test fun minimumBoostMatchesTheSite() {
        for (c in arr("minBoost")) {
            val weights = c["weights"]!!.jsonArray.map { it.jsonPrimitive.double }
            assertEquals(c.toString(), c["min"]!!.jsonPrimitive.long, BoostRules.minBoostSats(weights, c["siteMinimum"]!!.jsonPrimitive.long))
        }
        assertEquals("Minimum boost is 21 sats.", BoostRules.minBoostMessage(21))
        assertEquals("This boost pays 30 splits, so the minimum boost is 30 sats: at least one for each.", BoostRules.minBoostMessage(30))
    }

    /** The site's case (test-song-boost.mjs): a boost bot's 1% on the show's side of a 95% song gets a sat. */
    @Test fun aBotsOnePercentOnTheShowsSideIsPaidASat() {
        val weights = listOf(95.0, 4.85, 0.05, 0.1)
        val got = BoostRules.distributeSats(100, weights, weights.sum())
        assertEquals(1L, got[2])
        assertEquals(100L, got.sum())
        assertEquals(true, got.all { it >= 1 })
        // A weight of zero (the show's side of a 100% song) still pays nothing.
        assertEquals(listOf(50L, 0L), BoostRules.distributeSats(50, listOf(100.0, 0.0), 100.0))
    }

    @Test fun noteFigureMatchesTheSite() {
        for (c in arr("figure")) {
            val a = c["args"]!!.jsonObject
            fun l(k: String) = a[k]!!.jsonPrimitive.long
            val r = BoostRules.resolveNoteFigure(
                l("paidSats"), l("intendedSats"), l("legsPaid"), l("legsTotal"), l("unconfirmedSats"), l("legsUnconfirmed"),
                l("walletPaidSats"), a["attested"]!!.jsonPrimitive.boolean, a["donation"]!!.jsonPrimitive.boolean, a.s("choice"),
            )
            val e = c["res"]!!.jsonObject
            assertEquals(c.toString(), BoostRules.NoteFigure(
                e["eligible"]!!.jsonPrimitive.boolean, e["full"]!!.jsonPrimitive.boolean, e["sats"]!!.jsonPrimitive.long,
                e["short"]!!.jsonPrimitive.boolean, e["landedSats"]!!.jsonPrimitive.long, e["landedLegs"]!!.jsonPrimitive.long,
            ), r)
        }
    }

    @Test fun textRulesMatchTheSite() {
        for (c in arr("clip")) {
            assertEquals(c.s("out"), BoostRules.clipMessage(c.s("t")))
            assertEquals(c["bytes"]!!.jsonPrimitive.long.toInt(), BoostRules.utf8Bytes(c.s("t")))
        }
        for (c in arr("sender")) assertEquals(c.toString(), c.s("out"), BoostRules.sanitizeSenderName(c.s("t")))
        for (c in arr("comment")) {
            assertEquals(c.toString(), c.s("out"), Boostagram.lnurlComment(c.s("msg"), c["allowed"]!!.jsonPrimitive.long.toInt()))
        }
    }

    @Test fun gifRulesMatchTheSite() {
        val g = v["gif"]!!.jsonObject
        for (c in g["withGif"]!!.jsonArray.map { it.jsonObject }) assertEquals(c.s("out"), Boostagram.withGif(c.s("t"), c.s("u")))
        for (c in g["splitGif"]!!.jsonArray.map { it.jsonObject }) {
            val o = c["out"]!!.jsonObject
            assertEquals(o.s("text") to o.s("gifUrl"), Boostagram.splitGif(c.s("m")))
        }
        for (c in g["imeta"]!!.jsonArray.map { it.jsonObject }) {
            val gj = c["gif"]!!.jsonObject
            val gif = Boostagram.Gif(gj.s("url"), gj["width"]!!.jsonPrimitive.long.toInt(), gj["height"]!!.jsonPrimitive.long.toInt(), gj.s("format"))
            val want = (c["out"] as? JsonArray)?.map { it.jsonPrimitive.content }
            assertEquals(want, Boostagram.gifImetaTag(gif, c.s("url")))
        }
        for (c in g["slice"]!!.jsonArray.map { it.jsonObject }) {
            assertEquals(c.s("out"), Boostagram.sliceWholeUrls(c.s("t"), c["n"]!!.jsonPrimitive.long.toInt()))
        }
    }

    @Test fun boostagramAndTlvMatchTheSite() {
        for (c in arr("boostagram")) {
            val a = c["args"]!!.jsonObject
            val args = Boostagram.Args(
                legMsats = a["legMsats"]!!.jsonPrimitive.long, totalMsats = a["totalMsats"]!!.jsonPrimitive.long,
                message = a.s("message"), senderName = a.s("senderName"), senderPubkey = a.s("senderPubkey"),
                showTitle = a.s("showTitle"), episodeTitle = a.s("episodeTitle"), podcastGuid = a.s("podcastGuid"),
                itemGuid = a.s("itemGuid"), feedUrl = a.s("feedUrl"), boostLink = a.s("boostLink"),
                recipientName = a.s("recipientName"), boostUuid = a.s("boostUuid"), ts = a["ts"]?.jsonPrimitive?.doubleOrNull,
            )
            // The site's app_name is "OnlyBoosts"; the app's own differs by design and nowhere else.
            val json = Boostagram.build(args, appName = "OnlyBoosts")
            assertEquals(c.s("json"), json)
            fun tlv(k: String) = c[k]!!.jsonArray.map { val o = it.jsonObject; Boostagram.Tlv(o["type"]!!.jsonPrimitive.long, o.s("value")) }
            assertEquals(tlv("tlv"), Boostagram.toTlv(json, "696969", "abc123"))
            assertEquals(tlv("tlvNoPair"), Boostagram.toTlv(json, null, null))
        }
    }

    /** The note, text and tags, is the site's (its 2026-12-28 format), with the app's own name. */
    @Test fun noteMatchesTheSiteWithTheAppsOwnName() {
        for (c in arr("note")) {
            val a = c["args"]!!.jsonObject
            val gj = a["gif"] as? JsonObject
            val gif = gj?.let { Boostagram.Gif(it.s("url"), it["width"]!!.jsonPrimitive.long.toInt(), it["height"]!!.jsonPrimitive.long.toInt(), it.s("format")) }
            val n = Boostagram.note(
                sats = a["paidSats"]!!.jsonPrimitive.long, legsPaid = a["legsPaid"]!!.jsonPrimitive.long, legsTotal = a["legsTotal"]!!.jsonPrimitive.long,
                message = a.s("message"), episodeTitle = a.s("episodeTitle"),
                podcastGuid = a.s("podcastGuid"), itemGuid = a.s("itemGuid"), gif = gif,
                mentionPubkeys = (a["mentionPubkeys"] as? JsonArray)?.map { it.jsonPrimitive.content } ?: emptyList(),
                client = "onlyboosts.social", via = "onlyboosts.social",
            )
            assertEquals(c.s("content"), n.content)
            assertEquals(c["tags"]!!.jsonArray.map { t -> t.jsonArray.map { it.jsonPrimitive.content } }, n.tags)
        }
        // And the app's own strings are exactly the two OB-web agreed to.
        val app = Boostagram.note(100, 1, 1, "", "Song", "fg", "ig")
        assertEquals("⚡Boosted 100 sats 📱 via OnlyBoosts Radio", app.content.lines()[0])
        assertEquals(listOf("client", "OnlyBoosts Radio"), app.tags[4])
    }

    /**
     * The standard boost note (Reed, 2026-12-28; OB-web's drafts 18 and 19): the figure and the app, the splits line
     * only when splits failed, then the message with its GIF or voice link, then the song's page, a blank line
     * between blocks and an empty block left out. No banner, no "Just", no 💬 or quotes, no 🎙️ or 🎵 line.
     */
    @Test fun noteIsTheStandardFormat() {
        val page = "https://onlyboosts.social/episode/item-guid"
        assertEquals("⚡Boosted 420 sats 📱 via OnlyBoosts Radio\n\n$page", Boostagram.note(420, 3, 3, "", "Paper Kites", "feed-guid", "item-guid").content)
        assertEquals(
            "⚡Boosted 1,000 sats 📱 via OnlyBoosts Radio\n\nGreat track! 🎄\n\n$page",
            Boostagram.note(1000, 2, 2, "  Great track! 🎄 ", "Paper Kites", "feed-guid", "item-guid").content,
        )
        assertEquals(
            "⚡Boosted 84 sats 📱 via OnlyBoosts Radio · 1 of 4 splits paid\n\n$page",
            Boostagram.note(84, 1, 4, "", "Paper Kites", "feed-guid", "item-guid").content,
        )
        val gifUrl = "https://gifs.nostr.build/lanterns.gif"
        assertEquals(
            "⚡Boosted 420 sats 📱 via OnlyBoosts Radio\n\nhi\n$gifUrl\n\n$page",
            Boostagram.note(420, 1, 1, "hi\n$gifUrl", "Paper Kites", "feed-guid", "item-guid").content,
        )
        assertEquals(
            "⚡Boosted 420 sats 📱 via OnlyBoosts Radio\n\n$gifUrl\n\n$page",
            Boostagram.note(420, 1, 1, gifUrl, "Paper Kites", "feed-guid", "item-guid").content,
        )
        val voice = "https://blossom.primal.net/" + "ab".repeat(32) + ".mp3"
        assertEquals(
            "⚡Boosted 420 sats 📱 via OnlyBoosts Radio\n\n#lanterns\n$voice\n\n$page",
            Boostagram.note(420, 1, 1, "#lanterns\n$voice", "Paper Kites", "feed-guid", "item-guid").content,
        )
        // With no page to link (no title or no item), the note ends after what it says, or after its first line.
        assertEquals("⚡Boosted 21 sats 📱 via OnlyBoosts Radio\n\nhi", Boostagram.note(21, 1, 1, "hi", "", "feed-guid", "item-guid").content)
        assertEquals("⚡Boosted 21 sats 📱 via OnlyBoosts Radio", Boostagram.note(21, 1, 1, "", "Paper Kites", "feed-guid", "").content)
        // A song from a playlist reads the same; only its tags name the playlist. The r tag is the link line.
        val fromList = Boostagram.note(100, 1, 1, "", "Paper Kites", "feed-guid", "item-guid", playlistGuid = "list-guid")
        assertEquals("⚡Boosted 100 sats 📱 via OnlyBoosts Radio\n\n$page", fromList.content)
        assertEquals(listOf("r", page), fromList.tags[5])
    }

    /**
     * A song boosted from a playlist names the playlist (the site's shape, externalBoostagram.js): the song's feed
     * and its `k`, the song's item and its `k`, then the playlist's `podcast:guid` last among them with no `k`.
     */
    @Test fun aSongBoostedFromAPlaylistNamesThePlaylistAfterTheSong() {
        val plain = Boostagram.note(100, 1, 1, "hi", "Song", "fg", "ig")
        val from = Boostagram.note(100, 1, 1, "hi", "Song", "fg", "ig", playlistGuid = "pg")
        // The text is the song's, unchanged; one tag is added and nothing else moves.
        assertEquals(plain.content, from.content)
        assertEquals(plain.tags.size + 1, from.tags.size)
        val at = from.tags.indexOf(listOf("i", "podcast:guid:pg"))
        assertEquals(
            listOf(listOf("i", "podcast:guid:fg"), listOf("k", "podcast:guid"), listOf("i", "podcast:item:guid:ig"), listOf("k", "podcast:item:guid"),
                listOf("i", "podcast:guid:pg"), listOf("amount", "100000")),
            from.tags.subList(at - 4, at + 2),
        )
        assertEquals(plain.tags, from.tags.filterIndexed { i, _ -> i != at })
        // The song's feed stays first, where other apps credit the boost; the playlist's guid is the last podcast:guid.
        assertEquals("podcast:guid:fg", from.tags.first { it[0] == "i" && it[1].startsWith("podcast:guid:") }[1])
        assertEquals("podcast:guid:pg", from.tags.last { it[0] == "i" && it[1].startsWith("podcast:guid:") }[1])
        assertEquals(2, from.tags.count { it[0] == "k" })
        // Never without the song's own feed and item, and never the song's own feed twice.
        assertEquals(plain.tags, Boostagram.note(100, 1, 1, "hi", "Song", "fg", "ig", playlistGuid = "fg").tags)
        assertTrue(Boostagram.note(100, 1, 1, "", "", "fg", "", playlistGuid = "pg").tags.none { it == listOf("i", "podcast:guid:pg") })
        assertTrue(Boostagram.note(100, 1, 1, "", "Song", "", "ig", playlistGuid = "pg").tags.none { it == listOf("i", "podcast:guid:pg") })
    }

    @Test fun episodeLinkMatchesTheSite() {
        for (c in arr("episodeLink")) {
            assertEquals(c.toString(), c["url"].str(), Boostagram.episodeLink(c.s("itemGuid"), c.s("title")))
        }
    }

    /**
     * relay.onlyboosts.social refuses a kind 1 that is not a podcast boost (OB-back, 2026-12-13): it needs an `i` tag
     * starting `podcast:item:guid:` or `podcast:guid:`, plus a boost `t` tag or an `amount` tag. A change to the note's
     * shape that loses either fails here, not silently at the relay.
     */
    @Test fun boostNotePassesOurRelaysPolicy() {
        fun passes(tags: List<List<String>>): Boolean {
            val guid = tags.any { it.size >= 2 && it[0] == "i" && (it[1].startsWith("podcast:item:guid:") || it[1].startsWith("podcast:guid:")) }
            val boostT = tags.any { it.size >= 2 && it[0] == "t" && it[1] in setOf("boost", "boostagram", "value4value") }
            val amount = tags.any { it.size >= 2 && it[0] == "amount" }
            return guid && (boostT || amount)
        }
        assertTrue(passes(Boostagram.note(100, 1, 1, "", "Song", "fg", "ig").tags))
        assertTrue(passes(Boostagram.note(100, 1, 2, "hi", "", "", "ig").tags))
        assertTrue(passes(Boostagram.note(21, 1, 1, "", "Song", "fg", "").tags))
        assertEquals("wss://relay.onlyboosts.social", AmberNoteSink.PUBLISH_RELAYS.first())
    }

    @Test fun bolt11MatchesTheSite() {
        for (c in arr("bolt11")) {
            assertEquals(c.toString(), c["hash"].str(), Bolt11.paymentHash(c.s("inv")))
            assertEquals(c.toString(), (c["amount"] as? JsonPrimitive)?.doubleOrNull?.toLong(), Bolt11.amountMsats(c.s("inv")))
        }
    }

    @Test fun declinesAndLimitsMatchTheSite() {
        for (c in arr("decline")) {
            assertEquals(c.toString(), c["clean"]!!.jsonPrimitive.boolean, BoostRules.isCleanDecline(c.s("m")))
            assertEquals(c.toString(), c["cleanPayment"]!!.jsonPrimitive.boolean, BoostRules.isCleanPaymentDecline(c.s("m")))
            assertEquals(c.toString(), c.s("friendly"), BoostRules.friendlyError(c.s("m")))
        }
        for (c in arr("limits")) {
            val m = c["meta"]!!.jsonObject
            val e = BoostRules.sendableLimit(m["minSendable"]?.jsonPrimitive?.doubleOrNull, m["maxSendable"]?.jsonPrimitive?.doubleOrNull, c["sats"]!!.jsonPrimitive.long)
            assertEquals(c.toString(), c["kind"].str(), e?.kind)
            assertEquals(c.toString(), c["text"].str(), e?.message)
        }
    }

    @Test fun lookupClassifiersMatchTheSite() {
        for (c in arr("lookup")) {
            val r = c["r"] as? JsonObject
            val got = BoostRules.classifyLookup(r?.get("state").str(), r?.get("settled_at")?.jsonPrimitive?.doubleOrNull, r?.get("preimage").str(), r != null)
            assertEquals(c.toString(), c.s("out"), got)
        }
        for (c in arr("lookupErr")) {
            val e = c["e"]!!.jsonObject
            assertEquals(c.toString(), c.s("out"), BoostRules.classifyLookupError(e["code"].str(), e["message"].str()))
        }
        for (c in arr("keysendSupport")) {
            val m = (c["m"] as? JsonArray)?.map { it.jsonPrimitive.content }
            assertEquals(c.s("out"), BoostRules.keysendSupportOf(m))
        }
    }

    @Test fun keysendRulesMatchTheSite() {
        for (c in arr("keysendDoc")) {
            val d = c["d"] as? JsonObject
            fun entry(o: JsonObject) = KeysendRules.Entry((o["customKey"] as? JsonPrimitive)?.content, (o["customValue"] as? JsonPrimitive)?.content)
            val got = d?.let {
                val pk = (it["pubkey"] ?: it["destination"] ?: it["nodeId"]).str()
                KeysendRules.parse(it["status"].str(), pk, (it["customData"] as? JsonArray)?.map { e -> entry(e.jsonObject) }, entry(it))
            }
            val want = (c["out"] as? JsonObject)?.let { KeysendRules.Target(it.s("pubkey"), it["customKey"].str(), it["customValue"].str()) }
            assertEquals(c.toString(), want, got)
        }
        for (c in arr("nodePubkey")) assertEquals(c.toString(), c["out"].str(), KeysendRules.nodePubkeyOf(c.s("a")))
        for (c in arr("lnurlOnly")) assertEquals(c.toString(), c["out"]!!.jsonPrimitive.boolean, KeysendRules.isLnurlOnlyAddress(c.s("a")))
        for (c in arr("lud16")) assertEquals(c.toString(), c["ok"]!!.jsonPrimitive.boolean, KeysendRules.LUD16_RE.matches(c.s("a")))
    }

    @Test fun amountRulesMatchTheSite() {
        val a = v["amounts"]!!.jsonObject
        for (c in a["clean"]!!.jsonArray.map { it.jsonObject }) {
            val want = (c["out"] as? JsonArray)?.map { it.jsonPrimitive.long }
            assertEquals(c.toString(), want, BoostAmounts.cleanJson(c["v"]))
        }
        for (c in a["add"]!!.jsonArray.map { it.jsonObject }) {
            val o = c["out"]!!.jsonObject
            val want: BoostAmounts.AddResult = o["error"].str()?.let { BoostAmounts.Refused(it) }
                ?: BoostAmounts.Added(o["amounts"]!!.jsonArray.map { it.jsonPrimitive.long })
            assertEquals(c.toString(), want, BoostAmounts.add(c["l"]!!.jsonArray.map { it.jsonPrimitive.long }, c.s("t")))
        }
    }

    @Test fun valueSplitsMatchTheSite() {
        for (c in arr("value")) {
            val got = ValueApi.parse(c.s("body"))
            val want = c["out"] as? JsonObject
            if (want == null) { assertEquals(c.toString(), null, got); continue }
            assertEquals(c.toString(), want.s("level"), got!!.level)
            assertEquals(c.toString(), want["totalWeight"]!!.jsonPrimitive.double, got.totalWeight, 0.0)
            val wr = want["recipients"]!!.jsonArray.map { it.jsonObject }
            assertEquals(c.toString(), wr.size, got.recipients.size)
            wr.zip(got.recipients).forEach { (w, r) ->
                assertEquals(c.toString(), listOf(w.s("name"), w.s("type"), w.s("address"), w["customKey"].str(), w["customValue"].str()),
                    listOf(r.name, r.type, r.address, r.customKey, r.customValue))
                assertEquals(c.toString(), w["splitWeight"]!!.jsonPrimitive.double, r.splitWeight, 0.0)
            }
        }
    }

    @Test fun numbersReadAsJavaScriptReadsThem() {
        val cases = mapOf("" to 0.0, " 5 " to 5.0, "0x10" to 16.0, "0b11" to 3.0, "1e2" to 100.0, ".5" to 0.5, "5." to 5.0, "+7" to 7.0, "-Infinity" to Double.NEGATIVE_INFINITY)
        cases.forEach { (t, n) -> assertEquals(t, n, BoostRules.jsNumber(t), 0.0) }
        listOf("5d", "5f", "abc", "1_0", "0x", "-0x10", "NaN", "1e", "..5").forEach { assert(BoostRules.jsNumber(it).isNaN()) { it } }
    }
}
