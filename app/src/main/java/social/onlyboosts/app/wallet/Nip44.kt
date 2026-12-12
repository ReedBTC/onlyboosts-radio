package social.onlyboosts.app.wallet

import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * NIP-44 version 2: HKDF-SHA256 conversation key (salt "nip44-v2"), ChaCha20, HMAC-SHA256 over nonce and
 * ciphertext, the NIP's padding, all written as base64(0x02 || nonce || ciphertext || mac).
 */
object Nip44 {
    private const val VERSION: Byte = 2
    private val SALT = "nip44-v2".toByteArray(Charsets.UTF_8)
    const val MIN_PLAINTEXT = 1
    const val MAX_PLAINTEXT = 65535

    fun encrypt(ourSecretHex: String, theirPubkeyHex: String, plaintext: String): String =
        encrypt(conversationKey(ourSecretHex, theirPubkeyHex), plaintext, WalletKeys.randomBytes(32))

    /** Throws on any malformed payload, unknown version, bad MAC or bad padding. */
    fun decrypt(ourSecretHex: String, theirPubkeyHex: String, payload: String): String =
        decrypt(conversationKey(ourSecretHex, theirPubkeyHex), payload)

    /** HKDF-extract(salt = "nip44-v2", ikm = shared x). The same both ways round. */
    fun conversationKey(ourSecretHex: String, theirPubkeyHex: String): ByteArray =
        hmac(SALT, WalletKeys.sharedX(ourSecretHex, theirPubkeyHex))

    internal class MessageKeys(val chachaKey: ByteArray, val chachaNonce: ByteArray, val hmacKey: ByteArray)

    internal fun messageKeys(conversationKey: ByteArray, nonce: ByteArray): MessageKeys {
        require(conversationKey.size == 32) { "invalid conversation key" }
        require(nonce.size == 32) { "invalid nonce" }
        val okm = hkdfExpand(conversationKey, nonce, 76)
        return MessageKeys(okm.copyOfRange(0, 32), okm.copyOfRange(32, 44), okm.copyOfRange(44, 76))
    }

    internal fun calcPaddedLen(len: Int): Int {
        require(len >= 1) { "expected positive length" }
        if (len <= 32) return 32
        val nextPower = 1 shl (32 - Integer.numberOfLeadingZeros(len - 1))
        val chunk = if (nextPower <= 256) 32 else nextPower / 8
        return chunk * ((len - 1) / chunk + 1)
    }

    private fun pad(plaintext: String): ByteArray {
        val bytes = plaintext.toByteArray(Charsets.UTF_8)
        require(bytes.size in MIN_PLAINTEXT..MAX_PLAINTEXT) { "invalid plaintext length" }
        val out = ByteArray(2 + calcPaddedLen(bytes.size))
        out[0] = (bytes.size ushr 8).toByte()
        out[1] = bytes.size.toByte()
        bytes.copyInto(out, 2)
        return out
    }

    private fun unpad(padded: ByteArray): String {
        require(padded.size >= 2) { "invalid padding" }
        val len = ((padded[0].toInt() and 0xff) shl 8) or (padded[1].toInt() and 0xff)
        require(len in MIN_PLAINTEXT..MAX_PLAINTEXT && len <= padded.size - 2) { "invalid padding" }
        require(padded.size == 2 + calcPaddedLen(len)) { "invalid padding" }
        return String(padded, 2, len, Charsets.UTF_8)
    }

    internal fun encrypt(conversationKey: ByteArray, plaintext: String, nonce: ByteArray): String {
        val keys = messageKeys(conversationKey, nonce)
        val ciphertext = ChaCha20.xor(keys.chachaKey, keys.chachaNonce, pad(plaintext))
        val mac = hmac(keys.hmacKey, nonce + ciphertext)
        return Base64.getEncoder().encodeToString(byteArrayOf(VERSION) + nonce + ciphertext + mac)
    }

    internal fun decrypt(conversationKey: ByteArray, payload: String): String {
        require(payload.isNotEmpty() && payload[0] != '#') { "unknown encryption version" }
        require(payload.length in 132..87472) { "invalid payload size" }
        val data = Base64.getDecoder().decode(payload)
        require(data.size in 99..65603) { "invalid data size" }
        require(data[0] == VERSION) { "unknown encryption version" }
        val nonce = data.copyOfRange(1, 33)
        val ciphertext = data.copyOfRange(33, data.size - 32)
        val mac = data.copyOfRange(data.size - 32, data.size)
        val keys = messageKeys(conversationKey, nonce)
        require(MessageDigest.isEqual(hmac(keys.hmacKey, nonce + ciphertext), mac)) { "invalid MAC" }
        return unpad(ChaCha20.xor(keys.chachaKey, keys.chachaNonce, ciphertext))
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(data)
        }

    private fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = ByteArray(length)
        var previous = ByteArray(0)
        var written = 0
        var counter = 1
        while (written < length) {
            mac.update(previous)
            mac.update(info)
            mac.update(counter.toByte())
            previous = mac.doFinal()
            val n = minOf(previous.size, length - written)
            previous.copyInto(out, written, 0, n)
            written += n
            counter++
        }
        return out
    }
}
