package social.onlyboosts.app.nostr

import android.app.Activity
import android.content.Intent
import androidx.activity.result.ActivityResultLauncher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Lets code outside the activity ask the signer on screen: MainActivity registers its launcher here, and
 * [ask] suspends until the member answers in the signer. One prompt at a time. Null when there is no screen to
 * ask on (the app is in the background) or the member declined.
 */
object SignerPrompts {
    private var launcher: ActivityResultLauncher<Intent>? = null
    private var pending: CompletableDeferred<Intent?>? = null
    private val one = Mutex()

    fun attach(l: ActivityResultLauncher<Intent>) { launcher = l }

    fun detach(l: ActivityResultLauncher<Intent>) {
        if (launcher === l) launcher = null
        pending?.complete(null)
    }

    fun onResult(resultCode: Int, data: Intent?) {
        pending?.complete(if (resultCode == Activity.RESULT_OK) data else null)
    }

    suspend fun ask(intent: Intent): Intent? = one.withLock {
        val l = launcher ?: return null
        val d = CompletableDeferred<Intent?>()
        pending = d
        try {
            l.launch(intent)
            d.await()
        } catch (e: Exception) {
            null
        } finally {
            pending = null
        }
    }
}
