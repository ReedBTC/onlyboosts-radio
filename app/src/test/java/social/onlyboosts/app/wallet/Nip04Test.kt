package social.onlyboosts.app.wallet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.fail
import org.junit.Test
import social.onlyboosts.app.nostr.hexToBytes

class Nip04Test {
    // From nostr-tools nip04.test.ts ("decrypt message from go-nostr"): ciphertexts made by go-nostr.
    private val sk1 = "91ba716fa9e7ea2fcbad360cf4f8e0d312f73984da63d90f524ad61a6a1e7dbe"
    private val sk2 = "96f6fa197aa07477ab88f6981118466ae3a982faab8ad5db9d5426870c73d220"
    private fun pub(sk: String) = WalletKeys.xOnlyPubkeyHex(sk.hexToBytes())

    @Test fun decryptsGoNostrVector() {
        assertEquals("nanana", Nip04.decrypt(sk2, pub(sk1), "zJxfaJ32rN5Dg1ODjOlEew==?iv=EV5bUjcc4OX2Km/zPp4ndQ=="))
    }

    @Test fun decryptsGoNostrBigVector() {
        val ct = javaClass.getResource("/nip04-big.txt")!!.readText().trim()
        assertEquals("z".repeat(800), Nip04.decrypt(sk2, pub(sk1), ct))
    }

    @Test fun reproducesTheVectorWithItsIv() {
        val iv = java.util.Base64.getDecoder().decode("EV5bUjcc4OX2Km/zPp4ndQ==")
        assertEquals("zJxfaJ32rN5Dg1ODjOlEew==?iv=EV5bUjcc4OX2Km/zPp4ndQ==", Nip04.encrypt(sk1, pub(sk2), "nanana", iv))
    }

    @Test fun roundTrips() {
        val msg = """{"result_type":"pay_invoice","result":{"preimage":"00"}} é 😀"""
        val a = Nip04.encrypt(sk1, pub(sk2), msg)
        assertNotEquals(a, Nip04.encrypt(sk1, pub(sk2), msg))
        assertEquals(msg, Nip04.decrypt(sk2, pub(sk1), a))
        assertEquals(msg, Nip04.decrypt(sk1, pub(sk2), a))
    }

    @Test fun wrongKeyFails() {
        val other = "0000000000000000000000000000000000000000000000000000000000000005"
        val a = Nip04.encrypt(sk1, pub(sk2), "a message long enough to span two blocks of aes")
        try {
            val out = Nip04.decrypt(other, pub(sk1), a)
            assertNotEquals("a message long enough to span two blocks of aes", out)
        } catch (e: Exception) {
            // expected most of the time (bad padding)
        }
        try {
            Nip04.decrypt(sk2, pub(sk1), "not a payload")
            fail()
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }
}
