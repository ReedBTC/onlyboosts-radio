package social.onlyboosts.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import social.onlyboosts.app.account.Account
import social.onlyboosts.app.account.AccountStore
import social.onlyboosts.app.boost.BoostAmounts
import social.onlyboosts.app.boost.BoostEngine
import social.onlyboosts.app.boost.BoostJournal
import social.onlyboosts.app.boost.BoostMeta
import social.onlyboosts.app.boost.BoostRules
import social.onlyboosts.app.boost.BoostSession
import social.onlyboosts.app.boost.Boostagram
import social.onlyboosts.app.boost.Lnurl
import social.onlyboosts.app.boost.NoteRoute
import social.onlyboosts.app.boost.NoteSink
import social.onlyboosts.app.boost.OkHttpGet
import social.onlyboosts.app.boost.ValueApi
import social.onlyboosts.app.favorites.FavoritesWriter
import social.onlyboosts.app.nostr.AmberSigner
import social.onlyboosts.app.account.Signers
import social.onlyboosts.app.nostr.NostrEvent
import social.onlyboosts.app.nostr.RelayPublisher
import social.onlyboosts.app.nostr.RelayReader
import social.onlyboosts.app.wallet.WalletConnection
import java.io.File

/** The song a boost window is for. */
data class BoostTarget(
    val albumGuid: String, val itemGuid: String, val title: String, val artist: String, val album: String, val artUrl: String?,
    val feedUrl: String? = null,
    /** The playlist the song was playing from when the boost window opened; the note names it (tags only). */
    val playlistGuid: String? = null,
)

/**
 * The boost window's song, from what is playing (or a song found elsewhere, which carries no playlist). Null when the
 * id is not a song's. The playlist rides along only for a song playing from a playlist: a favorited album played the
 * same way from a Home pin is not one, and its guid would only repeat the song's own feed.
 */
internal fun boostTargetOf(np: NowPlaying): BoostTarget? {
    val parts = np.id.split('\n')
    if (parts.size != 2) return null
    val playlist = np.playlistGuid?.takeIf { np.playlistKind == social.onlyboosts.app.data.Pins.PLAYLIST && it.isNotBlank() }
    return BoostTarget(parts[0], parts[1], np.title, np.artist, np.album, np.artUrl, np.feedUrl, playlist)
}

sealed interface SplitsState {
    data object Loading : SplitsState
    data class Ready(val splits: ValueApi.Splits) : SplitsState
    /** The song has no value block: nothing to pay. */
    data class None(val reason: String?) : SplitsState
    data class Failed(val message: String) : SplitsState
}

/** What the form held when Boost was pressed. */
data class BoostForm(
    val sats: Long, val message: String, val anonymous: Boolean, val fromName: String, val privateBoost: Boolean,
)

/**
 * The boost window: the song, its splits (read once, when the window opens), the form, and the one
 * [BoostSession] a press creates. The session lives in [Boosts], outside this view model, so leaving the
 * screen never stops a payment.
 */
class BoostViewModel(private val app: Application) : AndroidViewModel(app) {
    val target = MutableStateFlow<BoostTarget?>(null)
    val splits = MutableStateFlow<SplitsState>(SplitsState.Loading)
    val session: StateFlow<BoostSession?> = Boosts.active
    val wallet = WalletConnection.status
    /** The wallet sheet is open. */
    val walletSheet = MutableStateFlow(false)
    /** Boost was pressed with no wallet: the boost sends itself once one connects. */
    val awaitingWallet = MutableStateFlow(false)
    val formError = MutableStateFlow("")
    val amounts = MutableStateFlow(BoostAmounts.DEFAULTS)
    private var pendingForm: BoostForm? = null
    /** Debug builds only, from an adb extra: a pretend wallet, Lightning server and signer (see [DebugBoostFakes]). */
    var debugFakes: DebugBoostFakes? = null
    private var lnurlCache: Map<String, Lnurl.Meta?> = emptyMap()

    init {
        Boosts.journalFile = File(app.noBackupFilesDir, BoostJournal.FILE_NAME)
        viewModelScope.launch {
            WalletConnection.load(app)
            recoverLastBoost()
        }
        viewModelScope.launch {
            // Resume a boost that was waiting for a wallet, as the site's modal does when its wallet lands.
            WalletConnection.status.collect { s ->
                if (s.connected && awaitingWallet.value) {
                    awaitingWallet.value = false
                    pendingForm?.let { start(it) }
                    pendingForm = null
                }
            }
        }
    }

    private val account: Account? get() = AccountStore.account.value

    /**
     * After the app was killed mid-boost: the journal's splits come back on screen, the ones that were going out
     * as unconfirmed, and the wallet is asked about each. Looks only; nothing is paid.
     */
    private fun recoverLastBoost() {
        if (Boosts.active.value != null) return
        val rec = BoostJournal(Boosts.journalFile ?: return).recover() ?: return
        val recipients = rec.legs.sortedBy { it.index }.mapIndexed { n, e ->
            if (e.index != n) return
            social.onlyboosts.app.boost.Recipient(e.name, e.type, e.address, 1.0, null, null)
        }
        val wallet = WalletConnection.wallet ?: LookOnlyWallet
        val session = BoostSession(
            engine = BoostEngine(wallet), notes = NoNotes, recipients = recipients, totalWeight = recipients.size.toDouble(),
            meta = BoostMeta(rec.showTitle, rec.songTitle, "", "", ""), noteRoute = NoteRoute.NONE, message = "", gif = null,
            senderName = "", senderPubkey = "",
        )
        val t = BoostTarget("", "", rec.songTitle, "", rec.showTitle, null)
        Boosts.begin(session, t)
        session.restore(rec)
        target.value = t
    }

    /** The status line tapped: the boost in progress, or ended and not yet closed, shows again. */
    fun showActive() { if (Boosts.active.value != null) target.value = Boosts.target }

    fun open(np: NowPlaying) {
        // A boost not yet closed with Done or ✕ is shown again, whichever song is playing now: its results must
        // never be thrown away unseen.
        if (Boosts.active.value != null) { target.value = Boosts.target; return }
        val t = boostTargetOf(np) ?: return
        target.value = t
        formError.value = ""
        awaitingWallet.value = false
        pendingForm = null
        amounts.value = BoostAmounts.load(app, account?.pubkey)
        loadSplits(t)
    }

    private fun loadSplits(t: BoostTarget) {
        splits.value = SplitsState.Loading
        lnurlCache = emptyMap()
        viewModelScope.launch {
            val got = try { ValueApi.fetch(OkHttpGet, t.albumGuid, t.itemGuid, t.feedUrl) } catch (e: Exception) {
                splits.value = SplitsState.Failed(e.message ?: "Couldn’t load who this boost pays.")
                return@launch
            }
            if (target.value != t) return@launch
            splits.value = if (got.splits == null) SplitsState.None(got.reason) else SplitsState.Ready(got.splits)
            // The site prefetches every Lightning address's metadata while the form is open; a miss is fetched again at pay time.
            val ready = got.splits
            if (ready != null) lnurlCache = withContext(Dispatchers.IO) {
                ready.recipients.filter { it.type == "lnaddress" }.map { it.address }.distinct().map { a ->
                    async { a to try { Lnurl().fetchMeta(a) } catch (e: Exception) { null } }
                }.awaitAll().toMap()
            }
        }
    }

    fun retrySplits() { target.value?.let { loadSplits(it) } }

    fun close() {
        val s = Boosts.active.value
        if (s != null && !s.paying()) Boosts.dismiss()
        target.value = null
        awaitingWallet.value = false
        pendingForm = null
    }

    /** The Boost button: validate, then pay, or ask for a wallet first and send itself once one connects. */
    fun press(form: BoostForm) {
        formError.value = ""
        // Every split gets at least one sat (the site's one-sat-min), so a song with more splits than the site's 21
        // needs that many sats.
        val minSats = (splits.value as? SplitsState.Ready)?.let { r -> BoostRules.minBoostSats(r.splits.recipients.map { it.splitWeight }) } ?: BoostRules.MIN_SATS
        if (form.sats < minSats) { formError.value = BoostRules.minBoostMessage(minSats); return }
        if (form.sats > BoostRules.MAX_SATS) { formError.value = "Max ${BoostRules.fmt(BoostRules.MAX_SATS)} sats per boost."; return }
        if (BoostRules.utf8Bytes(form.message) > BoostRules.MAX_MESSAGE_BYTES) {
            formError.value = "Your message is over the ${BoostRules.MAX_MESSAGE_BYTES} a boost can carry. Shorten it to send it."; return
        }
        if (debugFakes == null && (!WalletConnection.status.value.connected || WalletConnection.wallet == null)) {
            pendingForm = form
            awaitingWallet.value = true
            walletSheet.value = true
            return
        }
        start(form)
    }

    private fun start(form: BoostForm) {
        val t = target.value ?: return
        val ready = splits.value as? SplitsState.Ready ?: return
        val fakes = debugFakes
        val w = fakes?.wallet ?: WalletConnection.wallet ?: return
        if (Boosts.active.value != null) return
        val acct = account
        val signedIn = acct != null
        val usingProfile = signedIn && !form.anonymous
        val canSign = acct != null && acct.signerPackage != AmberSigner.VIEW_ONLY
        val route = if (usingProfile && (canSign || fakes != null) && !form.privateBoost) NoteRoute.DONOR else NoteRoute.NONE
        val senderName = if (usingProfile) (Boosts.profileName ?: "") else BoostRules.sanitizeSenderName(form.fromName).ifEmpty { Boostagram.DEFAULT_SENDER_NAME }
        val meta = BoostMeta(showTitle = t.album, episodeTitle = t.title, podcastGuid = t.albumGuid, itemGuid = t.itemGuid, feedUrl = t.feedUrl ?: "", artist = t.artist, playlistGuid = t.playlistGuid.orEmpty())
        val journal = BoostJournal(Boosts.journalFile ?: File(app.noBackupFilesDir, BoostJournal.FILE_NAME))
        val session = BoostSession(
            engine = if (fakes != null) BoostEngine(w, Lnurl(fakes.http), social.onlyboosts.app.boost.KeysendLookup(fakes.http)) else BoostEngine(w),
            notes = fakes?.notes ?: if (acct != null) AmberNoteSink(app, acct) else NoNotes,
            recipients = ready.splits.recipients, totalWeight = ready.splits.totalWeight, meta = meta,
            noteRoute = route, message = BoostRules.jsTrim(form.message), gif = null,
            senderName = senderName, senderPubkey = if (usingProfile) acct!!.pubkey else "",
            lnurlCache = if (fakes != null) emptyMap() else lnurlCache,
            journal = { b, legs -> journal.write(b, meta, legs) },
        )
        Boosts.begin(session, t)
        session.start(form.sats)
    }

    // ── The amount editor (this phone, per account, until the site's settings branch is on main) ────────

    fun saveAmounts(list: List<Long>): String? {
        val pk = account?.pubkey ?: return "Log in to keep your own amounts."
        val saved = BoostAmounts.store(app, pk, list) ?: return "Add at least one amount."
        amounts.value = saved
        return null
    }

    // ── Wallet ──────────────────────────────────────────────────────────────────────────────────────────

    val connecting = MutableStateFlow(false)
    val walletError = MutableStateFlow("")

    fun connectWallet(raw: String) {
        if (connecting.value) return
        connecting.value = true
        walletError.value = ""
        viewModelScope.launch {
            val err = WalletConnection.connect(app, raw)
            connecting.value = false
            if (err != null) walletError.value = err else walletSheet.value = false
        }
    }

    fun disconnectWallet() = WalletConnection.disconnect(app)

    /** The wallet's balance, for the Account tab. */
    val walletBalance = WalletConnection.balance
    fun refreshWallet() { viewModelScope.launch { WalletConnection.refresh(app) } }

    fun closeWalletSheet() {
        walletSheet.value = false
        walletError.value = ""
    }
}

/** The one boost in progress, app-wide: it outlives the screen that started it. */
object Boosts {
    val active = MutableStateFlow<BoostSession?>(null)
    /** The member's display name for `sender_name`, set by the account screen when the profile loads. */
    @Volatile var profileName: String? = null

    @Volatile var target: BoostTarget? = null; private set
    @Volatile var journalFile: File? = null

    fun begin(s: BoostSession, t: BoostTarget) { target = t; active.value = s }

    /**
     * Closed with Done or ✕, nothing still paying: its watches stop, nothing more is posted, and the journal is
     * cleared (the booster has seen how it ended). Only a boost cut off by the app being killed comes back.
     */
    fun dismiss() {
        active.value?.close()
        active.value = null
        // The Account tab asks the wallet again for its balance.
        WalletConnection.balanceStale()
        target = null
        journalFile?.let { BoostJournal(it).clear() }
    }
}

/** A recovered boost with no wallet connected: every lookup is "unknown", and it can never pay. */
private object LookOnlyWallet : social.onlyboosts.app.boost.BoostWallet {
    override suspend fun payInvoice(invoice: String): String? = throw IllegalStateException("no wallet")
    override suspend fun payKeysend(amountMsat: Long, pubkey: String, preimageHex: String, tlv: List<Boostagram.Tlv>): String? = throw IllegalStateException("no wallet")
    override suspend fun lookup(paymentHash: String) = "unknown"
    override suspend fun canKeysend() = false
    override fun noteKeysendUnsupported() {}
}

private object NoNotes : NoteSink {
    override suspend fun sign(note: Boostagram.Note): NostrEvent? = null
    override suspend fun publish(event: NostrEvent): Boolean = false
}

/**
 * The member's boost note, signed by their signer app (NIP-55) or the key they pasted, and published to the site's relay set plus
 * their own write relays. The signed event is checked against what was asked for before it is ever published.
 */
class AmberNoteSink(private val app: Application, private val acct: Account) : NoteSink {
    override suspend fun sign(note: Boostagram.Note): NostrEvent? {
        val t = FavoritesWriter.Template(1, note.tags, note.content, System.currentTimeMillis() / 1000)
        val ev = Signers.of(app, acct).sign(t) ?: return null
        // ⚠️ What the signer returned must be the note we asked for, from this account, validly signed.
        if (ev.pubkey != acct.pubkey || ev.kind != 1 || ev.content != note.content || ev.tags != note.tags) return null
        if (ev.id != ev.computeId() || !ev.verify()) return null
        return ev
    }

    override suspend fun publish(event: NostrEvent): Boolean {
        val own = try { RelayReader.writeRelays(acct.pubkey) } catch (e: Exception) { emptyList() }
        return RelayPublisher.publish(event, (PUBLISH_RELAYS + own).distinct(), unread = UNREAD).landed
    }

    companion object {
        /**
         * Relays whose OK alone does not post a boost note: none. Unlike a favorites list or a profile, a boost note
         * only OnlyBoosts' own relay took is indexed on the collector's next scan (OB-back put the relay in its
         * CORE_RELAYS, 2026-12-13), as the site's publishSignedKindOne counts it (ob-v456). ⚠️ That is a coupling:
         * if the collector stops scanning that relay, this goes back to [RelayPublisher.UNREAD_RELAYS].
         */
        val UNREAD = emptyList<String>()

        /**
         * The site's PUBLISH_RELAYS for boost notes (OB-web, 2026-12-12), with OnlyBoosts' own relay first (OB-back,
         * 2026-12-13). That relay takes a kind 1 only when it is a podcast boost: an `i` tag naming a podcast or item
         * guid, plus the boost `t` tags or an `amount` tag. [Boostagram.note] always writes both.
         */
        val PUBLISH_RELAYS = listOf(
            RelayReader.ONLYBOOSTS_RELAY,
            "wss://nos.lol", "wss://relay.ditto.pub", "wss://relay.mostr.pub", "wss://relay.primal.net",
            "wss://relay.fountain.fm", "wss://chadf.nostr1.com", "wss://podtards.com", "wss://relay.wavlake.com",
        )
    }
}
