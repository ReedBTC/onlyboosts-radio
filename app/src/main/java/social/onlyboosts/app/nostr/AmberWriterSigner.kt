package social.onlyboosts.app.nostr

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import social.onlyboosts.app.favorites.FavoritesWriter

/**
 * The favorites writer's signer, over NIP-55: the signer's content provider first (no prompt, when the member
 * allowed it at login), then on screen through [SignerPrompts]. NIP-44 only, never NIP-04. The app never sees a
 * key, and nothing here is logged.
 */
class AmberWriterSigner(
    private val context: Context,
    private val signerPackage: String,
    private val pubkey: String,
    /** False for work the listener did not just ask for (the backup in the background): the signer is never put on screen. */
    private val prompts: Boolean = true,
) : FavoritesWriter.Signer {

    override val canDecrypt: Boolean = signerPackage != AmberSigner.VIEW_ONLY

    override suspend fun decrypt(ciphertext: String, prompt: Boolean): String? {
        query("NIP44_DECRYPT", arrayOf(ciphertext, pubkey, pubkey), "result")?.let { return it }
        if (!prompt || !prompts) return null
        return AmberSigner.parseResult(SignerPrompts.ask(AmberSigner.decryptIntent(signerPackage, ciphertext, pubkey)))
    }

    override suspend fun encrypt(plaintext: String): String? {
        query("NIP44_ENCRYPT", arrayOf(plaintext, pubkey, pubkey), "result")?.let { return it }
        if (!prompts) return null
        val intent = request(plaintext, "nip44_encrypt").apply { putExtra("pubkey", pubkey) }
        return AmberSigner.parseResult(SignerPrompts.ask(intent))
    }

    override suspend fun sign(template: FavoritesWriter.Template): NostrEvent? {
        val unsigned = unsignedJson(template)
        query("SIGN_EVENT", arrayOf(unsigned, "", pubkey), "event")?.let { return parseSigned(it, template) }
        if (!prompts) return null
        val answer = SignerPrompts.ask(request(unsigned, "sign_event")) ?: return null
        answer.getStringExtra("event")?.let { return parseSigned(it, template) }
        // Older signers answer with the signature alone.
        return answer.getStringExtra("result")?.let { sig -> withSig(template, sig) }
            ?: answer.getStringExtra("signature")?.let { sig -> withSig(template, sig) }
    }

    private fun unsignedJson(t: FavoritesWriter.Template): String = buildJsonObject {
        put("pubkey", pubkey)
        put("created_at", t.createdAt)
        put("kind", t.kind)
        put("tags", JsonArray(t.tags.map { tag -> JsonArray(tag.map(::JsonPrimitive)) }))
        put("content", t.content)
    }.toString()

    private fun parseSigned(json: String, t: FavoritesWriter.Template): NostrEvent? =
        try { NostrEvent.fromJson(Json.parseToJsonElement(json)) } catch (e: Exception) { null }
            ?: (if (json.length == 128) withSig(t, json) else null)

    private fun withSig(t: FavoritesWriter.Template, sig: String): NostrEvent {
        val draft = NostrEvent("", pubkey, t.createdAt, t.kind, t.tags, t.content, sig)
        return draft.copy(id = draft.computeId())
    }

    /**
     * An on-screen request. A NIP-55 signer URL-decodes the whole `nostrsigner:` URI and then splits it on `?`,
     * so the payload is percent-encoded and its `?` written as the JSON escape `?` (every JSON reader decodes
     * it; the writer checks the signed event against its template either way).
     */
    private fun request(payload: String, type: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse("nostrsigner:" + Uri.encode(payload.replace("?", "\\u003f")))).apply {
            setPackage(signerPackage)
            putExtra("type", type)
            putExtra("current_user", pubkey)
            putExtra("id", "$type-${System.nanoTime()}")
        }

    private suspend fun query(op: String, args: Array<String>, column: String): String? {
        if (!canDecrypt) return null
        return withContext(Dispatchers.IO) {
            try {
                context.contentResolver.query(Uri.parse("content://$signerPackage.$op"), args, null, null, null)?.use { c ->
                    if (c.getColumnIndex("rejected") >= 0) return@use null
                    if (!c.moveToFirst()) return@use null
                    val i = c.getColumnIndex(column)
                    if (i < 0) null else c.getString(i)
                }
            } catch (e: Exception) {
                null
            }
        }
    }
}
