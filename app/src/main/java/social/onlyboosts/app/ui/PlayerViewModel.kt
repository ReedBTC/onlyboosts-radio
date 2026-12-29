package social.onlyboosts.app.ui

import android.app.Application
import android.content.ComponentName
import android.os.Bundle
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import social.onlyboosts.app.favorites.FavoritesRepository
import social.onlyboosts.app.playback.PlayHistory
import social.onlyboosts.app.radio.PickReason
import social.onlyboosts.app.radio.RadioSettings
import social.onlyboosts.app.radio.Station
import social.onlyboosts.app.radio.StationInputs
import social.onlyboosts.app.radio.RemovedSong
import social.onlyboosts.app.radio.StationItem
import social.onlyboosts.app.radio.holds
import social.onlyboosts.app.radio.startingSources
import social.onlyboosts.app.radio.with
import social.onlyboosts.app.radio.without
import social.onlyboosts.app.radio.StationSource
import social.onlyboosts.app.radio.Stations
import social.onlyboosts.app.playback.Played
import social.onlyboosts.app.playback.RadioService
import social.onlyboosts.app.data.Pins
import social.onlyboosts.app.data.Song
import kotlinx.serialization.builtins.ListSerializer
import social.onlyboosts.app.radio.PlaylistQueue
import social.onlyboosts.app.playback.PlayQueue

data class NowPlaying(
    /** The song's id: album guid, newline, item guid. */
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val artUrl: String?,
    val sats: Long?,
    val boosts: Int?,
    val boosters: Int?,
    val rank: Int?,
    val feedUrl: String? = null,
    /** The chart period [rank] is for (the API's `range`). */
    val rankRange: String? = null,
    /** Why the radio picked the song, or null when not known. */
    val reason: PickReason? = null,
    /** For You's reason for this song, when it has one. */
    val because: Song.Because? = null,
    /** The playlist this song is playing from, and its place in it; null for a song from anywhere else. */
    val playlistGuid: String? = null,
    val playlistTitle: String? = null,
    val playlistPosition: Int? = null,
    /** What [playlistGuid] names: a playlist, or a favorited album played the same way. */
    val playlistKind: String? = null,
    /** The song's own audio address (not a test file standing in for it). */
    val audioUrl: String? = null,
) {
    /**
     * The song itself, for Add to Station; null when its audio address isn't known. Kept without its sats and boosts:
     * a song added to a station is kept as it was, so figures kept with it would only grow out of date.
     */
    fun toSong(): Song? = audioUrl?.let { url ->
        Song(
            itemGuid = id.substringAfter('\n'), albumGuid = id.substringBefore('\n'), title = title, artist = artist, album = album,
            artUrl = artUrl, audioUrl = url, feedUrl = feedUrl,
        )
    }
}

fun Played.toNowPlaying() = NowPlaying(id, title, artist, album, artUrl, sats, boosts, boosters, rank, feedUrl)

/** A song found elsewhere (search), for the Boost window. */
fun Song.toNowPlaying() = NowPlaying(id, title, artist, album, artUrl, sats, boosts, boosters, rank, feedUrl)

/**
 * A song on a playlist's own screen, for the Boost window. It carries the playlist, so the boost names it: the
 * website's rule for a song row's Boost on a playlist's page (docs/money-paths.md on the site). The payment is the
 * song's own, unchanged.
 */
fun Song.toNowPlayingFrom(playlistGuid: String, playlistTitle: String, position: Int) =
    toNowPlaying().copy(playlistGuid = playlistGuid, playlistTitle = playlistTitle, playlistPosition = position, playlistKind = Pins.PLAYLIST)

fun NowPlaying.toPlayed() = Played(id, title, artist, album, artUrl, feedUrl, sats, boosts, boosters, rank)

data class PlayerUi(
    val connected: Boolean = false,
    val starting: Boolean = false,
    val isPlaying: Boolean = false,
    val buffering: Boolean = false,
    val nowPlaying: NowPlaying? = null,
    val message: String? = null,
    val positionMs: Long = 0,
    /** Null when the length isn't known, as with a live-event stream. */
    val durationMs: Long? = null,
    /** A playlist, not the radio, is what is playing (or paused, or stopped at its end). */
    val playlist: PlayingPlaylist? = null,
    /** The playlist being started: its songs are being read before the first one plays. */
    val startingPlaylist: String? = null,
    /** The station on, or last on, and its name (PLAN.md Stations). */
    val stationId: String = Station.RADIO_ID,
    val stationName: String = Station.RADIO_NAME,
    /** The station being started: its songs are being gathered before the first one plays. */
    val startingStation: String? = null,
) {
    /** A station is what is playing or paused: not a playlist, an album or the favorites. */
    val radioOn: Boolean get() = nowPlaying != null && playlist == null

    /** [id] is the station playing or paused. */
    fun stationOn(id: String): Boolean = radioOn && stationId == id
}

/** The name the member's favorites go by where a playlist's name would be: Home's row, the player's queue panel. */
const val FAVORITES_TITLE = "Your Favorites"
const val FAVORITE_SONGS_TITLE = "Your Favorite Songs"
/** What the player calls a song from search playing on its own. */
const val SEARCH_TITLE = "Search"
const val FAVORITE_ALBUMS_TITLE = "Your Favorite Albums"

/**
 * [kind] is what it is: a playlist, a favorited album played the same way ([social.onlyboosts.app.data.Pins]), or
 * the member's favorites ([PlaylistQueue.FAVORITES]).
 * [shuffle] and [repeat] are the listener's, changed from the player while it plays.
 */
data class PlayingPlaylist(
    val guid: String, val title: String, val shuffle: Boolean, val kind: String = Pins.PLAYLIST,
    val repeat: PlaylistQueue.Repeat = PlaylistQueue.Repeat.OFF,
)

/** The screens' side of the radio: a MediaController connected to [RadioService]. */
@UnstableApi
class PlayerViewModel(app: Application) : AndroidViewModel(app) {

    private val _ui = MutableStateFlow(PlayerUi())
    val ui: StateFlow<PlayerUi> = _ui
    /** The songs that played most recently, newest first, the one playing now included ([PlayHistory.past] drops it). */
    val history: StateFlow<List<Played>> = PlayHistory.songs.also { PlayHistory.load(app) }
    private var controller: MediaController? = null
    private var startWhenConnected = false

    init {
        viewModelScope.launch {
            val token = SessionToken(app, ComponentName(app, RadioService::class.java))
            val c = MediaController.Builder(app, token)
                .setListener(object : MediaController.Listener {
                    override fun onExtrasChanged(controller: MediaController, extras: Bundle) = refresh()
                })
                .buildAsync().await()
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = refresh()
            })
            refresh()
            if (startWhenConnected) playRadio(startStation)
            // The position isn't an event; read it twice a second while something is playing.
            while (true) {
                delay(500)
                if (c.isPlaying) refresh()
            }
        }
    }

    /** Plays the station [id] (the last one played by default), or resumes it if it is the one paused. */
    fun playRadio(id: String = _ui.value.stationId) {
        startStation = id
        start(RadioService.COMMAND_START_RADIO)
    }

    /** The station [playRadio] last asked for, sent with the command. */
    private var startStation = Station.RADIO_ID

    /**
     * Plays the member's favorites the way a playlist plays (Reed, 2026-12-20): each song once, shuffled or in the
     * order the Favorites tab lists them, with the player's shuffle, repeat and queue panel. It stops at its end
     * unless Repeat is on. The radio's Favorites Only setting is the station that never ends.
     */
    fun playFavorites(shuffle: Boolean) =
        startList(PlaylistQueue.FAVORITES, PlaylistQueue.FAVORITES_GUID, FAVORITES_TITLE, shuffle, null, emptyList())

    /** Home's Your Favorite Songs: the songs favorited one by one, without the favorite albums' songs (Reed, 2026-12-20). */
    fun playFavoriteSongs(shuffle: Boolean) =
        startList(PlaylistQueue.FAVORITES, PlaylistQueue.FAVORITE_SONGS_GUID, FAVORITE_SONGS_TITLE, shuffle, null, emptyList())

    /** Home's Your Favorite Albums: each favorite album's songs in its order, album after album, or all shuffled. */
    fun playFavoriteAlbums(shuffle: Boolean) =
        startList(PlaylistQueue.FAVORITES, PlaylistQueue.FAVORITE_ALBUMS_GUID, FAVORITE_ALBUMS_TITLE, shuffle, null, emptyList())

    /** How many songs and albums the last read of the favorites kept, for Home while a fresh read is loading. */
    private val _savedSplit = MutableStateFlow(0 to 0)
    val savedSplit: StateFlow<Pair<Int, Int>> = _savedSplit

    /** The radio settings. */
    val radioSettings: StateFlow<RadioSettings.Settings> = RadioSettings.settings.also { RadioSettings.load(app) }
    /** Favorites on the phone from the last read, for Home while a fresh read is still loading. */
    private val _savedFavorites = MutableStateFlow(0)
    val savedFavorites: StateFlow<Int> = _savedFavorites

    /** The listener's stations (PLAN.md Stations); the OnlyBoosts Radio is always among them. */
    val stations: StateFlow<List<Station>> = Stations.stations.also { Stations.load(app) }

    init {
        // A station another phone changed, or a logout's reset, is heard like an edit made here.
        viewModelScope.launch { social.onlyboosts.app.backup.Backup.applied.collect { settingsChanged() } }
    }

    /** Saves a station the listener tuned; the radio hears the change from the next song. */
    fun updateStation(station: Station) {
        if (Stations.get(getApplication(), station.id) == station) return
        Stations.update(getApplication(), station)
        settingsChanged(station.id)
    }

    /** Add to Station: puts [item] into the station [stationId], or takes it out if it is there. */
    fun toggleInStation(stationId: String, item: StationItem) {
        val station = Stations.get(getApplication(), stationId) ?: return
        updateStation(if (station.holds(item)) station.without(item) else station.with(item))
    }

    /** New Station From This: a station of [item] alone. Returns its id. */
    fun newStationFrom(name: String, color: CardColor, item: StationItem): String = newStation(name, color, item.startingSources())

    /** Makes a new station and returns its id; it starts with [sources] (none, or the one it was made from). */
    fun newStation(name: String, color: CardColor, sources: List<StationSource> = emptyList(), pinned: Boolean = false): String {
        val id = Stations.newId()
        // Not pinned unless made from Home's Pinned Stations (Reed, 2026-12-22); otherwise the listener pins it from
        // the Stations tab, where Done lands (Reed, 2026-12-21).
        Stations.add(getApplication(), Station(id, name.trim().ifEmpty { "New Station" }, sources, pinned = pinned, color = color.name))
        return id
    }

    /**
     * Takes the song playing out of the station playing (Reed, 2026-12-21: Remove From Station) and moves on, or puts it
     * back if it was already out. Its editor lists it, to be put back from there.
     */
    fun removeFromStation(np: NowPlaying) {
        val station = Stations.get(getApplication(), _ui.value.stationId) ?: return
        val out = station.removed.any { it.id == np.id }
        val removed = if (out) station.removed.filterNot { it.id == np.id }
            else station.removed + RemovedSong(np.id, np.title, np.artist, np.artUrl)
        Stations.update(getApplication(), station.copy(removed = removed))
        if (!out) skip()
        settingsChanged(station.id)
    }

    /** Recently Deleted's Restore: the station comes back, on every phone the backup reaches. */
    fun restoreStation(id: String) {
        Stations.restore(getApplication(), id)
        settingsChanged(id)
    }

    /** Deletes a station; if it is playing, the OnlyBoosts Radio takes over from the next song. */
    fun deleteStation(id: String) {
        Stations.delete(getApplication(), id)
        settingsChanged(id)
    }

    /**
     * What [station]'s sources draw from, for its editor: the same songs the player builds it from, each chart read
     * deep enough for its slider at the top, so moving it needs no new read.
     */
    suspend fun stationInputs(station: Station): StationInputs.Loaded =
        withContext(Dispatchers.IO) { StationInputs.load(getApplication(), station, forEditor = true) }

    /** Tells the player a station changed ([station]; any when null), so the one playing is heard as it is now. */
    private fun settingsChanged(station: String? = null) {
        val args = Bundle().apply { station?.let { putString(RadioService.EXTRA_STATION_ID, it) } }
        controller?.sendCustomCommand(SessionCommand(RadioService.COMMAND_SETTINGS_CHANGED, Bundle.EMPTY), args)
    }

    /**
     * Plays a playlist (Reed, 2026-12-20): in order from the top, in order from the song at [startPosition], or
     * shuffled. It plays through once and stops. The player reads the playlist's songs itself, from the phone's copy.
     */
    fun playPlaylist(guid: String, title: String, shuffle: Boolean, startPosition: Int? = null) =
        startList(Pins.PLAYLIST, guid, title, shuffle, startPosition, emptyList())

    /**
     * Plays a favorited album the way a playlist plays (Reed, 2026-12-20): its songs once, in the album's order or
     * shuffled, and then it stops. [songIds] are its songs in order, as the member's favorites list them.
     */
    fun playAlbum(guid: String, title: String, songIds: List<String>, shuffle: Boolean, startPosition: Int? = null, startSongId: String? = null) =
        startList(Pins.ALBUM, guid, title, shuffle, startPosition, songIds, startSongId)

    /**
     * A song tapped among the favorite songs: Your Favorite Songs from that song on, in order (Reed, 2026-12-21: "jump
     * into that specific list at the song you clicked on"). It stops at its end; shuffle and repeat are on the player.
     */
    fun playFavoriteSongsFrom(songId: String) =
        startList(PlaylistQueue.FAVORITES, PlaylistQueue.FAVORITE_SONGS_GUID, FAVORITE_SONGS_TITLE, false, null, emptyList(), songId)

    /** A song tapped in a list of songs that is no playlist or album (a search's songs): that list from that song on. */
    fun playSongList(title: String, songs: List<Song>, start: Song) {
        if (songs.isEmpty()) return
        startList(PlaylistQueue.SONGS, PlaylistQueue.SONGS_GUID, title, false, null, emptyList(), start.id, songs)
    }

    /** A list of songs, every one once in a shuffled order: a chart's Shuffle. */
    fun shuffleSongList(title: String, songs: List<Song>) {
        if (songs.isEmpty()) return
        startList(PlaylistQueue.SONGS, PlaylistQueue.SONGS_GUID, title, true, null, emptyList(), null, songs)
    }

    private fun startList(
        kind: String, guid: String, title: String, shuffle: Boolean, startPosition: Int?, songIds: List<String>,
        startSongId: String? = null, songs: List<Song> = emptyList(),
    ) {
        val c = controller ?: return
        if (_ui.value.startingPlaylist != null) return
        _ui.update { it.copy(startingPlaylist = guid) }
        viewModelScope.launch {
            val args = Bundle().apply {
                putString(RadioService.EXTRA_PLAYLIST_GUID, guid)
                putString(RadioService.EXTRA_PLAYLIST_TITLE, title)
                putBoolean(RadioService.EXTRA_PLAYLIST_SHUFFLE, shuffle)
                startPosition?.let { putInt(RadioService.EXTRA_PLAYLIST_POSITION, it) }
                putString(RadioService.EXTRA_PLAYLIST_KIND, kind)
                if (songIds.isNotEmpty()) putStringArrayList(RadioService.EXTRA_SONG_IDS, ArrayList(songIds))
                startSongId?.let { putString(RadioService.EXTRA_START_SONG_ID, it) }
                if (songs.isNotEmpty()) putString(RadioService.EXTRA_SONGS_JSON, foundJson.encodeToString(ListSerializer(Song.serializer()), songs))
            }
            val session = runCatching { c.sendCustomCommand(SessionCommand(RadioService.COMMAND_START_PLAYLIST, Bundle.EMPTY), args).await() }.getOrNull()
            val failure = if (session == null || session.resultCode != SessionResult.RESULT_SUCCESS) "Something went wrong starting that. Try again."
            else session.extras.getString(RadioService.EXTRA_FAILURE)
            _ui.update { it.copy(startingPlaylist = null) }
            if (failure != null) android.widget.Toast.makeText(getApplication(), failure, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /** How many favorites the phone kept from the last read, for Home's line while a fresh read is still loading. */
    fun loadSavedFavorites() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            _savedFavorites.value = withContext(Dispatchers.IO) { FavoritesRepository.savedSongs(app) }.size
            _savedSplit.value = withContext(Dispatchers.IO) { FavoritesRepository.chosenSongIds(app).size to FavoritesRepository.favoriteAlbumGuids(app).size }
        }
    }

    /** Tells the radio its lists changed; [skipCurrent] also skips the song playing now. */
    fun listsChanged(skipCurrent: Boolean) {
        val c = controller ?: return
        if (skipCurrent) skip()
        c.sendCustomCommand(SessionCommand(RadioService.COMMAND_LISTS_CHANGED, Bundle.EMPTY), Bundle.EMPTY)
    }

    private fun start(command: String) {
        val c = controller ?: run { if (command == RadioService.COMMAND_START_RADIO) startWhenConnected = true; return }
        if (command == RadioService.COMMAND_START_RADIO) startWhenConnected = false
        if (_ui.value.starting) return
        val station = startStation.takeIf { command == RadioService.COMMAND_START_RADIO }
        _ui.update { it.copy(starting = true, message = null, startingStation = station) }
        viewModelScope.launch {
            val result = runCatching {
                val args = if (command == RadioService.COMMAND_START_RADIO) Bundle().apply { putString(RadioService.EXTRA_STATION_ID, startStation) } else Bundle.EMPTY
                c.sendCustomCommand(SessionCommand(command, Bundle.EMPTY), args).await()
            }
            val session = result.getOrNull()
            val failure = when {
                session == null || session.resultCode != SessionResult.RESULT_SUCCESS ->
                    "Something went wrong starting the radio. Try again."
                else -> session.extras.getString(RadioService.EXTRA_FAILURE)
            }
            _ui.update { it.copy(starting = false, message = failure, startingStation = null) }
        }
    }

    /**
     * A song tapped in search: it plays now, and whatever was playing carries on after it; with nothing playing it plays
     * on its own (Reed, 2026-12-29). The search's other results never become the queue.
     */
    fun playSongNow(song: Song) {
        val c = controller ?: return
        viewModelScope.launch {
            val args = Bundle().apply {
                putString(RadioService.EXTRA_SONGS_JSON, foundJson.encodeToString(ListSerializer(Song.serializer()), listOf(song)))
                putString(RadioService.EXTRA_PLAYLIST_TITLE, SEARCH_TITLE)
            }
            val session = runCatching { c.sendCustomCommand(SessionCommand(RadioService.COMMAND_PLAY_SONG_NOW, Bundle.EMPTY), args).await() }.getOrNull()
            val failure = if (session == null || session.resultCode != SessionResult.RESULT_SUCCESS) "Something went wrong starting that. Try again."
            else session.extras.getString(RadioService.EXTRA_FAILURE)
            if (failure != null) android.widget.Toast.makeText(getApplication(), failure, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /** Recently Played: back to [id] and on from there (Reed, 2026-12-16). A song that can't play says so. */
    fun playFromHistory(id: String) {
        val c = controller ?: return
        viewModelScope.launch {
            val args = Bundle().apply { putString(RadioService.EXTRA_SONG_ID, id) }
            val session = runCatching { c.sendCustomCommand(SessionCommand(RadioService.COMMAND_PLAY_FROM_HISTORY, Bundle.EMPTY), args).await() }.getOrNull()
            val failure = if (session == null || session.resultCode != SessionResult.RESULT_SUCCESS) "That song can't be played again right now."
            else session.extras.getString(RadioService.EXTRA_FAILURE)
            if (failure != null) android.widget.Toast.makeText(getApplication(), failure, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private val foundJson = kotlinx.serialization.json.Json { encodeDefaults = false }

    fun togglePlay() {
        val c = controller ?: return
        if (c.isPlaying || (c.playWhenReady && c.playbackState == Player.STATE_BUFFERING)) c.pause()
        else if (c.mediaItemCount > 0) { if (c.playbackState == Player.STATE_IDLE) c.prepare(); c.play() }
        else playRadio()
    }

    /** The playlist playing, in the order it is playing, and the place in it: the player's queue panel. */
    val queue: StateFlow<PlayQueue.State?> = PlayQueue.state

    /** The player's shuffle button, while a playlist plays: the song playing carries on, what follows changes. */
    fun setPlaylistShuffle(on: Boolean) {
        controller?.sendCustomCommand(
            SessionCommand(RadioService.COMMAND_PLAYLIST_SHUFFLE, Bundle.EMPTY),
            Bundle().apply { putBoolean(RadioService.EXTRA_PLAYLIST_SHUFFLE, on) },
        )
    }

    /** The player's repeat button, while a playlist plays: off, all, one. */
    fun setPlaylistRepeat(repeat: PlaylistQueue.Repeat) {
        controller?.sendCustomCommand(
            SessionCommand(RadioService.COMMAND_PLAYLIST_REPEAT, Bundle.EMPTY),
            Bundle().apply { putString(RadioService.EXTRA_PLAYLIST_REPEAT, repeat.name) },
        )
    }

    /** A tap on a song in the queue panel: on to it, in the order that is playing. */
    fun jumpInPlaylist(position: Int) {
        val c = controller ?: return
        viewModelScope.launch {
            val session = runCatching {
                c.sendCustomCommand(
                    SessionCommand(RadioService.COMMAND_PLAYLIST_JUMP, Bundle.EMPTY),
                    Bundle().apply { putInt(RadioService.EXTRA_PLAYLIST_POSITION, position) },
                ).await()
            }.getOrNull()
            val failure = if (session == null || session.resultCode != SessionResult.RESULT_SUCCESS) "Something went wrong playing that. Try again."
            else session.extras.getString(RadioService.EXTRA_FAILURE)
            if (failure != null) android.widget.Toast.makeText(getApplication(), failure, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /** On to the next song. On a playlist's last song there is none: it ends as it would by itself, or starts over under Repeat. */
    fun skip() {
        val c = controller ?: return
        if (c.hasNextMediaItem()) c.seekToNextMediaItem()
        else if (_ui.value.playlist != null) c.sendCustomCommand(SessionCommand(RadioService.COMMAND_END_PLAYLIST, Bundle.EMPTY), Bundle.EMPTY)
    }

    /** The mini player's X (Reed, 2026-12-22): the music stops and the player leaves the screen. */
    fun close() {
        controller?.sendCustomCommand(SessionCommand(RadioService.COMMAND_CLOSE, Bundle.EMPTY), Bundle.EMPTY)
    }

    /** The standard Previous: back to the start of the song, or to the song before if near the start. */
    fun previous() {
        controller?.seekToPrevious()
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs)
        _ui.update { it.copy(positionMs = positionMs) }
    }

    private fun refresh() {
        val c = controller ?: return
        val m = c.mediaMetadata
        val extras = m.extras
        val now = c.currentMediaItem?.let {
            NowPlaying(
                id = it.mediaId,
                title = m.title?.toString().orEmpty(),
                artist = m.artist?.toString().orEmpty(),
                album = m.albumTitle?.toString().orEmpty(),
                artUrl = m.artworkUri?.toString(),
                sats = extras?.takeIf { e -> e.containsKey(RadioService.EXTRA_SATS) }?.getLong(RadioService.EXTRA_SATS),
                boosts = extras?.takeIf { e -> e.containsKey(RadioService.EXTRA_BOOSTS) }?.getInt(RadioService.EXTRA_BOOSTS),
                boosters = extras?.takeIf { e -> e.containsKey(RadioService.EXTRA_BOOSTERS) }?.getInt(RadioService.EXTRA_BOOSTERS),
                rank = extras?.takeIf { e -> e.containsKey(RadioService.EXTRA_RANK) }?.getInt(RadioService.EXTRA_RANK)?.takeIf { r -> r > 0 },
                feedUrl = extras?.getString(RadioService.EXTRA_FEED_URL),
                audioUrl = extras?.getString(RadioService.EXTRA_AUDIO_URL),
                rankRange = extras?.getString(RadioService.EXTRA_RANK_RANGE),
                reason = PickReason.of(extras?.getString(RadioService.EXTRA_REASON)),
                because = extras?.getString(RadioService.EXTRA_BECAUSE_KIND)?.let { k ->
                    Song.Because(k, extras.getString(RadioService.EXTRA_BECAUSE_TITLE))
                },
                playlistGuid = extras?.getString(RadioService.EXTRA_PLAYLIST_GUID),
                playlistTitle = extras?.getString(RadioService.EXTRA_PLAYLIST_TITLE) ?: extras?.getString(RadioService.EXTRA_SOURCE_TITLE),
                playlistPosition = extras?.takeIf { e -> e.containsKey(RadioService.EXTRA_PLAYLIST_POSITION) }?.getInt(RadioService.EXTRA_PLAYLIST_POSITION),
                playlistKind = extras?.getString(RadioService.EXTRA_PLAYLIST_KIND),
            )
        }
        _ui.update {
            it.copy(
                connected = true,
                isPlaying = c.isPlaying,
                buffering = c.playWhenReady && c.playbackState == Player.STATE_BUFFERING,
                nowPlaying = now,
                positionMs = c.currentPosition.coerceAtLeast(0),
                durationMs = c.duration.takeIf { d -> d != C.TIME_UNSET && d > 0 && !c.isCurrentMediaItemLive },
                stationId = c.sessionExtras.getString(RadioService.EXTRA_STATION_ID) ?: it.stationId,
                stationName = c.sessionExtras.getString(RadioService.EXTRA_STATION_NAME) ?: it.stationName,
                playlist = c.sessionExtras.getString(RadioService.EXTRA_PLAYLIST_GUID)?.takeIf { now != null }?.let { g ->
                    PlayingPlaylist(
                        g, c.sessionExtras.getString(RadioService.EXTRA_PLAYLIST_TITLE).orEmpty(), c.sessionExtras.getBoolean(RadioService.EXTRA_PLAYLIST_SHUFFLE),
                        PlaylistQueue.kindOf(c.sessionExtras.getString(RadioService.EXTRA_PLAYLIST_KIND)),
                        PlaylistQueue.Repeat.of(c.sessionExtras.getString(RadioService.EXTRA_PLAYLIST_REPEAT)),
                    )
                },
            )
        }
    }

    override fun onCleared() {
        controller?.release()
        controller = null
    }
}
