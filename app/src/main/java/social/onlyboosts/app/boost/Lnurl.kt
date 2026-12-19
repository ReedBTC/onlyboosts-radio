package social.onlyboosts.app.boost

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import social.onlyboosts.app.data.ChartRepository
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * One GET with a bounded body, injectable so tests never reach a real Lightning server. `body` is null when
 * the response was over the cap. Throws only for a network fault or a timeout.
 */
fun interface HttpGet {
    suspend fun get(url: String, capBytes: Int, timeoutMs: Long): HttpGet.Response
    class Response(val status: Int, val body: String?)
}

/** The real one, over OkHttp, with the app's User-Agent and a streamed cap. Never logs a URL (they carry amounts and comments). */
object OkHttpGet : HttpGet {
    private val base = OkHttpClient.Builder().followRedirects(true).followSslRedirects(false).build()
    override suspend fun get(url: String, capBytes: Int, timeoutMs: Long): HttpGet.Response = withContext(Dispatchers.IO) {
        val client = base.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        val req = Request.Builder().url(url).header("User-Agent", ChartRepository.USER_AGENT).header("Accept", "application/json").build()
        client.newCall(req).execute().use { res ->
            val src = res.body?.source()
            var body: String? = null
            if (src != null) {
                val buf = okio.Buffer()
                var total = 0L
                var over = false
                while (true) {
                    val n = src.read(buf, 8192)
                    if (n == -1L) break
                    total += n
                    if (total > capBytes) { over = true; break }
                }
                body = if (over) null else buf.readUtf8()
            }
            HttpGet.Response(res.code, body)
        }
    }
}

/**
 * LNURL-pay and LUD-21, as the website's `boostagram.js` does them, less the CORS proxy (a native app needs
 * none; OB-web, 2026-12-12). The rules kept: a Lightning address must parse and its host must survive URL
 * normalisation; the callback must be https and belong to the address's domain (or the one exception);
 * bodies are capped; a 4xx is never retried; the recipient's own reason is kept verbatim and attributed;
 * and the invoice must demand exactly what this split asked for.
 */
class Lnurl(private val http: HttpGet = OkHttpGet) {
    class LnurlException(message: String, val status: Int? = null, val reason: String? = null) : Exception(message)

    data class Meta(val callback: String, val minSendable: Double, val maxSendable: Double, val commentAllowed: Int)
    data class Invoice(val pr: String, val verify: String?)

    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun getJsonOnce(url: String, label: String): JsonObject {
        val res = try { http.get(url, BODY_CAP, FETCH_TIMEOUT_MS) } catch (e: Exception) { throw LnurlException(label) }
        if (res.status !in 200..299) {
            val reason = errorReason(res.body)
            throw LnurlException(reason ?: "Request failed (${res.status})", res.status, reason)
        }
        val body = res.body ?: throw LnurlException("Response too large")
        val el = try { json.parseToJsonElement(body) } catch (e: Exception) { throw LnurlException("Response was not valid JSON") }
        return el as? JsonObject ?: throw LnurlException("Response was not an object")
    }

    /** One retry after 1.2 s for a network fault or a 5xx; never for a 4xx (the server already answered). */
    private suspend fun getJson(url: String, label: String): JsonObject = try {
        getJsonOnce(url, label)
    } catch (e: LnurlException) {
        if (e.status != null && e.status in 400..499) throw e
        delay(1200)
        getJsonOnce(url, label)
    }

    /** `{status:'ERROR',reason}`, `{error}`, `{message}`: 2 KB of body, 180 characters, control characters out. */
    private fun errorReason(body: String?): String? {
        if (body == null || body.toByteArray().size > ERROR_BODY_CAP) return null
        val o = try { json.parseToJsonElement(body) as? JsonObject } catch (e: Exception) { null } ?: return null
        val raw = listOf("reason", "error", "message").firstNotNullOfOrNull { k ->
            (o[k] as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotEmpty() }?.content
        } ?: return null
        val s = BoostRules.jsTrim(raw.replace(Regex("[\\u0000-\\u001f\\u007f]+"), " "))
        return s.substring(0, minOf(s.length, ERROR_MSG_CHARS)).ifEmpty { null }
    }

    suspend fun fetchMeta(lud16: String): Meta {
        if (!KeysendRules.LUD16_RE.matches(lud16)) throw LnurlException("Invalid lightning address format")
        val (name, domain) = lud16.split('@').let { it[0] to it[1] }
        val metaUrl = "https://$domain/.well-known/lnurlp/${encodeURIComponent(name)}"
        val host = try { URI(metaUrl).host } catch (e: Exception) { null }
        if (host == null || host.lowercase() != domain.lowercase()) throw LnurlException("Invalid lightning address host")
        val data = getJson(metaUrl, "lnurl-meta-timeout")
        val callback = (data["callback"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (callback == null || !callback.startsWith("https://")) throw LnurlException("LNURL metadata missing valid https callback URL")
        val cbHost = try { URI(callback).host?.lowercase() } catch (e: Exception) { null }
            ?: throw LnurlException("LNURL callback host check failed")
        val lud16Host = domain.lowercase()
        if (!callbackHostAllowed(lud16Host, cbHost)) {
            throw LnurlException("LNURL callback host check failed: callback host $cbHost does not belong to $lud16Host")
        }
        fun num(k: String) = (data[k] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull
        val min = num("minSendable"); val max = num("maxSendable")
        if (min == null || max == null) throw LnurlException("LNURL metadata missing min/maxSendable")
        val allowed = num("commentAllowed")?.toInt() ?: 0
        return Meta(callback, min, max, allowed)
    }

    suspend fun fetchInvoice(callback: String, amountMsats: Long, comment: String): Invoice {
        if (!callback.startsWith("https://")) throw LnurlException("LNURL callback must use HTTPS")
        val b = callback.toHttpUrlOrNull()?.newBuilder() ?: throw LnurlException("LNURL callback must use HTTPS")
        b.setQueryParameter("amount", amountMsats.toString())
        if (comment.isNotEmpty()) b.setQueryParameter("comment", comment)
        val data = getJson(b.build().toString(), "lnurl-invoice-timeout")
        if ((data["status"] as? JsonPrimitive)?.content == "ERROR") {
            val reason = (data["reason"] as? JsonPrimitive)?.content
            throw LnurlException(reason ?: "Unknown error from server", reason = reason)
        }
        val pr = (data["pr"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (pr == null || !pr.lowercase().startsWith("lnbc")) throw LnurlException("Invoice response missing valid bolt11 (pr field)")
        // ⚠️ THE INVOICE MUST DEMAND WHAT WE ASKED FOR. The wallet pays whatever the bolt11 says.
        val got = Bolt11.amountMsats(pr)
        if (got != null && got != amountMsats) {
            throw LnurlException("Invoice is for ${BoostRules.fmt(Math.round(got / 1000.0))} sats, not the ${BoostRules.fmt(Math.round(amountMsats / 1000.0))} this leg asked for.")
        }
        val verify = (data["verify"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return Invoice(pr, verify)
    }

    /**
     * LUD-21: 'settled' or 'unknown', NEVER a failure. `settled:false` means "not at the moment I asked",
     * and an invoice in flight answers exactly like one that will never land (2026-08-19's double payment).
     */
    suspend fun confirmSettled(verifyUrl: String?, paymentHash: String?, deadlineMs: Long, intervalMs: Long, attempts: Int = 0, now: () -> Long = System::currentTimeMillis): String {
        if (verifyUrl == null || !verifyUrl.startsWith("https://")) return "unknown"
        val until = if (deadlineMs > 0) now() + deadlineMs else null
        var i = 0
        while (i < attempts || (until != null && now() < until)) {
            try {
                val res = http.get(verifyUrl, BODY_CAP, 6000)
                if (res.status in 200..299 && res.body != null) {
                    val o = try { json.parseToJsonElement(res.body) as? JsonObject } catch (e: Exception) { null }
                    val settled = jsTruthy(o?.get("settled"))
                    if (settled) {
                        val pre = (o?.get("preimage") as? JsonPrimitive)?.takeIf { it.isString }?.content
                        if (paymentHash != null && !pre.isNullOrEmpty() && !preimageMatches(pre, paymentHash)) return "unknown"
                        return "settled"
                    }
                }
            } catch (e: Exception) { /* a blip: ask again */ }
            if (until != null && now() + intervalMs >= until) break
            if (until == null && i >= attempts - 1) break
            delay(intervalMs)
            i++
        }
        return "unknown"
    }

    companion object {
        const val FETCH_TIMEOUT_MS = 10_000L
        const val BODY_CAP = 64 * 1024
        const val ERROR_BODY_CAP = 2048
        const val ERROR_MSG_CHARS = 180
        /**
         * Which host a Lightning address's invoice request may go to: the site's rule, ported as written
         * (login-widget/src/lib/callbackHost.js; functions/api/lnurl.js restates it). The callback must be the
         * address's own domain or a subdomain of it, so a compromised address server cannot send the request to an
         * arbitrary host. Two exceptions, each exact-match, kept equal to the site's lists:
         * - [CALLBACK_HOST_ALLOWLIST]: one address domain whose provider issues invoices from a second domain of
         *   its own (Wallet of Satoshi).
         * - [CALLBACK_HOSTS_ANY_DOMAIN]: providers that host Lightning addresses for other people's domains. The
         *   member copies the provider's .well-known document onto their own domain, so the callback is the
         *   provider's (2026-12-19: an address on its owner's domain serving Alby's document, callback on
         *   getalby.com, failed here and on the site while other apps paid it). No recipient changes: the invoice
         *   is the one the address's own document asks for.
         * Add a provider only after checking it really serves invoices from that host, and on the site too.
         */
        val CALLBACK_HOST_ALLOWLIST = mapOf("walletofsatoshi.com" to listOf("livingroomofsatoshi.com"))
        val CALLBACK_HOSTS_ANY_DOMAIN = listOf("getalby.com")

        /** True when an address on [lud16Host] may ask [cbHost] for its invoice (callbackHost.js#callbackHostAllowed). */
        fun callbackHostAllowed(lud16Host: String?, cbHost: String?): Boolean {
            val domain = lud16Host.orEmpty().lowercase()
            val host = cbHost.orEmpty().lowercase()
            if (domain.isEmpty() || host.isEmpty()) return false
            if (host == domain || host.endsWith(".$domain")) return true
            if (host in (CALLBACK_HOST_ALLOWLIST[domain] ?: emptyList())) return true
            return host in CALLBACK_HOSTS_ANY_DOMAIN
        }

        fun encodeURIComponent(s: String): String =
            URLEncoder.encode(s, "UTF-8").replace("+", "%20").replace("%21", "!").replace("%27", "'")
                .replace("%28", "(").replace("%29", ")").replace("%7E", "~")

        /** JavaScript truthiness of a JSON value: true, a non-zero number, a non-empty string, any object. */
        fun jsTruthy(el: kotlinx.serialization.json.JsonElement?): Boolean = when (el) {
            null, is kotlinx.serialization.json.JsonNull -> false
            is JsonPrimitive -> if (el.isString) el.content.isNotEmpty() else el.content == "true" || (el.doubleOrNull?.let { it != 0.0 && !it.isNaN() } ?: false)
            else -> true
        }

        fun preimageMatches(preimageHex: String, hashHex: String): Boolean {
            val re = Regex("^[0-9a-f]{64}$", RegexOption.IGNORE_CASE)
            if (!re.matches(preimageHex) || !re.matches(hashHex)) return false
            return sha256Hex(preimageHex) == hashHex.lowercase()
        }

        /** SHA-256 of hex bytes, hex out: a keysend's payment hash from the preimage the app chose. */
        fun sha256Hex(hex: String): String {
            val bytes = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
            return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        }
    }
}

/**
 * The keysend upgrade's lookup: `/.well-known/keysend/<name>` read directly (OB-web, 2026-12-12; the site
 * proxies only because of CORS). The rules that keep it from costing a payment live in the engine: the
 * wallet is asked first, and a clean decline falls back to the invoice.
 */
class KeysendLookup(private val http: HttpGet = OkHttpGet, private val now: () -> Long = System::currentTimeMillis) {
    private class Hit(val value: KeysendRules.Target?, val expires: Long)
    private val cache = HashMap<String, Hit>()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun lookup(address: String): KeysendRules.Target? {
        val parts = address.split('@')
        if (parts.size != 2 || parts[0].isEmpty() || parts[1].isEmpty()) return null
        if (KeysendRules.isLnurlOnlyAddress(address)) return null
        val key = address.lowercase()
        synchronized(cache) { cache[key]?.takeIf { it.expires > now() }?.let { return it.value } }
        val value = try { fetch(address) } catch (e: Exception) { null }
        synchronized(cache) { cache[key] = Hit(value, now() + if (value != null) HIT_TTL_MS else MISS_TTL_MS) }
        return value
    }

    private suspend fun fetch(raw: String): KeysendRules.Target? {
        // keysend.js#parseAddress: lowercase, one @, a real hostname that survives URL parsing.
        val addr = BoostRules.jsTrim(raw).lowercase()
        if (addr.isEmpty() || addr.length > 256 || addr.indexOf('@') != addr.lastIndexOf('@')) return null
        if (!KeysendRules.LUD16_RE.matches(addr)) return null
        val (name, host) = addr.split('@').let { it[0] to it[1] }
        val url = "https://$host/.well-known/keysend/${Lnurl.encodeURIComponent(name)}"
        if (try { URI(url).host } catch (e: Exception) { null } != host) return null
        val res = http.get(url, Lnurl.BODY_CAP, FETCH_TIMEOUT_MS)
        if (res.status !in 200..299 || res.body == null) return null
        val o = try { json.parseToJsonElement(res.body) as? JsonObject } catch (e: Exception) { null } ?: return null
        fun prim(e: JsonObject, k: String) = (e[k] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content
        fun entry(e: JsonObject) = KeysendRules.Entry(prim(e, "customKey"), prim(e, "customValue"))
        val pk = listOf("pubkey", "destination", "nodeId").firstNotNullOfOrNull { k -> o[k]?.takeIf { it !is kotlinx.serialization.json.JsonNull } }
        val pubkey = (pk as? JsonPrimitive)?.takeIf { it.isString }?.content
        val customData = (o["customData"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::entry) }
        return KeysendRules.parse((o["status"] as? JsonPrimitive)?.content, pubkey, customData, entry(o))
    }

    companion object {
        const val FETCH_TIMEOUT_MS = 4_500L
        const val HIT_TTL_MS = 6 * 60 * 60 * 1000L
        const val MISS_TTL_MS = 15 * 60 * 1000L
    }
}
