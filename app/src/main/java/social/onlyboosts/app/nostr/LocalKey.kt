package social.onlyboosts.app.nostr

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import fr.acinq.secp256k1.Secp256k1
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * A login with a pasted nsec (Reed, 2026-12-22): the app holds the private key itself, for listeners without a
 * signer app. Amber stays the recommended way. The key is never logged, never put in an exception message and never
 * kept in saved screen state.
 */
object LocalKey {
    /** The account's `signerPackage` for a key the app holds. No installed app has this name. */
    const val SIGNER = "onlyboosts.local-key"

    sealed interface Parsed {
        data class Key(val secretHex: String, val pubkey: String) : Parsed {
            /** Never the secret, wherever this is printed. */
            override fun toString(): String = "Key(pubkey=$pubkey)"
        }
        /** A public key (npub) where the private one was wanted. */
        data object Npub : Parsed
        /** A password-protected key (NIP-49), not accepted yet. */
        data object Encrypted : Parsed
        data object NotAKey : Parsed
    }

    /** Reads what the listener pasted: an nsec, with or without a `nostr:` prefix and surrounding space. */
    fun parse(input: String): Parsed {
        val s = input.trim().lowercase().removePrefix("nostr:")
        if (s.startsWith("npub1")) return Parsed.Npub
        if (s.startsWith("ncryptsec1")) return Parsed.Encrypted
        if (!s.startsWith("nsec1")) return Parsed.NotAKey
        val secret = Bech32.secretFromNsec(s) ?: return Parsed.NotAKey
        return try {
            if (!Secp256k1.secKeyVerify(secret)) Parsed.NotAKey
            else Parsed.Key(secret.toHex(), Secp256k1.pubkeyCreate(secret).copyOfRange(1, 33).toHex())
        } catch (e: Exception) {
            Parsed.NotAKey
        } finally {
            secret.fill(0)
        }
    }
}

/**
 * Keeps a pasted private key, encrypted with an AES-256-GCM key that lives in the Android Keystore and never leaves
 * it, in noBackupFilesDir, which Android never backs up or transfers (and the manifest disables backup besides).
 * The same scheme as the wallet's [social.onlyboosts.app.wallet.WalletStore], under its own Keystore key and file.
 * Blocking file and Keystore work; call off the main thread, except [exists].
 *
 * File format: one version byte (1), one IV length byte, the IV, then the GCM ciphertext and tag of the hex secret.
 */
object LocalKeyStore {
    private const val KEY_ALIAS = "ob_nsec_key"
    private const val FILE_NAME = "nsec.bin"
    private const val FORMAT: Byte = 1
    private val AAD = "onlyboosts-nsec-v1".toByteArray(Charsets.UTF_8)

    fun save(context: Context, secretHex: String) {
        require(isHex64(secretHex)) { "not a private key" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        cipher.updateAAD(AAD)
        val ct = cipher.doFinal(secretHex.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        val out = byteArrayOf(FORMAT, iv.size.toByte()) + iv + ct
        val file = file(context)
        val tmp = File(file.parentFile, "$FILE_NAME.tmp")
        tmp.writeBytes(out)
        if (!tmp.renameTo(file)) {
            tmp.delete()
            error("could not save the key")
        }
    }

    /** Whether a key file is there (not whether it still opens). Cheap; safe on the main thread. */
    fun exists(context: Context): Boolean = file(context).isFile

    /**
     * The saved key as hex, or null when there is none or it can no longer be read (the Keystore key is gone after a
     * device reset); an unreadable file is deleted, since nothing can open it.
     */
    fun load(context: Context): String? {
        val file = file(context)
        if (!file.isFile) return null
        val key = key(create = false)
        if (key == null) {
            file.delete()
            return null
        }
        return try {
            val data = file.readBytes()
            require(data.size > 2 && data[0] == FORMAT)
            val ivLen = data[1].toInt() and 0xff
            require(data.size > 2 + ivLen)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 2, ivLen))
            cipher.updateAAD(AAD)
            String(cipher.doFinal(data, 2 + ivLen, data.size - 2 - ivLen), Charsets.UTF_8).takeIf(::isHex64)
        } catch (e: javax.crypto.AEADBadTagException) {
            file.delete()
            null
        } catch (e: Exception) {
            null
        }
    }

    /** Forgets the key: deletes the ciphertext and the Keystore key. */
    fun clear(context: Context) {
        file(context).delete()
        File(context.noBackupFilesDir, "$FILE_NAME.tmp").delete()
        try {
            keyStore().deleteEntry(KEY_ALIAS)
        } catch (e: Exception) {
            // Nothing to delete.
        }
    }

    private fun file(context: Context) = File(context.noBackupFilesDir, FILE_NAME)

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(create: Boolean): SecretKey? {
        (keyStore().getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return gen.generateKey()
    }
}
