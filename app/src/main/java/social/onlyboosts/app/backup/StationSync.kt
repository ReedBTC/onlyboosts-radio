package social.onlyboosts.app.backup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import social.onlyboosts.app.favorites.FavoritesWriter
import social.onlyboosts.app.nostr.NostrEvent
import social.onlyboosts.app.nostr.RelayReader

/**
 * One backup: read the account's notes, merge them with the phone's ([BackupMerge]), and write back what the
 * account lacks. The favorites writer's guards, where they apply:
 *
 * - **No write after a read that cannot be believed** (too few relays answered), nor over a note this signer
 *   cannot open, nor over one a newer version of the app wrote.
 * - **Nothing leaves the account by being left out** ([BackupMerge.dropsNothing]), checked before anything is signed.
 * - Every note is checked for size before it is signed (OB-web's 40,960-byte plaintext), sealed exactly (opened
 *   again where the signer can), signed as its template says, and counted saved only on a relay's OK.
 * - Each station's note goes before the list, so the list never names a station that was never written.
 */
class StationSync(private val deps: Deps) {

    class Deps(
        val pubkey: String,
        val signer: FavoritesWriter.Signer,
        /** The newest of each `d` asked for. */
        val read: suspend (dTags: List<String>) -> RelayReader.Each,
        val publish: suspend (NostrEvent) -> FavoritesWriter.PublishResult,
        /** What notes this phone has opened, so an unchanged note never asks the signer again. */
        val opened: Opened,
        val nowMs: () -> Long = System::currentTimeMillis,
        val verify: (NostrEvent) -> Boolean = { it.verify() },
        /** Whether the signer may be put on screen to open a note (the listener just logged in or changed something). */
        val prompt: Boolean = false,
        val signerTimeoutMs: Long = FavoritesWriter.SIGNER_TIMEOUT_MS,
        /**
         * The first backup since a login. If the account already has a backup, it replaces what the phone holds
         * (Reed, 2026-12-21: a returning listener who looked around logged out first must not get a second copy of
         * everything); what the listener made here comes back in [Result.setAside].
         */
        val freshLogin: Boolean = false,
    )

    /** The plaintext of the note last opened under each `d`, by its event id. */
    interface Opened {
        fun get(d: String, eventId: String): String?
        fun put(d: String, eventId: String, plaintext: String)
    }

    enum class Status {
        /** Everything the account lacked was saved. */
        SAVED,
        /** The account already had everything. */
        UNCHANGED,
        /** Too few relays answered: nothing read is believed, nothing written. */
        DEGRADED,
        /** A note could not be opened (the signer said no, or was not there to ask): nothing written. */
        LOCKED,
        /** A newer version of the app wrote the backup: nothing read from it, nothing written over it. */
        NEWER,
        /** The signer would not seal or sign. */
        SIGNER,
        /** Some notes reached no relay, or were too big; the rest were saved. */
        PARTLY,
        /** The check before signing failed: something would have left the account unasked. Nothing written. */
        GUARD,
        ERROR,
    }

    data class Result(
        val status: Status,
        /** What the phone should hold now; null when nothing read could be used. */
        val merged: BackupMerge.Merged? = null,
        /** Stations too big to back up, by id. */
        val tooBig: List<String> = emptyList(),
        /** Notes that reached no relay. */
        val unsent: Int = 0,
        /** The account's backup replaced the phone's stations and pins ([Deps.freshLogin]). */
        val replaced: Boolean = false,
        /** Then: the stations the listener made on this phone before logging in, which the account does not hold. */
        val setAside: List<social.onlyboosts.app.radio.Station> = emptyList(),
    )

    suspend fun run(local: BackupMerge.Side): Result = try {
        cycle(local)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result(Status.ERROR)
    }

    private sealed interface Read<out T> {
        data class Ok<T>(val doc: T) : Read<T>
        data class Stop(val status: Status) : Read<Nothing>
    }

    private suspend fun cycle(local: BackupMerge.Side): Result {
        val listRead = deps.read(listOf(BackupDocs.LIST_D))
        if (!listRead.trusted) return Result(Status.DEGRADED)
        val listEvent = listRead.events[BackupDocs.LIST_D]
        val list: ListDoc? = listEvent?.let { ev ->
            when (val r = open(ev, BackupDocs.LIST_D) { BackupDocs.decodeList(it) }) {
                is Read.Ok -> r.doc
                is Read.Stop -> return Result(r.status)
            }
        }

        val replacing = deps.freshLogin && list != null
        val phone = local
        @Suppress("NAME_SHADOWING")
        // The account's default boost message replaces the phone's too, unless the account has none.
        val keepMessage = list?.boostMessageAt == 0L
        // Auto boost's settings likewise: the account's, unless it has none.
        val keepAutoBoost = (list?.autoBoost?.at ?: 0L) == 0L
        val local = if (replacing) BackupMerge.Side(
            emptyList(), emptyMap(), emptyList(), emptyMap(),
            boostMessage = if (keepMessage) local.boostMessage else "", boostMessageAt = if (keepMessage) local.boostMessageAt else 0,
            autoBoost = if (keepAutoBoost) local.autoBoost else null,
        ) else local
        val ids = (list?.stations.orEmpty().map { it.id } + local.stations.map { it.id } + local.gone.keys).distinct()
        val docEvents = HashMap<String, NostrEvent>()
        val docs = HashMap<String, StationDoc>()
        if (ids.isNotEmpty()) {
            val each = deps.read(ids.map(BackupDocs::stationD))
            if (!each.trusted) return Result(Status.DEGRADED)
            for ((d, ev) in each.events) {
                val id = BackupDocs.idOf(d) ?: continue
                when (val r = open(ev, d) { BackupDocs.decodeStation(it, id) }) {
                    is Read.Ok -> { docs[id] = r.doc; docEvents[id] = ev }
                    is Read.Stop -> return Result(r.status)
                }
            }
        }

        val merged0 = BackupMerge.merge(local, BackupMerge.Remote(list, docs), deps.nowMs())
        if (!BackupMerge.dropsNothing(list, merged0.list)) return Result(Status.GUARD)
        val setAside = if (!replacing) emptyList() else phone.stations.filter { s -> !s.untouched && merged0.side.stations.none { it.id == s.id } }
        return writeBack(merged0, list, listEvent, docs, docEvents).copy(replaced = replacing, setAside = setAside)
    }

    private suspend fun writeBack(
        merged: BackupMerge.Merged,
        list: ListDoc?,
        listEvent: NostrEvent?,
        docs: Map<String, StationDoc>,
        docEvents: Map<String, NostrEvent>,
    ): Result {
        // What the account lacks: each station as merged, where its note says otherwise; a deleted station's note,
        // where it still holds the station or the account's list still named it; then the list.
        val writes = mutableListOf<Triple<String, String, String>>() // d, alt, plaintext
        val tooBig = mutableListOf<String>()
        for (s in merged.side.stations) {
            if (docs[s.id]?.station == s) continue
            val text = BackupDocs.encodeStation(StationDoc(station = s))
            if (BackupDocs.bytes(text) > BackupDocs.MAX_PLAINTEXT) tooBig += s.id
            else writes += Triple(BackupDocs.stationD(s.id), BackupDocs.ALT_STATION, text)
        }
        val listedBefore = list?.stations.orEmpty().map { it.id }.toSet()
        for ((id, at) in merged.list.gone) {
            val doc = docs[id]
            val stale = doc?.station != null || (doc == null && id in listedBefore)
            if (stale && BackupDocs.idOf(BackupDocs.stationD(id)) != null) {
                writes += Triple(BackupDocs.stationD(id), BackupDocs.ALT_STATION, BackupDocs.encodeStation(StationDoc(goneAt = at)))
            }
        }
        // A station too big to back up stays off the list too, so no other phone waits for a note that never comes.
        val listToWrite = merged.list.copy(stations = merged.list.stations.filterNot { e -> e.id in tooBig && e.id !in listedBefore })
        if (list == null || !BackupMerge.sameList(list, listToWrite)) {
            val text = BackupDocs.encodeList(listToWrite)
            if (BackupDocs.bytes(text) > BackupDocs.MAX_PLAINTEXT) return Result(Status.PARTLY, merged, tooBig = tooBig + LIST_TOO_BIG)
            writes += Triple(BackupDocs.LIST_D, BackupDocs.ALT_LIST, text)
        }
        if (writes.isEmpty()) return Result(if (tooBig.isEmpty()) Status.UNCHANGED else Status.PARTLY, merged, tooBig)

        var unsent = 0
        for ((d, alt, text) in writes) {
            val prev = if (d == BackupDocs.LIST_D) listEvent else BackupDocs.idOf(d)?.let { docEvents[it] }
            when (write(d, alt, text, prev)) {
                Written.SAVED -> {}
                Written.UNSENT -> unsent++
                Written.SIGNER -> return Result(Status.SIGNER, merged, tooBig, unsent)
            }
        }
        return Result(if (unsent == 0 && tooBig.isEmpty()) Status.SAVED else Status.PARTLY, merged, tooBig, unsent)
    }

    private fun accepts(ev: NostrEvent, d: String) = ev.kind == BackupDocs.KIND && ev.pubkey == deps.pubkey &&
        ev.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1) == d && try { deps.verify(ev) } catch (e: Exception) { false }

    /** Opens a note: the phone's copy when this exact event was opened before, else the signer. */
    private suspend fun <T> open(ev: NostrEvent, d: String, decode: (String) -> BackupDocs.Opened<T>): Read<T> {
        if (!accepts(ev, d) || ev.content.isEmpty()) return Read.Stop(Status.LOCKED)
        val plain = deps.opened.get(d, ev.id) ?: try {
            withTimeout(deps.signerTimeoutMs) { deps.signer.decrypt(ev.content, prompt = deps.prompt) }
        } catch (e: TimeoutCancellationException) {
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return Read.Stop(Status.LOCKED)
        return when (val o = decode(plain)) {
            is BackupDocs.Opened.Doc -> { deps.opened.put(d, ev.id, plain); Read.Ok(o.doc) }
            BackupDocs.Opened.Newer -> Read.Stop(Status.NEWER)
            BackupDocs.Opened.Bad -> Read.Stop(Status.LOCKED)
        }
    }

    private enum class Written { SAVED, UNSENT, SIGNER }

    private suspend fun write(d: String, alt: String, plaintext: String, prev: NostrEvent?): Written {
        val signer = deps.signer
        val nowS = deps.nowMs() / 1000
        val createdAt = maxOf(nowS, (prev?.createdAt ?: 0) + 1)
        val content = try {
            withTimeout(deps.signerTimeoutMs) { signer.encrypt(plaintext) }
        } catch (e: TimeoutCancellationException) {
            null
        } ?: return Written.SIGNER
        if (!FavoritesWriter.sealsExactly(signer, content, plaintext, deps.signerTimeoutMs)) return Written.SIGNER
        val template = FavoritesWriter.Template(BackupDocs.KIND, listOf(listOf("d", d), listOf("alt", alt)), content, createdAt)
        val signed = try {
            withTimeout(deps.signerTimeoutMs) { signer.sign(template) }
        } catch (e: TimeoutCancellationException) {
            null
        } ?: return Written.SIGNER
        if (!accepts(signed, d) || signed.tags != template.tags || signed.content != content || signed.createdAt != createdAt) {
            return Written.SIGNER
        }
        val sent = deps.publish(signed)
        if (!sent.landed) return Written.UNSENT
        deps.opened.put(d, signed.id, plaintext)
        return Written.SAVED
    }

    companion object {
        /** In [Result.tooBig] when the list itself is too big to back up. */
        const val LIST_TOO_BIG = ":list"
    }
}
