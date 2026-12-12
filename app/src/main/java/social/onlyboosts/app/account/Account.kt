package social.onlyboosts.app.account

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import social.onlyboosts.app.nostr.Bech32
import social.onlyboosts.app.nostr.RelayReader

/** Who is logged in: a public key and the signer app that holds its private key. Nothing secret is stored. */
data class Account(val pubkey: String, val signerPackage: String) {
    val npub: String get() = Bech32.npubFromHex(pubkey)
}

data class Profile(val name: String?, val picture: String?)

object AccountStore {
    private val _account = MutableStateFlow<Account?>(null)
    val account: StateFlow<Account?> = _account
    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(context)
        val pk = p.getString("pubkey", null)
        val signer = p.getString("signer", null)
        _account.value = if (pk != null && signer != null) Account(pk, signer) else null
    }

    fun logIn(context: Context, account: Account) {
        prefs(context).edit { putString("pubkey", account.pubkey); putString("signer", account.signerPackage) }
        _account.value = account
    }

    fun logOut(context: Context) {
        prefs(context).edit { clear() }
        _account.value = null
    }

    private fun prefs(context: Context) = context.getSharedPreferences("account", Context.MODE_PRIVATE)

    /** The member's kind 0, for a name and a picture. Best effort. */
    suspend fun profile(pubkey: String): Profile? {
        val ev = RelayReader.readNewest(pubkey, 0, extraRelays = listOf("wss://purplepag.es")).event ?: return null
        return try {
            val o = Json.parseToJsonElement(ev.content) as JsonObject
            fun s(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
            Profile(name = s("display_name") ?: s("name"), picture = s("picture")?.takeIf { it.startsWith("https://") })
        } catch (e: Exception) {
            null
        }
    }
}
