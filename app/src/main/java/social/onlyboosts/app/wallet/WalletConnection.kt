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

    /**
     * The wallet's balance as it last said, for the Account tab. [at] is when it answered; 0 means "ask again". A
     * wallet that doesn't answer sets [failed] and leaves the connection as it is.
     */
    data class Balance(val sats: Long? = null, val loading: Boolean = false, val failed: Boolean = false, val at: Long = 0)

    private val _balance = MutableStateFlow(Balance())
    val balance: StateFlow<Balance> = _balance
    @Volatile private var infoAsked = false

    @Volatile private var client: NwcClient? = null
    @Volatile var wallet: NwcBoostWallet? = null; private set
    @Volatile private var loaded = false

    /** Restores the saved connection, without asking the wallet anything. */
    suspend fun load(context: Context) {
        if (loaded) return
        loaded = true
        val raw = withContext(Dispatchers.IO) { WalletStore.load(context.applicationContext) } ?: return
        val uri = NwcUri.parse(raw) ?: return
        // The wallet's name is not a secret: it is kept beside the connection so the Account tab can show it at once.
        install(NwcClient(uri), Status(connected = true, alias = meta(context).getString(KEY_ALIAS, null), lud16 = uri.lud16))
    }

    /**
     * Asks the wallet for its balance, and once per run for its name when none is known. Only the Account tab asks,
     * when it opens or after a boost, at most every [MIN_GAP_MS]; never on a timer.
     */
    suspend fun refresh(context: Context) {
        val c = client ?: return
        val b = _balance.value
        if (b.loading || (b.sats != null && System.currentTimeMillis() - b.at < MIN_GAP_MS)) return
        _balance.value = b.copy(loading = true)
        val msats = try {
            c.getBalance()
        } catch (e: CancellationException) {
            if (client === c) _balance.value = b.copy(loading = false)
            throw e
        } catch (e: Exception) {
            null
        }
        if (client !== c) return // disconnected or replaced while it asked
        _balance.value = if (msats != null) Balance(sats = msats / 1000, at = System.currentTimeMillis()) else Balance(failed = true)
        if (_status.value.alias == null && !infoAsked) {
            infoAsked = true
            val alias = try {
                kotlinx.coroutines.withTimeoutOrNull(6_000) { c.getInfo() }?.alias?.takeIf { it.isNotBlank() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (alias != null && client === c) {
                meta(context).edit().putString(KEY_ALIAS, alias).apply()
                _status.value = _status.value.copy(alias = alias)
            }
        }
    }

    /** A boost just ended: the balance shown is out of date. */
    fun balanceStale() {
        _balance.value = _balance.value.copy(at = 0)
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
        val probeMsats = try {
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
        meta(context).edit().apply { if (alias != null) putString(KEY_ALIAS, alias) else remove(KEY_ALIAS) }.apply()
        install(c, Status(connected = true, alias = alias, keysend = keysend, lud16 = uri.lud16))
        // The probe's answer is the balance: the Account tab shows it without asking again.
        _balance.value = Balance(sats = probeMsats / 1000, at = System.currentTimeMillis())
        infoAsked = true
        return null
    }

    fun disconnect(context: Context) {
        WalletStore.clear(context.applicationContext)
        meta(context).edit().remove(KEY_ALIAS).apply()
        client?.close()
        client = null
        wallet = null
        _balance.value = Balance()
        _status.value = Status()
    }

    private fun install(c: NwcClient, s: Status) {
        client?.close()
        client = c
        // A new wallet gets new capability memos (the keysend answer belongs to the wallet, not the app).
        wallet = NwcBoostWallet(c)
        _balance.value = Balance()
        infoAsked = false
        _status.value = s
    }

    /**
     * DEBUG BUILDS ONLY, from an adb extra: shows a made-up connected wallet so the Account tab can be checked on the
     * emulator. There is no client behind it, so nothing is ever asked of a wallet and nothing can pay.
     */
    fun debugPreview() {
        if (client != null) return
        _status.value = Status(connected = true, alias = "Test Wallet", lud16 = "radio@example.com")
        _balance.value = Balance(sats = 21_000, at = System.currentTimeMillis())
    }

    private fun meta(context: Context) = context.applicationContext.getSharedPreferences("wallet_meta", Context.MODE_PRIVATE)
    private const val KEY_ALIAS = "alias"
    private const val MIN_GAP_MS = 30_000L
}
