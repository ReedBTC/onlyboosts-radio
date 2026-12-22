package social.onlyboosts.app.nostr

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import social.onlyboosts.app.favorites.FavoritesWriter
import social.onlyboosts.app.wallet.Nip44
import social.onlyboosts.app.wallet.WalletKeys

/**
 * The signer for a login with a pasted key ([LocalKey]): signs and encrypts on the phone, with no prompt. NIP-44 to
 * self only, never NIP-04. [secret] reads the key from [LocalKeyStore] each time and is never kept here; a key that
 * is missing or belongs to another account answers null, as a signer that declined would, and nothing is logged.
 */
class LocalKeySigner(
    private val pubkey: String,
    private val secret: () -> String?,
) : FavoritesWriter.Signer {

    override val canDecrypt: Boolean = true

    override suspend fun decrypt(ciphertext: String, prompt: Boolean): String? = withKey { s ->
        Nip44.decrypt(s, pubkey, ciphertext)
    }

    override suspend fun encrypt(plaintext: String): String? = withKey { s ->
        Nip44.encrypt(s, pubkey, plaintext)
    }

    override suspend fun sign(template: FavoritesWriter.Template): NostrEvent? = withKey { s ->
        WalletKeys.sign(s, template.createdAt, template.kind, template.tags, template.content).takeIf { it.pubkey == pubkey }
    }

    /** Runs [block] with this account's own key; null when there is no such key or [block] fails. */
    private suspend fun <T> withKey(block: (String) -> T?): T? = withContext(Dispatchers.IO) {
        try {
            val s = secret() ?: return@withContext null
            if (WalletKeys.xOnlyPubkeyHex(s.hexToBytes()) != pubkey) return@withContext null
            block(s)
        } catch (e: Exception) {
            null
        }
    }
}
