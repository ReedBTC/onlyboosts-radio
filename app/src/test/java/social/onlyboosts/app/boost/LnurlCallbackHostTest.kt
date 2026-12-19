package social.onlyboosts.app.boost

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The site's cases (scripts/test-lnurl-callback.mjs, 2026-12-19), address host to callback host. */
class LnurlCallbackHostTest {
    private val cases = listOf(
        Triple("getalby.com", "getalby.com", true),
        Triple("example.com", "example.com", true),
        Triple("example.com", "pay.example.com", true),
        Triple("EXAMPLE.com", "Pay.Example.COM", true),
        Triple("walletofsatoshi.com", "livingroomofsatoshi.com", true),
        Triple("example.com", "livingroomofsatoshi.com", false),
        Triple("phafe.com", "getalby.com", true),
        Triple("example.org", "getalby.com", true),
        Triple("phafe.com", "getalby.com.evil.com", false),
        Triple("phafe.com", "evilgetalby.com", false),
        Triple("phafe.com", "api.getalby.com", false),
        Triple("phafe.com", "evil.com", false),
        Triple("phafe.com", "phafe.com.evil.com", false),
        Triple("phafe.com", "notphafe.com", false),
        Triple("example.com", "example.com.", false),
        Triple("", "getalby.com", false),
        Triple("phafe.com", "", false),
    )

    @Test
    fun theSitesCases() {
        for ((lud16Host, cbHost, want) in cases) {
            assertEquals("$lud16Host -> $cbHost", want, Lnurl.callbackHostAllowed(lud16Host, cbHost))
        }
        assertEquals(false, Lnurl.callbackHostAllowed(null, "getalby.com"))
        assertEquals(false, Lnurl.callbackHostAllowed("phafe.com", null))
    }

    private fun lnurl(callback: String) = Lnurl { url, _, _ ->
        assertTrue(url, url.startsWith("https://phafe.com/.well-known/lnurlp/"))
        HttpGet.Response(200, """{"callback":"$callback","minSendable":1000,"maxSendable":100000000,"commentAllowed":255,"tag":"payRequest"}""")
    }

    @Test
    fun anAddressOnItsOwnDomainServingAlbysDocumentIsAccepted() = runBlocking {
        val meta = Lnurl { _, _, _ ->
            HttpGet.Response(200, """{"callback":"https://getalby.com/lnurlp/someone/callback","minSendable":1000,"maxSendable":100000000,"commentAllowed":255,"tag":"payRequest"}""")
        }.fetchMeta("someone@phafe.com")
        assertEquals("https://getalby.com/lnurlp/someone/callback", meta.callback)
    }

    @Test
    fun aCallbackOnAnUnvouchedHostIsStillRefused() = runBlocking {
        for (cb in listOf("https://api.getalby.com/lnurlp/x/callback", "https://getalby.com.evil.com/cb", "https://evil.com/cb")) {
            try {
                lnurl(cb).fetchMeta("someone@phafe.com")
                fail("accepted $cb")
            } catch (e: Lnurl.LnurlException) {
                assertTrue(e.message!!, e.message!!.startsWith("LNURL callback host check failed"))
            }
        }
    }
}
