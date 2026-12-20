package social.onlyboosts.app.playback

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import social.onlyboosts.app.data.ChartRepository

/**
 * Whether the phone can reach OnlyBoosts right now: the answer to "is it this song's link, or the connection?"
 * when songs will not connect while Android says the phone is online (ConnectionTrouble).
 *
 * One HEAD for the site's robots.txt, a plain file that runs nothing on the site and reads no database (confirmed
 * with OB-web, 2026-12-20). Any answer at all means the connection works, whatever its status. A Wi-Fi sign-in page
 * cannot answer for OnlyBoosts over HTTPS, so it counts, rightly, as no connection. Asked only when songs have
 * failed, never on a timer, and the answer is never kept: an old "it works" is the mistake this exists to avoid.
 */
object ConnectionCheck {
    const val URL_PRODUCTION = "https://onlyboosts.social/robots.txt"

    suspend fun works(): Boolean = coroutineScope {
        val address = DebugAudio.checkUrl ?: URL_PRODUCTION
        // The wait is capped here: a name lookup on a broken connection can hang far longer than the timeouts below.
        withTimeoutOrNull(TOTAL_MS) { async(Dispatchers.IO) { head(address) }.await() } ?: false
    }

    private fun head(address: String): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(address).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("User-Agent", ChartRepository.USER_AGENT)
                // A fresh connection each time: a kept one could answer for a network the phone has left.
                setRequestProperty("Connection", "close")
            }
            conn.responseCode
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    private const val TIMEOUT_MS = 4_000
    private const val TOTAL_MS = 6_000L
}
