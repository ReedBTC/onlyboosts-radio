package social.onlyboosts.app.radio

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The listener's own radio settings (PLAN.md, stage 5): what the radio starts from, and how often favorites play.
 * Kept on this phone only; following the account to the website would go through `onlyboosts:settings` under
 * OB-web's rules.
 */
object RadioSettings {
    /** What the radio starts from. [range] is the chart API's `range`; null for favorites only. */
    enum class Start(val range: String?, val label: String, val pool: String, val rankLabel: String) {
        YEAR("1y", "Past Year", "the top 100 songs of the past year", "past 365 days"),
        MONTH("1m", "Past Month", "the top 100 songs of the past month", "past 30 days"),
        /** Discover's past-week charts (2026-12-23): a rolling seven days, not the website's Monday-to-Sunday board. */
        WEEK("1w", "Past Week", "the top songs of the past week", "past 7 days"),
        ALL_TIME("all", "All Time", "the top 100 songs of all time", "all time"),
        FAVORITES(null, "Favorites Only", "only your favorites", ""),
    }

    data class Settings(
        val start: Start = Start.YEAR,
        val favoriteTimes: Int = DEFAULT_TIMES,
        /** How long a tap of Play Less Often lasts (Reed, 2026-12-14: a week, a month or for good). */
        val lessOftenFor: LessOftenFor = LessOftenFor.MONTH,
        /** A Play Less Often song plays on one pass in this many (2 half as often, 3 a third, 4 a quarter). */
        val lessOftenEvery: Int = DEFAULT_EVERY,
        /**
         * A playlist plays every song in it by default, Don't Recommend or not; with this on, songs and albums on
         * Don't Recommend are left out of playlists too (Reed, 2026-12-20).
         */
        val skipDontRecommendInPlaylists: Boolean = false,
    )

    /** How long Play Less Often lasts. Each tap gets this; a song already on the list keeps its own date. */
    enum class LessOftenFor(val seconds: Long?, val label: String, val phrase: String) {
        WEEK(7L * 24 * 60 * 60, "A week", "for the next week"),
        MONTH(30L * 24 * 60 * 60, "A month", "for the next month"),
        FOREVER(null, "For good", "until you take it off the list"),
    }

    /** How much less often (Reed, 2026-12-14: half, a third, a quarter). */
    val EVERY = listOf(2, 3, 4)
    const val DEFAULT_EVERY = 2
    fun everyLabel(n: Int) = when (n) { 3 -> "A third as often"; 4 -> "A quarter as often"; else -> "Half as often" }

    /** Favorites play this many times a pass for every once of any other song (Reed, 2026-12-13: 1, 2 or 3). */
    val TIMES = listOf(1, 2, 3)
    const val DEFAULT_TIMES = 2

    private val _settings = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = _settings
    @Volatile private var loaded = false

    fun load(context: Context): Settings {
        if (!loaded) synchronized(this) {
            if (!loaded) {
                val p = prefs(context)
                _settings.value = Settings(
                    start = Start.entries.firstOrNull { it.name == p.getString(KEY_START, null) } ?: Start.YEAR,
                    favoriteTimes = p.getInt(KEY_TIMES, DEFAULT_TIMES).takeIf { it in TIMES } ?: DEFAULT_TIMES,
                    lessOftenFor = LessOftenFor.entries.firstOrNull { it.name == p.getString(KEY_LESS_FOR, null) } ?: LessOftenFor.MONTH,
                    lessOftenEvery = p.getInt(KEY_LESS_EVERY, DEFAULT_EVERY).takeIf { it in EVERY } ?: DEFAULT_EVERY,
                    skipDontRecommendInPlaylists = p.getBoolean(KEY_SKIP_IN_PLAYLISTS, false),
                )
                loaded = true
            }
        }
        return _settings.value
    }

    fun setStart(context: Context, start: Start) {
        load(context)
        prefs(context).edit { putString(KEY_START, start.name) }
        _settings.value = _settings.value.copy(start = start)
    }

    fun setFavoriteTimes(context: Context, times: Int) {
        if (times !in TIMES) return
        load(context)
        prefs(context).edit { putInt(KEY_TIMES, times) }
        _settings.value = _settings.value.copy(favoriteTimes = times)
    }

    fun setLessOftenFor(context: Context, length: LessOftenFor) {
        load(context)
        prefs(context).edit { putString(KEY_LESS_FOR, length.name) }
        _settings.value = _settings.value.copy(lessOftenFor = length)
    }

    fun setLessOftenEvery(context: Context, every: Int) {
        if (every !in EVERY) return
        load(context)
        prefs(context).edit { putInt(KEY_LESS_EVERY, every) }
        _settings.value = _settings.value.copy(lessOftenEvery = every)
    }

    fun setSkipDontRecommendInPlaylists(context: Context, skip: Boolean) {
        load(context)
        prefs(context).edit { putBoolean(KEY_SKIP_IN_PLAYLISTS, skip) }
        _settings.value = _settings.value.copy(skipDontRecommendInPlaylists = skip)
    }

    /**
     * The rank line's period for a chart `range`, as the Now Playing screen words it. No range is the past year: a
     * song saved before the radio offered other periods came from the year's chart.
     */
    fun rankLabel(range: String?): String =
        Start.entries.firstOrNull { range != null && it.range == range }?.rankLabel ?: Start.YEAR.rankLabel

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("radio_settings", Context.MODE_PRIVATE)
    private const val KEY_START = "start"
    private const val KEY_TIMES = "favorite_times"
    private const val KEY_LESS_FOR = "less_often_for"
    private const val KEY_LESS_EVERY = "less_often_every"
    private const val KEY_SKIP_IN_PLAYLISTS = "skip_dont_recommend_in_playlists"
}
