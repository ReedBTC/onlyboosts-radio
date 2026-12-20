package social.onlyboosts.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A problem report is read by someone else: nothing in it may be a secret or name a person. */
class ProblemReportTest {
    private val hex64 = "a".repeat(64)

    @Test fun `a wallet link never survives, whole or in part`() {
        val s = ProblemReport.scrub("Bad link nostr+walletconnect://$hex64?relay=wss://relay.example.invalid&secret=$hex64 given")
        assertEquals("Bad link [wallet link] given", s)
        assertFalse(ProblemReport.scrub("relay=wss://r.example.invalid&secret=$hex64").contains(hex64))
        assertEquals("secret=[removed]", ProblemReport.scrub("secret=hunter2"))
    }

    @Test fun `keys, ids, invoices and addresses are taken out`() {
        assertEquals("pubkey [hex] is unknown", ProblemReport.scrub("pubkey $hex64 is unknown"))
        assertEquals("[nostr id] cannot sign", ProblemReport.scrub("nsec1" + "q".repeat(58) + " cannot sign"))
        assertEquals("for [nostr id]", ProblemReport.scrub("for npub1" + "x".repeat(58)))
        assertEquals("pay [invoice] failed", ProblemReport.scrub("pay lnbc2500n1" + "p".repeat(200) + " failed"))
        assertEquals("zap [address] failed", ProblemReport.scrub("zap someone@getalby.example failed"))
        assertEquals("hash [hex]", ProblemReport.scrub("hash " + "0123456789abcdef".repeat(2)))
    }

    @Test fun `what says what went wrong is kept`() {
        val plain = "Index 5 out of bounds for length 3"
        assertEquals(plain, ProblemReport.scrub(plain))
        // A feed's or a song's guid is public and has dashes; it is not a key.
        val guid = "Key \"t917cba03-1f55-5b76-9d2e-0d3e5d0c2c11\" was already used"
        assertEquals(guid, ProblemReport.scrub(guid))
        assertEquals(301, ProblemReport.scrub("x".repeat(900)).length)
    }

    @Test fun `a trace holds the error, its cause and where each was, with the words scrubbed`() {
        val cause = IllegalStateException("no relay for $hex64")
        val text = ProblemReport.trace("main", RuntimeException("playlist failed", cause), at = 0L)
        assertTrue(text.contains("java.lang.RuntimeException: playlist failed"))
        assertTrue(text.contains("Caused by: java.lang.IllegalStateException: no relay for [hex]"))
        assertTrue(text.contains("    at social.onlyboosts.app.ProblemReportTest."))
        assertFalse(text.contains(hex64))
        assertTrue(text.lines().first().endsWith("thread main"))
    }

    @Test fun `Android's reason for a stop is said in plain words`() {
        assertEquals("crash", ProblemReport.reasonName(android.app.ApplicationExitInfo.REASON_CRASH))
        assertEquals("not responding", ProblemReport.reasonName(android.app.ApplicationExitInfo.REASON_ANR))
        assertEquals("closed by Android, short of memory", ProblemReport.reasonName(android.app.ApplicationExitInfo.REASON_LOW_MEMORY))
        assertEquals("the app was updated", ProblemReport.reasonName(16))
        assertEquals("reason 99", ProblemReport.reasonName(99))
        val line = ProblemReport.exitLine(0L, android.app.ApplicationExitInfo.REASON_CRASH, "crash", pssKb = 204800)
        assertTrue(line.endsWith(": crash (crash), using 200 MB"))
    }
}
