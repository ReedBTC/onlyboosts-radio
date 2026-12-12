package social.onlyboosts.app.wallet

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps the member's NWC connection string, encrypted with an AES-256-GCM key that lives in the Android
 * Keystore and never leaves it. The ciphertext sits in noBackupFilesDir, which Android never backs up or
 * transfers (and the manifest disables backup besides). The plaintext is never written anywhere and never logged.
 *
 * Not keyed by Nostr identity: a wallet can be saved without signing in. Blocking file and Keystore work;
 * call off the main thread.
 *
 * File format: one version byte (1), one IV length byte, the IV, then the GCM ciphertext and tag.
 */
object WalletStore {
    private const val KEY_ALIAS = "ob_nwc_key"
    private const val FILE_NAME = "nwc.bin"
    private const val FORMAT: Byte = 1
    private val AAD = "onlyboosts-nwc-v1".toByteArray(Charsets.UTF_8)

    /** Saves a connection string. Throws IllegalArgumentException (without echoing it) if it does not parse. */
    fun save(context: Context, uri: String) {
        require(NwcUri.parse(uri) != null) { "not a wallet connection string" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        cipher.updateAAD(AAD)
        val ct = cipher.doFinal(uri.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        val out = byteArrayOf(FORMAT, iv.size.toByte()) + iv + ct
        val file = file(context)
        val tmp = File(file.parentFile, "$FILE_NAME.tmp")
        tmp.writeBytes(out)
        if (!tmp.renameTo(file)) {
            tmp.delete()
            error("could not save the wallet")
        }
    }

    /**
     * The saved connection string, or null when there is none or it can no longer be read (for instance the
     * Keystore key is gone after a device reset); an unreadable file is deleted, since nothing can open it.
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
            String(cipher.doFinal(data, 2 + ivLen, data.size - 2 - ivLen), Charsets.UTF_8)
        } catch (e: javax.crypto.AEADBadTagException) {
            file.delete()
            null
        } catch (e: Exception) {
            null
        }
    }

    /** Forgets the wallet: deletes the ciphertext and the Keystore key. */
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
