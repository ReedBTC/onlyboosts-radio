package social.onlyboosts.app.dontrecommend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import social.onlyboosts.app.dontrecommend.PrivateList.Change

class PrivateListTest {
    private val song = PrivateList.songTag("F1", "I1")
    private val album = PrivateList.albumTag("F2")
    private val artist = listOf("i", "podcast:publisher:guid:P1")
    private val foreign = listOf("x", "future")

    @Test fun addsRemovesAndCarriesWhatAnotherDeviceAdded() {
        val read = PrivateList.parse(listOf(song, foreign))
        val out = PrivateList.parse(PrivateList.merge(read, emptySet(), listOf(Change(true, album)), nowS = 100))
        assertEquals(setOf(PrivateList.keyOf(song), PrivateList.keyOf(album)), out.keys)
        assertEquals(listOf(foreign), out.foreign)
        val removed = PrivateList.parse(PrivateList.merge(out, emptySet(), listOf(Change(false, song)), nowS = 100))
        assertEquals(setOf(PrivateList.keyOf(album)), removed.keys)
    }

    @Test fun aRemovalElsewhereStaysRemoved() {
        // This device's baseline claims the song; another device removed it; this device adds an album.
        val read = PrivateList.parse(listOf(album))
        val out = PrivateList.parse(PrivateList.merge(read, setOf(PrivateList.keyOf(song)!!), listOf(Change(true, artist)), nowS = 1))
        assertFalse(PrivateList.keyOf(song) in out.keys)
    }

    @Test fun canonicalOrderArtistsFeedsItems() {
        val read = PrivateList.parse(listOf(song, album, artist))
        assertEquals(listOf(artist, album, song), PrivateList.merge(read, emptySet(), emptyList(), nowS = 1))
    }

    @Test fun expiryIsKeptAndAnExpiredEntryLeaves() {
        val read = PrivateList.parse(emptyList())
        val tags = PrivateList.merge(read, emptySet(), listOf(Change(true, song, until = 500)), nowS = 100)
        val p = PrivateList.parse(tags)
        assertEquals(500L, p.until[PrivateList.keyOf(song)])
        assertTrue(PrivateList.merge(p, emptySet(), emptyList(), nowS = 500).isEmpty())
        // Forever: re-adding without an expiry clears it.
        assertTrue(PrivateList.parse(PrivateList.merge(p, emptySet(), listOf(Change(true, song)), nowS = 100)).until.isEmpty())
    }

    @Test fun aHintAfterTheIdentifierIsTheSameEntry() {
        val withHint = listOf("i", "podcast:guid:F2", "")
        assertEquals(PrivateList.keyOf(album), PrivateList.keyOf(withHint))
    }

    @Test fun anExpiryWithNoEntryIsDroppedOnWrite() {
        val orphan = listOf("until", "900") + song.drop(1)
        val out = PrivateList.merge(PrivateList.parse(listOf(album, orphan)), emptySet(), emptyList(), nowS = 1)
        assertEquals(listOf(album), out)
    }
}
