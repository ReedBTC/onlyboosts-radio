package social.onlyboosts.app.boost

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * The member's own preset amounts in the boost window, the website's `assets/js/boost-amounts.js`
 * (branch boost-amounts, agreed with OB-web 2026-12-12): one to twelve distinct whole numbers of sats,
 * 21 to 5,000,000, ascending; a list with anything invalid is ignored whole.
 *
 * ⚠️ THIS DEVICE'S COPY ONLY, FOR NOW. The list follows the account through `onlyboosts:settings`, but
 * OB-web asked that the app not write that event until the site's branch is on main. Until then the app
 * reads the event's list (read-only) and keeps its own edits on the phone, per account.
 */
object BoostAmounts {
    val DEFAULTS = listOf(100L, 333L, 420L, 2100L, 3333L, 6969L)
    const val MIN = 21L
    const val MAX = 5_000_000L
    const val MAX_COUNT = 12

    /** A valid list in canonical form, or null. Never partly kept. */
    fun clean(v: List<Long>?): List<Long>? {
        if (v == null) return null
        if (!v.all { it in MIN..MAX }) return null
        val out = v.distinct().sorted()
        return if (out.size in 1..MAX_COUNT) out else null
    }

    /** From JSON: whole numbers only (1.5 is refused, as Number.isInteger refuses it). */
    fun cleanJson(v: Any?): List<Long>? {
        if (v !is JsonArray) return null
        val nums = v.map { el ->
            val p = el as? JsonPrimitive ?: return null
            if (p.isString) return null
            p.longOrNull ?: return null
        }
        return clean(nums)
    }

    sealed interface AddResult
    data class Added(val amounts: List<Long>) : AddResult
    data class Refused(val error: String) : AddResult

    fun add(list: List<Long>, text: String): AddResult {
        val t = BoostRules.jsTrim(text)
        if (t.isEmpty()) return Refused("Type an amount to add.")
        if (list.size >= MAX_COUNT) return Refused("$MAX_COUNT is the max. Remove one to add another.")
        if (!Regex("^\\d+$").matches(t)) return Refused("\"$t\" is not a whole number of sats.")
        val n = t.toBigInteger()
        if (n < MIN.toBigInteger()) return Refused("Each amount must be at least $MIN sats.")
        if (n > MAX.toBigInteger()) return Refused("Each amount must be at most ${BoostRules.fmt(MAX)} sats.")
        val v = n.toLong()
        if (v in list) return Refused("${BoostRules.fmt(v)} is already on your list.")
        return Added((list + v).sorted())
    }

    private const val PREFS = "boost_amounts"
    private fun key(pubkey: String) = "ob-boost-amounts:$pubkey"

    /** The amounts the boost window shows: this account's, else the settings event's, else the defaults. */
    fun load(context: Context, pubkey: String?, fromSettings: List<Long>? = null): List<Long> {
        if (pubkey.isNullOrEmpty()) return DEFAULTS
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key(pubkey), null)
        val mine = raw?.let { runCatching { cleanJson(Json.parseToJsonElement(it)) }.getOrNull() }
        return mine ?: clean(fromSettings) ?: DEFAULTS
    }

    fun store(context: Context, pubkey: String?, amounts: List<Long>): List<Long>? {
        val c = clean(amounts) ?: return null
        if (pubkey.isNullOrEmpty()) return null
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(key(pubkey), c.joinToString(",", "[", "]")).apply()
        return c
    }
}
