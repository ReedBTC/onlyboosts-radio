package social.onlyboosts.app.playback

import androidx.media3.common.Player

/**
 * When a song counts as finished for auto boost: only when it played to its end (Reed, 2026-12-29: "as soon as the
 * song finishes"). The player says so in two ways, and nothing else counts:
 * - the next song followed on by itself: a position discontinuity with [Player.DISCONTINUITY_REASON_AUTO_TRANSITION];
 * - a list's last song ended, with nothing to follow: the ENDED state, once per end.
 *
 * A skip or a seek is DISCONTINUITY_REASON_SEEK. A song the service takes out because it would not play (a dead link,
 * the host's error) or because it is not a song is DISCONTINUITY_REASON_REMOVE; an error itself leaves the player
 * IDLE. None of those pays.
 */
object AutoBoostTrigger {
    fun finishedByTransition(reason: Int): Boolean = reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION

    /** ENDED, once per end: [onState] is true the first time both the event and the player say ENDED. */
    class EndLatch {
        private var handled = false

        fun onState(event: Int, player: Int): Boolean {
            if (event != Player.STATE_ENDED) { handled = false; return false }
            // A late event can arrive after the player moved on (a playlist reset to its top): it pays for nothing.
            if (player != Player.STATE_ENDED || handled) return false
            handled = true
            return true
        }
    }
}
