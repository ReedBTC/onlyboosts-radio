package social.onlyboosts.app.boost

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import social.onlyboosts.app.account.Account
import social.onlyboosts.app.account.AccountStore
import social.onlyboosts.app.account.Signers
import social.onlyboosts.app.favorites.FavoritesWriter
import social.onlyboosts.app.nostr.AmberSigner
import social.onlyboosts.app.nostr.NostrEvent
import social.onlyboosts.app.nostr.RelayPublisher
import social.onlyboosts.app.nostr.RelayReader
import social.onlyboosts.app.nostr.SignerPrompts
import social.onlyboosts.app.wallet.WalletKeys
import java.io.File
import java.security.SecureRandom

/**
 * The app's one [QuietRecorder]: the records waiting on this phone (a file excluded from backup), the signer of the
 * account logged in, and the relays. [AutoBoostStore] hands it each auto boost that settled; the activity tells it
 * when the app is on screen ([onScreen]), the only time the signer may be asked.
 */
object QuietRecords {
    private const val TAG = "OBQuietRecord"
    private const val FILE = "quiet-records.json"
    /** Debug builds, pretend wallet: a queue of its own, so a pretend record can never meet a real signer. */
    private const val DEBUG_QUEUE = "debug-quiet-waiting.json"
    private const val DEBUG_FILE = "debug-quiet-records.jsonl"

    /**
     * The relays besides the listener's own write relays (which the spec asks for first: the ones their other apps
     * read). OnlyBoosts' relay takes kind 3369 since 2027-01-01 (OB-back; tested that day with a throwaway key:
     * written, read back, deleted). Damus and Primal hold the records other apps wrote (the spec, read 2026-12-30).
     * relay.fountain.fm answers "kinds not supported", so it is never sent one, even from the listener's own list.
     */
    val RELAYS = listOf(RelayReader.ONLYBOOSTS_RELAY, "wss://relay.primal.net", "wss://relay.damus.io", "wss://nos.lol")
    private val REFUSES = setOf("relay.fountain.fm")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var recorder: QuietRecorder? = null
    @Volatile private var debugRecorder: QuietRecorder? = null
    /** The activity is resumed: the one time a signer may be put on screen. */
    @Volatile var screenUp = false

    /** The listener's write relays, read once every few hours at most. */
    @Volatile private var ownRelays: Triple<String, Long, List<String>>? = null

    private fun recorder(context: Context, debug: Boolean = AutoBoostStore.debugFakes != null): QuietRecorder = synchronized(this) {
        (if (debug) debugRecorder else recorder) ?: run {
            val name = if (debug) DEBUG_QUEUE else FILE
            val f = File(context.applicationContext.noBackupFilesDir, name)
            QuietRecorder(object : QuietRecorder.Store {
                override fun read(): String? = if (f.isFile) f.readText() else null
                override fun write(text: String) {
                    val tmp = File(f.parentFile, "$name.tmp")
                    tmp.writeText(text)
                    if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
                }
            }).also { if (debug) debugRecorder = it else recorder = it }
        }
    }

    /** An account whose records can be signed: logged in, with a signer (not a look-only account). */
    fun canRecord(acct: Account?): Boolean = acct != null && acct.signerPackage != AmberSigner.VIEW_ONLY

    /** One auto boost that settled, under [acct]: kept, then signed and sent if that needs no question. */
    fun record(context: Context, acct: Account, t: FavoritesWriter.Template) {
        val app = context.applicationContext
        val debug = AutoBoostStore.debugFakes != null
        scope.launch {
            try {
                recorder(app, debug).add(acct.pubkey, t)
                flush(app, ask = false)
            } catch (e: Exception) {
                Log.w(TAG, "record not kept: ${e.javaClass.simpleName}")
            }
        }
    }

    /** The app came on screen: what waits is signed (asking once, if it must) and sent. */
    fun onScreen(context: Context) {
        val app = context.applicationContext
        scope.launch { flush(app, ask = true) }
    }

    /** Records turned off, or logged out: nothing waits any longer. */
    fun clear(context: Context) {
        val app = context.applicationContext
        scope.launch { recorder(app, debug = false).clear(); recorder(app, debug = true).clear() }
    }

    private suspend fun flush(app: Context, ask: Boolean) {
        try {
            AccountStore.load(app)
            val acct = AccountStore.account.value
            val on = AutoBoostStore.settings.value.records
            val r = recorder(app)
            if (!on) { if (r.waitingCount() > 0) r.clear(); return }
            val sink = when {
                AutoBoostStore.debugFakes != null -> DebugSink(app)
                canRecord(acct) -> AccountSink(app, acct!!)
                else -> null
            }
            r.flush(acct?.pubkey, sink) { ask && screenUp && SignerPrompts.canAsk() && AutoBoostStore.debugFakes == null }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "records not sent: ${e.javaClass.simpleName}")
        }
    }

    private suspend fun relaysFor(pubkey: String): List<String> {
        val now = System.currentTimeMillis()
        val own = ownRelays?.takeIf { it.first == pubkey && now - it.second < OWN_RELAYS_MS }?.third
            ?: (try { RelayReader.writeRelays(pubkey) } catch (e: Exception) { emptyList() }).also { ownRelays = Triple(pubkey, now, it) }
        return (own + RELAYS).distinctBy { RelayReader.normalize(it) ?: it }
            .filter { url -> REFUSES.none { url.contains(it) } }
    }

    private const val OWN_RELAYS_MS = 6 * 3600_000L

    /** The listener's own signer; what it returns must be the record asked for, from this account, validly signed. */
    private class AccountSink(private val app: Context, private val acct: Account) : QuietRecorder.Sink {
        override suspend fun sign(t: FavoritesWriter.Template, prompt: Boolean): NostrEvent? {
            val ev = Signers.of(app, acct, prompts = prompt).sign(t) ?: return null
            if (ev.pubkey != acct.pubkey || ev.kind != t.kind || ev.content != t.content || ev.tags != t.tags || ev.createdAt != t.createdAt) return null
            if (ev.id != ev.computeId() || !ev.verify()) return null
            return ev
        }

        override suspend fun publish(ev: NostrEvent): Boolean =
            // Every relay's OK counts here, OnlyBoosts' own included: a record is for whoever reads it later.
            RelayPublisher.publish(ev, relaysFor(acct.pubkey), unread = emptyList()).landed
    }

    /**
     * DEBUG BUILDS ONLY, with a pretend wallet (`debug_auto_fake_wallet`): signed by a throwaway key made for the
     * record and never kept, and "sent" to a file on the phone, so a record can be checked on the emulator without
     * anyone's key and without a relay.
     */
    private class DebugSink(private val app: Context) : QuietRecorder.Sink {
        override suspend fun sign(t: FavoritesWriter.Template, prompt: Boolean): NostrEvent? {
            val sk = ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
            return WalletKeys.sign(sk, t.createdAt, t.kind, t.tags, t.content)
        }

        override suspend fun publish(ev: NostrEvent): Boolean {
            File(app.filesDir, DEBUG_FILE).appendText(ev.toJson() + "\n")
            Log.i(TAG, "debug record: kind ${ev.kind}, ${ev.tags.joinToString(" ") { it.take(2).joinToString("=") }}")
            return true
        }
    }
}
