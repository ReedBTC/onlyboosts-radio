package social.onlyboosts.app.radio

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * The listener's stations, kept on the phone (PLAN.md Stations) and backed up to Nostr for a member who is logged in
 * ([social.onlyboosts.app.backup.Backup]). The OnlyBoosts Radio is the one a phone starts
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
                val list = startingList(saved, p.getInt(KEY_VERSION, 1), System.currentTimeMillis()) {
                    val s = RadioSettings.load(context)
                    fromRadioSettings(s.start, s.favoriteTimes)
                }
                if (list != saved || p.getInt(KEY_VERSION, 1) < VERSION) {
                    p.edit { putString(KEY_STATIONS, json.encodeToString(serializer, list)); putInt(KEY_VERSION, VERSION) }
                }
                _gone.value = readGone(p.getString(KEY_GONE, null))
                _deleted.value = readDeleted(p.getString(KEY_DELETED, null), System.currentTimeMillis())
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
    internal fun startingList(saved: List<Station>?, version: Int, nowMs: Long, radio: () -> Station): List<Station> = when {
        saved == null -> listOf(radio())
        else -> (if (version < 2) splitFavorites(saved) else saved).let { if (version < 3) dated(it, nowMs) else it }
    }

    /**
     * Version 3 (2026-12-21, the backup): stations made before stations had times are dated now, so the backup
     * treats them as the listener's own; only the station a phone starts with, never changed, stays undated
     * ([Station.untouched]), so a phone new to an account never overwrites the account's radio.
     */
    internal fun dated(list: List<Station>, nowMs: Long): List<Station> =
        list.map { if (it.untouched && it != stock()) it.copy(addedAt = nowMs, editedAt = nowMs) else it }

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

    /** Deletes a station, the OnlyBoosts Radio included. The backup is told it is gone, so no phone brings it back. */
    fun delete(context: Context, id: String) {
        synchronized(this) {
            load(context)
            val station = _stations.value.firstOrNull { it.id == id } ?: return
            val at = maxOf(System.currentTimeMillis(), station.addedAt + 1)
            _gone.value = _gone.value + (id to maxOf(at, _gone.value[id] ?: 0))
            keepDeleted(context, listOf(Deleted(station, at)))
            prefs(context).edit { putString(KEY_GONE, json.encodeToString(goneSerializer, _gone.value)) }
            edit(context) { list -> list.filterNot { it.id == id } }
        }
    }

    /**
     * Recently Deleted (Reed, 2026-12-21): a station deleted on this phone or another stays here, on this phone,
     * for [KEEP_DELETED_MS], to be brought back.
     */
    @Serializable
    data class Deleted(val station: Station, val at: Long)

    private val _deleted = MutableStateFlow<List<Deleted>>(emptyList())
    val deleted: StateFlow<List<Deleted>> = _deleted
    const val KEEP_DELETED_MS = 30L * 24 * 60 * 60 * 1000

    private fun keepDeleted(context: Context, gone: List<Deleted>) {
        if (gone.isEmpty()) return
        val ids = gone.map { it.station.id }.toSet()
        val now = System.currentTimeMillis()
        _deleted.value = (gone + _deleted.value.filterNot { it.station.id in ids }).filter { now - it.at < KEEP_DELETED_MS }
        prefs(context).edit { putString(KEY_DELETED, json.encodeToString(deletedSerializer, _deleted.value)) }
    }

    /**
     * Brings a deleted station back, added again now: later than its deletion, so every phone takes it back. False
     * when it is not on the list, or a station with its id is here already.
     */
    fun restore(context: Context, id: String): Boolean {
        synchronized(this) {
            load(context)
            val d = _deleted.value.firstOrNull { it.station.id == id } ?: return false
            _deleted.value = _deleted.value - d
            prefs(context).edit { putString(KEY_DELETED, json.encodeToString(deletedSerializer, _deleted.value)) }
            if (_stations.value.any { it.id == id }) return false
            val now = System.currentTimeMillis()
            val back = d.station.copy(addedAt = maxOf(now, (_gone.value[id] ?: 0) + 1), editedAt = maxOf(now, d.station.editedAt + 1))
            edit(context) { it + back }
            return true
        }
    }

    private val deletedSerializer = ListSerializer(Deleted.serializer())

    private fun readDeleted(raw: String?, nowMs: Long): List<Deleted> =
        (raw?.let { runCatching { json.decodeFromString(deletedSerializer, it) }.getOrNull() } ?: emptyList())
            .filter { nowMs - it.at < KEEP_DELETED_MS }

    /** A name no station has yet. */
    fun newId(): String = "s" + java.util.UUID.randomUUID().toString().replace("-", "").take(12)

    private fun edit(context: Context, change: (List<Station>) -> List<Station>) {
        synchronized(this) {
            val before = load(context)
            val list = stamped(before, change(before), System.currentTimeMillis())
            prefs(context).edit { putString(KEY_STATIONS, json.encodeToString(serializer, list)) }
            _stations.value = list
            _edits.value++
        }
    }

    /**
     * Dates what the listener did: a new station is added now, a changed one edited now (always later than its last
     * change), and one that only came back with its times aside keeps them.
     */
    internal fun stamped(before: List<Station>, after: List<Station>, nowMs: Long): List<Station> = after.map { s ->
        val old = before.firstOrNull { it.id == s.id }
        when {
            old == null -> s.copy(addedAt = if (s.addedAt == 0L) nowMs else s.addedAt, editedAt = maxOf(nowMs, s.editedAt))
            old.sameAs(s) -> old
            else -> s.copy(addedAt = old.addedAt, editedAt = maxOf(nowMs, old.editedAt + 1))
        }
    }

    /**
     * Stations deleted, by id, with when (milliseconds): the backup's record that they are gone, so a phone that
     * still has one never brings it back.
     */
    private val _gone = MutableStateFlow<Map<String, Long>>(emptyMap())
    val gone: StateFlow<Map<String, Long>> = _gone

    /** Counts the listener's own changes (never the backup's), so the backup knows to save. */
    private val _edits = MutableStateFlow(0)
    val edits: StateFlow<Int> = _edits

    /** What the backup brought: the stations and the deletions, as merged. Nothing is dated or counted as an edit. */
    fun applyBackup(context: Context, list: List<Station>, gone: Map<String, Long>) {
        synchronized(this) {
            load(context)
            // A station another phone deleted goes to Recently Deleted here too.
            val kept = list.map { it.id }.toSet()
            keepDeleted(context, _stations.value.filter { it.id !in kept }.mapNotNull { s -> gone[s.id]?.let { Deleted(s, it) } })
            prefs(context).edit {
                putString(KEY_STATIONS, json.encodeToString(serializer, list))
                putString(KEY_GONE, json.encodeToString(goneSerializer, gone))
            }
            _gone.value = gone
            _stations.value = list
        }
    }

    /**
     * A login (2026-12-21): a starting station changed here becomes a station of its own under a new id, and a deletion
     * of one is not carried to the account ([social.onlyboosts.app.backup.BackupMerge.adopt]), so neither overwrites
     * the account's. Nothing is lost: the changed station is still here, and the account's comes too.
     */
    fun adoptStarting(context: Context) {
        synchronized(this) {
            load(context)
            val before = social.onlyboosts.app.backup.BackupMerge.Side(_stations.value, _gone.value, emptyList(), emptyMap())
            val after = social.onlyboosts.app.backup.BackupMerge.adopt(before, defaults().map { it.id }.toSet(), ::newId)
            if (after == before) return
            prefs(context).edit {
                putString(KEY_STATIONS, json.encodeToString(serializer, after.stations))
                putString(KEY_GONE, json.encodeToString(goneSerializer, after.gone))
            }
            _gone.value = after.gone
            _stations.value = after.stations
            _edits.value++
        }
    }

    /** Logging out (Reed, 2026-12-21): the stations a phone starts with, and nothing else, Recently Deleted included. */
    fun reset(context: Context) {
        synchronized(this) {
            load(context)
            _deleted.value = emptyList()
            prefs(context).edit { remove(KEY_DELETED) }
            _stations.value = emptyList() // nothing the reset drops counts as deleted
            applyBackup(context, defaults(), emptyMap())
        }
    }

    /** The stations a phone starts with: the OnlyBoosts Radio as it comes. */
    fun defaults(): List<Station> = listOf(stock())

    /** The OnlyBoosts Radio as a new phone makes it. */
    internal fun stock(): Station = fromRadioSettings(RadioSettings.Start.YEAR, RadioSettings.DEFAULT_TIMES)

    private val goneSerializer = MapSerializer(String.serializer(), Long.serializer())

    private fun readGone(raw: String?): Map<String, Long> =
        raw?.let { runCatching { json.decodeFromString(goneSerializer, it) }.getOrNull() } ?: emptyMap()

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
    private const val KEY_GONE = "gone"
    private const val KEY_DELETED = "deleted"
    /** 2: the favorites split into Your Favorite Songs and Your Favorite Albums. 3: stations dated, for the backup. */
    private const val VERSION = 3
}
