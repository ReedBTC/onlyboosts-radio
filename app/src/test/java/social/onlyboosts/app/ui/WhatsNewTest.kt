package social.onlyboosts.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsNewTest {
    @Test
    fun anUpdateFromTheLastReleaseShowsTheNotesOnce() {
        // Updated from a release before the flag existed: shown.
        assertTrue(WhatsNew.due(notesFor = 30, versionCode = 30, seen = null, freshInstall = false))
        // Shown and read: not again.
        assertFalse(WhatsNew.due(notesFor = 30, versionCode = 30, seen = 30, freshInstall = false))
    }

    @Test
    fun aFreshInstallSkipsThem() {
        assertFalse(WhatsNew.due(notesFor = 30, versionCode = 30, seen = null, freshInstall = true))
    }

    @Test
    fun aReleaseWithoutNotesOfItsOwnAnnouncesNothing() {
        // rc31 kept rc30's notes: nothing shows, whether or not rc30's were seen.
        assertFalse(WhatsNew.due(notesFor = 30, versionCode = 31, seen = 30, freshInstall = false))
        assertFalse(WhatsNew.due(notesFor = 30, versionCode = 31, seen = null, freshInstall = false))
        // A release with its own notes shows them, to a phone that saw the last ones or skipped them.
        assertTrue(WhatsNew.due(notesFor = 32, versionCode = 32, seen = 31, freshInstall = false))
    }

    @Test
    fun theNotesFollowTheWritingRules() {
        val all = WhatsNew.HIGHLIGHTS.flatMap { listOf(it.first, it.second) } + WhatsNew.SMALLER
        assertTrue(all.none { '—' in it })
        assertTrue(WhatsNew.HIGHLIGHTS.size == 3)
    }
}
