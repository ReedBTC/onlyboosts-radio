package social.onlyboosts.app.radio

import android.content.Context
import social.onlyboosts.app.data.AlbumRef
import social.onlyboosts.app.data.Albums
import social.onlyboosts.app.data.ChartRepository
import social.onlyboosts.app.data.DeMu
import social.onlyboosts.app.data.PlaylistRepository
import social.onlyboosts.app.data.PlaylistTrack
import social.onlyboosts.app.data.ForYouRepository
import social.onlyboosts.app.data.Song
import social.onlyboosts.app.dontrecommend.ListsCache
import social.onlyboosts.app.favorites.FavoritesRepository
import social.onlyboosts.app.playback.NotSongs

/**
 * What a station's sources draw from, read the same way for the player and for the station's editor, so the mix the
 * editor shows is the mix that plays.
 */
object StationInputs {
    data class Loaded(
        val inputs: StationPool.Inputs,
        /** Don't Recommend and anything that is not a song, for the ranked sources. */
        val excluded: (Song) -> Boolean,
        /** Why a chart could not be read, when one couldn't; the other sources still play. */
        val failure: String?,
    )

    /** The songs [station]'s sources need, each chart through its own six-hour copy on the phone. */
    suspend fun load(context: Context, station: Station): Loaded {
        val skip = NotSongs(context).all()
        val lists = ListsCache.load(context)
        val isSong = { song: Song -> song.id !in skip && !SongRules.isStream(song.audioUrl) }
        // Don't Recommend leaves recommendations only: the chart and For You, never the member's own favorites.
        val recommendable = { song: Song -> isSong(song) && !lists.excludes(song) }
        val kinds = station.sources.mapTo(HashSet()) { it.kind }
        // A song that comes only through a favorite album leaves when the member says Don't Recommend on it; a song
        // favorited by itself never does (the member chose it).
        val wantsFavorites = StationSource.Kind.FAVORITES in kinds || StationSource.Kind.FAVORITE_ALBUMS in kinds
        val chosen = if (wantsFavorites) FavoritesRepository.chosenSongIds(context) else emptySet()
        val saved = if (wantsFavorites) FavoritesRepository.savedSongs(context).filter(isSong) else emptyList()
        val favoriteSongs = if (StationSource.Kind.FAVORITES in kinds) saved.filter { it.id in chosen } else emptyList()
        val favoriteAlbumSongs = if (StationSource.Kind.FAVORITE_ALBUMS in kinds) {
            saved.filter { it.id !in chosen && !lists.excludesSong(it) }
        } else emptyList()
        val forYou = if (StationSource.Kind.FOR_YOU in kinds) ForYouRepository.savedSongs(context) else emptyList()
        var failure: String? = null
        // A playlist through its own copy on the phone (read again when OnlyBoosts says it changed), music only.
        val playlistRepo = PlaylistRepository(context)
        val playlists = station.sources.filter { it.kind == StationSource.Kind.PLAYLIST }.mapNotNull { it.ref }.distinct()
            .associateWith { guid ->
                val tracks = when (val r = playlistRepo.songs(guid, all = true)) {
                    is PlaylistRepository.Songs.Ok -> r.tracks
                    PlaylistRepository.Songs.Gone -> emptyList()
                    PlaylistRepository.Songs.Failed -> playlistRepo.cachedSongs(guid)?.tracks
                        ?: emptyList<PlaylistTrack>().also { failure = "Couldn't reach OnlyBoosts. Check your connection and try again." }
                }
                tracks.mapNotNull(PlaylistQueue::songOf)
            }
        // An album from its own feed (read at most once a day) or the phone's copy of it.
        val albums = station.sources.filter { it.kind == StationSource.Kind.ALBUM && it.ref != null }.distinctBy { it.ref }
            .associate { s ->
                s.ref!! to (Albums.songs(context, AlbumRef(s.ref, s.title.orEmpty(), s.subtitle, s.artUrl, s.feedUrl)) ?: emptyList())
            }
        val charts = station.sources.filter { it.kind == StationSource.Kind.CHART }
            .map { it.range ?: RadioSettings.Start.YEAR.range!! }.distinct()
            .mapNotNull { range ->
                when (val r = ChartRepository(context, range).chart()) {
                    is ChartRepository.Result.Ok -> range to r.songs
                    is ChartRepository.Result.Failed -> { failure = r.reason; null }
                }
            }.toMap()
        // DeMu Only: the list, read at most once a day; with none on the phone and none to be had, nothing plays.
        val demu = if (station.demuOnly) {
            DeMu(context).feeds() ?: null.also { failure = "Couldn't load the DeMu list. Check your connection and try again." }
        } else null
        return Loaded(
            StationPool.Inputs(favoriteSongs, favoriteAlbumSongs, forYou, charts, playlists, albums, demu),
            { !recommendable(it) }, failure,
        )
    }

    /** [station]'s songs, and why a chart could not be read if one couldn't. */
    suspend fun build(context: Context, station: Station): Pair<StationPool.Built, String?> {
        val loaded = load(context, station)
        return StationPool.build(station, loaded.inputs, loaded.excluded) to loaded.failure
    }
}
