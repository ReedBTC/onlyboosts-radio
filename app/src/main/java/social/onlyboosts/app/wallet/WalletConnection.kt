package social.onlyboosts.app.wallet

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import social.onlyboosts.app.boost.BoostRules
import social.onlyboosts.app.boost.NwcBoostWallet

/**
 * The app's one connected wallet. Reed's rule (2026-12-13): it is remembered like a music player's settings,
 * not a browser's. A wallet connected without a Nostr login stays; logging in keeps it; only logging out of
 * Nostr disconnects it. The connection string lives only in [WalletStore] (Keystore-encrypted, no backup) and
 * in memory; it is never logged and never shown back.
 */
object WalletConnection {
    data class Status(
        val connected: Boolean = false,
        val alias: String? = null,
        /** The site's tri-state, from get_info's method list: "yes", "no" or "unknown". */
        val keysend: String = "unknown",
        /** A real lightning address the connection names, for display only. */
        val lud16: String? = null,
    )

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status

    @Volatile private var client: NwcClient? = null
    @Volatile var wallet: NwcBoostWallet? = null; private set
    @Volatile private var loaded = false

    /** Restores the saved connection, without asking the wallet anything. */
    suspend fun load(context: Context) {
        if (loaded) return
        loaded = true
        val raw = withContext(Dispatchers.IO) { WalletStore.load(context.applicationContext) } ?: return
        val uri = NwcUri.parse(raw) ?: return
        install(NwcClient(uri), Status(connected = true, lud16 = uri.lud16))
    }

    /**
     * Connect a pasted or scanned string. As the site's `probe`: the wallet must answer get_balance (12 s), and
     * get_info is best effort. Returns null on success, or what to tell the person. The string is never echoed.
     */
    suspend fun connect(context: Context, raw: String): String? {
        val s = BoostRules.jsTrim(raw)
        if (!s.startsWith("nostr+walletconnect://") && !s.startsWith("nostrwalletconnect://")) {
            return "That doesn’t look like a wallet connection string. It should start with nostr+walletconnect://"
        }
        val uri = NwcUri.parse(s) ?: return "That connection string is incomplete. Copy it again from your wallet."
        val c = NwcClient(uri)
        try {
            c.getBalance()
        } catch (e: CancellationException) {
            c.close(); throw e
        } catch (e: NwcWalletException) {
            c.close()
            return "Your wallet refused the connection (${e.code}). Check that this connection may read the balance and send payments."
        } catch (e: Exception) {
            c.close()
            return "Your wallet didn’t answer. Is it online?"
        }
        var alias: String? = null
        var keysend = "unknown"
        try {
            val info = kotlinx.coroutines.withTimeoutOrNull(6_000) { c.getInfo() }
            alias = info?.alias?.takeIf { it.isNotBlank() }
            keysend = BoostRules.keysendSupportOf(info?.methods)
        } catch (e: CancellationException) {
            c.close(); throw e
        } catch (e: Exception) { /* best effort, as on the site */ }
        withContext(Dispatchers.IO) { WalletStore.save(context.applicationContext, s) }
        install(c, Status(connected = true, alias = alias, keysend = keysend, lud16 = uri.lud16))
        return null
    }

    fun disconnect(context: Context) {
        WalletStore.clear(context.applicationContext)
        client?.close()
        client = null
        wallet = null
        _status.value = Status()
    }

    private fun install(c: NwcClient, s: Status) {
        client?.close()
        client = c
        // A new wallet gets new capability memos (the keysend answer belongs to the wallet, not the app).
        wallet = NwcBoostWallet(c)
        _status.value = s
    }
}
