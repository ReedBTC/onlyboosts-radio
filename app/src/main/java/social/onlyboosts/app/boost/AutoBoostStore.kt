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
 * The phone's auto boost: its settings and the day's sats ([AutoBoostLedger]), kept in SharedPreferences on this phone
 * only. They are not part of the Nostr backup: a wallet spending by itself is a setting for this phone (and the wallet
 * itself is this phone's alone).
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
    private const val K_DAY = "day"
    private const val K_DAY_SATS = "day_sats"

    private val _settings = MutableStateFlow(AutoBoostSettings())
    val settings: StateFlow<AutoBoostSettings> = _settings
    private val _today = MutableStateFlow(AutoBoostLedger.Day("", 0))
    /** The day's sats as last written; [todaySats] reads it against today's date. */
    val today: StateFlow<AutoBoostLedger.Day> = _today
    /** The setup sheet is open (the player's ⋮ menu or the Account tab asked for it). */
    val setupOpen = MutableStateFlow(false)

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
            )
            _today.value = AutoBoostLedger.Day(p.getString(K_DAY, "") ?: "", p.getLong(K_DAY_SATS, 0))
            prefs = p
        }
    }

    private fun save(context: Context, next: AutoBoostSettings) {
        load(context).edit {
            putBoolean(K_ON, next.enabled); putLong(K_SATS, next.sats); putLong(K_LIMIT, next.dailyLimit); putBoolean(K_INTRO, next.introduced)
        }
        _settings.value = next
    }

    /** The switch. Turning it on the first time opens the setup sheet instead. */
    fun setEnabled(context: Context, on: Boolean) {
        load(context)
        val s = _settings.value
        if (on && !s.introduced) { setupOpen.value = true; return }
        save(context, s.copy(enabled = on))
    }

    /** The setup sheet's Turn On: the amounts it showed, and on. */
    fun turnOn(context: Context, sats: Long, dailyLimit: Long) {
        load(context)
        save(context, _settings.value.copy(enabled = true, sats = sats, dailyLimit = dailyLimit, introduced = true))
        setupOpen.value = false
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
            log = { Log.i(TAG, it) },
        ).also { runner = it }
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
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "auto boost stopped: ${e.javaClass.simpleName}")
            }
        }
    }
}
