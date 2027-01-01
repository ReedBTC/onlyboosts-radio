package social.onlyboosts.app.backup

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import social.onlyboosts.app.data.Pin
import social.onlyboosts.app.radio.Station
import java.security.MessageDigest

/**
 * How two phones' stations and pins come together (Reed, 2026-12-21: "if I make a change on the second phone, I would
 * expect it to be back on my other phone").
 *
 * - **Nothing goes missing by being absent.** A station or a pin leaves only by a delete or an unpin, which is
 *   written down with its time; a phone that has never heard of something takes it, it never erases it. So a new
 *   phone, or one that was off for a month, can only add.
 * - **A delete wins over the station as it was when it was added**; adding it again (a later add) brings it back.
 * - **The newest change to a station wins**, whole: its [Station.editedAt].
 * - **A phone's starting station, untouched, never overwrites the account's** ([Station.untouched]): once the
 *   account has a backup, it is not this phone's to offer.
 *
 * Every rule is a "later time wins", so merging is the same whichever side goes first, and merging twice changes
 * nothing.
 */
object BackupMerge {
    /** A deletion or an unpin is remembered this long; a station's own note remembers its deletion for good. */
    const val FORGET_AFTER_MS = 180L * 24 * 60 * 60 * 1000

    /** One side: this phone's stations and pins, with what was deleted and unpinned. */
    data class Side(
        val stations: List<Station>,
        val gone: Map<String, Long>,
        val pins: List<Pin>,
        val unpinned: Map<String, Long>,
        /** When the stations were last put in order by hand; 0 for never ([ListDoc.stationsOrderedAt]). */
        val stationsOrderedAt: Long = 0,
        val pinsOrderedAt: Long = 0,
        /** The default boost message, and when it was last set ([ListDoc.boostMessage]). */
        val boostMessage: String = "",
        val boostMessageAt: Long = 0,
        /** Auto boost's settings, null until the listener first changed them ([ListDoc.autoBoost]). */
        val autoBoost: AutoBoostDoc? = null,
    )

    /** The account's backup as read: [list] null when it has none yet; [docs] each station's note, by id. */
    data class Remote(val list: ListDoc?, val docs: Map<String, StationDoc>)

    /**
     * [list]: what the account's list should say, with every station on it, those whose own note has not come yet
     * included. [side]: what the phone should hold.
     */
    data class Merged(val list: ListDoc, val side: Side)

    fun merge(local: Side, remote: Remote, nowMs: Long): Merged {
        val docGone = remote.docs.mapNotNull { (id, d) -> d.goneAt?.let { id to it } }.toMap()
        val gone = later(local.gone, remote.list?.gone.orEmpty(), docGone)
        val hasBackup = remote.list != null
        val mine = (if (hasBackup) local.stations.filterNot { it.untouched } else local.stations).associateBy { it.id }
        val fallback = local.stations.filter { it.untouched }.associateBy { it.id }
        val entries = remote.list?.stations.orEmpty().associateBy { it.id }
        // The order: the account's, then what only this phone has; or, where the phone's was set by hand later, the
        // phone's, with what only the account has after it (Reed, 2026-12-22).
        val remoteIds = remote.list?.stations.orEmpty().map { it.id }
        val stationsOrderedAt = maxOf(local.stationsOrderedAt, remote.list?.stationsOrderedAt ?: 0)
        val order = if (local.stationsOrderedAt > (remote.list?.stationsOrderedAt ?: 0)) {
            (local.stations.map { it.id }.filter { it in mine || it in entries } + remoteIds).distinct()
        } else {
            (remoteIds + local.stations.map { it.id }.filter { it in mine }).distinct()
        }

        val listed = mutableListOf<ListEntry>()
        val held = mutableListOf<Station>()
        for (id in order) {
            val doc = remote.docs[id]?.station?.takeIf { it.id == id }
            val own = mine[id]
            val addedAt = maxOf(entries[id]?.addedAt ?: -1, doc?.addedAt ?: -1, own?.addedAt ?: -1)
            val deleted = gone[id]
            if (deleted != null && deleted >= addedAt) continue
            val station = when {
                own == null -> doc ?: fallback[id]
                doc == null -> own
                own.editedAt > doc.editedAt -> own
                else -> doc
            }
            listed += ListEntry(id, addedAt)
            if (station != null) held += station.copy(addedAt = addedAt)
        }

        val unpinned = later(local.unpinned, remote.list?.unpinned.orEmpty())
        val theirs = remote.list?.pins.orEmpty().associateBy { it.key }
        val ours = local.pins.associateBy { it.key }
        val remotePinsAt = remote.list?.pinsOrderedAt ?: 0
        val pinsOrderedAt = maxOf(local.pinsOrderedAt, remotePinsAt)
        val pinOrder = if (local.pinsOrderedAt > remotePinsAt) local.pins.map { it.key } + remote.list?.pins.orEmpty().map { it.key }
            else remote.list?.pins.orEmpty().map { it.key } + local.pins.map { it.key }
        val pins = pinOrder.distinct().mapNotNull { key ->
            val r = theirs[key]
            val l = ours[key]
            val at = maxOf(r?.at ?: -1, l?.at ?: -1)
            if ((unpinned[key] ?: -1) >= at) return@mapNotNull null
            // A tie keeps this phone's record: the same pin, with names as fresh as this phone has them.
            (if (l != null && l.at >= (r?.at ?: -1)) l else r!!).copy(at = at)
        }

        // The default boost message: the newer edit, whole; a tie keeps the account's.
        val remoteMessageAt = remote.list?.boostMessageAt ?: 0
        val (message, messageAt) = if (local.boostMessageAt > remoteMessageAt) local.boostMessage to local.boostMessageAt
            else (remote.list?.boostMessage ?: "") to remoteMessageAt
        // Auto boost's settings: the same, the newer change whole; a tie keeps the account's.
        val autoBoost = if ((local.autoBoost?.at ?: 0) > (remote.list?.autoBoost?.at ?: 0)) local.autoBoost else remote.list?.autoBoost

        val keepGone = gone.filterValues { nowMs - it < FORGET_AFTER_MS }
        val keepUnpinned = unpinned.filterValues { nowMs - it < FORGET_AFTER_MS }
        return Merged(
            ListDoc(listed, keepGone, pins, keepUnpinned, stationsOrderedAt, pinsOrderedAt, message, messageAt, autoBoost),
            Side(held, keepGone, pins, keepUnpinned, stationsOrderedAt, pinsOrderedAt, message, messageAt, autoBoost),
        )
    }

    /** Whether two lists say the same thing: the same stations, deletions, pins and unpins, a pin's names aside. */
    fun sameList(a: ListDoc, b: ListDoc): Boolean =
        a.stations == b.stations && a.gone == b.gone && a.unpinned == b.unpinned &&
            a.pins.map { it.key to it.at } == b.pins.map { it.key to it.at } &&
            a.stationsOrderedAt == b.stationsOrderedAt && a.pinsOrderedAt == b.pinsOrderedAt &&
            a.boostMessage == b.boostMessage && a.boostMessageAt == b.boostMessageAt && a.autoBoost == b.autoBoost

    /**
     * The check before anything is signed: every station the account's list holds is still held, or was deleted
     * after it was added. Nothing may leave the account by being left out.
     */
    fun dropsNothing(remote: ListDoc?, merged: ListDoc): Boolean {
        val kept = merged.stations.map { it.id }.toSet()
        return remote?.stations.orEmpty().all { e -> e.id in kept || (merged.gone[e.id] ?: -1) >= e.addedAt }
    }

    private val json = Json { encodeDefaults = true }

    /** A fingerprint of what the backup keeps from a side: whether the phone holds anything the account has not got. */
    fun fingerprint(side: Side): String {
        val text = json.encodeToString(ListSerializer(Station.serializer()), side.stations) + "\n" +
            json.encodeToString(MapSerializer(String.serializer(), Long.serializer()), side.gone.toSortedMap()) + "\n" +
            side.pins.joinToString(",") { "${it.key}@${it.at}" } + "\n" +
            json.encodeToString(MapSerializer(String.serializer(), Long.serializer()), side.unpinned.toSortedMap()) +
            // Only once a message was ever set, so a phone that never had one keeps the fingerprint it saved before.
            (if (side.boostMessageAt != 0L) "\n${side.boostMessageAt}:${side.boostMessage}" else "") +
            // The same for auto boost: nothing until its settings were first changed.
            (side.autoBoost?.takeIf { it.at != 0L }?.let { "\nauto ${it.at}:${it.on}:${it.sats}:${it.limit}" + (if (it.favoritesOnly) ":fav" else "") + (if (it.records) ":rec" else "") } ?: "")
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun later(vararg maps: Map<String, Long>): Map<String, Long> {
        val out = HashMap<String, Long>()
        for (m in maps) for ((k, v) in m) out[k] = maxOf(v, out[k] ?: Long.MIN_VALUE)
        return out
    }
}
