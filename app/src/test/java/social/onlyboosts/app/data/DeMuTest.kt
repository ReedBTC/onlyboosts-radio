package social.onlyboosts.app.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import social.onlyboosts.app.boost.HttpGet

class DeMuTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Web(var status: Int = 200, var body: String? = """{"fetched_at":1,"source":"x","count":2,"feeds":["AAA-1"," bbb-2 "]}""") : HttpGet {
        var calls = 0
        override suspend fun get(url: String, capBytes: Int, timeoutMs: Long): HttpGet.Response {
            calls++
            return HttpGet.Response(status, body)
        }
    }

    private var clock = 1_000_000L
    private fun demu(web: Web) = DeMu(java.io.File(tmp.root, "demu.json"), web, "https://ob.invalid") { clock }

    @Test fun readsTheListLowercasedAndKeepsItADay() = runBlocking {
        val web = Web()
        assertEquals(setOf("aaa-1", "bbb-2"), demu(web).feeds())
        clock += DeMu.MAX_AGE_MS - 1
        assertEquals(setOf("aaa-1", "bbb-2"), demu(web).feeds())
        assertEquals(1, web.calls)
        clock += 1
        demu(web).feeds()
        assertEquals(2, web.calls)
    }

    @Test fun aBadAnswerNeverReplacesTheCopy() = runBlocking {
        val web = Web()
        demu(web).feeds()
        clock += DeMu.MAX_AGE_MS
        for ((status, body) in listOf(503 to """{"error":"x"}""", 200 to """{"feeds":[]}""", 200 to "not json", 200 to null)) {
            web.status = status; web.body = body
            assertEquals(setOf("aaa-1", "bbb-2"), demu(web).feeds())
        }
    }

    @Test fun noCopyAndNoAnswerIsNull() = runBlocking {
        assertNull(demu(Web(status = 503, body = """{"error":"x"}""")).feeds())
    }

    @Test fun holdsComparesLowercased() {
        val song = Song(
            itemGuid = "i", albumGuid = "AAA-1", title = "t", artist = "a", album = "al", artUrl = null,
            audioUrl = "https://example.invalid/1.mp3", sats = 0, boosts = 0, boosters = 0,
        )
        assertEquals(true, DeMu.holds(setOf("aaa-1"), song))
        assertEquals(false, DeMu.holds(setOf("bbb-2"), song))
    }
}
