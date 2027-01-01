package social.onlyboosts.app.playback

import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import social.onlyboosts.app.downloads.Downloads
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.CoroutineScope
import social.onlyboosts.app.boost.AutoBoostStore
import social.onlyboosts.app.boost.FinishedSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import social.onlyboosts.app.MainActivity
import social.onlyboosts.app.R
import social.onlyboosts.app.data.ArtCache
import social.onlyboosts.app.data.ChartRepository
import social.onlyboosts.app.data.ForYouRepository
import social.onlyboosts.app.data.Albums
import social.onlyboosts.app.data.Pins
import social.onlyboosts.app.data.PlaylistRepository
import social.onlyboosts.app.radio.PlaylistQueue
import kotlinx.serialization.builtins.ListSerializer
import social.onlyboosts.app.data.Song
import social.onlyboosts.app.data.SongsLike
import social.onlyboosts.app.dontrecommend.ListsCache
import social.onlyboosts.app.favorites.FavoritesRepository
import social.onlyboosts.app.radio.Shuffler
import social.onlyboosts.app.radio.Often
import social.onlyboosts.app.radio.Station
import social.onlyboosts.app.radio.StationInputs
import social.onlyboosts.app.radio.StationSource
import social.onlyboosts.app.radio.Stations
import social.onlyboosts.app.radio.ConnectionTrouble
import social.onlyboosts.app.radio.PickReason
import social.onlyboosts.app.radio.RadioSettings
import social.onlyboosts.app.radio.SongRules

/**
 * The radio. It owns the player, so music keeps playing with the screen locked or the app closed.
 *
 * It is a media *library* service, the kind Android's whole media system talks to: the lock screen
 * and notification controls, Bluetooth and headphone buttons (including starting playback when
 * the app isn't running), the "resume" card Android shows in quick settings, Android Auto, and
 * watches. The library it offers is a single playable item, the radio.
 *
 * It plays the pool one pass at a time and appends the next pass before the current one runs out,
 * so the radio never stops on its own. A playlist is the exception: it plays its songs once and stops.
 */
@UnstableApi
class RadioService : MediaLibraryService() {

    private lateinit var player: ExoPlayer
    private lateinit var sessionPlayer: SessionPlayer
    private var session: MediaLibrarySession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var unavailable: UnavailableSongs
    private lateinit var notSongs: NotSongs
    private lateinit var lastPlayed: LastPlayed
    private val shuffler = Shuffler()
    private var pool: List<Song> = emptyList()
    /** How often each song in [pool] plays, from the station source it came from (PLAN.md Stations). */
    private var oftenOf: Map<String, Often> = emptyMap()
    /** The station's duplicates: how many times each plays a pass, before How Often. */
    private var repeatsOf: Map<String, Int> = emptyMap()
    /** Why each song in [pool] is there, for the line on Now Playing. */
    private var reasons: Map<String, PickReason> = emptyMap()
    /** The playlist a song came from, for its line on Now Playing ("From the playlist ..."). */
    private var sourceTitles: Map<String, String> = emptyMap()
    /** The station playing, or the last one played (PLAN.md Stations). */
    private var stationId = Station.RADIO_ID
    /** The name of the station playing, as it was last seen. */
    private var stationName = Station.RADIO_NAME
    /** The station playing was deleted and nothing takes its place: nothing comes after the song playing. */
    private var noStations = false
    /** The rest of the station's round, handed to the player a batch at a time. */
    private val feed = RadioFeed()
    private fun Song.toRadioItem() = toMediaItem(reasons[id], sourceTitle = sourceTitles[id])

    /** What is playing: the radio (chart plus favorites), the member's favorites alone, or a playlist. */
    enum class Mode { RADIO, PLAYLIST }
    private var mode = Mode.RADIO
    private val settingsLock = Mutex()

    /**
     * The playlist playing, while [mode] is PLAYLIST: its whole play order, and how far into it the player has been
     * handed songs ([next]). A playlist is not a station (Reed, 2026-12-20): once the order runs out nothing is
     * added, and the radio's pool never stands in for it.
     */
    private class PlayingPlaylist(
        val guid: String,
        val title: String,
        /** The listener can turn it on and off from the player while it plays (Reed, 2026-12-20). */
        var shuffle: Boolean,
        /** Everything in it that can play, in the curator's order: what a change of shuffle or another lap is built from. */
        var base: List<PlaylistQueue.Entry>,
        entries: List<PlaylistQueue.Entry>,
        var next: Int = 0,
        /**
         * A playlist; an album played the same way ([Pins.ALBUM]) with [songIds] in the album's order; or
         * the member's favorites ([PlaylistQueue.FAVORITES]), read from the phone's copy of them.
         */
        val kind: String = Pins.PLAYLIST,
        val songIds: List<String> = emptyList(),
        /** Off unless the listener turns it on from the player. */
        var repeat: PlaylistQueue.Repeat = PlaylistQueue.Repeat.OFF,
    ) {
        /** The play order: [base], or each of its songs once in a random order. */
        var entries: List<PlaylistQueue.Entry> = entries
            set(value) { field = value; places = null }
        private var places: Map<Int, Int>? = null

        /** Where the entry at [position] is in the play order; -1 when it is not there. */
        fun indexOf(position: Int?): Int {
            if (position == null) return -1
            val known = places ?: HashMap<Int, Int>(entries.size * 2).also { m ->
                entries.forEachIndexed { i, e -> m.putIfAbsent(e.position, i) }
                places = m
            }
            return known[position] ?: -1
        }

        /**
         * It ran to its end and sits stopped at its top. Pressing play starts it over; a song the listener picks
         * instead (a favorite, a search result, Recently Played) finds nothing playing, and the radio starts with it.
         */
        var ended = false

        /** A song has played since it last started from its top. Repeat never starts a lap after one in which nothing could play. */
        var played = false
    }
    private var playlist: PlayingPlaylist? = null

    private fun playlistEnded() = mode == Mode.PLAYLIST && playlist?.ended == true

    /**
     * Sets [mode] and tells the screens what is playing, so Home can say when the radio is not. It is also what a
     * resume after a restart returns to.
     */
    private fun setMode(m: Mode, playing: PlayingPlaylist? = null) {
        mode = m
        playlist = playing.takeIf { m == Mode.PLAYLIST }
        if (m == Mode.PLAYLIST) feed.clear()
        // What the session offers depends on the mode (Next on a list's last song), and nothing else tells it.
        if (::sessionPlayer.isInitialized && Looper.myLooper() == player.applicationLooper) sessionPlayer.refresh()
        announce()
    }

    /**
     * Says what is playing and how (shuffled, on repeat): to the screens, to the record a restart resumes from, and
     * to the player, which does Repeat One itself. Called again when the listener changes shuffle or repeat.
     */
    private fun announce() {
        val p = playlist
        lastPlayed.setPlaylist(p?.let { LastPlayed.Playlist(it.guid, it.title, it.shuffle, it.kind, it.songIds, it.repeat.name) })
        // Repeat One is the player's own: the song starts again at its end, and Skip still moves on. Repeat All is
        // not: the player only ever holds part of a long playlist, so its "all" would loop that part (finishPlaylist).
        player.repeatMode = if (p?.repeat == PlaylistQueue.Repeat.ONE) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        session?.setSessionExtras(Bundle().apply {
            if (p != null) {
                putString(EXTRA_PLAYLIST_GUID, p.guid)
                putString(EXTRA_PLAYLIST_TITLE, p.title)
                putBoolean(EXTRA_PLAYLIST_SHUFFLE, p.shuffle)
                putString(EXTRA_PLAYLIST_KIND, p.kind)
                putString(EXTRA_PLAYLIST_REPEAT, p.repeat.name)
            } else {
                // Which station is on: its card shows it playing, and the player shows its name.
                putString(EXTRA_STATION_ID, stationId)
                // A station deleted while its last song plays keeps its name to the end of it.
                Stations.get(this@RadioService, stationId)?.name?.let { stationName = it }
                putString(EXTRA_STATION_NAME, stationName)
            }
        })
        publishQueue()
    }

    /** The play order and the place in it, for the player's queue panel. */
    private fun publishQueue() {
        val p = playlist
        if (p == null || mode != Mode.PLAYLIST) { PlayQueue.state.value = null; return }
        val at = p.indexOf(player.currentMediaItem?.let(::playlistPositionOf))
        PlayQueue.state.value = PlayQueue.State(p.guid, p.entries, if (at >= 0) at else p.indexOf(playlistCarriesOnAt()), playing = at >= 0)
    }
    private var appending = false
    private var networkRetryDelayMs = NETWORK_RETRY_START_MS
    private val connection = ConnectionTrouble()
    private var connectionCheck: Job? = null

    override fun onCreate() {
        super.onCreate()
        // Debug builds: a silent test file set by an earlier launch stands in for every song after a restart too.
        DebugAudio.restore(this)
        unavailable = UnavailableSongs(this)
        notSongs = NotSongs(this)
        lastPlayed = LastPlayed(this)
        AutoBoostStore.load(this)
        stationId = lastPlayed.station() ?: Station.RADIO_ID

        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(ChartRepository.USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
        // Through the downloads' cache, read-only: a downloaded song plays from the phone, and streaming never fills it.
        val dataSource = CacheDataSource.Factory()
            .setCache(Downloads.cache(this))
            .setUpstreamDataSourceFactory(DefaultDataSource.Factory(this, http))
            .setCacheWriteDataSinkFactory(null)
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true, // pauses for calls, ducks for navigation prompts
            )
            .setHandleAudioBecomingNoisy(true) // pauses when headphones are unplugged
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(playerListener)

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply {
                setSmallIcon(R.drawable.ic_notification)
            },
        )

        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        sessionPlayer = SessionPlayer(player)
        session = MediaLibrarySession.Builder(this, sessionPlayer, sessionCallback)
            .setSessionActivity(openApp)
            .build()
    }

    /**
     * The player as the session shows it to a headset, a car, the lock screen and the app's own screens. It differs
     * from the player in one thing: Next on a list's last song.
     *
     * The player has no song after the last one, so by itself it tells everyone that Next cannot be pressed there
     * and drops the press: a headset's button did nothing, and a car showed no Next. Here Next stays on offer for as
     * long as a list plays, and on its last song does what the app's own Skip does: the list ends, back at its top,
     * or starts over under Repeat. The service itself keeps working with the player directly.
     */
    private inner class SessionPlayer(player: Player) : ForwardingSimpleBasePlayer(player) {
        override fun getState(): State {
            val state = super.getState()
            if (mode != Mode.PLAYLIST || playlist == null || player.mediaItemCount == 0 || player.isPlayingAd) return state
            val has = state.availableCommands
            if (has.contains(Player.COMMAND_SEEK_TO_NEXT) && has.contains(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)) return state
            return state.buildUpon()
                .setAvailableCommands(has.buildUpon().add(Player.COMMAND_SEEK_TO_NEXT).add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM).build())
                .build()
        }

        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
            val next = seekCommand == Player.COMMAND_SEEK_TO_NEXT || seekCommand == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM
            if (next && mode == Mode.PLAYLIST && playlist != null) {
                // The list's next songs first, if any are still to be handed over: only then is "none follows" true.
                topUpPlaylist()
                if (!player.hasNextMediaItem()) {
                    finishPlaylist()
                    return Futures.immediateVoidFuture()
                }
            }
            return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        }

        /** The mode changed: what is on offer may have, with no change in the player to say so. */
        fun refresh() = invalidateState()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app away in the app switcher stops the music, as YouTube Music does (Reed, 2026-12-23). Leaving
        // the app any other way (Home, another app) keeps it playing.
        pauseAllPlayersAndStopSelf()
    }

    override fun onDestroy() {
        saveLastPlayed()
        handler.removeCallbacksAndMessages(null)
        scope.cancel()
        session?.release()
        session = null
        player.release()
        super.onDestroy()
    }

    /**
     * The opening of a fresh radio session: a new shuffled pass. When [resume] is set and the last
     * song played is still in the pool, it comes first, at the point where it stopped.
     */
    private suspend fun freshStart(
        resume: Boolean,
        /** The station's songs, when the caller has gathered them already. */
        gathered: Gathered? = null,
    ): Pair<MediaSession.MediaItemsWithStartPosition?, String?> {
        // A pass of the pool is the radio's, never a list's.
        if (mode == Mode.PLAYLIST) setMode(Mode.RADIO)
        val built = gathered ?: gather(stationId)
        use(built)
        built.failure?.let { return null to it }
        val pass = nextPass(lastPlayedId = null).toMutableList()
        if (pass.isEmpty()) return null to "There's nothing to play right now. Try again later."
        var startPosition = 0L
        if (resume) {
            lastPlayed.get()?.let { (id, position) ->
                val index = pass.indexOfFirst { it.id == id }
                if (index >= 0) {
                    pass.add(0, pass.removeAt(index))
                    startPosition = position
                }
            }
        }
        return MediaSession.MediaItemsWithStartPosition(feed.start(pass).map { it.toRadioItem() }, 0, startPosition) to null
    }

    /** A station's songs and how each plays, gathered before any of it is put to use. */
    private class Gathered(
        val stationId: String,
        val pool: List<Song>,
        val oftenOf: Map<String, Often>,
        val repeats: Map<String, Int>,
        val reasons: Map<String, PickReason>,
        val sourceTitles: Map<String, String>,
        /** Why there is nothing to play; null exactly when [pool] has songs. */
        val failure: String?,
        /** The station asked for is gone and no other can take its place. */
        val noStations: Boolean = false,
    )

    /** Rebuilds [pool] for the station playing. Returns a reason when there is nothing to build it from. */
    private suspend fun buildPool(): String? = gather(stationId).also { use(it) }.failure

    /** Makes [g] the pool, and its station the one playing, and says so to the screens. */
    private fun use(g: Gathered) {
        if (g.stationId != stationId) {
            useStation(g.stationId)
            announce()
        }
        noStations = g.noStations
        pool = g.pool
        oftenOf = g.oftenOf
        repeatsOf = g.repeats
        reasons = g.reasons
        sourceTitles = g.sourceTitles
    }

    /** Gathers the songs of the station [id], changing nothing. */
    private suspend fun gather(id: String): Gathered {
        // A station deleted while it played: the first one left carries on in its place. With none left, or one with
        // nothing to play, nothing does, and the song playing is the last.
        val asked = Stations.get(this, id)
        val station = asked ?: Stations.load(this).firstOrNull()
            ?: return Gathered(id, emptyList(), emptyMap(), emptyMap(), emptyMap(), emptyMap(), NO_STATIONS, noStations = true)
        val built = StationInputs.build(this, station)
        // The OnlyBoosts Radio has something to play when its sources bring nothing (Favorites Only and no favorites
        // yet, or logged out): it plays as a new listener's radio does. Emptied by hand, it plays nothing.
        val fallback = built.first.songs.isEmpty() && station.id == Station.RADIO_ID && station.sources.isNotEmpty()
        val used = if (fallback) Stations.fromRadioSettings(RadioSettings.Start.YEAR, RadioSettings.DEFAULT_TIMES).copy(demuOnly = station.demuOnly) else station
        val (result, failure) = if (fallback) StationInputs.build(this, used) else built
        val pool = result.songs
        val oftenOf = pool.associate { it.id to result.often(it.id) }
        val reasons = pool.associate {
            it.id to when (result.kindOf(it.id)) {
                StationSource.Kind.FAVORITES, StationSource.Kind.FAVORITE_ALBUMS -> PickReason.FAVORITE
                StationSource.Kind.FOR_YOU -> PickReason.FOR_YOU
                StationSource.Kind.PLAYLIST -> PickReason.PLAYLIST
                // The player already names the album; a song added by hand needs no line.
                StationSource.Kind.ALBUM -> PickReason.ALBUM
                StationSource.Kind.SONGS -> PickReason.LIST
                StationSource.Kind.CHART, null -> PickReason.CHART
            }
        }
        val sourceTitles = pool.mapNotNull { song ->
            result.sourceOf[song.id]?.let { i -> used.sources.getOrNull(i) }
                ?.takeIf { it.kind == StationSource.Kind.PLAYLIST }?.title?.let { song.id to it }
        }.toMap()
        val why = when {
            pool.isNotEmpty() -> null
            failure != null -> failure
            station.sources.isEmpty() -> "${station.name} has nothing in it yet. Tune it to add a source."
            station.demuOnly -> "None of ${station.name}'s songs are on the DeMu list. Tune it to add a source or turn off DeMu Only."
            else -> "There's nothing to play on ${station.name} right now. Try again later."
        }
        // The stand-in has nothing: the deleted station's songs must not play on under its name.
        if (asked == null && pool.isEmpty()) return Gathered(id, emptyList(), emptyMap(), emptyMap(), emptyMap(), emptyMap(), why, noStations = true)
        return Gathered(station.id, pool, oftenOf, result.repeats, reasons, sourceTitles, why)
    }

    /** Makes [id] the station playing, here and in the record a resume returns to. */
    private fun useStation(id: String) {
        stationId = id
        lastPlayed.setStation(id)
    }

    /**
     * Starts [newMode] (for the radio, the station [station]), or resumes it if it is only paused. Returns null on
     * success.
     */
    private suspend fun start(newMode: Mode, station: String = stationId): String? {
        val sameStation = newMode != Mode.RADIO || station == stationId
        if (player.mediaItemCount > 0 && newMode == mode && sameStation) {
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
            return null
        }
        // Another station's songs are gathered before anything changes: with nothing to play on it, whatever was
        // playing plays on, under its own name, and the listener is told why.
        val gathered = if (newMode == Mode.RADIO) gather(station).also { g -> g.failure?.let { return it } } else null
        setMode(newMode)
        val (start, failure) = freshStart(resume = false, gathered)
        if (start == null) return failure
        player.setMediaItems(start.mediaItems, start.startIndex, start.startPositionMs)
        player.prepare()
        player.play()
        return null
    }

    /**
     * A playlist's songs that can play, in the curator's order, or the reason there are none. [keep] is a position
     * the listener picked: it is tried even if its link was dead earlier today.
     */
    private suspend fun playlistBase(
        guid: String, keep: Int?,
        kind: String = Pins.PLAYLIST, songIds: List<String> = emptyList(),
        /** The song tapped, by id: like [keep], it is tried whatever happened to it earlier today. */
        keepSongId: String? = null,
    ): Pair<List<PlaylistQueue.Entry>?, String?> {
        val album = kind == Pins.ALBUM
        val favorites = kind == PlaylistQueue.FAVORITES
        val all = if (favorites) {
            // The member's favorites as a list (Reed, 2026-12-20), from the phone's copy. Nothing is asked of anyone.
            favoriteEntries(guid).ifEmpty {
                return null to if (guid == PlaylistQueue.FAVORITE_ALBUMS_GUID) "No favorite albums to play yet." else "No favorite songs to play yet."
            }
        } else if (kind == PlaylistQueue.SONGS) {
            // A list of songs handed over whole (a search's songs, Recently Played), as the phone kept it.
            savedSongList().filter { it.audioUrl.startsWith("https://") || it.audioUrl.startsWith("http://") }
                .mapIndexed { i, s -> PlaylistQueue.Entry(i + 1, s) }
                .ifEmpty { return null to "Those songs can't be played right now." }
        } else if (album) {
            // An album (PLAN.md Albums): its songs as the phone kept them, from the favorites or from its own feed.
            PlaylistQueue.albumEntries(songIds, Albums.lookup(this, guid))
                .ifEmpty { return null to "This album's songs aren't on this phone. Open it again with a connection." }
        } else {
            val tracks = when (val got = PlaylistRepository(this).songs(guid, all = true)) {
                // Part of a list is never played as if it were the list.
                is PlaylistRepository.Songs.Ok -> if (got.complete) got.tracks else return null to CANT_REACH
                PlaylistRepository.Songs.Gone -> return null to "OnlyBoosts no longer lists this playlist."
                PlaylistRepository.Songs.Failed -> return null to CANT_REACH
            }
            tracks.mapNotNull { t -> PlaylistQueue.songOf(t)?.let { PlaylistQueue.Entry(t.position, it) } }
        }
        val notSong = notSongs.all()
        val dead = unavailable.current()
        // A playlist plays everything in it, unless the listener's setting leaves Don't Recommend out (Reed, 2026-12-20).
        // The favorites keep their own rule ([favoriteEntries]) whatever that setting says.
        val lists = if (!favorites && RadioSettings.load(this).skipDontRecommendInPlaylists) ListsCache.load(this) else null
        val order = PlaylistQueue.arrange(all, shuffle = false, skip = { e ->
            e.song.id in notSong ||
                (e.song.id != keepSongId && ((e.song.id in dead && e.position != keep) || lists?.excludes(e.song) == true))
        })
        if (order.isNotEmpty()) return order to null
        return null to when {
            favorites -> "None of your favorites can be played right now."
            album -> "Nothing in this album can be played right now."
            else -> "Nothing in this playlist can be played right now."
        }
    }

    /** Keeps a list of songs handed over whole ([PlaylistQueue.SONGS]), so it plays and resumes from the phone's copy. */
    private fun keepSongList(songs: List<Song>) {
        val file = java.io.File(filesDir, SONG_LIST_FILE)
        val tmp = java.io.File(file.path + ".tmp")
        tmp.writeText(songsJson.encodeToString(ListSerializer(Song.serializer()), songs.distinctBy { it.id }))
        tmp.renameTo(file)
    }

    private fun savedSongList(): List<Song> = try {
        songsJson.decodeFromString(ListSerializer(Song.serializer()), java.io.File(filesDir, SONG_LIST_FILE).readText())
    } catch (e: Exception) {
        emptyList()
    }

    /** The member's favorites as a list, by the favorites' own Don't Recommend rule ([PlaylistQueue.favoriteEntries]). */
    private fun favoriteEntries(scope: String): List<PlaylistQueue.Entry> {
        val lists = ListsCache.load(this)
        val albums = if (scope == PlaylistQueue.FAVORITE_ALBUMS_GUID) FavoritesRepository.favoriteAlbumGuids(this) else emptySet()
        return PlaylistQueue.favoriteEntries(
            FavoritesRepository.savedSongs(this), FavoritesRepository.chosenSongIds(this), scope, albums, lists::excludesSong,
        )
    }

    /** The first of [entries] at or after [from] that is kept on the phone, or -1 (none, or nothing is downloaded). */
    private fun downloadedFrom(entries: List<PlaylistQueue.Entry>, from: Int): Int {
        val have = Downloads.done.value
        return if (have.isEmpty()) -1 else PlaylistQueue.nextWhere(entries, from) { it.song.id in have }
    }

    /**
     * Plays a playlist: in the curator's order from the top, or from the song at [startPosition] the listener tapped;
     * or every song once, shuffled. It stops at its end. Null when it plays; otherwise what to tell the listener.
     */
    private suspend fun startPlaylist(
        guid: String, title: String, shuffle: Boolean, startPosition: Int?,
        kind: String = Pins.PLAYLIST, songIds: List<String> = emptyList(),
        /** The song tapped, by id, where the list's own numbering is not known to the screen (favorites, an album, a search). */
        startSongId: String? = null,
    ): String? {
        val (start, failure) = playlistStart(guid, title, shuffle, startPosition, kind, songIds, startSongId)
        if (start == null) return failure
        player.setMediaItems(start.mediaItems, start.startIndex, start.startPositionMs)
        player.prepare()
        player.play()
        return null
    }

    /**
     * [startPlaylist]'s songs, made the playlist playing, for whoever hands them to the player: the app's own command,
     * or the car's choice ([onSetMediaItems][MediaLibrarySession.Callback.onSetMediaItems]). Null and the reason when
     * it can't play.
     */
    private suspend fun playlistStart(
        guid: String, title: String, shuffle: Boolean, startPosition: Int?,
        kind: String = Pins.PLAYLIST, songIds: List<String> = emptyList(), startSongId: String? = null,
    ): Pair<MediaSession.MediaItemsWithStartPosition?, String?> {
        if (guid.isEmpty()) return null to CANT_PLAY
        val (base, failure) = playlistBase(guid, keep = startPosition, kind = kind, songIds = songIds, keepSongId = startSongId)
        if (base == null) return null to failure
        // A tapped song the list cannot play says so, rather than the list starting somewhere else.
        val at = startPosition ?: startSongId?.let { id -> base.firstOrNull { it.song.id == id }?.position ?: return null to CANT_PLAY }
        val order = PlaylistQueue.arrange(base, shuffle)
        var start = if (shuffle) 0 else PlaylistQueue.startIndex(order, at)
        // With no connection the favorites begin at the first one kept on the phone, when any is.
        if (kind == PlaylistQueue.FAVORITES && !isOnline()) downloadedFrom(order, start).takeIf { it >= 0 }?.let { start = it }
        val (items, index) = enterPlaylist(PlayingPlaylist(guid, title, shuffle, base, order, kind = kind, songIds = songIds), start)
        return MediaSession.MediaItemsWithStartPosition(items, index, 0) to null
    }

    /** Makes [p] the playlist playing; returns the first songs to hand the player and where among them it starts. */
    private fun enterPlaylist(p: PlayingPlaylist, start: Int): Pair<List<MediaItem>, Int> {
        setMode(Mode.PLAYLIST, p)
        return windowAt(p, start)
    }

    /** The part of [p]'s order the player is handed around [start], and where among those songs [start] is. */
    private fun windowAt(p: PlayingPlaylist, start: Int): Pair<List<MediaItem>, Int> {
        val w = PlaylistQueue.window(p.entries.size, start, KEEP_BEHIND, PLAYLIST_BATCH)
        p.next = w.to
        return p.entries.subList(w.from, w.to).map { it.toMediaItem(p) } to (start - w.from)
    }

    /**
     * A tap on a song in the player's queue panel: on to that song, in the order that is playing. Shuffle and repeat
     * stay as they are; starting the playlist again would reshuffle it.
     */
    private fun jumpInPlaylist(position: Int): String? {
        val p = playlist?.takeIf { mode == Mode.PLAYLIST } ?: return CANT_PLAY
        val i = p.indexOf(position)
        if (i < 0) return CANT_PLAY
        p.ended = false
        val (items, index) = windowAt(p, i)
        player.setMediaItems(items, index, 0)
        player.prepare()
        player.play()
        return null
    }

    /**
     * Shuffle turned on or off from the player while the playlist plays ([PlaylistQueue.reorder]). The song playing
     * carries on untouched; the playlist's songs around it are replaced with the new order's. Songs the listener cut
     * in with that are still to come stay where they are.
     */
    private fun setPlaylistShuffle(on: Boolean) {
        val p = playlist?.takeIf { mode == Mode.PLAYLIST } ?: return
        if (p.shuffle == on || player.mediaItemCount == 0) return
        if (p.ended) {
            // Stopped at its top after its last song: there is no song playing to keep, so it is set up again from
            // its top in the order asked for, still stopped (and still asking for no song's file).
            p.shuffle = on
            p.entries = PlaylistQueue.arrange(p.base, on)
            val (items, index) = windowAt(p, 0)
            player.setMediaItems(items, index, 0)
            announce()
            return
        }
        val playing = player.currentMediaItem?.let(::playlistPositionOf)
        val r = PlaylistQueue.reorder(p.base, on, playing, carryOn = playlistCarriesOnAt())
        p.shuffle = on
        p.entries = r.entries
        val current = player.currentMediaItemIndex
        val last = player.mediaItemCount - 1
        if ((current + 1..last).all { playlistPositionOf(player.getMediaItemAt(it)) != null }) {
            if (last > current) player.removeMediaItems(current + 1, last + 1)
        } else {
            for (i in last downTo current + 1) if (playlistPositionOf(player.getMediaItemAt(i)) != null) player.removeMediaItem(i)
        }
        if (current > 0) player.removeMediaItems(0, current)
        // In the curator's order the songs before this one go back behind it, so Previous is the song before.
        if (r.at > 0) {
            player.addMediaItems(0, p.entries.subList((r.at - KEEP_BEHIND).coerceAtLeast(0), r.at).map { it.toMediaItem(p) })
        }
        val to = (r.from + PLAYLIST_BATCH).coerceAtMost(p.entries.size)
        if (to > r.from) player.addMediaItems(p.entries.subList(r.from, to).map { it.toMediaItem(p) })
        p.next = to
        announce()
    }

    /** Repeat chosen on the player while the playlist plays. */
    private fun setPlaylistRepeat(repeat: PlaylistQueue.Repeat) {
        val p = playlist?.takeIf { mode == Mode.PLAYLIST } ?: return
        if (p.repeat == repeat) return
        p.repeat = repeat
        announce()
    }

    /** A playlist's song says which playlist it came from; a favorite album's song, or a favorite, is a favorite. */
    private fun PlaylistQueue.Entry.toMediaItem(p: PlayingPlaylist) =
        song.toMediaItem(
            when (p.kind) {
                Pins.PLAYLIST -> PickReason.PLAYLIST
                Pins.ALBUM -> PickReason.ALBUM
                PlaylistQueue.SONGS -> PickReason.LIST
                else -> PickReason.FAVORITE
            },
            FromPlaylist(p.guid, p.title, position, p.kind),
        )

    /** Hands the player the playlist's next songs when few are left; nothing once its order has run out. */
    private fun topUpPlaylist() {
        val p = playlist ?: return
        val remaining = player.mediaItemCount - player.currentMediaItemIndex - 1
        if (remaining > TOP_UP_WHEN_REMAINING || p.next >= p.entries.size) return
        val to = (p.next + PLAYLIST_BATCH).coerceAtMost(p.entries.size)
        player.addMediaItems(p.entries.subList(p.next, to).map { it.toMediaItem(p) })
        p.next = to
        trimHistory()
    }

    /**
     * The playlist reached its end (or its last song could not play, or was skipped): it stops, back at its top, so
     * the next press of play, here, on the lock screen or on a headset, starts it over. Only stations loop. The
     * player is left unprepared, so no song's file is asked for until the listener presses play.
     *
     * With Repeat on (the listener's choice on the player) it starts over from its top instead, reshuffled when it
     * is shuffled, and without the songs found unplayable. Never after a lap in which nothing played: a playlist
     * whose songs are all unreachable stops like any other.
     */
    private fun finishPlaylist() {
        val p = playlist ?: return
        if (finishingPlaylist) return
        finishingPlaylist = true
        try {
            if (p.repeat != PlaylistQueue.Repeat.OFF && p.played) {
                val dead = unavailable.current()
                val notSong = notSongs.all()
                // The favorites are read again at each lap: a song favorited since joins, and one removed leaves.
                val base = if (p.kind == PlaylistQueue.FAVORITES) favoriteEntries(p.guid) else p.base
                val lap = PlaylistQueue.arrange(base, p.shuffle, skip = { it.song.id in dead || it.song.id in notSong })
                if (lap.isNotEmpty()) {
                    val again = PlayingPlaylist(p.guid, p.title, p.shuffle, base, lap, kind = p.kind, songIds = p.songIds, repeat = p.repeat)
                    val (items, index) = enterPlaylist(again, 0)
                    player.setMediaItems(items, index, 0)
                    player.prepare()
                    player.play()
                    return
                }
            }
            player.stop()
            player.pause()
            // A last song that could not play leaves its error on the player, and stop() keeps it there for a car or
            // a watch to go on showing. Only prepare() clears it; with nothing queued, prepare() asks for no file.
            if (player.playerError != null) {
                player.clearMediaItems()
                player.prepare()
                player.stop()
            }
            val again = PlayingPlaylist(p.guid, p.title, p.shuffle, p.base, PlaylistQueue.arrange(p.base, p.shuffle), kind = p.kind, songIds = p.songIds, repeat = p.repeat)
            again.ended = true
            val (items, index) = enterPlaylist(again, 0)
            player.setMediaItems(items, index, 0)
        } finally {
            finishingPlaylist = false
        }
    }

    /** True while [finishPlaylist] is resetting the player, whose own steps would otherwise call it again. */
    private var finishingPlaylist = false

    /**
     * A resume after a restart, when a playlist was what played last: back to it, where it stopped. Null when the
     * radio played last or the playlist cannot be read, and the radio resumes as before. The service takes the
     * playlist on only when the answer is [forPlayback]; the system also asks just to draw its resume card.
     */
    private suspend fun resumePlaylist(forPlayback: Boolean): MediaSession.MediaItemsWithStartPosition? {
        val last = lastPlayed.playlist() ?: return null
        val favorites = last.kind == PlaylistQueue.FAVORITES
        val saved = lastPlayed.playlistPosition()
        val base = try {
            playlistBase(last.guid, keep = saved.takeIf { !favorites }, kind = last.kind, songIds = last.songIds).first
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return null
        // The favorites' numbers are places in the list as it was. It may have changed since, so the song is looked for.
        val at = if (favorites) PlaylistQueue.positionOfSong(base, lastPlayed.get()?.first, saved) else saved
        // Shuffled, it is shuffled anew, with the song it stopped on in front.
        val order = PlaylistQueue.arrange(base, last.shuffle, first = at.takeIf { last.shuffle })
        val start = if (last.shuffle) 0 else PlaylistQueue.startIndex(order, at)
        val positionMs = lastPlayed.get()?.takeIf { it.first == order[start].song.id }?.second ?: 0L
        val p = PlayingPlaylist(
            last.guid, last.title, last.shuffle, base, order, kind = last.kind, songIds = last.songIds,
            repeat = PlaylistQueue.Repeat.of(last.repeat),
        )
        if (forPlayback) {
            val (items, index) = enterPlaylist(p, start)
            return MediaSession.MediaItemsWithStartPosition(items, index, positionMs)
        }
        val w = PlaylistQueue.window(order.size, start, KEEP_BEHIND, PLAYLIST_BATCH)
        return MediaSession.MediaItemsWithStartPosition(order.subList(w.from, w.to).map { it.toMediaItem(p) }, start - w.from, positionMs)
    }

    /**
     * The radio settings changed: rebuild the pool, and replace everything after the song playing now with a fresh
     * pass, so the change is heard from the next song. A list (a playlist, an album, the favorites) doesn't use
     * the settings.
     */
    private suspend fun settingsChanged(changed: String?) = settingsLock.withLock {
        // One change at a time, so quick taps end on the last choice rather than whichever pool finished building last.
        if (player.mediaItemCount == 0 || mode != Mode.RADIO) return@withLock
        // Another station was tuned: this one plays on as it was. A station deleted while it plays is a change to it.
        val gone = Stations.get(this, stationId) == null
        if (changed != null && changed != stationId && !gone) return@withLock
        buildPool()
        // Its name may have changed, or another station took over from a deleted one.
        announce()
        // The station playing deleted, and nothing to take its place: the song playing is the last.
        if (noStations) {
            val current = player.currentMediaItemIndex
            if (player.mediaItemCount > current + 1) player.removeMediaItems(current + 1, player.mediaItemCount)
            feed.retain { false }
            return@withLock
        }
        // Nothing to switch to (the chart unreachable with no copy on the phone): the queue stays as it is.
        val pass = nextPass(lastPlayedId = player.currentMediaItem?.mediaId).ifEmpty { return@withLock }
        val current = player.currentMediaItemIndex
        if (player.mediaItemCount > current + 1) player.removeMediaItems(current + 1, player.mediaItemCount)
        player.addMediaItems(feed.start(pass).map { it.toRadioItem() })
    }

    /** Don't Recommend changed: rebuild the pool and drop upcoming songs that left it. */
    private suspend fun listsChanged() {
        if (player.mediaItemCount == 0) return
        if (mode == Mode.PLAYLIST) { playlistListsChanged(); return }
        buildPool()
        val keep = pool.mapTo(HashSet()) { it.id }
        for (i in player.mediaItemCount - 1 downTo player.currentMediaItemIndex + 1) {
            if (player.getMediaItemAt(i).mediaId !in keep) player.removeMediaItem(i)
        }
        feed.retain { it.id in keep }
        topUpIfNeeded()
    }

    /**
     * In a playlist the two lists change nothing by default: it plays everything in it. With the listener's setting
     * on, songs now on Don't Recommend leave what is still to come. The radio's pool is never brought in. The
     * favorites follow their own rule whatever the setting: a song that is there only through a favorite album leaves
     * when Don't Recommend is said on it, and one favorited by itself stays.
     */
    private fun playlistListsChanged() {
        val p = playlist ?: return
        val favorites = p.kind == PlaylistQueue.FAVORITES
        if (!favorites && !RadioSettings.load(this).skipDontRecommendInPlaylists) return
        val lists = ListsCache.load(this)
        val chosen = if (favorites) FavoritesRepository.chosenSongIds(this) else emptySet()
        val out = p.entries
            .filter { if (favorites) it.song.id !in chosen && lists.excludesSong(it.song) else lists.excludes(it.song) }
            .mapTo(HashSet()) { it.song.id }
        if (out.isEmpty()) return
        for (i in player.mediaItemCount - 1 downTo player.currentMediaItemIndex + 1) {
            val item = player.getMediaItemAt(i)
            // Only the playlist's own songs: one the listener cut in with (a favorite, a search) was chosen.
            if (item.mediaId in out && item.mediaMetadata.extras?.getString(EXTRA_PLAYLIST_GUID) == p.guid) player.removeMediaItem(i)
        }
        p.entries = p.entries.filterIndexed { i, e -> i < p.next || e.song.id !in out }
        p.base = p.base.filter { it.song.id !in out }
        topUpPlaylist()
        publishQueue()
    }

    /** Appends the next pass when the current one is close to running out. */
    private fun topUpIfNeeded() {
        if (mode == Mode.PLAYLIST) { topUpPlaylist(); return }
        val remaining = player.mediaItemCount - player.currentMediaItemIndex - 1
        if (remaining > TOP_UP_WHEN_REMAINING || appending || player.mediaItemCount == 0) return
        // The round goes on: its next batch, with nothing worked out again.
        if (!feed.isEmpty) {
            player.addMediaItems(feed.next().map { it.toRadioItem() })
            trimHistory()
            return
        }
        appending = true
        scope.launch {
            try {
                // The chart or the favorites may have changed; rebuild the pool from the latest copies.
                buildPool()
                val last = player.getMediaItemAt(player.mediaItemCount - 1).mediaId
                val pass = nextPass(lastPlayedId = last)
                player.addMediaItems(feed.start(pass).map { it.toRadioItem() })
                trimHistory()
            } finally {
                appending = false
            }
        }
    }

    /**
     * The next shuffled pass. With no connection and songs downloaded, only those: the pool's downloaded songs, or every
     * downloaded song when none of the pool is (they are all favorites, so none plays twice).
     */
    private fun nextPass(lastPlayedId: String?): List<Song> {
        // No station left to play, not even the downloads offline.
        if (noStations) return emptyList()
        if (isOnline()) {
            return shuffler.nextPass(pool, unavailable = unavailable.current(), lastPlayedId = lastPlayedId, often = oftenOf, repeats = repeatsOf)
        }
        val local = Downloads.songs()
        if (local.isEmpty()) {
            return shuffler.nextPass(pool, unavailable = unavailable.current(), lastPlayedId = lastPlayedId, often = oftenOf, repeats = repeatsOf)
        }
        val ids = local.mapTo(HashSet()) { it.id }
        val offline = pool.filter { it.id in ids }.ifEmpty { local }
        return shuffler.nextPass(offline, lastPlayedId = lastPlayedId)
    }

    /**
     * The connection is gone and this song isn't downloaded: drop what can't play offline and go on with downloaded
     * songs. False when nothing is downloaded (or this song is), so the usual wait-and-retry applies.
     */
    private fun continueOffline(): Boolean {
        // A playlist waits for the connection; it never turns into the downloaded favorites.
        if (mode == Mode.PLAYLIST) return favoritesContinueOffline()
        val have = Downloads.done.value
        if (have.isEmpty() || player.currentMediaItem?.mediaId in have) return false
        val current = player.currentMediaItemIndex
        for (i in player.mediaItemCount - 1 downTo current + 1) {
            if (player.getMediaItemAt(i).mediaId !in have) player.removeMediaItem(i)
        }
        feed.retain { it.id in have }
        if (player.mediaItemCount - 1 == current) {
            val batch = feed.next().ifEmpty { feed.start(nextPass(lastPlayedId = player.currentMediaItem?.mediaId)) }
            player.addMediaItems(batch.map { it.toRadioItem() })
        }
        if (player.mediaItemCount - 1 == current) return false
        player.removeMediaItem(current)
        player.prepare()
        player.play()
        return true
    }

    /**
     * The favorites list with no connection, at a song that is not kept on the phone: on to the next one that is, in
     * the order playing. Past the last of them the list is at its end (and starts over under Repeat). False when
     * nothing in it is downloaded, or this song is, so the usual wait-and-retry applies. A playlist or an album
     * always waits.
     */
    private fun favoritesContinueOffline(): Boolean {
        val p = playlist?.takeIf { it.kind == PlaylistQueue.FAVORITES } ?: return false
        val current = player.currentMediaItem ?: return false
        val have = Downloads.done.value
        if (current.mediaId in have || p.entries.none { it.song.id in have }) return false
        // After a song of the list, the songs behind it; after one the listener cut in with, where the list carries on.
        val own = playlistPositionOf(current)
        val from = if (own != null) p.indexOf(own) + 1 else p.indexOf(playlistCarriesOnAt()).let { if (it < 0) p.entries.size else it }
        val next = PlaylistQueue.nextWhere(p.entries, from) { it.song.id in have }
        if (next < 0) { finishPlaylist(); return true }
        return jumpInPlaylist(p.entries[next].position) == null
    }

    /** Keeps the playlist from growing forever over a long day of listening; keeps some history for Previous. */
    private fun trimHistory() {
        val removeCount = player.currentMediaItemIndex - KEEP_BEHIND
        if (removeCount > 0) player.removeMediaItems(0, removeCount)
    }

    /**
     * The player's X (Reed, 2026-12-22): the music stops and nothing is left queued, so the player leaves the screen
     * and the notification goes. The next Play starts fresh. Where it was is kept, as when the app is swiped away.
     */
    private fun close() {
        saveLastPlayed()
        player.stop()
        player.clearMediaItems()
        setMode(Mode.RADIO)
    }

    private fun saveLastPlayed() {
        val item = player.currentMediaItem ?: return
        lastPlayed.set(item.mediaId, player.currentPosition, playlistPositionOf(item) ?: playlistCarriesOnAt())
    }

    /** The song's place in the playlist playing, when it is one of the playlist's own songs. */
    private fun playlistPositionOf(item: MediaItem): Int? {
        val p = playlist ?: return null
        val e = item.mediaMetadata.extras ?: return null
        return if (e.getString(EXTRA_PLAYLIST_GUID) == p.guid && e.containsKey(EXTRA_PLAYLIST_POSITION)) e.getInt(EXTRA_PLAYLIST_POSITION) else null
    }

    /**
     * While a song the listener cut in with plays (a favorite, a search result): the place in the playlist it carries
     * on from afterwards, so a resume after a restart returns there and not to the playlist's top.
     */
    private fun playlistCarriesOnAt(): Int? {
        if (mode != Mode.PLAYLIST) return null
        for (i in player.currentMediaItemIndex + 1 until player.mediaItemCount) {
            playlistPositionOf(player.getMediaItemAt(i))?.let { return it }
        }
        return null
    }

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // When this song became the one playing, for its auto boost record. Media3 reports the old song's end
            // (onPositionDiscontinuity) before this, so the song that just ended still has its own time here.
            currentSince = mediaItem?.mediaId?.let { it to System.currentTimeMillis() / 1000 }
            networkRetryDelayMs = NETWORK_RETRY_START_MS
            saveLastPlayed()
            // A song that follows on by itself never leaves READY or stops playing, so neither callback below
            // fires for it: the non-song check and the history entry happen here as well.
            publishQueue()
            if (player.playbackState == Player.STATE_READY && skipIfNotASong()) return
            if (player.isPlaying) recordPlayed()
            topUpIfNeeded()
            preloadCovers()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            // A new pass, a settings change or a song taken out: the songs coming up may have changed.
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) preloadCovers()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) saveLastPlayed() else recordPlayed()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // Play was pressed on a playlist stopped at its end: it is playing again.
            if (playWhenReady) playlist?.ended = false
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            // ⚠️ AUTO BOOST ONLY ON A SONG THAT PLAYED TO ITS END (AutoBoostTrigger): a skip, a seek, or a song taken out
            // after an error never pays.
            if (AutoBoostTrigger.finishedByTransition(reason)) oldPosition.mediaItem?.let { autoBoost(it, oldPosition.positionMs) }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            // A list's last song ended: nothing follows, so no transition says so. Once per end, and before the list is
            // put back to its top below.
            if (endLatch.onState(playbackState, player.playbackState)) player.currentMediaItem?.let { autoBoost(it, player.currentPosition) }
            if (playbackState == Player.STATE_READY) {
                networkRetryDelayMs = NETWORK_RETRY_START_MS
                connectionCheck?.cancel()
                unavailable.unmark(connection.played())
                skipIfNotASong()
            }
            // Only a playlist runs out of songs. The player's state now, not the event's: an event can arrive late,
            // after the playlist was already reset.
            if (player.playbackState == Player.STATE_ENDED && mode == Mode.PLAYLIST) finishPlaylist()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (!isOnline()) {
                if (continueOffline()) return
                retryAfterNetworkLoss()
                return
            }
            if (error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT) {
                timedOut(player.currentMediaItem?.mediaId)
                return
            }
            val item = player.currentMediaItem
            val couldNotConnect = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
            if (item == null || !couldNotConnect) {
                // The host answered (not found, not audio): the song's own fault, and proof the connection works.
                connection.answered()
                skipDeadSong()
                return
            }
            // It would not connect, though Android says the phone is online: this song's link, or the connection?
            act(connection.failed(item.mediaId), item.mediaId)
        }
    }

    /**
     * [songId]'s host did not answer in time (the player has already tried it four times over) while Android says
     * the phone is online: a slow connection, or a host that is not there any more? Waiting is right for the first
     * and never ends for the second, so the question is asked. If OnlyBoosts answers, the song's host is what is
     * slow, and the list goes on to the next song. The song is not written off: a weak signal can look the same,
     * and then the cost is one song passed over, not a song lost for a day. If OnlyBoosts does not answer either, it
     * is the connection, and the song is waited on as before.
     */
    private fun timedOut(songId: String?) {
        if (songId == null) { retryAfterNetworkLoss(); return }
        connectionCheck?.cancel()
        connectionCheck = scope.launch {
            val works = ConnectionCheck.works()
            if (player.currentMediaItem?.mediaId != songId || player.playerError == null) return@launch
            if (works) removeCurrentAndContinue() else retryAfterNetworkLoss()
        }
    }

    /** What [ConnectionTrouble] decided for [songId], the song that would not connect. */
    private fun act(verdict: ConnectionTrouble.Verdict, songId: String) {
        when (verdict) {
            ConnectionTrouble.Verdict.Dead -> skipDeadSong()
            ConnectionTrouble.Verdict.MoveOn -> removeCurrentAndContinue()
            is ConnectionTrouble.Verdict.Retry -> {
                unavailable.unmark(verdict.giveBack)
                if (!verdict.now) retryAfterNetworkLoss()
                else if (player.playerError != null && player.playWhenReady) player.prepare()
            }
            ConnectionTrouble.Verdict.Check -> {
                // One question at a time, and only the latest is answered: an older answer is about an older failure.
                connectionCheck?.cancel()
                connectionCheck = scope.launch {
                    val works = ConnectionCheck.works()
                    // The answer can come late. It counts only for the song still at hand, still failed.
                    if (player.currentMediaItem?.mediaId != songId || player.playerError == null) return@launch
                    act(connection.checked(songId, works), songId)
                }
            }
        }
    }

    /** The covers of the song playing and the next few, loaded ahead so a skip shows its cover at once. */
    private fun preloadCovers() {
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return
        val urls = ArrayList<String>(ArtCache.AHEAD + 1)
        var i = player.currentMediaItemIndex
        while (i != C.INDEX_UNSET && urls.size <= ArtCache.AHEAD) {
            player.getMediaItemAt(i).mediaMetadata.artworkUri?.let { urls.add(it.toString()) }
            i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
        }
        ArtCache.ahead(this, urls)
    }

    /** Hands the ENDED state to auto boost once per end. */
    private val endLatch = AutoBoostTrigger.EndLatch()

    /** The song playing (its media id) and when it became the one playing, in unix seconds. */
    private var currentSince: Pair<String, Long>? = null

    /**
     * [item] played to its end at [positionMs]: auto boost decides whether it pays (the switch, the wallet, the day's
     * limit, the splits). A live stream or a non-song never does; those are skipped before they end anyway.
     */
    private fun autoBoost(item: MediaItem, positionMs: Long) {
        if (item.mediaId.split('\n').size != 2) return
        if (positionMs <= 0 || SongRules.isTooLong(positionMs)) return
        val m = item.mediaMetadata
        val ex = m.extras
        // A record names the playlist a song was heard on, never a station, a song list or a favorited album.
        val playlist = ex?.getString(EXTRA_PLAYLIST_GUID)?.takeIf { it.isNotBlank() && ex.getString(EXTRA_PLAYLIST_KIND) == Pins.PLAYLIST }
        // When it was heard: ended now, started as long ago as it played (a pause inside it is not counted), but never
        // before it became the song playing: after a seek forward, its position is ahead of the time it was heard, and
        // a record's times must not reach into the song before it.
        val endedAt = System.currentTimeMillis() / 1000
        val since = currentSince?.takeIf { it.first == item.mediaId }?.second
        val heardFrom = (endedAt - positionMs / 1000).let { if (since != null && since <= endedAt) maxOf(it, since) else it }
        AutoBoostStore.songFinished(
            this,
            FinishedSong(
                id = item.mediaId,
                title = m.title?.toString().orEmpty(),
                artist = m.artist?.toString().orEmpty(),
                album = m.albumTitle?.toString().orEmpty(),
                feedUrl = ex?.getString(EXTRA_FEED_URL),
                endedAtSec = positionMs / 1000.0,
                playlistGuid = playlist,
                playlistTitle = playlist?.let { ex.getString(EXTRA_PLAYLIST_TITLE) },
                heardFromSec = heardFrom,
                heardToSec = endedAt,
            ),
        )
    }

    /** The song playing now joins the history, unless it is about to be skipped as a non-song. */
    private fun recordPlayed() {
        val item = player.currentMediaItem ?: return
        val duration = player.duration
        if (player.isCurrentMediaItemLive || (duration != C.TIME_UNSET && SongRules.isTooLong(duration))) return
        if (mode == Mode.PLAYLIST) playlist?.played = true
        val m = item.mediaMetadata
        val e = m.extras
        PlayHistory.record(
            this,
            Played(
                id = item.mediaId,
                title = m.title?.toString().orEmpty(),
                artist = m.artist?.toString().orEmpty(),
                album = m.albumTitle?.toString().orEmpty(),
                artUrl = m.artworkUri?.toString(),
                feedUrl = e?.getString(EXTRA_FEED_URL),
                sats = e?.takeIf { it.containsKey(EXTRA_SATS) }?.getLong(EXTRA_SATS),
                boosts = e?.takeIf { it.containsKey(EXTRA_BOOSTS) }?.getInt(EXTRA_BOOSTS),
                boosters = e?.takeIf { it.containsKey(EXTRA_BOOSTERS) }?.getInt(EXTRA_BOOSTERS),
                rank = e?.takeIf { it.containsKey(EXTRA_RANK) }?.getInt(EXTRA_RANK)?.takeIf { it > 0 },
                audioUrl = e?.getString(EXTRA_AUDIO_URL),
            ),
        )
    }

    /**
     * Recently Played: back to [id] and on from there, in the order it went the first time, then the shuffle goes on
     * (Reed, 2026-12-16). Null when it plays; otherwise what to tell the listener.
     */
    private suspend fun playFromHistory(id: String): String? {
        if (id.isEmpty() || player.mediaItemCount == 0) return CANT_REPLAY
        if (playlistEnded()) {
            // The list is over: the song and the ones that followed it play as a list of their own, and stop at its
            // end (Reed, 2026-12-21: a list never falls into the radio).
            val again = PlayHistory.replayFrom(PlayHistory.songs.value, id) ?: return CANT_REPLAY
            val first = songFor(again.first()) ?: return CANT_REPLAY
            keepSongList(listOf(first) + again.drop(1).mapNotNull { songFor(it) })
            return startPlaylist(PlaylistQueue.SONGS_GUID, "Recently Played", shuffle = false, startPosition = null, kind = PlaylistQueue.SONGS)
        }
        val current = player.currentMediaItemIndex
        // This session's playlist keeps the songs behind the one playing (trimHistory). Backwards, so a favorite that
        // plays more than once a pass finds the play just behind, never one still to come.
        val ids = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
        PlayHistory.indexBehind(ids, current, id)?.let { i ->
            player.seekTo(i, 0)
            player.play()
            return null
        }
        // Not in this playlist (the app restarted, or the radio and favorites switched): the song and the ones that
        // followed it go back in after the one playing, oldest first, ending with the one playing now.
        val again = PlayHistory.replayFrom(PlayHistory.songs.value, id) ?: return CANT_REPLAY
        val first = songFor(again.first()) ?: return CANT_REPLAY
        val after = again.drop(1).mapNotNull { songFor(it) }
        player.addMediaItems(current + 1, (listOf(first) + after).map { it.toRadioItem() })
        player.seekTo(current + 1, 0)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
        return null
    }

    /**
     * A song tapped in search (Reed, 2026-12-29: "Nobody wants a list of search results to be their list of songs that's
     * playing"). With something playing, the song cuts in as the one playing now, and the station or list carries on
     * after it with the song that was next, as a song brought back from Recently Played does. With nothing playing, or a
     * list that ran to its end, it starts Songs Like This (Reed, 2027-01-01): the song plays at once, and the songs like
     * it join after it when the site answers ([playOnInto]). Null when it plays; otherwise what to tell the listener.
     */
    private suspend fun playSongNow(song: Song): String? {
        if (player.mediaItemCount == 0 || playlistEnded()) {
            keepSongList(listOf(song))
            val name = SongsLike.title(song)
            val failure = startPlaylist(PlaylistQueue.SONGS_GUID, name, shuffle = false, startPosition = null, kind = PlaylistQueue.SONGS)
            if (failure == null) playOnInto(song, name)
            return failure
        }
        val current = player.currentMediaItemIndex
        player.addMediaItem(current + 1, song.toRadioItem())
        player.seekTo(current + 1, 0)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
        return null
    }

    private var songsLikeJob: Job? = null

    /**
     * Songs Like This, once the site answers: the songs like [seed] join its list after it, and the list starts over
     * at its end as a station does (Repeat All; the listener can turn it off on the player). An answer that comes after
     * the listener moved on to something else changes nothing. Should [seed] have ended before the answer came, the
     * list goes on with the first of them.
     */
    private fun playOnInto(seed: Song, name: String) {
        songsLikeJob?.cancel()
        songsLikeJob = scope.launch {
            val more = SongsLike(this@RadioService).after(seed)
            val p = playlist?.takeIf {
                mode == Mode.PLAYLIST && it.kind == PlaylistQueue.SONGS && it.title == name &&
                    it.base.size == 1 && it.base[0].song.id == seed.id
            } ?: return@launch
            val songs = listOf(seed) + more
            val base = songs.mapIndexed { i, s -> PlaylistQueue.Entry(i + 1, s) }
            val dead = unavailable.current()
            val notSong = notSongs.all()
            val added = PlaylistQueue.arrange(base.drop(1), p.shuffle, skip = { it.song.id in dead || it.song.id in notSong })
            if (added.isEmpty()) return@launch
            keepSongList(songs)
            p.base = base
            p.entries = p.entries + added
            p.repeat = PlaylistQueue.Repeat.ALL
            if (p.ended) {
                p.ended = false
                val (items, index) = windowAt(p, p.entries.size - added.size)
                player.setMediaItems(items, index, 0)
                player.prepare()
                player.play()
            } else {
                topUpPlaylist()
            }
            announce()
        }
    }

    /** A song from the history, as the radio has it now or as it was recorded; null when neither can play it. */
    private fun songFor(p: Played): Song? {
        pool.firstOrNull { it.id == p.id }?.let { return it }
        val url = p.audioUrl ?: return null
        val guids = p.id.split('\n')
        if (guids.size != 2) return null
        return Song(
            itemGuid = guids[1], albumGuid = guids[0], title = p.title, artist = p.artist, album = p.album,
            artUrl = p.artUrl, audioUrl = url, sats = p.sats, boosts = p.boosts, boosters = p.boosters, rank = p.rank,
            feedUrl = p.feedUrl,
        )
    }

    /**
     * Once the player knows the length: a live stream or anything over 20 minutes is skipped and never picked again.
     * True when it skipped.
     */
    private fun skipIfNotASong(): Boolean {
        val id = player.currentMediaItem?.mediaId ?: return false
        val duration = player.duration
        val notASong = player.isCurrentMediaItemLive || (duration != C.TIME_UNSET && SongRules.isTooLong(duration))
        if (!notASong) return false
        notSongs.mark(id)
        pool = pool.filter { it.id != id }
        feed.retain { it.id != id }
        removeCurrentAndContinue()
        return true
    }

    /** The phone lost its connection: keep the song and try again, waiting longer each time. */
    private fun retryAfterNetworkLoss() {
        val delay = networkRetryDelayMs
        networkRetryDelayMs = (networkRetryDelayMs * 2).coerceAtMost(NETWORK_RETRY_MAX_MS)
        handler.postDelayed({
            if (player.playerError != null && player.playWhenReady) player.prepare()
        }, delay)
    }

    /** The connection is fine but this song won't play: skip it and try it again tomorrow. */
    private fun skipDeadSong() {
        player.currentMediaItem?.mediaId?.let { unavailable.mark(it) }
        removeCurrentAndContinue()
    }

    private fun removeCurrentAndContinue() {
        // The playlist's next songs are handed over before the place is read: that also drops old songs from the
        // front, which moves the place. Read first, it named a later song, or looked like the playlist's last.
        if (mode == Mode.PLAYLIST) topUpPlaylist()
        val index = player.currentMediaItemIndex
        if (mode == Mode.PLAYLIST) {
            // The playlist's last song: there is nothing to go on to, and taking it out would send the player back
            // to the oldest song it still holds.
            if (index >= player.mediaItemCount - 1) { finishPlaylist(); return }
        }
        if (player.mediaItemCount > 1) {
            player.removeMediaItem(index)
            topUpIfNeeded()
            player.prepare()
            player.play()
        }
    }

    private fun isOnline(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private val rootItem = MediaItem.Builder()
        .setMediaId(ROOT_ID)
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle("OnlyBoosts Radio").setIsBrowsable(true).setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build(),
        )
        .build()

    private val radioItem by lazy {
        MediaItem.Builder()
        .setMediaId(RADIO_ID)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle("OnlyBoosts Radio")
                .setSubtitle("Top songs on OnlyBoosts and your favorites, shuffled")
                .setIsBrowsable(false).setIsPlayable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                .setArtworkUri("android.resource://$packageName/${R.drawable.ic_mark}".toUri())
                .build(),
        )
        .build()
    }

    /** What the car lists under [parentId]: the tabs at the top, then each tab's items, from the phone's own copies. */
    private fun carChildren(parentId: String): List<MediaItem> {
        val stations = Stations.load(this)
        Pins.load(this)
        val pins = Pins.pins.value
        // Favorites are only on the phone after a logged-in read; logged out, the tab isn't there.
        val loggedIn = FavoritesRepository.savedSongs(this).isNotEmpty()
        val songs = loggedIn && FavoritesRepository.chosenSongIds(this).isNotEmpty()
        val albums = loggedIn && FavoritesRepository.favoriteAlbumGuids(this).isNotEmpty()
        val mark = "android.resource://$packageName/${R.drawable.ic_mark}".toUri()
        return CarLibrary.children(parentId, stations, pins, songs, albums) { st ->
            social.onlyboosts.app.ui.StationLine.short(st) ?: social.onlyboosts.app.ui.StationLine.full(st)
        }.map { it.toMediaItem(mark) }
    }

    /** One item the car asks for again by its id. */
    private fun carItem(mediaId: String): MediaItem? {
        val parent = CarLibrary.parentOf(mediaId) ?: return null
        return carChildren(parent).firstOrNull { it.mediaId == mediaId }
    }

    private fun CarLibrary.Entry.toMediaItem(mark: android.net.Uri): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setIsBrowsable(folder).setIsPlayable(!folder)
                .setMediaType(
                    when {
                        folder -> MediaMetadata.MEDIA_TYPE_FOLDER_MIXED
                        kind == CarLibrary.Kind.STATION -> MediaMetadata.MEDIA_TYPE_RADIO_STATION
                        kind == CarLibrary.Kind.ALBUM -> MediaMetadata.MEDIA_TYPE_ALBUM
                        else -> MediaMetadata.MEDIA_TYPE_PLAYLIST
                    },
                )
                // Cars show a list's artwork only from a content:// or android.resource:// address, never a web one
                // (Android for Cars, "Display media artwork"), so every item has the app's mark. The song playing
                // has its own art, from the session.
                .setArtworkUri(mark)
                .build(),
        )
        .build()

    /** The app's own screens, in this process: the only controller the app's own commands answer. */
    private fun isOwnApp(controller: MediaSession.ControllerInfo) = controller.uid == android.os.Process.myUid()

    private val sessionCallback = object : MediaLibrarySession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val builder = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
            // The app's own commands are for the app alone. Play Song carries whole songs, feed address included, and
            // a boost reads its splits through that address: another app on the phone must never be able to hand the
            // player a song. Android Auto, Bluetooth and the system's controls keep the standard commands.
            if (isOwnApp(controller)) {
                builder.add(SessionCommand(COMMAND_START_RADIO, Bundle.EMPTY))
                    .add(SessionCommand(COMMAND_LISTS_CHANGED, Bundle.EMPTY))
                    .add(SessionCommand(COMMAND_SETTINGS_CHANGED, Bundle.EMPTY))
                    .add(SessionCommand(COMMAND_PLAY_FROM_HISTORY, Bundle.EMPTY))
                    .add(SessionCommand(COMMAND_PLAY_SONG_NOW, Bundle.EMPTY))
                    .add(SessionCommand(COMMAND_START_PLAYLIST, Bundle.EMPTY))
                    .add(SessionCommand(COMMAND_END_PLAYLIST, Bundle.EMPTY))
                    .add(SessionCommand(COMMAND_PLAYLIST_SHUFFLE, Bundle.EMPTY))
                    .add(SessionCommand(COMMAND_PLAYLIST_REPEAT, Bundle.EMPTY))
                    .add(SessionCommand(COMMAND_PLAYLIST_JUMP, Bundle.EMPTY))
                    .add(SessionCommand(COMMAND_CLOSE, Bundle.EMPTY))
            }
            val commands = builder.build()
            // No controller sets the player's own shuffle or repeat. The player holds part of a playlist at a time
            // and the radio is shuffled already, so the player's shuffle would scramble that part and its repeat
            // would loop it. Shuffle and repeat are the app's, for a playlist, from its own player screen.
            val playerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                .remove(Player.COMMAND_SET_SHUFFLE_MODE)
                .remove(Player.COMMAND_SET_REPEAT_MODE)
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailableSessionCommands(commands)
                .setAvailablePlayerCommands(playerCommands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> = scope.future {
            if (!isOwnApp(controller)) return@future SessionResult(SessionError.ERROR_PERMISSION_DENIED)
            if (customCommand.customAction == COMMAND_LISTS_CHANGED) {
                listsChanged()
                return@future SessionResult(SessionResult.RESULT_SUCCESS)
            }
            if (customCommand.customAction == COMMAND_SETTINGS_CHANGED) {
                settingsChanged(args.getString(EXTRA_STATION_ID))
                return@future SessionResult(SessionResult.RESULT_SUCCESS)
            }
            if (customCommand.customAction == COMMAND_PLAY_FROM_HISTORY) {
                val failure = playFromHistory(args.getString(EXTRA_SONG_ID).orEmpty())
                return@future if (failure == null) SessionResult(SessionResult.RESULT_SUCCESS)
                else SessionResult(SessionResult.RESULT_SUCCESS, Bundle().apply { putString(EXTRA_FAILURE, failure) })
            }
            if (customCommand.customAction == COMMAND_PLAY_SONG_NOW) {
                val failure = try {
                    val song = args.getString(EXTRA_SONGS_JSON)?.let { songsJson.decodeFromString(ListSerializer(Song.serializer()), it) }?.firstOrNull()
                    if (song == null) CANT_PLAY else playSongNow(song)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    "Something went wrong starting that. Try again."
                }
                return@future if (failure == null) SessionResult(SessionResult.RESULT_SUCCESS)
                else SessionResult(SessionResult.RESULT_SUCCESS, Bundle().apply { putString(EXTRA_FAILURE, failure) })
            }
            if (customCommand.customAction == COMMAND_START_PLAYLIST) {
                // Only the playlist's guid crosses here; its songs come from the app's own copy of OnlyBoosts' answer.
                val failure = try {
                    val kind = PlaylistQueue.kindOf(args.getString(EXTRA_PLAYLIST_KIND))
                    if (kind == PlaylistQueue.SONGS) {
                        val given = args.getString(EXTRA_SONGS_JSON)?.let { songsJson.decodeFromString(ListSerializer(Song.serializer()), it) }
                        keepSongList(given.orEmpty())
                    }
                    startPlaylist(
                        // The favorites have no guid of their own; the word that stands for one is never a feed's.
                        guid = when (kind) {
                            PlaylistQueue.FAVORITES -> args.getString(EXTRA_PLAYLIST_GUID)?.takeIf(PlaylistQueue::isFavorites) ?: PlaylistQueue.FAVORITES_GUID
                            PlaylistQueue.SONGS -> PlaylistQueue.SONGS_GUID
                            else -> args.getString(EXTRA_PLAYLIST_GUID).orEmpty()
                        },
                        title = args.getString(EXTRA_PLAYLIST_TITLE).orEmpty(),
                        shuffle = args.getBoolean(EXTRA_PLAYLIST_SHUFFLE),
                        startPosition = args.takeIf { it.containsKey(EXTRA_PLAYLIST_POSITION) }?.getInt(EXTRA_PLAYLIST_POSITION),
                        kind = kind,
                        songIds = args.getStringArrayList(EXTRA_SONG_IDS).orEmpty(),
                        startSongId = args.getString(EXTRA_START_SONG_ID),
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    "Something went wrong starting that. Try again."
                }
                return@future if (failure == null) SessionResult(SessionResult.RESULT_SUCCESS)
                else SessionResult(SessionResult.RESULT_SUCCESS, Bundle().apply { putString(EXTRA_FAILURE, failure) })
            }
            if (customCommand.customAction == COMMAND_CLOSE) {
                close()
                return@future SessionResult(SessionResult.RESULT_SUCCESS)
            }
            if (customCommand.customAction == COMMAND_END_PLAYLIST) {
                if (mode == Mode.PLAYLIST && !player.hasNextMediaItem()) finishPlaylist()
                return@future SessionResult(SessionResult.RESULT_SUCCESS)
            }
            if (customCommand.customAction == COMMAND_PLAYLIST_SHUFFLE) {
                setPlaylistShuffle(args.getBoolean(EXTRA_PLAYLIST_SHUFFLE))
                return@future SessionResult(SessionResult.RESULT_SUCCESS)
            }
            if (customCommand.customAction == COMMAND_PLAYLIST_REPEAT) {
                setPlaylistRepeat(PlaylistQueue.Repeat.of(args.getString(EXTRA_PLAYLIST_REPEAT)))
                return@future SessionResult(SessionResult.RESULT_SUCCESS)
            }
            if (customCommand.customAction == COMMAND_PLAYLIST_JUMP) {
                val failure = jumpInPlaylist(args.getInt(EXTRA_PLAYLIST_POSITION, -1))
                return@future if (failure == null) SessionResult(SessionResult.RESULT_SUCCESS)
                else SessionResult(SessionResult.RESULT_SUCCESS, Bundle().apply { putString(EXTRA_FAILURE, failure) })
            }
            if (customCommand.customAction != COMMAND_START_RADIO) return@future SessionResult(SessionError.ERROR_NOT_SUPPORTED)
            val failure = try {
                start(Mode.RADIO, args.getString(EXTRA_STATION_ID) ?: Station.RADIO_ID)
            } catch (e: Exception) {
                "Something went wrong starting the radio. Try again."
            }
            if (failure == null) SessionResult(SessionResult.RESULT_SUCCESS)
            else SessionResult(SessionResult.RESULT_SUCCESS, Bundle().apply { putString(EXTRA_FAILURE, failure) })
        }

        // The browsable library, for Android Auto and other system browsers (Reed, 2027-01-01, the car lists): the
        // stations, the favorites, and the playlists and albums pinned on Home, each a tab in the car ([CarLibrary]).
        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(LibraryResult.ofItem(rootItem, params))

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val items = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { carChildren(parentId) }
            // The page the car asked for, never more than its size (media3 checks the size; page 1 is not page 0 again).
            LibraryResult.ofItemList(ImmutableList.copyOf(CarLibrary.page(items, page, pageSize)), params)
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = scope.future {
            when (mediaId) {
                ROOT_ID -> LibraryResult.ofItem(rootItem, null)
                RADIO_ID -> LibraryResult.ofItem(radioItem, null)
                else -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { carItem(mediaId) }
                    ?.let { LibraryResult.ofItem(it, null) } ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            }
        }

        // Choosing the radio in Android Auto (or asking an assistant to play) turns it into songs.
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            // Only the car's own ids are read here; anything else (an assistant's "play", an old "radio" item) plays
            // the station last played, as it always did. Each plays just as the same choice on the phone does.
            val (start, failure) = when (val c = CarLibrary.choice(mediaItems.singleOrNull()?.mediaId)) {
                is CarLibrary.Choice.Station -> {
                    val g = gather(c.id)
                    if (g.failure != null) null to g.failure
                    else { setMode(Mode.RADIO); freshStart(resume = false, g) }
                }
                CarLibrary.Choice.FavoriteSongs ->
                    playlistStart(PlaylistQueue.FAVORITE_SONGS_GUID, CarLibrary.FAVORITE_SONGS, shuffle = true, startPosition = null, kind = PlaylistQueue.FAVORITES)
                CarLibrary.Choice.FavoriteAlbums ->
                    playlistStart(PlaylistQueue.FAVORITE_ALBUMS_GUID, CarLibrary.FAVORITE_ALBUMS, shuffle = true, startPosition = null, kind = PlaylistQueue.FAVORITES)
                is CarLibrary.Choice.Pinned -> {
                    Pins.load(this@RadioService)
                    val pin = Pins.pins.value.firstOrNull { it.kind == c.kind && it.guid == c.guid }
                    if (pin == null) null to CANT_PLAY
                    else playlistStart(pin.guid, pin.title, shuffle = false, startPosition = null, kind = pin.kind, songIds = pin.songIds)
                }
                null -> { setMode(Mode.RADIO); freshStart(resume = false) }
            }
            start ?: throw IllegalStateException(failure ?: "Radio unavailable")
        }

        // Android's "resume" card and a Bluetooth play press with the app closed land here. When
        // isForPlayback is false the system only wants to show the card; the answer is the same.
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            resumePlaylist(isForPlayback) ?: freshStart(resume = true).first ?: throw IllegalStateException("Radio unavailable")
        }
    }

    companion object {
        const val COMMAND_START_RADIO = "social.onlyboosts.app.START_RADIO"
        /** Which station to play or which was tuned; the OnlyBoosts Radio when absent. */
        const val EXTRA_STATION_ID = "station_id"
        const val EXTRA_STATION_NAME = "station_name"
        /** The playlist a station's song came from. */
        const val EXTRA_SOURCE_TITLE = "source_title"
        const val COMMAND_LISTS_CHANGED = "social.onlyboosts.app.LISTS_CHANGED"
        const val COMMAND_SETTINGS_CHANGED = "social.onlyboosts.app.SETTINGS_CHANGED"
        /** Recently Played: back to the song in [EXTRA_SONG_ID] and on from there. */
        const val COMMAND_PLAY_FROM_HISTORY = "social.onlyboosts.app.PLAY_FROM_HISTORY"
        /** A song found in search ([EXTRA_SONGS_JSON], one song): it plays now ([playSongNow]). */
        const val COMMAND_PLAY_SONG_NOW = "social.onlyboosts.app.PLAY_SONG_NOW"
        /**
         * Play a playlist: [EXTRA_PLAYLIST_GUID] and [EXTRA_PLAYLIST_TITLE], [EXTRA_PLAYLIST_SHUFFLE], and for a song the
         * listener tapped, its [EXTRA_PLAYLIST_POSITION]. The same keys say what is playing, on the session and on
         * each song that came from a playlist.
         */
        const val COMMAND_START_PLAYLIST = "social.onlyboosts.app.START_PLAYLIST"
        /** Skip on a playlist's last song: the playlist ends, or starts over when Repeat is on. */
        const val COMMAND_END_PLAYLIST = "social.onlyboosts.app.END_PLAYLIST"
        /** The player's X: stop, and empty the queue. */
        const val COMMAND_CLOSE = "social.onlyboosts.app.CLOSE"
        /** The player's shuffle button, while a playlist plays: on or off in [EXTRA_PLAYLIST_SHUFFLE]. */
        const val COMMAND_PLAYLIST_SHUFFLE = "social.onlyboosts.app.PLAYLIST_SHUFFLE"
        /** The player's repeat button, while a playlist plays: a [PlaylistQueue.Repeat] name in [EXTRA_PLAYLIST_REPEAT]. */
        const val COMMAND_PLAYLIST_REPEAT = "social.onlyboosts.app.PLAYLIST_REPEAT"
        /** A tap in the queue panel: on to the song at [EXTRA_PLAYLIST_POSITION], in the order that is playing. */
        const val COMMAND_PLAYLIST_JUMP = "social.onlyboosts.app.PLAYLIST_JUMP"
        const val EXTRA_PLAYLIST_REPEAT = "playlist_repeat"
        const val EXTRA_PLAYLIST_GUID = "playlist_guid"
        const val EXTRA_PLAYLIST_TITLE = "playlist_title"
        const val EXTRA_PLAYLIST_SHUFFLE = "playlist_shuffle"
        const val EXTRA_PLAYLIST_POSITION = "playlist_position"
        /**
         * [Pins.PLAYLIST]; [Pins.ALBUM] for an album played the same way, its songs in [EXTRA_SONG_IDS]; or
         * [PlaylistQueue.FAVORITES] for the member's favorites, which need neither a guid nor song ids.
         */
        const val EXTRA_PLAYLIST_KIND = "playlist_kind"
        /** With [COMMAND_START_PLAYLIST]: an album's songs, in its order. */
        const val EXTRA_SONG_IDS = "song_ids"
        /** The song a list starts at, by id (a favorite, an album's song, a search's song). */
        const val EXTRA_START_SONG_ID = "start_song_id"
        /** With [COMMAND_START_PLAYLIST] for [PlaylistQueue.SONGS]: the list's songs, whole, as JSON. */
        const val EXTRA_SONGS_JSON = "songs_json"
        private val songsJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        const val EXTRA_SONG_ID = "song_id"
        const val EXTRA_AUDIO_URL = "audio_url"
        const val EXTRA_FAILURE = "failure"
        const val EXTRA_SATS = "sats"
        const val EXTRA_BOOSTS = "boosts"
        const val EXTRA_BOOSTERS = "boosters"
        const val EXTRA_RANK = "rank"
        const val EXTRA_RANK_RANGE = "rank_range"
        const val EXTRA_FEED_URL = "feed_url"
        /** Why the radio picked the song: a [PickReason] key. */
        const val EXTRA_REASON = "reason"
        /** For You's own reason, when the song is there for For You: [Song.Because]'s kind and title. */
        const val EXTRA_BECAUSE_KIND = "because_kind"
        const val EXTRA_BECAUSE_TITLE = "because_title"
        private const val ROOT_ID = CarLibrary.ROOT
        private const val RADIO_ID = "radio"
        private const val NO_STATIONS = "You don't have any stations. Make one on the Stations tab."
        private const val KEEP_BEHIND = 20
        private const val CANT_REPLAY = "That song can't be played again right now."
        private const val SONG_LIST_FILE = "song-list.json"
        private const val CANT_PLAY = "That song can't be played right now: its audio couldn't be found in the artist's feed."
        private const val CANT_REACH = "Couldn't reach OnlyBoosts. Check your connection and try again."
        private const val TOP_UP_WHEN_REMAINING = 3
        /** How many of a playlist's songs the player is handed at a time. */
        private const val PLAYLIST_BATCH = 100
        private const val NETWORK_RETRY_START_MS = 5_000L
        private const val NETWORK_RETRY_MAX_MS = 60_000L
    }
}

/** The playlist (or favorited album, by [kind]) a song is playing from, and its place in it. */
private class FromPlaylist(val guid: String, val title: String, val position: Int, val kind: String)

@UnstableApi
private fun Song.toMediaItem(reason: PickReason?, from: FromPlaylist? = null, sourceTitle: String? = null): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    // The downloads are keyed by song, so a downloaded song is found whatever its address (and under DebugAudio,
    // where every song shares one address, one download never stands in for another).
    .setCustomCacheKey(id)
    .setUri(DebugAudio.url ?: audioUrl)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(album)
            .setArtworkUri(artUrl?.toUri())
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setExtras(
                Bundle().apply {
                    sats?.let { putLong(RadioService.EXTRA_SATS, it) }
                    boosts?.let { putInt(RadioService.EXTRA_BOOSTS, it) }
                    boosters?.let { putInt(RadioService.EXTRA_BOOSTERS, it) }
                    rank?.let { putInt(RadioService.EXTRA_RANK, it) }
                    rankRange?.let { putString(RadioService.EXTRA_RANK_RANGE, it) }
                    feedUrl?.let { putString(RadioService.EXTRA_FEED_URL, it) }
                    putString(RadioService.EXTRA_AUDIO_URL, audioUrl)
                    reason?.let { putString(RadioService.EXTRA_REASON, it.key) }
                    sourceTitle?.let { putString(RadioService.EXTRA_SOURCE_TITLE, it) }
                    if (reason == PickReason.FOR_YOU) because?.let { b ->
                        putString(RadioService.EXTRA_BECAUSE_KIND, b.kind)
                        b.title?.let { putString(RadioService.EXTRA_BECAUSE_TITLE, it) }
                    }
                    from?.let { p ->
                        putString(RadioService.EXTRA_PLAYLIST_GUID, p.guid)
                        putString(RadioService.EXTRA_PLAYLIST_TITLE, p.title)
                        putInt(RadioService.EXTRA_PLAYLIST_POSITION, p.position)
                        putString(RadioService.EXTRA_PLAYLIST_KIND, p.kind)
                    }
                },
            )
            .build(),
    )
    .build()
