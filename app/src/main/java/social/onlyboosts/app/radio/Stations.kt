package social.onlyboosts.app.radio

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * The listener's stations, kept on the phone (PLAN.md Stations). The OnlyBoosts Radio is the one a phone starts
 * with: the first time this runs it is made from the radio settings the listener had (what the radio starts from,
 * how often favorites play), so the radio plays as it did. Since 2026-12-21 it is a station like any other, and the
 * listener can delete it and every other (Reed: "you can go down to 0 stations if that's what you want to do").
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
                val raw = p.getString(KEY_STATIONS, null)
                val saved = raw?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }
                // Stations that could not be read are set aside whole, never written over: the listener built them
                // by hand (a newer version's copy read by an older one, most likely).
                if (raw != null && saved == null && p.getString(KEY_UNREADABLE, null) == null) {
                    p.edit { putString(KEY_UNREADABLE, raw) }
                }
                val list = startingList(saved, p.getInt(KEY_VERSION, 1)) {
                    val s = RadioSettings.load(context)
                    fromRadioSettings(s.start, s.favoriteTimes)
                }
                if (list != saved || p.getInt(KEY_VERSION, 1) < VERSION) {
                    p.edit { putString(KEY_STATIONS, json.encodeToString(serializer, list)); putInt(KEY_VERSION, VERSION) }
                }
                _stations.value = list
                loaded = true
            }
        }
        return _stations.value
    }

    /**
     * The stations to start from: those saved, brought up to date, or, when none could be read (a phone new to
     * stations, or a copy this version can't read), the OnlyBoosts Radio [radio] makes. Every version has saved its
     * list the first time it ran, so a saved list without the radio is one the listener deleted it from.
     */
    internal fun startingList(saved: List<Station>?, version: Int, radio: () -> Station): List<Station> = when {
        saved == null -> listOf(radio())
        version < 2 -> splitFavorites(saved)
        else -> saved
    }

    /**
     * Version 1 stations (2026-12-21, step 1) had one favorites source holding the favorite songs and the favorite
     * albums' songs together. Since version 2 those are two sources; each station that had the one gets both, at the
     * same How Often, so it plays the same songs as often as before.
     */
    internal fun splitFavorites(list: List<Station>): List<Station> = list.map { station ->
        station.copy(sources = station.sources.flatMap { s ->
            if (s.kind == StationSource.Kind.FAVORITES && station.sources.none { it.kind == StationSource.Kind.FAVORITE_ALBUMS }) {
                listOf(s, StationSource(StationSource.Kind.FAVORITE_ALBUMS, often = s.often))
            } else listOf(s)
        })
    }

    /** A new station, saved after the others. */
    fun add(context: Context, station: Station) = edit(context) { it + station }

    /** Deletes a station, the OnlyBoosts Radio included. */
    fun delete(context: Context, id: String) = edit(context) { list -> list.filterNot { it.id == id } }

    /** A name no station has yet. */
    fun newId(): String = "s" + java.util.UUID.randomUUID().toString().replace("-", "").take(12)

    private fun edit(context: Context, change: (List<Station>) -> List<Station>) {
        synchronized(this) {
            val list = change(load(context))
            prefs(context).edit { putString(KEY_STATIONS, json.encodeToString(serializer, list)) }
            _stations.value = list
        }
    }

    fun get(context: Context, id: String): Station? = load(context).firstOrNull { it.id == id }

    /** Saves [station] in place of the one with its id. */
    fun update(context: Context, station: Station) = edit(context) { list -> list.map { if (it.id == station.id) station else it } }

    /**
     * The OnlyBoosts Radio as the old radio settings described it: the chart's top 100 of the chosen period, the
     * favorites as often as was set, and For You; or, for Favorites Only, the favorites alone, where nothing plays
     * more often than anything else.
     */
    internal fun fromRadioSettings(start: RadioSettings.Start, favoriteTimes: Int): Station {
        val sources = if (start.range == null) {
            listOf(StationSource(StationSource.Kind.FAVORITES), StationSource(StationSource.Kind.FAVORITE_ALBUMS))
        } else {
            val often = Often.ofTimes(favoriteTimes)
            listOf(
                StationSource(StationSource.Kind.CHART, count = StationSource.DEFAULT_COUNT, range = start.range),
                StationSource(StationSource.Kind.FAVORITES, often = often),
                StationSource(StationSource.Kind.FAVORITE_ALBUMS, often = often),
                StationSource(StationSource.Kind.FOR_YOU, count = StationSource.FOR_YOU_MAX),
            )
        }
        return Station(Station.RADIO_ID, Station.RADIO_NAME, sources, pinned = true)
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("stations", Context.MODE_PRIVATE)
    private const val KEY_STATIONS = "stations"
    /** Stations this version could not read, kept as they were. */
    private const val KEY_UNREADABLE = "unreadable"
    private const val KEY_VERSION = "version"
    /** 2: the favorites split into Your Favorite Songs and Your Favorite Albums. */
    private const val VERSION = 2
}
