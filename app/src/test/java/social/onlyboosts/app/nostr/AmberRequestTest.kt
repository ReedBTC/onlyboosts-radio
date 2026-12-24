package social.onlyboosts.app.nostr

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * What an on-screen signing request carries (2026-12-24): Amber 7.2.0 reads it raw and refused the percent-encoded
 * form every heart sent ("Invalid request"). The rules of both kinds of signer are copied from Amber's own parser.
 */
class AmberRequestTest {
    private val event = buildJsonObject {
        put("pubkey", "ab".repeat(32))
        put("created_at", 1_798_000_000L)
        put("kind", 10333)
        put("tags", JsonArray(listOf(
            listOf("alt", "PC 2.0 Favorites"),
            listOf("i", "podcast:guid:x?y=1&z=%41"),
            listOf("i", "podcast:item:guid:a+b#c", "https://feed.example/rss?id=1#top"),
            listOf("k", "podcast:guid"),
        ).map { t -> JsonArray(t.map(::JsonPrimitive)) }))
        put("content", "AgB+/x=?%")
    }.toString()

    // Amber 7.2.0's native intent: the data after "nostrsigner:", untouched, read as JSON.
    private fun amber72(sent: String) = Json.parseToJsonElement(sent)

    // Amber 7.1.1 and earlier: URL-decoded only when it holds a %XX, a "+" turned into "%2b" first.
    private fun amber71(sent: String): String {
        val raw = sent.replace("+", "%2b")
        return if (Regex("%[0-9a-fA-F]{2}").containsMatchIn(sent)) java.net.URLDecoder.decode(raw, "utf-8") else raw
    }

    @Test fun `the event reaches Amber 7_2 as the same JSON`() {
        val sent = AmberWriterSigner.signerJson(event)
        assertEquals(Json.parseToJsonElement(event), amber72(sent))
    }

    @Test fun `and reaches an older Amber as the same JSON too`() {
        val sent = AmberWriterSigner.signerJson(event)
        assertEquals(Json.parseToJsonElement(event), Json.parseToJsonElement(amber71(sent)))
    }

    @Test fun `it holds none of the characters a signer or a URI acts on`() {
        val sent = AmberWriterSigner.signerJson(event)
        for (c in listOf('?', '%', '+', '#')) assertFalse("$c in $sent", c in sent)
    }

    @Test fun `the percent-encoded form the app sent before is not JSON to Amber 7_2`() {
        val before = java.net.URLEncoder.encode(event, "utf-8")
        // Not an event: at best one bare word (kotlinx is lenient there; Amber's reader is not).
        assertFalse(runCatching { amber72(before) }.getOrNull() is kotlinx.serialization.json.JsonObject)
    }
}
