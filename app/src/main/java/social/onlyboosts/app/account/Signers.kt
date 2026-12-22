package social.onlyboosts.app.account

import android.content.Context
import social.onlyboosts.app.favorites.FavoritesWriter
import social.onlyboosts.app.nostr.AmberSigner
import social.onlyboosts.app.nostr.AmberWriterSigner
import social.onlyboosts.app.nostr.LocalKey
import social.onlyboosts.app.nostr.LocalKeySigner
import social.onlyboosts.app.nostr.LocalKeyStore

/**
 * The one place an account's signer is chosen: a signer app over NIP-55 (Amber), or the key the app holds after an
 * nsec login. Everything that signs, encrypts or decrypts for the listener asks here.
 */
object Signers {
    fun isLocalKey(acct: Account): Boolean = acct.signerPackage == LocalKey.SIGNER

    /** [prompts] false: work the listener did not just ask for, so a signer app is never put on screen. */
    fun of(context: Context, acct: Account, prompts: Boolean = true): FavoritesWriter.Signer {
        val app = context.applicationContext
        return if (isLocalKey(acct)) LocalKeySigner(acct.pubkey) { LocalKeyStore.load(app) }
        else AmberWriterSigner(app, acct.signerPackage, acct.pubkey, prompts)
    }

    /** NIP-44 decrypt of a message to self, with no prompt; null when it can't be opened that way. */
    suspend fun decryptToSelfInBackground(context: Context, acct: Account, ciphertext: String): String? =
        if (isLocalKey(acct)) of(context, acct, prompts = false).decrypt(ciphertext, prompt = false)
        else AmberSigner.decryptToSelfInBackground(context, acct.signerPackage, ciphertext, acct.pubkey)
}
