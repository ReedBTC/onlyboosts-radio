package social.onlyboosts.app.playback

import social.onlyboosts.app.data.Pin
import social.onlyboosts.app.data.Pins
import social.onlyboosts.app.radio.Station

/**
 * What Android Auto lists (Reed, 2027-01-01, the car lists; plan of 2026-12-30): up to four tabs, each item playing
 * exactly as the same choice does on the phone.
 * - Stations: every station, in the listener's order.
 * - Favorites: Your Favorite Songs and Your Favorite Albums, each shuffled, as Home's cards play them.
 * - Playlists and Albums: what is pinned on Home, in Home's order.
 *
 * Everything comes from the phone's own copies, so browsing asks OnlyBoosts for nothing. A tab with nothing in it is
 * left out: logged out there are no favorites, so the car shows the stations and whatever is pinned. Two levels only,
 * and short lists, because cars limit both while driving.
 */
object CarLibrary {
    const val ROOT = "root"
    const val STATIONS = "car:stations"
    const val FAVORITES = "car:favorites"
    const val PLAYLISTS = "car:playlists"
    const val ALBUMS = "car:albums"

    /** The favorites' names, as on Home's cards. */
    const val FAVORITE_SONGS = "Your Favorite Songs"
    const val FAVORITE_ALBUMS = "Your Favorite Albums"

    private const val STATION = "car:station:"
    private const val FAVORITE_SONGS_ID = "car:favorite-songs"
    private const val FAVORITE_ALBUMS_ID = "car:favorite-albums"
    /** Then the pin's kind, a colon, and its guid. */
    private const val PIN = "car:pin:"

    /** The most a tab lists; cars cut long lists short while driving anyway. */
    const val MAX_ITEMS = 50

    enum class Kind { FOLDER, STATION, FAVORITES, PLAYLIST, ALBUM }

    /** [art] is kept for a later content:// provider; cars show no web artwork in a list. */
    data class Entry(val id: String, val title: String, val subtitle: String?, val art: String?, val kind: Kind) {
        val folder: Boolean get() = kind == Kind.FOLDER
    }

    /** What playing an item means. */
    sealed interface Choice {
        data class Station(val id: String) : Choice
        data object FavoriteSongs : Choice
        data object FavoriteAlbums : Choice
        data class Pinned(val kind: String, val guid: String) : Choice
    }

    /**
     * The items under [parentId]. [stationLine] says what a station is made of, as its card on the phone does.
     * [favoriteSongs] and [favoriteAlbums]: the phone holds songs favorited one by one, and favorite albums.
     */
    fun children(
        parentId: String,
        stations: List<Station>,
        pins: List<Pin>,
        favoriteSongs: Boolean,
        favoriteAlbums: Boolean,
        stationLine: (Station) -> String? = { null },
    ): List<Entry> {
        val playlists = pins.filter { it.kind == Pins.PLAYLIST && it.guid.isNotEmpty() }
        val albums = pins.filter { it.kind == Pins.ALBUM && it.guid.isNotEmpty() }
        return when (parentId) {
            ROOT -> listOfNotNull(
                Entry(STATIONS, "Stations", null, null, Kind.FOLDER),
                Entry(FAVORITES, "Favorites", null, null, Kind.FOLDER).takeIf { favoriteSongs || favoriteAlbums },
                Entry(PLAYLISTS, "Playlists", null, null, Kind.FOLDER).takeIf { playlists.isNotEmpty() },
                Entry(ALBUMS, "Albums", null, null, Kind.FOLDER).takeIf { albums.isNotEmpty() },
            )
            STATIONS -> stations.take(MAX_ITEMS).map { Entry(STATION + it.id, it.name, stationLine(it), null, Kind.STATION) }
            FAVORITES -> listOfNotNull(
                Entry(FAVORITE_SONGS_ID, FAVORITE_SONGS, "Shuffled", null, Kind.FAVORITES).takeIf { favoriteSongs },
                Entry(FAVORITE_ALBUMS_ID, FAVORITE_ALBUMS, "Shuffled", null, Kind.FAVORITES).takeIf { favoriteAlbums },
            )
            PLAYLISTS -> playlists.take(MAX_ITEMS).map { Entry(pinId(it), it.title, it.subtitle, it.artUrl, Kind.PLAYLIST) }
            ALBUMS -> albums.take(MAX_ITEMS).map { Entry(pinId(it), it.title, it.subtitle, it.artUrl, Kind.ALBUM) }
            else -> emptyList()
        }
    }

    /** The tab an item is listed under, so it can be found again by its id; null for an id the car never had. */
    fun parentOf(mediaId: String): String? = when {
        mediaId in setOf(STATIONS, FAVORITES, PLAYLISTS, ALBUMS) -> ROOT
        mediaId.startsWith(STATION) -> STATIONS
        mediaId == FAVORITE_SONGS_ID || mediaId == FAVORITE_ALBUMS_ID -> FAVORITES
        mediaId.startsWith(PIN + Pins.PLAYLIST + ":") -> PLAYLISTS
        mediaId.startsWith(PIN + Pins.ALBUM + ":") -> ALBUMS
        else -> null
    }

    /** What the car's item [mediaId] plays; null for anything else, which plays the station last played. */
    fun choice(mediaId: String?): Choice? {
        val id = mediaId ?: return null
        return when {
            id.startsWith(STATION) -> id.removePrefix(STATION).takeIf { it.isNotEmpty() }?.let { Choice.Station(it) }
            id == FAVORITE_SONGS_ID -> Choice.FavoriteSongs
            id == FAVORITE_ALBUMS_ID -> Choice.FavoriteAlbums
            id.startsWith(PIN) -> {
                val rest = id.removePrefix(PIN)
                val kind = rest.substringBefore(':')
                val guid = rest.substringAfter(':', "")
                if ((kind == Pins.PLAYLIST || kind == Pins.ALBUM) && guid.isNotEmpty()) Choice.Pinned(kind, guid) else null
            }
            else -> null
        }
    }

    /** Page [page] of [items], [pageSize] at a time, as a car asks for them; empty past the end. */
    fun <T> page(items: List<T>, page: Int, pageSize: Int): List<T> {
        if (page < 0 || pageSize < 1) return emptyList()
        val from = page.toLong() * pageSize
        if (from >= items.size) return emptyList()
        return items.subList(from.toInt(), minOf(items.size.toLong(), from + pageSize).toInt())
    }

    private fun pinId(p: Pin) = PIN + p.kind + ":" + p.guid
}
