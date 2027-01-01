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
    private val boosts: social.onlyboosts.app.ui.BoostViewModel by viewModels()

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
        if (BuildConfig.DEBUG) {
            intent?.getStringExtra("debug_audio")?.let { social.onlyboosts.app.playback.DebugAudio.set(this, it) }
            intent?.getStringExtra("debug_check")?.let { social.onlyboosts.app.playback.DebugAudio.setCheck(this, it) }
            social.onlyboosts.app.playback.DebugAudio.restore(this)
            // Search against the site's preview, to try an API change before it ships. OnlyBoosts' own hosts only.
            intent?.getStringExtra("debug_search_origin")
                ?.takeIf { Regex("^https://([a-z0-9-]+\\.)?onlyboosts\\.social$").matches(it) }
                ?.let { social.onlyboosts.app.data.MusicSearch.origin = it }
            debugViewOnly(intent); debugBoost(intent)
            // Auto boost pays a pretend wallet, so a song ending on the emulator can be checked without sending sats.
            intent?.getStringExtra("debug_auto_fake_wallet")?.let {
                social.onlyboosts.app.boost.AutoBoostStore.debugFakes = if (it == "off") null else social.onlyboosts.app.ui.DebugBoostFakes(it)
            }
            // An error nothing catches, on purpose and a moment after the launch, to try the problem report's record
            // of one. The words hold a made-up key, which the report must not show.
            if (intent?.hasExtra("debug_crash") == true) {
                android.os.Handler(mainLooper).postDelayed({ throw IllegalStateException("debug_crash, secret=" + "ab".repeat(32)) }, 1500)
            }
            // A made-up connected wallet for checking the Account tab; nothing behind it can pay.
            if (intent?.getBooleanExtra("debug_wallet_preview", false) == true) social.onlyboosts.app.wallet.WalletConnection.debugPreview()
            // The car lists as Android Auto is sent them, in logcat; with debug_car_play, a car's tap on one item.
            if (intent?.getBooleanExtra("debug_car", false) == true) social.onlyboosts.app.playback.DebugCar.walk(this, intent?.getStringExtra("debug_car_play"))
        }
        setContent {
            OnlyBoostsTheme {
                AppRoot(player, boostVm = boosts)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        social.onlyboosts.app.backup.Backup.onForeground()
        // Auto boost records waiting for a signature: the only time the signer may be asked is with the app on screen.
        social.onlyboosts.app.boost.QuietRecords.screenUp = true
        social.onlyboosts.app.boost.QuietRecords.onScreen(this)
    }

    override fun onPause() {
        social.onlyboosts.app.boost.QuietRecords.screenUp = false
        super.onPause()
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

    /**
     * Debug builds only: opens the boost window for one song without playing it, so its screens can be checked on
     * the emulator without streaming an enclosure (which would count as a download). Extras: `debug_boost`
     * ("albumGuid|itemGuid"), `debug_feed`, `debug_title`, `debug_album`. Opening it pays nothing.
     */
    private fun debugBoost(intent: Intent?) {
        val ids = intent?.getStringExtra("debug_boost")?.split('|')?.takeIf { it.size == 2 } ?: return
        intent.getStringExtra("debug_fake_wallet")?.let { boosts.debugFakes = social.onlyboosts.app.ui.DebugBoostFakes(it) }
        boosts.open(social.onlyboosts.app.ui.NowPlaying(
            id = ids[0] + "\n" + ids[1], title = intent.getStringExtra("debug_title") ?: "Song",
            artist = "", album = intent.getStringExtra("debug_album") ?: "Album", artUrl = null,
            sats = null, boosts = null, boosters = null, rank = null, feedUrl = intent.getStringExtra("debug_feed"),
        ))
    }

    /** A voice request to play anything here plays the radio, the app's one station for now. */
    private fun handlePlayRequest(intent: Intent?) {
        if (intent?.action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) player.playRadio()
    }
}
