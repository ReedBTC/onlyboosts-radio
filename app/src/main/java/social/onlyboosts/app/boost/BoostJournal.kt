package social.onlyboosts.app.boost

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream

/**
 * The last boost's splits, written to disk on every change, synchronously, before the wallet is asked to pay.
 *
 * ⚠️ WHY IT EXISTS: Android may kill the app while a payment is out. Without this record the app would come
 * back not knowing a split had been sent, and nothing would stop the booster paying it again. With it, a split
 * that was PAYING when the process died comes back UNCERTAIN (never re-payable), with its payment hash, so
 * Check again can still ask the wallet what happened.
 *
 * Nothing secret is written: names, addresses, amounts, statuses and payment hashes. The message is not kept.
 */
class BoostJournal(private val file: File) {
    @Serializable
    data class Entry(
        val index: Int, val name: String, val type: String, val address: String, val sats: Long,
        val status: String, val paymentHash: String? = null, val verifyUrl: String? = null,
        val viaQr: Boolean = false, val selfReported: Boolean = false, val noInvoice: Boolean = false,
    )

    @Serializable
    data class Record(
        val uuid: String, val totalSats: Long, val showTitle: String, val songTitle: String,
        val savedAt: Long, val legs: List<Entry>,
    )

    private val json = Json { ignoreUnknownKeys = true }

    /** Synchronous and atomic (temp file, fsync, rename). A failure is reported, never swallowed silently. */
    @Synchronized
    fun write(boost: BoostIdentity, meta: BoostMeta, legs: List<Leg?>, now: Long = System.currentTimeMillis()): Boolean = try {
        val rec = Record(boost.uuid, boost.totalSats, meta.showTitle, meta.episodeTitle, now,
            legs.filterNotNull().map { l ->
                Entry(l.index, l.recipient.name, l.recipient.type, l.recipient.address, l.sats, l.status.name,
                    l.paymentHash, l.verifyUrl, l.viaQr, l.selfReported, l.noInvoice)
            })
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(json.encodeToString(Record.serializer(), rec).toByteArray())
            out.fd.sync()
        }
        tmp.renameTo(file)
    } catch (e: Exception) {
        false
    }

    @Synchronized
    fun read(): Record? = try {
        if (!file.exists()) null else json.decodeFromString(Record.serializer(), file.readText())
    } catch (e: Exception) {
        null
    }

    /**
     * The last boost as it should be shown after a restart: a split that was PAYING when the app died is
     * UNCERTAIN (it may have gone out); one still PENDING was never attempted and comes back FAILED.
     * Null when there is nothing left to resolve.
     */
    fun recover(): Record? {
        val rec = read() ?: return null
        val legs = rec.legs.map { e ->
            when (e.status) {
                // ⚠️ UNCERTAIN WITH OR WITHOUT A HASH: PAYING means the wallet may have it. Without a hash it
                // can't be looked up, but it still must never be re-paid.
                LegStatus.PAYING.name -> e.copy(status = LegStatus.UNCERTAIN.name)
                LegStatus.PENDING.name -> e.copy(status = LegStatus.FAILED.name, noInvoice = true)
                else -> e
            }
        }
        if (legs.none { it.status == LegStatus.UNCERTAIN.name }) return null
        return rec.copy(legs = legs)
    }

    @Synchronized
    fun clear() { file.delete() }

    companion object {
        const val FILE_NAME = "boost-journal.json"
    }
}
