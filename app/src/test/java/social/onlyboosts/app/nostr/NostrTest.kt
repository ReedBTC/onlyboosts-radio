package social.onlyboosts.app.nostr

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NostrTest {
    // A real kind-1 note from the OnlyBoosts bot (public), with emoji and line breaks in its content.
    private val real = NostrEvent.fromJson(
        Json.parseToJsonElement(javaClass.getResource("/bot-event.json")!!.readText()),
    )!!

    @Test fun aRealEventVerifies() {
        assertEquals(real.id, real.computeId())
        assertTrue(real.verify())
    }

    @Test fun aTamperedEventDoesNot() {
        assertFalse(real.copy(content = real.content + " ").verify())
        assertFalse(real.copy(createdAt = real.createdAt + 1).verify())
        assertFalse(real.copy(tags = real.tags + listOf(listOf("t", "x"))).verify())
        val otherSig = (if (real.sig[0] == '0') "1" else "0") + real.sig.drop(1)
        assertFalse(real.copy(sig = otherSig).verify())
    }

    @Test fun serializesTheWayJavaScriptDoes() {
        assertEquals(
            """[0,"ab",1,1,[["t","a\"b\\c"]],"x\ny\t\u0001é😀"]""",
            NostrEvent.serializeForId("ab", 1, 1, listOf(listOf("t", "a\"b\\c")), "x\ny\t\u0001é😀"),
        )
    }

    @Test fun npubRoundTrips() {
        // The bot's published npub (onlyboosts-web docs/architecture.md lists the hex).
        val hex = "3a87a19c801d57111b0905569225d2b20b39d154fc93bef5a8f2860c409b84d9"
        val npub = Bech32.npubFromHex(hex)
        assertTrue(npub.startsWith("npub1"))
        assertEquals(hex, Bech32.hexFromNpub(npub))
        assertNull(Bech32.hexFromNpub(npub.dropLast(1) + (if (npub.last() == 'q') 'p' else 'q')))
    }

    @Test fun trustNeedsTwoAnswers() {
        assertFalse(RelayReader.isTrustworthy(reached = 3, answered = 1, relayCount = 3))
        assertTrue(RelayReader.isTrustworthy(reached = 3, answered = 2, relayCount = 3))
        assertFalse(RelayReader.isTrustworthy(reached = 0, answered = 0, relayCount = 3))
        assertTrue(RelayReader.isTrustworthy(reached = 1, answered = 1, relayCount = 1))
    }

    @Test fun newestWinsAndTiesGoToTheLowestId() {
        val a = real.copy(id = "b".repeat(64), createdAt = 10)
        val b = real.copy(id = "a".repeat(64), createdAt = 10)
        val c = real.copy(id = "c".repeat(64), createdAt = 9)
        assertEquals(b, RelayReader.newest(listOf(a, b, c)))
        assertEquals(a, RelayReader.newest(listOf(a, c)))
    }

    @Test fun relayUrlsNormalizeLikeTheWebsite() {
        assertEquals("wss://relay.example", RelayReader.normalize("wss://Relay.Example/"))
        assertNull(RelayReader.normalize("https://relay.example"))
        assertEquals(listOf("wss://nos.lol", "wss://a.b"), RelayReader.relaySet(listOf("wss://nos.lol/", "wss://A.b", "wss://nos.lol")))
    }
}
