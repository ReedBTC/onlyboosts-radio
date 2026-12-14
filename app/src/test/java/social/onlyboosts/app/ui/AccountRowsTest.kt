package social.onlyboosts.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import social.onlyboosts.app.dontrecommend.PrivateList

class AccountRowsTest {
    @Test fun `play less often shows and counts only entries still in force`() {
        val now = 1_000_000L
        val tags = listOf(
            PrivateList.songTag("album", "a"),
            PrivateList.songTag("album", "b"),
            PrivateList.songTag("album", "c"),
        )
        val parsed = PrivateList.parse(tags)
        val keys = tags.map { PrivateList.keyOf(it)!! }
        val list = parsed.copy(until = mapOf(keys[0] to now - 1, keys[1] to now + 60))
        // a ended a second ago; b runs another minute; c has no date (for good).
        assertEquals(listOf(tags[1], tags[2]), activeLessOften(list, now))
        assertEquals(emptyList<PrivateList.Tag>(), activeLessOften(null, now))
    }
}
