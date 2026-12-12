package social.onlyboosts.app.wallet

import fr.acinq.secp256k1.Secp256k1
import social.onlyboosts.app.nostr.NostrEvent
import social.onlyboosts.app.nostr.hexToBytes
import social.onlyboosts.app.nostr.toHex
import java.security.SecureRandom

/** Key helpers for the wallet connection. Nothing here logs or prints a key. */
internal object WalletKeys {
    val random = SecureRandom()

    fun randomBytes(n: Int): ByteArray = ByteArray(n).also { random.nextBytes(it) }

    /** The x-only (BIP-340) public key of a 32-byte secret, as hex. */
    fun xOnlyPubkeyHex(secret: ByteArray): String =
        Secp256k1.pubkeyCreate(secret).copyOfRange(1, 33).toHex()

    /**
     * The raw x coordinate of secret * their point, which is what NIP-04 and NIP-44 call the shared secret.
     * (Secp256k1.ecdh hashes its output, which neither NIP wants.) Throws on an invalid secret or a pubkey
     * that is not on the curve.
     */
    fun sharedX(ourSecretHex: String, theirPubkeyHex: String): ByteArray {
        val secret = ourSecretHex.lowercase().hexToBytes()
        require(secret.size == 32 && Secp256k1.secKeyVerify(secret)) { "invalid secret key" }
        val their = theirPubkeyHex.lowercase().hexToBytes()
        require(their.size == 32) { "invalid public key" }
        val point = Secp256k1.pubkeyParse(byteArrayOf(0x02) + their)
        val product = Secp256k1.pubKeyTweakMul(point, secret)
        return product.copyOfRange(1, 33)
    }

    /** Signs an event with [secretHex] (NIP-01 id, BIP-340 signature with fresh auxiliary randomness). */
    fun sign(secretHex: String, createdAt: Long, kind: Int, tags: List<List<String>>, content: String): NostrEvent {
        val secret = secretHex.hexToBytes()
        val pubkey = xOnlyPubkeyHex(secret)
        val unsigned = NostrEvent("", pubkey, createdAt, kind, tags, content, "")
        val id = unsigned.computeId()
        val sig = Secp256k1.signSchnorr(id.hexToBytes(), secret, randomBytes(32)).toHex()
        return unsigned.copy(id = id, sig = sig)
    }
}
