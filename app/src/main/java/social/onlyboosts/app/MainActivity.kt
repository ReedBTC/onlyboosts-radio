package social.onlyboosts.app

import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import social.onlyboosts.app.ui.AppRoot
import social.onlyboosts.app.ui.OnlyBoostsTheme
import social.onlyboosts.app.ui.PlayerViewModel

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private val player: PlayerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handlePlayRequest(intent)
        setContent {
            OnlyBoostsTheme {
                AppRoot(player)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handlePlayRequest(intent)
    }

    /** A voice request to play anything here plays the radio, the app's one station for now. */
    private fun handlePlayRequest(intent: Intent?) {
        if (intent?.action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) player.playRadio()
    }
}
