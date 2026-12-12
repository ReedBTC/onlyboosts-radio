package social.onlyboosts.app.wallet

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.fail
import org.junit.Test
import social.onlyboosts.app.nostr.hexToBytes
import social.onlyboosts.app.nostr.sha256Hex
import social.onlyboosts.app.nostr.toHex

/** The official NIP-44 v2 vectors (paulmillr/nip44, nip44.vectors.json), all sections. */
class Nip44Test {
    private val v2 = Json.parseToJsonElement(javaClass.getResource("/nip44.vectors.json")!!.readText())
        .jsonObject["v2"]!!.jsonObject
    private val valid = v2["valid"]!!.jsonObject
    private val invalid = v2["invalid"]!!.jsonObject

    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
    private fun list(o: JsonObject, k: String) = o[k]!!.jsonArray.map { it.jsonObject }

    @Test fun conversationKeys() {
        val cases = list(valid, "get_conversation_key")
        assertEquals(35, cases.size)
        for (c in cases) {
            assertEquals(c.s("conversation_key"), Nip44.conversationKey(c.s("sec1"), c.s("pub2")).toHex())
        }
    }

    @Test fun messageKeys() {
        val o = valid["get_message_keys"]!!.jsonObject
        val ck = o.s("conversation_key").hexToBytes()
        for (k in list(o, "keys")) {
            val keys = Nip44.messageKeys(ck, k.s("nonce").hexToBytes())
            assertEquals(k.s("chacha_key"), keys.chachaKey.toHex())
            assertEquals(k.s("chacha_nonce"), keys.chachaNonce.toHex())
            assertEquals(k.s("hmac_key"), keys.hmacKey.toHex())
        }
    }

    @Test fun paddedLengths() {
        for (pair in valid["calc_padded_len"]!!.jsonArray) {
            val (len, padded) = (pair as JsonArray).map { it.jsonPrimitive.int }
            assertEquals("len $len", padded, Nip44.calcPaddedLen(len))
        }
    }

    @Test fun encryptDecrypt() {
        for (c in list(valid, "encrypt_decrypt")) {
            val ck = Nip44.conversationKey(c.s("sec1"), pubOf(c.s("sec2")))
            assertEquals(c.s("conversation_key"), ck.toHex())
            // Symmetric: the other side derives the same key.
            assertEquals(c.s("conversation_key"), Nip44.conversationKey(c.s("sec2"), pubOf(c.s("sec1"))).toHex())
            assertEquals(c.s("payload"), Nip44.encrypt(ck, c.s("plaintext"), c.s("nonce").hexToBytes()))
            assertEquals(c.s("plaintext"), Nip44.decrypt(ck, c.s("payload")))
            // And through the public API by keys.
            assertEquals(c.s("plaintext"), Nip44.decrypt(c.s("sec2"), pubOf(c.s("sec1")), c.s("payload")))
        }
    }

    @Test fun longMessages() {
        for (c in list(valid, "encrypt_decrypt_long_msg")) {
            val ck = c.s("conversation_key").hexToBytes()
            val plaintext = c.s("pattern").repeat(c["repeat"]!!.jsonPrimitive.int)
            assertEquals(c.s("plaintext_sha256"), sha256Hex(plaintext))
            val payload = Nip44.encrypt(ck, plaintext, c.s("nonce").hexToBytes())
            assertEquals(c.s("payload_sha256"), sha256Hex(payload))
            assertEquals(plaintext, Nip44.decrypt(ck, payload))
        }
    }

    @Test fun invalidMessageLengthsAreRefused() {
        val ck = ByteArray(32) { 1 }
        for (len in invalid["encrypt_msg_lengths"]!!.jsonArray.map { it.jsonPrimitive.int }) {
            try {
                Nip44.encrypt(ck, "a".repeat(len), ByteArray(32))
                fail("length $len accepted")
            } catch (e: IllegalArgumentException) {
                // expected
            }
        }
    }

    @Test fun invalidConversationKeysAreRefused() {
        for (c in list(invalid, "get_conversation_key")) {
            try {
                Nip44.conversationKey(c.s("sec1"), c.s("pub2"))
                fail(c.s("note"))
            } catch (e: Exception) {
                // expected
            }
        }
    }

    @Test fun invalidPayloadsAreRefused() {
        for (c in list(invalid, "decrypt")) {
            try {
                Nip44.decrypt(c.s("conversation_key").hexToBytes(), c.s("payload"))
                fail(c.s("note"))
            } catch (e: Exception) {
                // expected
            }
        }
    }

    @Test fun roundTripWithRandomNonces() {
        val a = "0000000000000000000000000000000000000000000000000000000000000003"
        val b = "0000000000000000000000000000000000000000000000000000000000000004"
        val msg = """{"method":"pay_invoice","params":{"invoice":"lnbc1..."}} é 😀"""
        val p1 = Nip44.encrypt(a, pubOf(b), msg)
        val p2 = Nip44.encrypt(a, pubOf(b), msg)
        assertNotEquals(p1, p2)
        assertEquals(msg, Nip44.decrypt(b, pubOf(a), p1))
        assertEquals(msg, Nip44.decrypt(b, pubOf(a), p2))
    }

    @Test fun chacha20MatchesRfc8439() {
        // RFC 8439 section 2.4.2 test vector (counter 1).
        val key = (0 until 32).map { it.toByte() }.toByteArray()
        val nonce = "000000000000004a00000000".hexToBytes()
        val text = "Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, " +
            "sunscreen would be it."
        val ct = ChaCha20.xor(key, nonce, text.toByteArray(), initialCounter = 1)
        assertEquals(
            "6e2e359a2568f98041ba0728dd0d6981e97e7aec1d4360c20a27afccfd9fae0bf91b65c5524733ab8f593dabcd62b3571639d6" +
                "24e65152ab8f530c359f0861d807ca0dbf500d6a6156a38e088a22b65e52bc514d16ccf806818ce91ab77937365af90bbf74a35b" +
                "e6b40b8eedf2785e42874d",
            ct.toHex(),
        )
    }

    private fun pubOf(secHex: String) = WalletKeys.xOnlyPubkeyHex(secHex.hexToBytes())
}
