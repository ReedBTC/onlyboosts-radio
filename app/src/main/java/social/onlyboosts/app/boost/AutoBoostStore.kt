package social.onlyboosts.app.boost

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import social.onlyboosts.app.account.AccountStore
import social.onlyboosts.app.data.PlaylistRepository
import social.onlyboosts.app.playback.PlayHistory
import social.onlyboosts.app.ui.Boosts
import social.onlyboosts.app.wallet.WalletConnection
import java.time.LocalDate

/**
 * The phone's auto boost: its settings and the day's sats ([AutoBoostLedger]), kept in SharedPreferences. The settings
 * (on or off, the sats a song, the daily limit) ride the Nostr backup like the default boost message (Reed, 2026-12-29:
 * "add the auto boost settings to the Nostr backup"): the newer change wins on every phone, logging out puts the
 * phone back to the defaults (off), and logging in brings the account's back. The day's sats stay on each phone.
 *
 * The player service hands it each song that finishes on its own ([songFinished]); the payment runs in this process's
 * own scope, not a screen's and not the service's, so a screen closing or the service stopping never cuts one off
 * halfway.
 */
object AutoBoostStore {
    private const val TAG = "OBAutoBoost"
    private const val PREFS = "auto_boost"
    private const val K_ON = "on"
    private const val K_SATS = "sats"
    private const val K_LIMIT = "limit"
    private const val K_INTRO = "introduced"
    private const val K_FAVORITES = "favorites_only"
    private const val K_RECORDS = "records"
    /** When the listener last changed the settings (milliseconds), 0 for never: the backup's newer-wins clock. */
    private const val K_AT = "at"
    private const val K_DAY = "day"
    private const val K_DAY_SATS = "day_sats"

    private val _settings = MutableStateFlow(AutoBoostSettings())
    val settings: StateFlow<AutoBoostSettings> = _settings
    private val _today = MutableStateFlow(AutoBoostLedger.Day("", 0))
    /** The day's sats as last written; [todaySats] reads it against today's date. */
    val today: StateFlow<AutoBoostLedger.Day> = _today
    /** Moved by the listener's own changes, which the backup saves. */
    private val _edits = MutableStateFlow(0)
    val edits: StateFlow<Int> = _edits
    /** Moved by every change, a backup's or a logout's included. */
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes

    /** The setup sheet is open (the player's ⋮ menu or the Account tab asked for it). */
    val setupOpen = MutableStateFlow(false)
    /** The player's ⋮ menu asked for the settings: the Account tab opens at its Auto Boost section, then clears this. */
    val settingsOpen = MutableStateFlow(false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var prefs: SharedPreferences? = null
    @Volatile private var runner: AutoBoostRunner? = null

    /** DEBUG BUILDS ONLY, set from an adb extra: pays a pretend wallet (see `DebugBoostFakes`). */
    @Volatile var debugFakes: social.onlyboosts.app.ui.DebugBoostFakes? = null

    fun today(): String = LocalDate.now().toString()
    fun todaySats(d: AutoBoostLedger.Day = _today.value): Long = if (d.day == today()) d.sats else 0

    fun load(context: Context): SharedPreferences = prefs ?: synchronized(this) {
        prefs ?: context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).also { p ->
            _settings.value = AutoBoostSettings(
                enabled = p.getBoolean(K_ON, false),
                sats = AutoBoostRules.validSats(p.getLong(K_SATS, AutoBoostRules.DEFAULT_SATS)) ?: AutoBoostRules.DEFAULT_SATS,
                dailyLimit = p.getLong(K_LIMIT, AutoBoostRules.DEFAULT_DAILY_LIMIT).coerceIn(AutoBoostRules.MIN_SATS, AutoBoostRules.MAX_DAILY_LIMIT),
                introduced = p.getBoolean(K_INTRO, false),
                favoritesOnly = p.getBoolean(K_FAVORITES, false),
                records = p.getBoolean(K_RECORDS, false),
            )
            _today.value = AutoBoostLedger.Day(p.getString(K_DAY, "") ?: "", p.getLong(K_DAY_SATS, 0))
            prefs = p
        }
    }

    /** A change the listener made: saved, and marked for the backup with when. */
    private fun save(context: Context, next: AutoBoostSettings) {
        val p = load(context)
        val prev = _settings.value
        val backedUp = next.enabled != prev.enabled || next.sats != prev.sats || next.dailyLimit != prev.dailyLimit ||
            next.favoritesOnly != prev.favoritesOnly || next.records != prev.records
        val at = if (backedUp) maxOf(System.currentTimeMillis(), p.getLong(K_AT, 0) + 1) else p.getLong(K_AT, 0)
        write(context, next, at)
        if (backedUp) _edits.value++
    }

    private fun write(context: Context, next: AutoBoostSettings, at: Long) {
        load(context).edit {
            putBoolean(K_ON, next.enabled); putLong(K_SATS, next.sats); putLong(K_LIMIT, next.dailyLimit); putBoolean(K_INTRO, next.introduced)
            putBoolean(K_FAVORITES, next.favoritesOnly); putBoolean(K_RECORDS, next.records)
            if (at > 0) putLong(K_AT, at) else remove(K_AT)
        }
        _settings.value = next
        _changes.value++
    }

    /** What the backup keeps: null until the listener first changed the settings. */
    fun backupDoc(context: Context): social.onlyboosts.app.backup.AutoBoostDoc? {
        val at = load(context).getLong(K_AT, 0)
        if (at <= 0) return null
        val s = _settings.value
        return social.onlyboosts.app.backup.AutoBoostDoc(on = s.enabled, sats = s.sats, limit = s.dailyLimit, at = at, favoritesOnly = s.favoritesOnly, records = s.records)
    }

    /**
     * What the account's backup holds, put on this phone (not a change of its own). Turned on from another phone
     * counts as set up: the listener saw the setup sheet there.
     */
    fun applyBackup(context: Context, doc: social.onlyboosts.app.backup.AutoBoostDoc) {
        load(context)
        val sats = AutoBoostRules.validSats(doc.sats) ?: AutoBoostRules.DEFAULT_SATS
        val limit = AutoBoostRules.validLimit(doc.limit, sats) ?: maxOf(AutoBoostRules.DEFAULT_DAILY_LIMIT, sats)
        val s = _settings.value
        write(context, s.copy(enabled = doc.on, sats = sats, dailyLimit = limit, introduced = s.introduced || doc.on, favoritesOnly = doc.favoritesOnly, records = doc.records), doc.at)
    }

    /** Logging out: back to the defaults, off, with the setup sheet to see again. The day's sats stay. */
    fun clear(context: Context) {
        load(context)
        setupOpen.value = false
        write(context, AutoBoostSettings(), 0)
        QuietRecords.clear(context)
    }

    /** The switch. Turning it on the first time opens the setup sheet instead. */
    fun setEnabled(context: Context, on: Boolean) {
        load(context)
        val s = _settings.value
        if (on && !s.introduced) { setupOpen.value = true; return }
        save(context, s.copy(enabled = on))
    }

    /** The setup sheet's Turn On: the amounts it showed, and on. */
    fun turnOn(context: Context, sats: Long, dailyLimit: Long, favoritesOnly: Boolean) {
        load(context)
        save(context, _settings.value.copy(enabled = true, sats = sats, dailyLimit = dailyLimit, introduced = true, favoritesOnly = favoritesOnly))
        setupOpen.value = false
    }

    /** Auto Boosts on Nostr, on or off. Off drops every record still waiting on this phone. */
    fun setRecords(context: Context, on: Boolean) {
        load(context)
        save(context, _settings.value.copy(records = on))
        if (!on) QuietRecords.clear(context)
    }

    /** Only My Favorites, on or off. */
    fun setFavoritesOnly(context: Context, on: Boolean) {
        load(context)
        save(context, _settings.value.copy(favoritesOnly = on))
    }

    /**
     * Set by the app's screens while they are up: whether a song is a favorite as its heart shows it now (a heart
     * still saving included), or null before the list is read. Without it, or when it can't say, the phone's copy of
     * the last read decides: the songs hearted one by one and the albums hearted whole.
     */
    @Volatile var favoriteNow: ((songId: String) -> Boolean?)? = null

    internal fun isFavorite(context: Context, songId: String): Boolean {
        favoriteNow?.invoke(songId)?.let { return it }
        val albumGuid = songId.substringBefore('\n')
        return songId in social.onlyboosts.app.favorites.FavoritesRepository.chosenSongIds(context) ||
            albumGuid in social.onlyboosts.app.favorites.FavoritesRepository.favoriteAlbumGuids(context)
    }

    fun setSats(context: Context, sats: Long) {
        load(context)
        val s = _settings.value
        save(context, s.copy(sats = sats, dailyLimit = maxOf(s.dailyLimit, sats)))
    }

    fun setDailyLimit(context: Context, limit: Long) {
        load(context)
        save(context, _settings.value.copy(dailyLimit = limit))
    }

    private fun ledgerStore(context: Context) = object : AutoBoostLedger.Store {
        override fun read(): AutoBoostLedger.Day? {
            val p = load(context)
            val day = p.getString(K_DAY, null) ?: return null
            return AutoBoostLedger.Day(day, p.getLong(K_DAY_SATS, 0))
        }
        override fun write(day: AutoBoostLedger.Day) {
            // commit, not apply: the reservation is on disk before the wallet is asked.
            load(context).edit(commit = true) { putString(K_DAY, day.day); putLong(K_DAY_SATS, day.sats) }
            _today.value = day
        }
    }

    private fun runner(context: Context): AutoBoostRunner = runner ?: synchronized(this) {
        runner ?: AutoBoostRunner(
            settings = { _settings.value },
            wallet = {
                debugFakes?.wallet ?: WalletConnection.wallet?.takeIf { WalletConnection.status.value.connected }
            },
            manualBoostPaying = { Boosts.active.value?.paying() == true },
            excluded = { album, item ->
                withContext(Dispatchers.IO) { PlaylistRepository(context).excludes() }.let { album in it.shows || item in it.episodes }
            },
            fetchSplits = { album, item, feed -> ValueApi.fetch(OkHttpGet, album, item, feed).splits },
            engineFor = { w ->
                val f = debugFakes
                if (f != null) BoostEngine(w, Lnurl(f.http), KeysendLookup(f.http)) else BoostEngine(w)
            },
            ledger = AutoBoostLedger(ledgerStore(context), ::today),
            sender = {
                val acct = AccountStore.account.value
                if (acct == null) AutoBoostRunner.Sender(null, "") else AutoBoostRunner.Sender(Boosts.profileName, acct.pubkey)
            },
            isFavorite = { id -> AccountStore.account.value != null && isFavorite(context, id) },
            log = { Log.i(TAG, it) },
        ).also { runner = it }
    }

    /**
     * The auto boost's public record, when Auto Boosts on Nostr is on: only for a payment that settled whole or in part
     * with no split left unknown, only under the account that paid, and never logged out (the spec's rules 4 and 5).
     * Nothing here can touch the payment or the day's sats.
     */
    private fun recordIfOn(app: Context, song: FinishedSong, out: AutoBoostRunner.Outcome) {
        if (!_settings.value.records || out.skip != null) return
        val acct = AccountStore.account.value ?: return
        if (acct.pubkey != out.senderPubkey) return
        if (debugFakes == null && !QuietRecords.canRecord(acct)) return
        val msat = QuietRecord.settledMsat(out.legs) ?: return
        val parts = song.id.split('\n')
        if (parts.size != 2) return
        val settled = System.currentTimeMillis() / 1000
        val to = song.heardToSec.takeIf { it > 0 } ?: settled
        val from = song.heardFromSec.takeIf { it in 1..to } ?: to
        val t = QuietRecord.template(
            QuietRecord.Paid(
                albumGuid = parts[0], itemGuid = parts[1], title = song.title, artist = song.artist, album = song.album,
                playlistGuid = song.playlistGuid, playlistTitle = song.playlistTitle, msat = msat, settledAt = settled,
                heardFrom = from, heardTo = to, position = song.endedAtSec?.toLong(), senderName = out.senderName,
            ),
        ) ?: return
        QuietRecords.record(app, acct, t)
    }

    /** A song played to its end: pay it, if everything says so. Never throws; never retried. */
    fun songFinished(context: Context, song: FinishedSong) {
        val app = context.applicationContext
        load(app)
        if (!_settings.value.enabled) return
        scope.launch {
            try {
                WalletConnection.load(app)
                AccountStore.load(app)
                val out = runner(app).songFinished(song)
                if (out.landedSats > 0) PlayHistory.markAutoBoosted(app, song.id, out.landedSats)
                recordIfOn(app, song, out)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "auto boost stopped: ${e.javaClass.simpleName}")
            }
        }
    }
}
