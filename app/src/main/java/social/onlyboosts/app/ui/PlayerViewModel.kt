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
import social.onlyboosts.app.data.ChartRepository
import social.onlyboosts.app.favorites.FavoritesRepository
import social.onlyboosts.app.playback.PlayHistory
import social.onlyboosts.app.radio.PickReason
import social.onlyboosts.app.radio.RadioSettings
import social.onlyboosts.app.playback.Played
import social.onlyboosts.app.playback.RadioService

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
)

fun Played.toNowPlaying() = NowPlaying(id, title, artist, album, artUrl, sats, boosts, boosters, rank, feedUrl)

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
    /** Shuffle Favorites, not the radio, is what is playing (or paused). */
    val shufflingFavorites: Boolean = false,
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
            if (startWhenConnected) playRadio()
            // The position isn't an event; read it twice a second while something is playing.
            while (true) {
                delay(500)
                if (c.isPlaying) refresh()
            }
        }
    }

    fun playRadio() = start(RadioService.COMMAND_START_RADIO)

    fun playFavorites() = start(RadioService.COMMAND_START_FAVORITES)

    /** The radio settings, and the covers for the Home tab's radio card (from what is already on the phone). */
    val radioSettings: StateFlow<RadioSettings.Settings> = RadioSettings.settings.also { RadioSettings.load(app) }
    private val _covers = MutableStateFlow<List<String>>(emptyList())
    val covers: StateFlow<List<String>> = _covers
    /** Favorites on the phone from the last read, for Home while a fresh read is still loading. */
    private val _savedFavorites = MutableStateFlow(0)
    val savedFavorites: StateFlow<Int> = _savedFavorites

    fun setRadioStart(start: RadioSettings.Start) {
        if (RadioSettings.settings.value.start == start) return
        RadioSettings.setStart(getApplication(), start)
        settingsChanged()
    }

    fun setFavoriteTimes(times: Int) {
        if (RadioSettings.settings.value.favoriteTimes == times) return
        RadioSettings.setFavoriteTimes(getApplication(), times)
        settingsChanged()
    }

    private fun settingsChanged() {
        controller?.sendCustomCommand(SessionCommand(RadioService.COMMAND_SETTINGS_CHANGED, Bundle.EMPTY), Bundle.EMPTY)
    }

    /**
     * Six covers for the radio card: favorites for Favorites Only, otherwise the chart period's top songs. The chart
     * comes from the phone's copy when it is fresh (it is fetched at most every six hours, like the radio's own).
     */
    fun loadCovers() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val start = RadioSettings.settings.value.start
            val favorites = withContext(Dispatchers.IO) { FavoritesRepository.savedSongs(app) }
            _savedFavorites.value = favorites.size
            val songs = if (start == RadioSettings.Start.FAVORITES && favorites.isNotEmpty()) favorites.shuffled()
            else (ChartRepository(app, start.range ?: RadioSettings.Start.YEAR.range!!).chart() as? ChartRepository.Result.Ok)?.songs.orEmpty()
            _covers.value = songs.mapNotNull { it.artUrl }.distinct().take(COVERS)
        }
    }

    /** Tells the radio its lists changed; [skipCurrent] also skips the song playing now. */
    fun listsChanged(skipCurrent: Boolean) {
        val c = controller ?: return
        if (skipCurrent) c.seekToNextMediaItem()
        c.sendCustomCommand(SessionCommand(RadioService.COMMAND_LISTS_CHANGED, Bundle.EMPTY), Bundle.EMPTY)
    }

    private fun start(command: String) {
        val c = controller ?: run { if (command == RadioService.COMMAND_START_RADIO) startWhenConnected = true; return }
        if (command == RadioService.COMMAND_START_RADIO) startWhenConnected = false
        if (_ui.value.starting) return
        _ui.update { it.copy(starting = true, message = null) }
        viewModelScope.launch {
            val result = runCatching {
                c.sendCustomCommand(SessionCommand(command, Bundle.EMPTY), Bundle.EMPTY).await()
            }
            val session = result.getOrNull()
            val failure = when {
                session == null || session.resultCode != SessionResult.RESULT_SUCCESS ->
                    "Something went wrong starting the radio. Try again."
                else -> session.extras.getString(RadioService.EXTRA_FAILURE)
            }
            _ui.update { it.copy(starting = false, message = failure) }
        }
    }

    fun togglePlay() {
        val c = controller ?: return
        if (c.isPlaying || (c.playWhenReady && c.playbackState == Player.STATE_BUFFERING)) c.pause()
        else if (c.mediaItemCount > 0) { if (c.playbackState == Player.STATE_IDLE) c.prepare(); c.play() }
        else playRadio()
    }

    fun skip() {
        controller?.takeIf { it.hasNextMediaItem() }?.seekToNextMediaItem()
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
                rankRange = extras?.getString(RadioService.EXTRA_RANK_RANGE),
                reason = PickReason.of(extras?.getString(RadioService.EXTRA_REASON)),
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
                shufflingFavorites = now != null && c.sessionExtras.getBoolean(RadioService.EXTRA_SHUFFLING_FAVORITES),
            )
        }
    }

    private companion object {
        const val COVERS = 6
    }

    override fun onCleared() {
        controller?.release()
        controller = null
    }
}
