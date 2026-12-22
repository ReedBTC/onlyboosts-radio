package social.onlyboosts.app.nostr

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import social.onlyboosts.app.favorites.FavoritesWriter
import social.onlyboosts.app.wallet.WalletKeys

/** The nsec login's parsing and its signer. The keys here are NIP-19's own example and throwaway ones made per test. */
class LocalKeyTest {
    // NIP-19's example (github.com/nostr-protocol/nips/blob/master/19.md, Examples).
    private val specNsec = "nsec1vl029mgpspedva04g90vltkh6fvh240zqtv9k0t9af8935ke9laqsnlfe5"
    private val specHex = "67dea2ed018072d675f5415ecfaed7d2597555e202d85b3d65ea4e58d2d92ffa"
    private val specNpub = "npub10elfcs4fr0l0r8af98jlmgdh9c8tcxjvz9qkw038js35mp4dma8qzvjptg"

    @Test fun readsTheSpecsNsec() {
        val k = LocalKey.parse(specNsec) as LocalKey.Parsed.Key
        assertEquals(specHex, k.secretHex)
        assertEquals(WalletKeys.xOnlyPubkeyHex(specHex.hexToBytes()), k.pubkey)
    }

    @Test fun toleratesWhatAPasteBringsAlong() {
        for (s in listOf("  $specNsec\n", specNsec.uppercase(), "nostr:$specNsec")) {
            assertEquals(specHex, (LocalKey.parse(s) as LocalKey.Parsed.Key).secretHex)
        }
    }

    @Test fun namesTheWrongThingsPlainly() {
        assertEquals(LocalKey.Parsed.Npub, LocalKey.parse(specNpub))
        assertEquals(LocalKey.Parsed.Encrypted, LocalKey.parse("ncryptsec1qgg9947rlpvqu76pj5ecreduf9jxhselq2nae2kghhvd5g7dgjtcxfqtd67p9m0w57lspw8gsq6yphnm8623nsl8xn9j4jdzz84zm3frztj3z7s35vpzmqf6ksu8r89qk5z2zxfmu5gv8th8wclt0h4p"))
        assertEquals(LocalKey.Parsed.NotAKey, LocalKey.parse(specHex)) // hex is not accepted: only an nsec
        assertEquals(LocalKey.Parsed.NotAKey, LocalKey.parse(specNsec.dropLast(1) + "q")) // a bad checksum
        assertEquals(LocalKey.Parsed.NotAKey, LocalKey.parse(""))
        assertEquals(LocalKey.Parsed.NotAKey, LocalKey.parse("hello"))
    }

    private fun throwaway(): Pair<String, String> {
        val secret = WalletKeys.randomBytes(32)
        return secret.toHex() to WalletKeys.xOnlyPubkeyHex(secret)
    }

    @Test fun signsAValidEventAsTheAccount() = runBlocking {
        val (sec, pub) = throwaway()
        val signer = LocalKeySigner(pub) { sec }
        val t = FavoritesWriter.Template(30078, listOf(listOf("d", "x")), "hello", 1_700_000_000)
        val ev = signer.sign(t)!!
        assertEquals(pub, ev.pubkey)
        assertEquals(t.createdAt, ev.createdAt)
        assertEquals(t.kind, ev.kind)
        assertEquals(t.tags, ev.tags)
        assertEquals(t.content, ev.content)
        assertEquals(ev.computeId(), ev.id)
        assertTrue(ev.verify())
    }

    @Test fun encryptsToSelfAndBack() = runBlocking {
        val (sec, pub) = throwaway()
        val signer = LocalKeySigner(pub) { sec }
        val ct = signer.encrypt("a private list ✓")!!
        assertEquals("a private list ✓", signer.decrypt(ct, prompt = false))
    }

    @Test fun answersNullRatherThanThrowing() = runBlocking {
        val (sec, pub) = throwaway()
        val (otherSec, _) = throwaway()
        val t = FavoritesWriter.Template(1, emptyList(), "x", 1_700_000_000)
        // A key that isn't this account's never signs as it.
        assertNull(LocalKeySigner(pub) { otherSec }.sign(t))
        // No key at all (gone after a Keystore reset).
        assertNull(LocalKeySigner(pub) { null }.sign(t))
        assertNull(LocalKeySigner(pub) { null }.encrypt("x"))
        // Garbage, or another account's ciphertext, can't be opened: null, never "" or an exception.
        val signer = LocalKeySigner(pub) { sec }
        assertNull(signer.decrypt("not a payload", prompt = false))
        val otherPub = WalletKeys.xOnlyPubkeyHex(otherSec.hexToBytes())
        val notOurs = LocalKeySigner(otherPub) { otherSec }.encrypt("theirs")
        assertNotNull(notOurs)
        assertNull(signer.decrypt(notOurs!!, prompt = false))
    }
}
