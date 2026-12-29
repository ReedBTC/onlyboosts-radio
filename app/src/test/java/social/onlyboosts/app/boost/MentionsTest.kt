package social.onlyboosts.app.boost

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * @mentions against the site's own `mention-search.js` (`tools/boost-vectors/gen.mjs`, fictional people only), so the
 * app's port fails wherever the site's rule and the port's differ.
 */
class MentionsTest {
    private val m: JsonObject = Json.parseToJsonElement(
        javaClass.classLoader!!.getResource("boost-vectors.json")!!.readText(),
    ).jsonObject["mentions"]!!.jsonObject

    private fun arr(k: String) = m[k]!!.jsonArray.map { it.jsonObject }
    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
    private fun JsonObject.s(k: String) = this[k].str() ?: ""
    private fun JsonObject.i(k: String) = this[k]!!.jsonPrimitive.int

    private fun profile(o: JsonObject) = Mentions.Profile(
        pubkey = o.s("pubkey"), npub = o.s("npub"), name = o.s("name"), displayName = o.s("displayName"),
        picture = o["picture"].str(), nip05 = o.s("nip05"), followers = (o["followers"] as? JsonPrimitive)?.doubleOrNull,
    )

    @Test fun bech32MatchesTheSite() {
        for (c in arr("npub")) assertEquals(c.toString(), c.s("out"), Mentions.npubEncode(c.s("hex")))
        for (c in arr("fromNpub")) assertEquals(c.toString(), c["out"].str(), Mentions.pubkeyFromNpub(c.s("id")))
    }

    @Test fun theTriggerMatchesTheSite() {
        val picked = setOf("ann", "Lou Ann")
        for (c in arr("queryAt")) {
            val got = Mentions.mentionQueryAt(c.s("t"), c.i("c"), if (c["picked"]!!.jsonPrimitive.boolean) picked::contains else null)
            val want = (c["out"] as? JsonObject)?.let { Mentions.Range(it.s("query"), it.i("start"), it.i("end")) }
            assertEquals(c.toString(), want, got)
        }
        for (c in arr("insert")) {
            val o = c["out"]!!.jsonObject
            assertEquals(c.toString(), Mentions.Edit(o.s("text"), o.i("caret")),
                Mentions.insertMention(c.s("t"), Mentions.Range("", c.i("start"), c.i("end")), c.s("label")))
        }
        for (c in arr("emoticon")) {
            val want = (c["out"] as? JsonObject)?.let { Mentions.Edit(it.s("text"), it.i("caret")) }
            assertEquals(c.toString(), want, Mentions.emoticonAt(c.s("t"), c.i("c")))
        }
    }

    @Test fun labelsAndTheMapMatchTheSite() {
        for (c in arr("label")) assertEquals(c.toString(), c.s("out"), Mentions.mentionLabel(profile(c["p"]!!.jsonObject)))
        for (c in arr("map")) {
            val map = Mentions.MentionMap()
            val labels = c["picks"]!!.jsonArray.map { map.label(profile(it.jsonObject)) }
            assertEquals(c.toString(), c["labels"]!!.jsonArray.map { it.jsonPrimitive.content }, labels)
            assertEquals(c.i("size"), map.size)
            for (t in c["texts"]!!.jsonArray.map { it.jsonObject }) {
                assertEquals(t.toString(), t.s("out"), map.expand(t.s("t")))
                assertEquals(t.toString(), t.i("bytes"), Mentions.sentBytes(map, t.s("t")))
            }
            // A rotation keeps the picks: the saved entries rebuild the same map.
            val again = Mentions.MentionMap(map.entries())
            for (t in c["texts"]!!.jsonArray.map { it.jsonObject }) assertEquals(t.s("out"), again.expand(t.s("t")))
        }
        for (c in arr("normalise")) assertEquals(c.toString(), c.s("out"), Mentions.normaliseNpubs(c.s("t")))
        for (c in arr("mentioned")) {
            assertEquals(c.toString(), c["out"]!!.jsonArray.map { it.jsonPrimitive.content }, Mentions.mentionedPubkeys(c.s("t")))
        }
    }

    @Test fun rankingMatchesTheSite() {
        for (c in arr("rank")) {
            val events = c["events"]!!.jsonArray.map { it.jsonObject }
            val want = c["out"]!!.jsonArray.map { profile(it.jsonObject) }
            assertEquals(c.toString(), want, Mentions.rankSearchEvents(events))
        }
        for (c in arr("spaced")) {
            assertEquals(c.toString(), c["out"]!!.jsonPrimitive.boolean, Mentions.matchesSpacedQuery(profile(c["p"]!!.jsonObject), c.s("q")))
        }
        for (c in arr("followers")) {
            assertEquals(c.toString(), c.s("out"), Mentions.formatFollowers((c["n"] as? JsonPrimitive)?.doubleOrNull))
        }
    }

    /** The note a member signs tags the people its text names, and only that note (the app has no bot route). */
    @Test fun aSignedNoteTagsWhoItMentions() {
        val map = Mentions.MentionMap()
        val pk = "a1".repeat(32)
        val label = map.label(Mentions.Profile(pk, "", "ann", "", null, "", null))
        val text = map.expand("thanks @$label")
        assertEquals("thanks nostr:${Mentions.npubEncode(pk)}", text)
        val note = Boostagram.note(100, 1, 1, text, "Song", "fg", "ig", mentionPubkeys = Mentions.mentionedPubkeys(text))
        assertTrue(note.content.contains("nostr:npub1"))
        assertEquals(listOf("p", pk), note.tags.last())
    }

    @Test fun theSearchSendsWhatTheSiteSends() {
        // Primal answers a spaced query with nothing, so the module asks for the letters without spaces; the app's
        // copy of that rule lives in PrimalSearch.searchUsers, held here by its constants.
        assertEquals(8, Mentions.SEARCH_LIMIT)
        assertEquals(24, Mentions.SPACED_FETCH_LIMIT)
        assertEquals(40, Mentions.MAX_QUERY_CHARS)
        assertEquals(69, BoostRules.utf8Bytes("nostr:" + Mentions.npubEncode("b2".repeat(32))))
        assertTrue((m["rank"] as JsonArray).isNotEmpty())
    }
}
