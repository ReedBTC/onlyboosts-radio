package social.onlyboosts.app.nostr

import fr.acinq.secp256k1.Secp256k1
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.security.MessageDigest

/** A signed Nostr event (NIP-01). */
data class NostrEvent(
    val id: String,
    val pubkey: String,
    val createdAt: Long,
    val kind: Int,
    val tags: List<List<String>>,
    val content: String,
    val sig: String,
) {
    /** The id NIP-01 defines: sha256 of the serialized [0, pubkey, created_at, kind, tags, content]. */
    fun computeId(): String = sha256Hex(serializeForId(pubkey, createdAt, kind, tags, content))

    /** Right id and a valid Schnorr signature by [pubkey]. Never throws. */
    fun verify(): Boolean = try {
        id == computeId() &&
            Secp256k1.verifySchnorr(sig.hexToBytes(), id.hexToBytes(), pubkey.hexToBytes())
    } catch (e: Throwable) {
        false
    }

    fun toJson(): String = buildString {
        append("{\"id\":"); appendQuoted(id)
        append(",\"pubkey\":"); appendQuoted(pubkey)
        append(",\"created_at\":").append(createdAt)
        append(",\"kind\":").append(kind)
        append(",\"tags\":"); appendTags(tags)
        append(",\"content\":"); appendQuoted(content)
        append(",\"sig\":"); appendQuoted(sig)
        append('}')
    }

    companion object {
        fun fromJson(el: JsonElement?): NostrEvent? = try {
            val o = el as JsonObject
            NostrEvent(
                id = (o["id"] as JsonPrimitive).content,
                pubkey = (o["pubkey"] as JsonPrimitive).content,
                createdAt = (o["created_at"] as JsonPrimitive).longOrNull ?: return null,
                kind = ((o["kind"] as JsonPrimitive).longOrNull ?: return null).toInt(),
                tags = (o["tags"] as JsonArray).map { t ->
                    (t as JsonArray).map { (it as JsonPrimitive).contentOrNull ?: return null }
                },
                content = (o["content"] as JsonPrimitive).takeIf { it.isString }?.content ?: return null,
                sig = (o["sig"] as JsonPrimitive).content,
            )
        } catch (e: Exception) {
            null
        }

        fun serializeForId(pubkey: String, createdAt: Long, kind: Int, tags: List<List<String>>, content: String) =
            buildString {
                append("[0,"); appendQuoted(pubkey)
                append(',').append(createdAt)
                append(',').append(kind)
                append(','); appendTags(tags)
                append(','); appendQuoted(content)
                append(']')
            }
    }
}

private fun StringBuilder.appendTags(tags: List<List<String>>) {
    append('[')
    tags.forEachIndexed { i, tag ->
        if (i > 0) append(',')
        append('[')
        tag.forEachIndexed { j, v -> if (j > 0) append(','); appendQuoted(v) }
        append(']')
    }
    append(']')
}

/** JSON string escaping exactly as NIP-01 specifies (the same as JavaScript's JSON.stringify). */
internal fun StringBuilder.appendQuoted(s: String) {
    append('"')
    for (c in s) {
        when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
        }
    }
    append('"')
}

fun sha256Hex(s: String): String =
    MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).toHex()

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

fun String.hexToBytes(): ByteArray {
    require(length % 2 == 0)
    return ByteArray(length / 2) { i -> substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}

fun isHex64(s: String) = s.length == 64 && s.all { it in '0'..'9' || it in 'a'..'f' }
