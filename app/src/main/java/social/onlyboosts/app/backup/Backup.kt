package social.onlyboosts.app.backup

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import social.onlyboosts.app.account.Account
import social.onlyboosts.app.account.AccountStore
import social.onlyboosts.app.boost.AutoBoostStore
import social.onlyboosts.app.boost.DefaultBoostMessage
import social.onlyboosts.app.data.Pins
import social.onlyboosts.app.favorites.FavoritesWriter
import social.onlyboosts.app.nostr.AmberSigner
import social.onlyboosts.app.account.Signers
import social.onlyboosts.app.nostr.RelayPublisher
import social.onlyboosts.app.nostr.RelayReader
import social.onlyboosts.app.radio.Stations
import java.io.File

/**
 * Backs the listener's stations and Home's pins up to their Nostr account, and brings them back (Reed, 2026-12-21:
 * "they're going to expect that they'd show up when they log in on a new device"). See [StationSync] for one backup
 * and [BackupMerge] for how two phones come together.
 *
 * When: right after a login (the signer may ask), a few seconds after the listener changes a station or a pin, and
 * when the app comes back to the screen, at most once a minute (never putting the signer on screen). No timer runs.
 * Logged out, or on a view-only login, everything stays on the phone and [state] says so.
 */
object Backup {
    enum class State {
        /** Logged out: the phone's copy is the only one. */
        LOGGED_OUT,
        /** Logged in without a signer that can write: the phone's copy is the only one. */
        VIEW_ONLY,
        SAVING,
        SAVED,
        /** The last backup did not finish; [Status.text] says why, and the phone's copy is kept. */
        PROBLEM,
    }

    data class Status(val state: State, val text: String? = null)

    private val _status = MutableStateFlow(Status(State.LOGGED_OUT))
    val status: StateFlow<Status> = _status

    /** True while the phone holds a change the account has not got: Log Out asks before erasing it. */
    private val _pending = MutableStateFlow(false)
    val pending: StateFlow<Boolean> = _pending

    /** The backup changed the phone's stations: the player hears it as it hears an edit. */
    private val _applied = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val applied: SharedFlow<Unit> = _applied

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var scheduled: Job? = null
    /** Moves on at every login and logout, so a backup that began under another login changes nothing. */
    @Volatile private var generation = 0
    @Volatile private var lastRead = 0L
    @Volatile private var started = false
    private val writeRelays = HashMap<String, List<String>>()

    const val EDIT_DELAY_MS = 4_000L
    const val READ_EVERY_MS = 60_000L
    const val RETRY_MS = 60_000L

    fun start(context: Context) {
        if (started) return
        started = true
        app = context.applicationContext
        AccountStore.load(app)
        Stations.load(app)
        Pins.load(app)
        var first = true
        scope.launch {
            AccountStore.account.collect { acct ->
                generation++
                scheduled?.cancel()
                // A login just made: its first backup lets an account that already has one replace the phone's
                // (StationSync.Deps.freshLogin), remembered until a backup has read the account, even across a restart.
                if (acct != null && !first && canWrite(acct)) prefs().edit().putBoolean("fresh:${acct.pubkey}", true).apply()
                when {
                    acct == null -> _status.value = Status(State.LOGGED_OUT)
                    !canWrite(acct) -> _status.value = Status(State.VIEW_ONLY)
                    // Opening the app logged in reads quietly; a login just made may put the signer on screen.
                    else -> schedule(0, prompt = !first)
                }
                first = false
                refreshPending()
            }
        }
        scope.launch {
            combine(Stations.edits, Pins.edits, DefaultBoostMessage.edits, AutoBoostStore.edits) { a, b, c, d -> listOf(a, b, c, d) }.drop(1).collect {
                refreshPending()
                if (AccountStore.account.value?.let(::canWrite) == true) schedule(EDIT_DELAY_MS, prompt = true)
            }
        }
        scope.launch { combine(Stations.stations, Pins.pins, DefaultBoostMessage.changes, AutoBoostStore.changes) { _, _, _, _ -> }.collect { refreshPending() } }
    }

    /** The app came back to the screen: read what another phone changed, at most once a minute. */
    fun onForeground() {
        if (!started) return
        val acct = AccountStore.account.value ?: return
        if (!canWrite(acct) || System.currentTimeMillis() - lastRead < READ_EVERY_MS) return
        if (scheduled?.isActive == true) return
        schedule(0, prompt = false)
    }

    /** Try again now (the Log Out question's Back Up Now). */
    fun saveNow() {
        if (started && AccountStore.account.value?.let(::canWrite) == true) schedule(0, prompt = true)
    }

    fun canWrite(acct: Account) = acct.signerPackage != AmberSigner.VIEW_ONLY

    /**
     * Said with every station or pin saved while nothing is backed up (Reed, 2026-12-21: "just so you know, this
     * isn't backed up anywhere"); null when it is.
     */
    fun phoneOnlyNote(): String? = when (AccountStore.account.value?.let(::canWrite)) {
        true -> null
        false -> "Saved on this phone only: a view-only login can't back it up"
        null -> "Saved on this phone only. Log in with Nostr to keep it on every device"
    }

    private fun schedule(delayMs: Long, prompt: Boolean) {
        scheduled?.cancel()
        val gen = generation
        scheduled = scope.launch {
            if (delayMs > 0) delay(delayMs)
            run(gen, prompt)
        }
    }

    private fun side() = BackupMerge.Side(
        Stations.stations.value, Stations.gone.value, Pins.pins.value, Pins.unpinned.value, Stations.orderedAt.value, Pins.orderedAt.value,
        DefaultBoostMessage.load(app), DefaultBoostMessage.at(app), AutoBoostStore.backupDoc(app),
    )

    /** The listener's edits so far: a change made while a save runs is saved next. */
    private fun editsNow() = listOf(Stations.edits.value, Pins.edits.value, DefaultBoostMessage.edits.value, AutoBoostStore.edits.value)

    private suspend fun run(gen: Int, prompt: Boolean) = lock.withLock {
        val acct = AccountStore.account.value ?: return@withLock
        if (gen != generation || !canWrite(acct)) return@withLock
        _status.value = Status(State.SAVING)
        lastRead = System.currentTimeMillis()
        val edits = editsNow()
        val result = StationSync(deps(acct, prompt)).run(side())
        if (gen != generation || AccountStore.account.value != acct) return@withLock

        result.merged?.let { merged ->
            if (result.replaced) {
                // The account's stations and pins replace the phone's; what the listener made here waits in Recently
                // Deleted. A change made in these few seconds is saved on top, next.
                Stations.setAside(app, result.setAside)
                apply(merged.side)
                if (edits != editsNow()) schedule(EDIT_DELAY_MS, prompt)
            } else if (edits == editsNow()) apply(merged.side)
            else {
                // The listener changed something while this ran: theirs goes on top, and it is saved next.
                val asRemote = BackupMerge.Remote(merged.list, merged.side.stations.associate { it.id to StationDoc(station = it) })
                apply(BackupMerge.merge(side(), asRemote, System.currentTimeMillis()).side)
                schedule(EDIT_DELAY_MS, prompt)
            }
        }
        val done = result.status == StationSync.Status.SAVED || result.status == StationSync.Status.UNCHANGED
        if (done && result.merged != null) saved(acct.pubkey, BackupMerge.fingerprint(result.merged.side))
        if (result.merged != null) prefs().edit().remove("fresh:${acct.pubkey}").apply()
        _status.value = statusOf(result)
        refreshPending()
        // A relay problem is tried once more a minute later; a signer that said no waits for the listener.
        if (result.status == StationSync.Status.DEGRADED || (result.status == StationSync.Status.PARTLY && result.unsent > 0)) {
            if (prompt) schedule(RETRY_MS, prompt = false)
        }
    }

    private fun apply(side: BackupMerge.Side) {
        val now = side()
        if (side.stations != now.stations || side.gone != now.gone || side.stationsOrderedAt != now.stationsOrderedAt) {
            Stations.applyBackup(app, side.stations, side.gone, side.stationsOrderedAt)
            _applied.tryEmit(Unit)
        }
        if (side.pins != now.pins || side.unpinned != now.unpinned || side.pinsOrderedAt != now.pinsOrderedAt) {
            Pins.applyBackup(app, side.pins, side.unpinned, side.pinsOrderedAt)
        }
        if (side.boostMessage != now.boostMessage || side.boostMessageAt != now.boostMessageAt) {
            DefaultBoostMessage.applyBackup(app, side.boostMessage, side.boostMessageAt)
        }
        if (side.autoBoost != null && side.autoBoost != now.autoBoost) AutoBoostStore.applyBackup(app, side.autoBoost)
    }

    private fun statusOf(r: StationSync.Result): Status = when (r.status) {
        StationSync.Status.SAVED, StationSync.Status.UNCHANGED -> Status(State.SAVED)
        StationSync.Status.DEGRADED -> Status(State.PROBLEM, "Too few relays answered, so nothing was saved. It will try again.")
        StationSync.Status.LOCKED -> Status(State.PROBLEM, "Your signer didn't open the backup, so nothing was saved.")
        StationSync.Status.NEWER -> Status(State.PROBLEM, "A newer version of the app saved your backup. Update the app to keep backing up.")
        StationSync.Status.SIGNER -> Status(State.PROBLEM, "Your signer didn't sign the backup, so it wasn't saved.")
        StationSync.Status.PARTLY -> Status(
            State.PROBLEM,
            when {
                r.tooBig.contains(StationSync.LIST_TOO_BIG) -> "Your stations and pins are too many to back up together."
                r.tooBig.isNotEmpty() -> {
                    val names = r.tooBig.mapNotNull { id -> Stations.stations.value.firstOrNull { it.id == id }?.name }
                    "Too big to back up: ${names.joinToString(", ")}. It stays on this phone."
                }
                else -> "Some of the backup didn't reach a relay. It will try again."
            },
        )
        StationSync.Status.GUARD, StationSync.Status.ERROR -> Status(State.PROBLEM, "Something went wrong, so nothing was saved.")
    }

    // What this phone last saved, per account: whether it holds anything the account has not got.

    private fun prefs() = app.getSharedPreferences("backup", Context.MODE_PRIVATE)

    private fun saved(pubkey: String, fingerprint: String) = prefs().edit().putString("saved:$pubkey", fingerprint).apply()

    private fun refreshPending() {
        if (!started) return
        val acct = AccountStore.account.value
        _pending.value = acct != null && prefs().getString("saved:${acct.pubkey}", null) != BackupMerge.fingerprint(side())
    }

    /**
     * Logging out (Reed, 2026-12-21: "when you log out, it should clear all your pinned stuff"): the phone goes back to
     * the stations it starts with and nothing pinned, and this account's record of what was saved goes too. The
     * account's backup is untouched; logging in again brings it all back.
     */
    fun resetPhone(context: Context, pubkey: String) {
        generation++
        scheduled?.cancel()
        Stations.reset(context)
        Pins.clear(context)
        DefaultBoostMessage.clear(context)
        AutoBoostStore.clear(context)
        context.getSharedPreferences("backup", Context.MODE_PRIVATE).edit().remove("saved:$pubkey").apply()
        if (started) OpenedFile.clear()
        _applied.tryEmit(Unit)
    }

    private fun deps(acct: Account, prompt: Boolean) = StationSync.Deps(
        pubkey = acct.pubkey,
        signer = Signers.of(app, acct, prompts = prompt),
        read = { ds -> RelayReader.readNewestEach(acct.pubkey, BackupDocs.KIND, ds, extraRelays = relaysOf(acct.pubkey)) },
        publish = { ev -> RelayPublisher.publish(ev, RelayReader.relaySet(FavoritesWriter.PUBLISH_RELAYS, relaysOf(acct.pubkey))) },
        opened = OpenedFile,
        prompt = prompt,
        freshLogin = prefs().getBoolean("fresh:${acct.pubkey}", false),
    )

    private suspend fun relaysOf(pubkey: String): List<String> =
        synchronized(writeRelays) { writeRelays[pubkey] } ?: (try { RelayReader.writeRelays(pubkey) } catch (e: Exception) { emptyList() })
            .also { synchronized(writeRelays) { writeRelays[pubkey] = it } }

    /** The notes this phone opened, kept in its private storage (never backed up by Android) beside the stations. */
    private object OpenedFile : StationSync.Opened {
        private val json = Json { ignoreUnknownKeys = true }
        private val serializer = MapSerializer(String.serializer(), MapSerializer(String.serializer(), String.serializer()))
        private val file get() = File(app.filesDir, "backup-opened.json")
        private var cache: MutableMap<String, Map<String, String>>? = null

        @Synchronized private fun all(): MutableMap<String, Map<String, String>> = cache ?: try {
            json.decodeFromString(serializer, file.readText()).toMutableMap()
        } catch (e: Exception) {
            mutableMapOf()
        }.also { cache = it }

        @Synchronized override fun get(d: String, eventId: String): String? =
            all()[d]?.takeIf { it["id"] == eventId }?.get("text")

        @Synchronized override fun put(d: String, eventId: String, plaintext: String) {
            val m = all()
            m[d] = mapOf("id" to eventId, "text" to plaintext)
            try { file.writeText(json.encodeToString(serializer, m)) } catch (e: Exception) {}
        }

        @Synchronized fun clear() {
            cache = mutableMapOf()
            file.delete()
        }
    }
}
