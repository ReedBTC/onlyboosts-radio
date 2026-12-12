package social.onlyboosts.app.boost

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import social.onlyboosts.app.wallet.NwcClient
import social.onlyboosts.app.wallet.NwcWalletException

/**
 * The boost engine's wallet, over one NWC connection. It does the two translations the engine relies on:
 *
 * - ⚠️ ONLY THE WALLET'S OWN ERROR REPLY BECOMES [WalletRefused]. A reply timeout or a transport fault is
 *   passed through as itself, which the engine reads as "may be in flight". The refusal carries the
 *   wallet's own words only, without the code, because that is the string the site's clean-decline patterns read
 *   (@getalby/sdk's Nip47WalletError carries the code separately).
 * - Lookups are classified here and never throw: a wallet error is classified by its code, anything else
 *   (a timeout included) is "unknown", and NOT_FOUND is "unknown" too, never a failure.
 *
 * The capability memos die with the connection: a new wallet gets a new [NwcBoostWallet].
 */
class NwcBoostWallet(private val client: NwcClient) : BoostWallet {
    @Volatile private var keysendUnsupported = false
    @Volatile private var nwcCapable: Boolean? = null

    override suspend fun payInvoice(invoice: String): String? = try {
        client.payInvoice(invoice).preimage?.takeIf { it.isNotEmpty() }
    } catch (e: NwcWalletException) {
        throw WalletRefused(e.walletMessage)
    }

    override suspend fun payKeysend(amountMsat: Long, pubkey: String, preimageHex: String, tlv: List<Boostagram.Tlv>): String? = try {
        client.payKeysend(amountMsat, pubkey, preimageHex, tlv.map { NwcClient.Tlv(it.type, it.valueHex) }).preimage?.takeIf { it.isNotEmpty() }
    } catch (e: NwcWalletException) {
        throw WalletRefused(e.walletMessage)
    }

    override suspend fun lookup(paymentHash: String): String = try {
        val r = client.lookupInvoice(paymentHash)
        BoostRules.classifyLookup(
            (r["state"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
            (r["settled_at"] as? JsonPrimitive)?.doubleOrNull,
            (r["preimage"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
            true,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: NwcWalletException) {
        BoostRules.classifyLookupError(e.code, e.walletMessage)
    } catch (e: Exception) {
        "unknown"
    }

    /**
     * The website's `walletCanKeysend`: the wallet's own info event, read once per connection and bounded.
     * Every uncertainty answers false, because false is the direction that still pays (an lnaddress split
     * stays on its invoice).
     */
    override suspend fun canKeysend(): Boolean {
        if (keysendUnsupported) return false
        nwcCapable?.let { return it }
        val caps = try { client.serviceInfo(KeysendLookup.FETCH_TIMEOUT_MS)?.capabilities } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        return ("pay_keysend" in (caps ?: emptyList())).also { nwcCapable = it }
    }

    override fun noteKeysendUnsupported() { keysendUnsupported = true }
}
