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
        ALL_TIME("all", "All Time", "the top 100 songs of all time", "all time"),
        FAVORITES(null, "Favorites Only", "only your favorites", ""),
    }

    data class Settings(val start: Start = Start.YEAR, val favoriteTimes: Int = DEFAULT_TIMES)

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

    /**
     * The rank line's period for a chart `range`, as the Now Playing screen words it. No range is the past year: a
     * song saved before the radio offered other periods came from the year's chart.
     */
    fun rankLabel(range: String?): String =
        Start.entries.firstOrNull { range != null && it.range == range }?.rankLabel ?: Start.YEAR.rankLabel

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("radio_settings", Context.MODE_PRIVATE)
    private const val KEY_START = "start"
    private const val KEY_TIMES = "favorite_times"
}
