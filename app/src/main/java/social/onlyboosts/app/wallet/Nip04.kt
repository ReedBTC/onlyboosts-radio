package social.onlyboosts.app.wallet

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * NIP-04 encryption: AES-256-CBC keyed by the raw ECDH x coordinate, written as `base64(ciphertext)?iv=base64(iv)`.
 * Deprecated by NIP-44, but still the default for a wallet whose info event names no encryption.
 */
object Nip04 {
    fun encrypt(ourSecretHex: String, theirPubkeyHex: String, plaintext: String): String =
        encrypt(ourSecretHex, theirPubkeyHex, plaintext, WalletKeys.randomBytes(16))

    internal fun encrypt(ourSecretHex: String, theirPubkeyHex: String, plaintext: String, iv: ByteArray): String {
        val key = WalletKeys.sharedX(ourSecretHex, theirPubkeyHex)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        val ct = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val b64 = Base64.getEncoder()
        return b64.encodeToString(ct) + "?iv=" + b64.encodeToString(iv)
    }

    /** Throws on a malformed payload or the wrong key. */
    fun decrypt(ourSecretHex: String, theirPubkeyHex: String, payload: String): String {
        val parts = payload.split("?iv=")
        require(parts.size == 2) { "not a NIP-04 payload" }
        val b64 = Base64.getDecoder()
        val ct = b64.decode(parts[0])
        val iv = b64.decode(parts[1])
        require(iv.size == 16) { "bad iv" }
        val key = WalletKeys.sharedX(ourSecretHex, theirPubkeyHex)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    fun looksLikeNip04(payload: String) = payload.contains("?iv=")
}
