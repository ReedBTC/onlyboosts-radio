package social.onlyboosts.app.playback

import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.net.toUri
import androidx.core.os.bundleOf
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import social.onlyboosts.app.MainActivity
import social.onlyboosts.app.R
import social.onlyboosts.app.data.ChartRepository
import social.onlyboosts.app.data.Song
import social.onlyboosts.app.radio.Shuffler
import social.onlyboosts.app.radio.SongPool

/**
 * The radio. It owns the player, so music keeps playing with the screen locked or the app closed,
 * and Android shows lock-screen and notification controls for it. The screens talk to it through a
 * MediaController; the lock screen, headphones and car buttons do the same.
 *
 * It plays the pool one pass at a time and appends the next pass before the current one runs out,
 * so the radio never stops on its own.
 */
@UnstableApi
class RadioService : MediaSessionService() {

    private lateinit var player: ExoPlayer
    private var session: MediaSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var chart: ChartRepository
    private lateinit var unavailable: UnavailableSongs
    private val shuffler = Shuffler()
    private var pool: List<Song> = emptyList()
    private var appending = false
    private var networkRetryDelayMs = NETWORK_RETRY_START_MS

    override fun onCreate() {
        super.onCreate()
        chart = ChartRepository(this)
        unavailable = UnavailableSongs(this)

        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(ChartRepository.USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, http)))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true, // pauses for calls and other audio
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
        session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .setCallback(sessionCallback)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app away keeps the music going; if nothing is playing, the service ends.
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        scope.cancel()
        session?.release()
        session = null
        player.release()
        super.onDestroy()
    }

    /** Starts the radio, or resumes it if it is only paused. Returns null on success. */
    private suspend fun startRadio(): String? {
        if (player.mediaItemCount > 0) {
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
            return null
        }
        return when (val result = chart.chart()) {
            is ChartRepository.Result.Failed -> result.reason
            is ChartRepository.Result.Ok -> {
                pool = SongPool.build(result.songs)
                val pass = shuffler.nextPass(pool, unavailable = unavailable.current())
                if (pass.isEmpty()) return "There's nothing to play right now. Try again later."
                player.setMediaItems(pass.map { it.toMediaItem() })
                player.prepare()
                player.play()
                null
            }
        }
    }

    /** Appends the next pass when the current one is close to running out. */
    private fun topUpIfNeeded() {
        val remaining = player.mediaItemCount - player.currentMediaItemIndex - 1
        if (remaining > TOP_UP_WHEN_REMAINING || appending || player.mediaItemCount == 0) return
        appending = true
        scope.launch {
            try {
                // The chart may have been refreshed; rebuild the pool from the latest copy.
                (chart.chart() as? ChartRepository.Result.Ok)?.let { pool = SongPool.build(it.songs) }
                val last = player.getMediaItemAt(player.mediaItemCount - 1).mediaId
                val pass = shuffler.nextPass(pool, unavailable = unavailable.current(), lastPlayedId = last)
                player.addMediaItems(pass.map { it.toMediaItem() })
                trimHistory()
            } finally {
                appending = false
            }
        }
    }

    /** Keeps the playlist from growing forever over a long day of listening. */
    private fun trimHistory() {
        val keepBehind = 20
        val removeCount = player.currentMediaItemIndex - keepBehind
        if (removeCount > 0) player.removeMediaItems(0, removeCount)
    }

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            networkRetryDelayMs = NETWORK_RETRY_START_MS
            topUpIfNeeded()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) networkRetryDelayMs = NETWORK_RETRY_START_MS
        }

        override fun onPlayerError(error: PlaybackException) {
            if (!isOnline() || error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT) {
                retryAfterNetworkLoss()
            } else {
                skipDeadSong()
            }
        }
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
        val index = player.currentMediaItemIndex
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

    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(COMMAND_START_RADIO, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> = scope.future {
            if (customCommand.customAction != COMMAND_START_RADIO) {
                return@future SessionResult(SessionError.ERROR_NOT_SUPPORTED)
            }
            val failure = try {
                startRadio()
            } catch (e: Exception) {
                "Something went wrong starting the radio. Try again."
            }
            if (failure == null) SessionResult(SessionResult.RESULT_SUCCESS)
            else SessionResult(SessionResult.RESULT_SUCCESS, bundleOf(EXTRA_FAILURE to failure))
        }
    }

    companion object {
        const val COMMAND_START_RADIO = "social.onlyboosts.app.START_RADIO"
        const val EXTRA_FAILURE = "failure"
        const val EXTRA_SATS = "sats"
        const val EXTRA_BOOSTS = "boosts"
        const val EXTRA_BOOSTERS = "boosters"
        const val EXTRA_RANK = "rank"
        private const val TOP_UP_WHEN_REMAINING = 3
        private const val NETWORK_RETRY_START_MS = 5_000L
        private const val NETWORK_RETRY_MAX_MS = 60_000L
    }
}

@UnstableApi
private fun Song.toMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    .setUri(audioUrl)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(album)
            .setArtworkUri(artUrl?.toUri())
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setExtras(
                bundleOf(
                    RadioService.EXTRA_SATS to sats,
                    RadioService.EXTRA_BOOSTS to boosts,
                    RadioService.EXTRA_BOOSTERS to boosters,
                    RadioService.EXTRA_RANK to rank,
                ),
            )
            .build(),
    )
    .build()
