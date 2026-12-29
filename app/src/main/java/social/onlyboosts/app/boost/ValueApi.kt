package social.onlyboosts.app.boost

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.net.URLEncoder

/**
 * Who a song's boost pays: OnlyBoosts' `/api/value`, read ONCE PER BOOST, when the boost window opens, or once
 * for an auto boost when a song plays to its end with auto boost on (OB-web, 2026-12-29). Never per play otherwise,
 * never prefetched for a list, never cached for money: the D1 budget. The splits are taken exactly as the site's
 * `value-block.js#fromApiValue` takes them; no split is ever rewritten, merged or re-weighted here.
 */
object ValueApi {
    data class Splits(val recipients: List<Recipient>, val totalWeight: Double, val level: String)

    fun url(podcastGuid: String, itemGuid: String, feedUrl: String? = null): String {
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        val sb = StringBuilder("https://onlyboosts.social/api/value?podcastGuid=").append(enc(podcastGuid))
        if (!feedUrl.isNullOrEmpty()) sb.append("&feedUrl=").append(enc(feedUrl))
        sb.append("&guid=").append(enc(itemGuid))
        return sb.toString()
    }

    /** The site's `fromApiValue`: node and lnaddress splits with a positive weight; the routing pair whole or not at all. */
    fun parse(body: String): Splits? {
        val root = try { Json.parseToJsonElement(body) as? JsonObject } catch (e: Exception) { null } ?: return null
        val recips = ((root["value"] as? JsonObject)?.get("recipients") as? JsonArray) ?: return null
        val out = mutableListOf<Recipient>()
        for (el in recips) {
            val d = el as? JsonObject ?: continue
            val type = d.str("type")
            if (type != "node" && type != "lnaddress") continue
            val address = BoostRules.jsTrim(d.str("address") ?: "")
            val split = d.num("split")
            if (address.isEmpty() || split == null || !split.isFinite() || split <= 0) continue
            val ck = d.truthyString("customKey"); val cv = d.truthyString("customValue")
            out += Recipient(
                name = BoostRules.jsTrim(d.str("name") ?: ""), type = type, address = address, splitWeight = split,
                customKey = if (ck != null && cv != null) ck else null, customValue = if (ck != null && cv != null) cv else null,
            )
        }
        if (out.isEmpty()) return null
        val total = out.sumOf { it.splitWeight }
        if (total <= 0) return null
        return Splits(out, total, (root["level"] as? JsonPrimitive)?.contentOrNull?.ifEmpty { null } ?: "feed")
    }

    /** The splits, or null with the API's reason when nothing is payable. */
    class Answer(val splits: Splits?, val reason: String?)

    suspend fun fetch(http: HttpGet, podcastGuid: String, itemGuid: String, feedUrl: String? = null): Answer {
        val res = http.get(url(podcastGuid, itemGuid, feedUrl), 256 * 1024, 15_000)
        if (res.status !in 200..299 || res.body == null) throw Exception("Couldn’t load who this boost pays (${res.status}).")
        val reason = try { ((Json.parseToJsonElement(res.body) as? JsonObject)?.get("reason") as? JsonPrimitive)?.contentOrNull } catch (e: Exception) { null }
        return Answer(parse(res.body), reason)
    }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    /** JavaScript's Number(x) for a JSON number or a numeric string. */
    private fun JsonObject.num(k: String): Double? = (this[k] as? JsonPrimitive)?.let { p ->
        if (p.isString) BoostRules.jsNumber(p.content) else p.doubleOrNull
    }
    /** `d.customKey && …` then `String(d.customKey)`: a truthy primitive as its text. */
    private fun JsonObject.truthyString(k: String): String? {
        val p = this[k] as? JsonPrimitive ?: return null
        if (!Lnurl.jsTruthy(p as JsonElement)) return null
        return p.content
    }
}
