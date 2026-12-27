package social.onlyboosts.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import social.onlyboosts.app.data.AlbumRef

class ArtistLinksTest {
    @Test fun `an album's artist is the publisher feed it names, with the album's name for them when the feed gives none`() {
        assertEquals(Artists.Artist("pub-guid-1", "The Lanterns (Band)"), ArtistLinks.of("pub-guid-1", "The Lanterns (Band)", "The Lanterns"))
        assertEquals(Artists.Artist("pub-guid-1", "The Lanterns"), ArtistLinks.of(" pub-guid-1 ", null, " The Lanterns "))
        assertEquals(Artists.Artist("pub-guid-1", null), ArtistLinks.of("pub-guid-1", null, "  "))
        assertNull(ArtistLinks.of(null, "The Lanterns", "The Lanterns"))
        assertNull(ArtistLinks.of("../members/x", null, "The Lanterns"))
    }

    @Test fun `an album opened from an artist's page knows that artist, by guid alone`() {
        val fromChart = Artists.Artist("pub-guid-1", "The Lanterns", img = "https://img.example/a.png", albums = 4, rank = 2)
        val album = AlbumRoutes.album(AlbumRef("album-guid", "Night Market"))
        assertEquals("pub-guid-1", ArtistRoutes.artistUnderTop(listOf(ArtistRoutes.DISCOVER, ArtistRoutes.artist(fromChart), album)))
        // An album on its own, or over a chart or a search, has no artist under it.
        assertNull(ArtistRoutes.artistUnderTop(listOf(album)))
        assertNull(ArtistRoutes.artistUnderTop(listOf(AlbumRoutes.DISCOVER, album)))
        assertNull(ArtistRoutes.artistUnderTop(emptyList()))
    }
}
