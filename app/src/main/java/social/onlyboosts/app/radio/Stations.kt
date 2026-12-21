package social.onlyboosts.app.radio

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * The listener's stations, kept on the phone (PLAN.md Stations). The OnlyBoosts Radio is always among them: the
 * first time this runs it is made from the radio settings the listener had (what the radio starts from, how often
 * favorites play), so the radio plays as it did.
 */
object Stations {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val serializer = ListSerializer(Station.serializer())

    private val _stations = MutableStateFlow<List<Station>>(emptyList())
    val stations: StateFlow<List<Station>> = _stations
    @Volatile private var loaded = false

    fun load(context: Context): List<Station> {
        if (!loaded) synchronized(this) {
            if (!loaded) {
                val p = prefs(context)
                val saved = p.getString(KEY_STATIONS, null)?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }
                var list = saved.orEmpty()
                if (list.none { it.id == Station.RADIO_ID }) {
                    val s = RadioSettings.load(context)
                    list = listOf(fromRadioSettings(s.start, s.favoriteTimes)) + list
                    p.edit { putString(KEY_STATIONS, json.encodeToString(serializer, list)) }
                }
                _stations.value = list
                loaded = true
            }
        }
        return _stations.value
    }

    /** The OnlyBoosts Radio. */
    fun radio(context: Context): Station = load(context).first { it.id == Station.RADIO_ID }

    fun get(context: Context, id: String): Station? = load(context).firstOrNull { it.id == id }

    /** Saves [station] in place of the one with its id. */
    fun update(context: Context, station: Station) {
        synchronized(this) {
            val list = load(context).map { if (it.id == station.id) station else it }
            prefs(context).edit { putString(KEY_STATIONS, json.encodeToString(serializer, list)) }
            _stations.value = list
        }
    }

    /**
     * The OnlyBoosts Radio as the old radio settings described it: the chart's top 100 of the chosen period, the
     * favorites as often as was set, and For You; or, for Favorites Only, the favorites alone, where nothing plays
     * more often than anything else.
     */
    internal fun fromRadioSettings(start: RadioSettings.Start, favoriteTimes: Int): Station {
        val sources = if (start.range == null) {
            listOf(StationSource(StationSource.Kind.FAVORITES))
        } else {
            listOf(
                StationSource(StationSource.Kind.CHART, count = StationSource.DEFAULT_COUNT, range = start.range),
                StationSource(StationSource.Kind.FAVORITES, often = Often.ofTimes(favoriteTimes)),
                StationSource(StationSource.Kind.FOR_YOU, count = StationSource.FOR_YOU_MAX),
            )
        }
        return Station(Station.RADIO_ID, Station.RADIO_NAME, sources)
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("stations", Context.MODE_PRIVATE)
    private const val KEY_STATIONS = "stations"
}
