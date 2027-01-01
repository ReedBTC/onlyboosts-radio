package social.onlyboosts.app.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import social.onlyboosts.app.data.Pin
import social.onlyboosts.app.radio.Station
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * The backup's notes (Reed, 2026-12-21: stations and pins follow the account to a new phone). Each is a kind 30078,
 * NIP-44 to the member's own key, with only a `d` and an `alt` tag (agreed with OB-web the same day):
 *
 * - `onlyboosts:stations`: which stations there are ([ListEntry], in order), which were deleted and when, Home's
 *   pins, and which were unpinned and when, and the default boost message ([ListDoc]);
 * - `onlyboosts:station:<id>`: one station ([StationDoc]), or, once deleted, when (a tombstone, so a reader that
 *   misses the list never brings it back).
 *
 * The plaintext is a JSON object, `{"v":1,"z":"…"}`, never a bare array: the website's decrypt gates open only an
 * array of string arrays (its favorites) or its settings `d`, so its page script can never read these. `z` is the
 * document's JSON, gzipped and base64'd, which lets a station hold about 200 songs added one at a time.
 */
object BackupDocs {
    const val KIND = 30078
    const val LIST_D = "onlyboosts:stations"
    const val STATION_D = "onlyboosts:station:"
    const val VERSION = 1
    /**
     * relay.onlyboosts.social takes events of at most 65,536 bytes; NIP-44's padding and base64 bring a 40,960-byte
     * plaintext to 54,704 characters and a 40,961-byte one past the limit (OB-web, 2026-12-21).
     */
    const val MAX_PLAINTEXT = 40_960
    const val ALT_LIST = "OnlyBoosts Radio stations (encrypted)"
    const val ALT_STATION = "OnlyBoosts Radio station (encrypted)"

    private val idPattern = Regex("[A-Za-z0-9_-]{1,40}")

    fun stationD(id: String) = STATION_D + id

    /** The station id a `d` names, or null when it names no station this app could have made. */
    fun idOf(d: String): String? = d.removePrefix(STATION_D).takeIf { d.startsWith(STATION_D) && idPattern.matches(it) }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }

    fun encodeList(doc: ListDoc): String = seal(json.encodeToString(ListDoc.serializer(), doc))
    fun encodeStation(doc: StationDoc): String = seal(json.encodeToString(StationDoc.serializer(), doc))

    /** What a plaintext held: the document, or that a newer version wrote it, or that it is not one at all. */
    sealed interface Opened<out T> {
        data class Doc<T>(val doc: T) : Opened<T>
        /** Written by a newer version of the app: read nothing from it and never write over it. */
        data object Newer : Opened<Nothing>
        data object Bad : Opened<Nothing>
    }

    fun decodeList(plaintext: String): Opened<ListDoc> = open(plaintext) { body ->
        val doc = json.decodeFromString(ListDoc.serializer(), body)
        if (doc.stations.any { !idPattern.matches(it.id) }) null else doc
    }

    /** [id]: the station its `d` names; a document about any other station is not this one's. */
    fun decodeStation(plaintext: String, id: String): Opened<StationDoc> = open(plaintext) { body ->
        val doc = json.decodeFromString(StationDoc.serializer(), body)
        when {
            doc.station != null && doc.station.id != id -> null
            doc.station == null && doc.goneAt == null -> null
            else -> doc
        }
    }

    fun bytes(plaintext: String) = plaintext.toByteArray(Charsets.UTF_8).size

    private fun seal(body: String): String {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(body.toByteArray(Charsets.UTF_8)) }
        return buildJsonObject {
            put("v", VERSION)
            put("z", Base64.getEncoder().encodeToString(out.toByteArray()))
        }.toString()
    }

    private fun <T> open(plaintext: String, parse: (String) -> T?): Opened<T> = try {
        val o = Json.parseToJsonElement(plaintext) as JsonObject
        val v = (o["v"] as JsonPrimitive).content.toInt()
        if (v > VERSION) Opened.Newer
        else {
            val z = (o["z"] as JsonPrimitive).content
            val body = GZIPInputStream(ByteArrayInputStream(Base64.getDecoder().decode(z))).use { it.readBytes() }
                .toString(Charsets.UTF_8)
            parse(body)?.let { Opened.Doc(it) } ?: Opened.Bad
        }
    } catch (e: Exception) {
        Opened.Bad
    }
}

/** A station on the list, and when it was last added (made, or brought back after a delete). */
@Serializable
data class ListEntry(val id: String, val addedAt: Long)

@Serializable
data class ListDoc(
    val stations: List<ListEntry> = emptyList(),
    /** Stations deleted, with when; one is gone while it was deleted after it was last added. */
    val gone: Map<String, Long> = emptyMap(),
    val pins: List<Pin> = emptyList(),
    /** Pins taken off Home, by key, with when. */
    val unpinned: Map<String, Long> = emptyMap(),
    /**
     * When the listener last put the stations in an order by hand (Reed, 2026-12-22: Home is reordered by dragging);
     * 0 for never. The newer order wins, whole. Versions before this one leave it out and keep the account's order.
     */
    val stationsOrderedAt: Long = 0,
    /** The same, for the pins. */
    val pinsOrderedAt: Long = 0,
    /** The default boost message (Reed, 2026-12-22); empty for none. Versions before this one leave it out. */
    val boostMessage: String = "",
    /** When it was last set (milliseconds), 0 for never; the newer one wins. */
    val boostMessageAt: Long = 0,
    /** Auto boost's settings ([AutoBoostDoc]); absent until the listener first changes them. */
    val autoBoost: AutoBoostDoc? = null,
)

/**
 * Auto boost's settings (Reed, 2026-12-29: "add the auto boost settings to the Nostr backup"): on or off, the sats a
 * song, the daily limit, and when the listener last changed any of them (milliseconds); the newer change wins, whole.
 * The day's running total stays on each phone. Versions before this one leave it out.
 */
@Serializable
data class AutoBoostDoc(
    val on: Boolean = false,
    val sats: Long = social.onlyboosts.app.boost.AutoBoostRules.DEFAULT_SATS,
    val limit: Long = social.onlyboosts.app.boost.AutoBoostRules.DEFAULT_DAILY_LIMIT,
    val at: Long = 0,
    /** Only My Favorites (2026-12-30); absent while off, and in what older versions wrote. */
    val favoritesOnly: Boolean = false,
    /** Auto Boosts on Nostr (2027-01-01); absent while off, and in what older versions wrote. */
    val records: Boolean = false,
)

/** One station's note: the station, or, once it was deleted, when. */
@Serializable
data class StationDoc(val station: Station? = null, val goneAt: Long? = null)
