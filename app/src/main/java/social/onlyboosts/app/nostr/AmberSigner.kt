package social.onlyboosts.app.nostr

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * An external signer app speaking NIP-55 (Amber, and any app that implements it). The app never holds a key.
 *
 * Two ways to ask:
 * - **In the background**, through the signer's content provider, when the member has let this app do that
 *   operation without asking. A null answer means "not allowed in the background", never a failure.
 * - **On screen**, through an Intent the activity launches; the member approves in the signer.
 */
object AmberSigner {
    const val AMBER_PACKAGE = "com.greenart7c3.nostrsigner"
    /** The placeholder signer of a debug view-only login. Nothing is ever asked of it. */
    const val VIEW_ONLY = "debug.view-only"
    const val GET_AMBER_URL = "https://zapstore.dev/apps/com.greenart7c3.nostrsigner"

    /** What the app asks permission for at login, so later requests can run without a prompt. */
    private const val PERMISSIONS =
        """[{"type":"sign_event","kind":10333},{"type":"nip44_encrypt"},{"type":"nip44_decrypt"},""" +
            """{"type":"sign_event","kind":30078}]"""

    /** Installed signer apps, by package name. */
    fun installedSigners(context: Context): List<String> =
        context.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_VIEW, Uri.parse("nostrsigner:")),
            PackageManager.MATCH_DEFAULT_ONLY,
        ).map { it.activityInfo.packageName }.distinct()

    fun loginIntent(signerPackage: String?): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse("nostrsigner:")).apply {
            signerPackage?.let { setPackage(it) }
            putExtra("type", "get_public_key")
            putExtra("permissions", PERMISSIONS)
        }

    /** Reads the login answer: the pubkey (hex or npub, depending on the signer's version) and the signer's package. */
    fun parseLoginResult(data: Intent?): Pair<String, String?>? {
        val raw = data?.getStringExtra("result") ?: data?.getStringExtra("signature") ?: return null
        val hex = when {
            isHex64(raw.lowercase()) -> raw.lowercase()
            raw.startsWith("npub1") -> Bech32.hexFromNpub(raw)
            else -> null
        } ?: return null
        return hex to data?.getStringExtra("package")
    }

    fun decryptIntent(signerPackage: String, ciphertext: String, ownPubkey: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse("nostrsigner:$ciphertext")).apply {
            setPackage(signerPackage)
            putExtra("type", "nip44_decrypt")
            putExtra("pubkey", ownPubkey)
            putExtra("current_user", ownPubkey)
            putExtra("id", "decrypt-${ciphertext.hashCode()}")
        }

    fun parseResult(data: Intent?): String? = data?.getStringExtra("result") ?: data?.getStringExtra("signature")

    /**
     * NIP-44 decrypt of a message to self, in the background. Null when the signer won't answer without the
     * member (the caller then asks on screen) or doesn't answer within 60 seconds.
     */
    suspend fun decryptToSelfInBackground(
        context: Context,
        signerPackage: String,
        ciphertext: String,
        ownPubkey: String,
    ): String? = if (signerPackage == VIEW_ONLY) null else withContext(Dispatchers.IO) {
        withTimeoutOrNull(SIGNER_TIMEOUT_MS) {
            query(context, signerPackage, "NIP44_DECRYPT", arrayOf(ciphertext, ownPubkey, ownPubkey))
        }
    }

    private fun query(context: Context, signerPackage: String, op: String, args: Array<String>): String? = try {
        context.contentResolver.query(Uri.parse("content://$signerPackage.$op"), args, null, null, null)?.use { c ->
            if (c.getColumnIndex("rejected") >= 0) return null
            if (!c.moveToFirst()) return null
            val i = c.getColumnIndex("result")
            if (i < 0) null else c.getString(i)
        }
    } catch (e: Exception) {
        null
    }

    const val SIGNER_TIMEOUT_MS = 60_000L
}
