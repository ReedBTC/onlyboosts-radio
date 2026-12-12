package social.onlyboosts.app.wallet

import fr.acinq.secp256k1.Secp256k1
import social.onlyboosts.app.nostr.hexToBytes
import social.onlyboosts.app.nostr.isHex64
import java.net.URI
import java.net.URLDecoder

/**
 * A Nostr Wallet Connect connection string (NIP-47):
 * `nostr+walletconnect://<wallet pubkey>?relay=wss://...&relay=...&secret=<hex>&lud16=...`.
 *
 * The secret is a spending credential. [toString] never shows it, and nothing in this class puts it in an
 * exception message.
 */
class NwcUri private constructor(
    val walletPubkeyHex: String,
    val relays: List<String>,
    internal val secretHex: String,
    val lud16: String?,
) {
    /** The app's own key for this connection, derived from the secret. */
    val clientPubkeyHex: String by lazy { WalletKeys.xOnlyPubkeyHex(secretHex.hexToBytes()) }

    override fun toString(): String =
        "NwcUri(wallet=$walletPubkeyHex, relays=$relays, lud16=$lud16, secret=<redacted>)"

    override fun equals(other: Any?): Boolean =
        other is NwcUri && other.walletPubkeyHex == walletPubkeyHex && other.relays == relays &&
            other.secretHex == secretHex && other.lud16 == lud16

    override fun hashCode(): Int = walletPubkeyHex.hashCode() * 31 + relays.hashCode()

    companion object {
        private val SCHEMES = listOf("nostr+walletconnect:", "nostrwalletconnect:")

        /** Null for anything that is not a usable connection string. Never throws. */
        fun parse(s: String): NwcUri? = try {
            parseOrThrow(s.trim())
        } catch (e: Exception) {
            null
        }

        private fun parseOrThrow(s: String): NwcUri? {
            val scheme = SCHEMES.firstOrNull { s.startsWith(it, ignoreCase = true) } ?: return null
            var rest = s.substring(scheme.length).removePrefix("//")
            rest = rest.substringBefore('#')
            val authority = rest.substringBefore('?').trimEnd('/').lowercase()
            val query = if ('?' in rest) rest.substringAfter('?') else return null
            if (!isHex64(authority)) return null

            val relays = mutableListOf<String>()
            var secret: String? = null
            var lud16: String? = null
            for (pair in query.split('&')) {
                if (pair.isEmpty()) continue
                val key = URLDecoder.decode(pair.substringBefore('='), "UTF-8")
                val value = URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8").trim()
                when (key) {
                    "relay" -> relays += value
                    "secret" -> secret = value.lowercase()
                    "lud16" -> lud16 = value.ifEmpty { null }
                }
            }
            val sec = secret ?: return null
            if (!isHex64(sec) || !Secp256k1.secKeyVerify(sec.hexToBytes())) return null
            val wss = relays
                .mapNotNull { relayOrNull(it) }
                .distinct()
            if (wss.isEmpty()) return null
            return NwcUri(authority, wss, sec, lud16)
        }

        /** A wss:// URL with a host, kept as written (a path or query may be case sensitive). */
        private fun relayOrNull(url: String): String? = try {
            val u = URI(url)
            if (u.scheme.equals("wss", ignoreCase = true) && !u.host.isNullOrEmpty() && u.userInfo == null) url
            else null
        } catch (e: Exception) {
            null
        }
    }
}
