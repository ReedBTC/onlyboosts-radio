package social.onlyboosts.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import social.onlyboosts.app.boost.BoostPhase
import social.onlyboosts.app.boost.BoostState
import social.onlyboosts.app.boost.Leg
import social.onlyboosts.app.boost.LegStatus
import social.onlyboosts.app.boost.Recipient
import social.onlyboosts.app.boost.ShareState

class BoostStatusTest {
    private fun leg(i: Int, status: LegStatus) = Leg(i, Recipient("R$i", "lnaddress", "r$i@example.test", 1.0), 10, status)

    private fun state(phase: BoostPhase, vararg legs: LegStatus, share: ShareState = ShareState.IDLE, settled: Boolean = true) =
        BoostState(phase = phase, legs = legs.mapIndexed { i, s -> leg(i, s) }, watchSettled = settled, shareState = share)

    @Test
    fun whileItPaysItCountsTheSplitsPaid() {
        val st = boostStatus(state(BoostPhase.SENDING, LegStatus.PAID, LegStatus.PAYING, LegStatus.PENDING, LegStatus.PENDING), paying = true, notePosts = true, recovered = false)!!
        assertEquals("Sending your boost: 1 of 4 paid", st.text)
        assertTrue(st.sending)
        assertFalse(st.whole)
    }

    @Test
    fun paidWholeAndPostedItIsSentAndClosesItself() {
        val st = boostStatus(state(BoostPhase.DONE, LegStatus.PAID, LegStatus.PAID, share = ShareState.SHARED), paying = false, notePosts = true, recovered = false)!!
        assertEquals("Boost sent", st.text)
        assertTrue(st.whole)
        // With no note to post (Anon, or logged out), paid whole is enough.
        assertTrue(boostStatus(state(BoostPhase.DONE, LegStatus.PAID), paying = false, notePosts = false, recovered = false)!!.whole)
    }

    @Test
    fun paidWholeWithTheNoteStillGoingItSaysSo() {
        val st = boostStatus(state(BoostPhase.DONE, LegStatus.PAID, share = ShareState.SIGNING), paying = false, notePosts = true, recovered = false)!!
        assertEquals("Boost paid. Posting it…", st.text)
        assertFalse(st.whole)
    }

    @Test
    fun anythingElseWaitsForTheBoosterToLook() {
        val failed = boostStatus(state(BoostPhase.DONE, LegStatus.PAID, LegStatus.FAILED), paying = false, notePosts = true, recovered = false)!!
        assertEquals("Your boost needs a look. Tap to see it.", failed.text)
        assertFalse(failed.whole)
        val unsure = boostStatus(state(BoostPhase.DONE, LegStatus.PAID, LegStatus.UNCERTAIN), paying = false, notePosts = false, recovered = false)!!
        assertFalse(unsure.whole)
        val noteFailed = boostStatus(state(BoostPhase.DONE, LegStatus.PAID, share = ShareState.ERROR), paying = false, notePosts = true, recovered = false)!!
        assertEquals("Your boost needs a look. Tap to see it.", noteFailed.text)
        // A boost brought back after the app was killed is never closed for the booster.
        assertFalse(boostStatus(state(BoostPhase.DONE, LegStatus.PAID), paying = false, notePosts = false, recovered = true)!!.whole)
    }

    @Test
    fun nothingInTheForm() {
        assertNull(boostStatus(state(BoostPhase.FORM), paying = false, notePosts = true, recovered = false))
    }
}
