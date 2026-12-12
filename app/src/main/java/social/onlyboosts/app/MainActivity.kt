package social.onlyboosts.app

import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import social.onlyboosts.app.account.Account
import social.onlyboosts.app.account.AccountStore
import social.onlyboosts.app.nostr.AmberSigner
import social.onlyboosts.app.nostr.Bech32
import social.onlyboosts.app.nostr.SignerPrompts
import social.onlyboosts.app.ui.AppRoot
import social.onlyboosts.app.ui.OnlyBoostsTheme
import social.onlyboosts.app.ui.PlayerViewModel

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private val player: PlayerViewModel by viewModels()

    /** Signer prompts (Amber on screen) for code outside the activity; see [SignerPrompts]. */
    private val signerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        SignerPrompts.onResult(it.resultCode, it.data)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Attached for the activity's whole life: launching Amber stops this activity, and the prompt must survive that.
        SignerPrompts.attach(signerLauncher)
        if (savedInstanceState == null) handlePlayRequest(intent)
        if (BuildConfig.DEBUG) debugViewOnly(intent)
        setContent {
            OnlyBoostsTheme {
                AppRoot(player)
            }
        }
    }

    override fun onDestroy() {
        SignerPrompts.detach(signerLauncher)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handlePlayRequest(intent)
    }

    /**
     * Debug builds only: `adb shell am start -n <pkg>/social.onlyboosts.app.MainActivity --es debug_view_npub npub1...`
     * loads a public list read-only, with no signer, so the read path can be tested without anyone's key.
     * Nothing can be signed under it ([AmberSigner] refuses the placeholder package).
     */
    private fun debugViewOnly(intent: Intent?) {
        val npub = intent?.getStringExtra("debug_view_npub") ?: return
        val hex = Bech32.hexFromNpub(npub) ?: return
        AccountStore.logIn(this, Account(hex, AmberSigner.VIEW_ONLY))
    }

    /** A voice request to play anything here plays the radio, the app's one station for now. */
    private fun handlePlayRequest(intent: Intent?) {
        if (intent?.action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) player.playRadio()
    }
}
