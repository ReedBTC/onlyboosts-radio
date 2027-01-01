package social.onlyboosts.app.nostr

import android.app.Activity
import android.content.Intent
import androidx.activity.result.ActivityResultLauncher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Lets code outside the activity ask the signer on screen: MainActivity registers its launcher here, and
 * [ask] suspends until the member answers in the signer. One prompt at a time. Null when there is no screen to
 * ask on (the app is in the background) or the member declined.
 */
object SignerPrompts {
    /**
     * How long one prompt may stay unanswered. Past it the request counts as declined and its late answer is
     * dropped (by id), so a signer that never comes back cannot hold the one-at-a-time lock and stall every later
     * signature: a boost's note, a favorites save.
     */
    const val ANSWER_MS = 180_000L

    private var launcher: ActivityResultLauncher<Intent>? = null
    private var pending: CompletableDeferred<Intent?>? = null
    private var pendingId: String? = null
    private val one = Mutex()

    fun attach(l: ActivityResultLauncher<Intent>) { launcher = l }

    /** An activity is there to put a question on screen from. */
    fun canAsk(): Boolean = launcher != null

    fun detach(l: ActivityResultLauncher<Intent>) {
        if (launcher === l) launcher = null
        pending?.complete(null)
    }

    /**
     * Completes the pending request only with its own answer: a late answer to an earlier request (one that timed
     * out with the signer still open) is dropped, never handed to the next request.
     */
    fun onResult(resultCode: Int, data: Intent?) {
        val id = pendingId ?: return
        if (resultCode != Activity.RESULT_OK) {
            // A cancel carries no id; it ends only a request that is still waiting.
            pending?.complete(null)
            return
        }
        if (data?.getStringExtra("id") != id) return
        pending?.complete(data)
    }

    suspend fun ask(intent: Intent): Intent? = one.withLock {
        val l = launcher ?: return null
        val d = CompletableDeferred<Intent?>()
        pending = d
        pendingId = intent.getStringExtra("id") ?: return null
        try {
            l.launch(intent)
            withTimeoutOrNull(ANSWER_MS) { d.await() }
        } catch (e: Exception) {
            null
        } finally {
            pending = null
            pendingId = null
        }
    }
}
