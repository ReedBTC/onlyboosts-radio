package social.onlyboosts.app.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Something pinned to Home (Reed, 2026-12-20): a playlist, or a favorited album. The record carries what Home draws,
 * its name, picture and size, so Home shows its pins with no request to anyone.
 */
@Serializable
data class Pin(
    /** [Pins.PLAYLIST] or [Pins.ALBUM]. */
    val kind: String,
    /** The playlist's or the album's feed guid. */
    val guid: String,
    val title: String,
    /** Who made it: a playlist's credit line, an album's artist. Feed text, shown as text. */
    val subtitle: String? = null,
    val artUrl: String? = null,
    /** How many songs it holds, as last seen. */
    val songs: Int? = null,
    /** An album's songs in its own order (album guid, newline, item guid), as last seen. */
    val songIds: List<String> = emptyList(),
    /** An album's RSS address, so its songs can be read again; null on pins made before albums could be any album. */
    val feedUrl: String? = null,
    /** When it was pinned, in milliseconds: the backup's rules, against [Pins] `unpinned`. */
    val at: Long = 0,
) {
    val key: String get() = "$kind:$guid"

    /** A pinned album as an album to open. */
    fun albumRef() = AlbumRef(guid, title, subtitle, artUrl, feedUrl)
}

/**
 * The pins, kept on this phone and, for a member who is logged in, backed up to Nostr with the stations (Reed,
 * 2026-12-21; [social.onlyboosts.app.backup.Backup]). In the order they were pinned.
 */
object Pins {
    const val PLAYLIST = "playlist"
    const val ALBUM = "album"
    /** More than anyone scrolls through on Home; the oldest stay. */
    const val MAX = 100

    private val json = Json { ignoreUnknownKeys = true }
    private val _pins = MutableStateFlow<List<Pin>>(emptyList())
    val pins: StateFlow<List<Pin>> = _pins
    @Volatile private var loaded = false

    /**
     * Pins taken off Home, by [Pin.key], with when (milliseconds): the backup's record, so a phone that still has one
     * pinned never pins it again.
     */
    private val _unpinned = MutableStateFlow<Map<String, Long>>(emptyMap())
    val unpinned: StateFlow<Map<String, Long>> = _unpinned

    /** Counts the listener's own pins and unpins (never the backup's, never a refreshed name), so the backup knows to save. */
    private val _edits = MutableStateFlow(0)
    val edits: StateFlow<Int> = _edits

    /** When the listener last put the pins in order by hand; 0 for never (the backup's newer order wins). */
    private val _orderedAt = MutableStateFlow(0L)
    val orderedAt: StateFlow<Long> = _orderedAt

    /**
     * One of Home's pin groups dragged into a new order (Reed, 2026-12-22): the pins named in [keys] take the places
     * those pins held, in that order; the rest stay where they are.
     */
    @Synchronized fun reorder(context: Context, keys: List<String>) {
        load(context)
        val before = _pins.value
        val after = withOrder(before, keys)
        if (after.map { it.key } == before.map { it.key }) return
        val at = maxOf(System.currentTimeMillis(), _orderedAt.value + 1)
        setOrderedAt(context, at)
        save(context, after)
        _edits.value++
    }

    internal fun withOrder(pins: List<Pin>, keys: List<String>): List<Pin> {
        val byKey = pins.associateBy { it.key }
        val moving = keys.mapNotNull { byKey[it] }.distinctBy { it.key }
        val movingKeys = moving.map { it.key }.toSet()
        val queue = ArrayDeque(moving)
        return pins.map { p -> if (p.key in movingKeys) queue.removeFirst() else p }
    }

    private fun setOrderedAt(context: Context, at: Long) {
        _orderedAt.value = at
        context.applicationContext.getSharedPreferences("pins", Context.MODE_PRIVATE).edit { putLong("orderedAt", at) }
    }

    /** Reads the saved pins once; later calls do nothing. Pins made before pins had times are dated now. */
    @Synchronized fun load(context: Context) {
        if (loaded) return
        val read = try {
            json.decodeFromString(ListSerializer(Pin.serializer()), file(context).readText()).filter { it.guid.isNotEmpty() }
        } catch (e: Exception) {
            emptyList()
        }
        _unpinned.value = try {
            json.decodeFromString(unpinnedSerializer, unpinnedFile(context).readText())
        } catch (e: Exception) {
            emptyMap()
        }
        val now = System.currentTimeMillis()
        _orderedAt.value = context.applicationContext.getSharedPreferences("pins", Context.MODE_PRIVATE).getLong("orderedAt", 0)
        _pins.value = read.map { if (it.at == 0L) it.copy(at = now) else it }
        loaded = true
        if (_pins.value != read) save(context, _pins.value)
    }

    /** Pins it, or replaces the record of one already pinned. False when Home is full. */
    @Synchronized fun pin(context: Context, pin: Pin): Boolean {
        load(context)
        val now = System.currentTimeMillis()
        val held = _pins.value.firstOrNull { it.key == pin.key }
        val dated = pin.copy(at = held?.at ?: maxOf(now, (_unpinned.value[pin.key] ?: 0) + 1))
        val next = added(_pins.value, dated) ?: return false
        save(context, next)
        if (held == null) _edits.value++
        return true
    }

    @Synchronized fun unpin(context: Context, kind: String, guid: String) {
        load(context)
        val key = "$kind:$guid"
        val held = _pins.value.firstOrNull { it.key == key } ?: return
        _unpinned.value = _unpinned.value + (key to maxOf(System.currentTimeMillis(), held.at + 1))
        saveUnpinned(context)
        save(context, _pins.value.filterNot { it.key == key })
        _edits.value++
    }

    /** What the backup brought: the pins and the unpins, as merged. Nothing is dated or counted as an edit. */
    @Synchronized fun applyBackup(context: Context, pins: List<Pin>, unpinned: Map<String, Long>, orderedAt: Long = 0) {
        load(context)
        setOrderedAt(context, orderedAt)
        _unpinned.value = unpinned
        saveUnpinned(context)
        save(context, pins)
    }

    /** Logging out (Reed, 2026-12-21): Home starts with nothing pinned. */
    fun clear(context: Context) = applyBackup(context, emptyList(), emptyMap())

    private val unpinnedSerializer = MapSerializer(String.serializer(), Long.serializer())

    private fun saveUnpinned(context: Context) {
        try {
            unpinnedFile(context).writeText(json.encodeToString(unpinnedSerializer, _unpinned.value))
        } catch (e: Exception) {
        }
    }

    private fun unpinnedFile(context: Context) = File(context.applicationContext.filesDir, "pins-unpinned.json")

    /** The playlist directory arrived: pinned playlists take its current names, pictures and sizes. */
    @Synchronized fun refreshPlaylists(context: Context, directory: List<Playlist>) {
        load(context)
        val next = refreshed(_pins.value, directory)
        if (next != _pins.value) save(context, next)
    }

    /** The member's favorites arrived: pinned albums take their current names, pictures and songs. */
    @Synchronized fun refreshAlbums(context: Context, albums: List<Pin>) {
        load(context)
        val byGuid = albums.associateBy { it.guid }
        val next = _pins.value.map { p -> if (p.kind == ALBUM) byGuid[p.guid]?.let { it.copy(feedUrl = it.feedUrl ?: p.feedUrl, at = p.at) } ?: p else p }
        if (next != _pins.value) save(context, next)
    }

    internal fun added(pins: List<Pin>, pin: Pin): List<Pin>? {
        val at = pins.indexOfFirst { it.key == pin.key }
        if (at >= 0) return pins.toMutableList().also { it[at] = pin }
        return if (pins.size >= MAX) null else pins + pin
    }

    internal fun refreshed(pins: List<Pin>, directory: List<Playlist>): List<Pin> {
        val byGuid = directory.associateBy { it.guid }
        return pins.map { p ->
            val row = byGuid[p.guid]?.takeIf { p.kind == PLAYLIST } ?: return@map p
            p.copy(title = row.title, subtitle = row.credit, artUrl = row.artUrl, songs = row.musicSongs)
        }
    }

    /** An album as a pin, with its songs as read. */
    fun ofAlbum(ref: AlbumRef, songs: List<Song>) =
        Pin(ALBUM, ref.guid, ref.title, ref.artist, ref.artUrl ?: songs.firstOrNull()?.artUrl, songs.size, songs.map { it.id }, ref.feedUrl ?: songs.firstOrNull()?.feedUrl)

    /** A playlist as a pin. */
    fun of(p: Playlist) = Pin(PLAYLIST, p.guid, p.title, p.credit, p.artUrl, p.musicSongs)

    private fun save(context: Context, pins: List<Pin>) {
        _pins.value = pins
        try {
            val f = file(context)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(json.encodeToString(ListSerializer(Pin.serializer()), pins))
            if (!tmp.renameTo(f)) { f.writeText(tmp.readText()); tmp.delete() }
        } catch (e: Exception) {
            // The pin stands for this session; it could not be kept.
        }
    }

    private fun file(context: Context) = File(context.applicationContext.filesDir, "pins.json")
}
