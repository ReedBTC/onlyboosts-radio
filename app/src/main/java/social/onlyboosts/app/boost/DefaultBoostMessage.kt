package social.onlyboosts.app.boost

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The member's default boost message (Reed, 2026-12-19). It fills the boost window's message box, where it can be
 * changed or deleted before sending; nothing is ever sent that the member did not see in that box.
 *
 * It follows the account (Reed, 2026-12-22): the stations backup carries it, with when it was last set, and the newer
 * edit wins on every phone. Logging out clears it from the phone; logging in brings it back. The website has no such
 * setting and never opens that note (OB-web, 2026-12-22).
 */
object DefaultBoostMessage {
    private const val PREFS = "boost_message"
    private const val KEY = "default"
    private const val KEY_AT = "at"

    /** Moved by the listener's own edits, which the backup saves. */
    private val _edits = MutableStateFlow(0)
    val edits: StateFlow<Int> = _edits

    /** Moved by every change, a backup's or a logout's included, so a screen showing the message reads it again. */
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context): String = prefs(context).getString(KEY, null).orEmpty()

    /** When the listener last set it (milliseconds); 0 for never. */
    fun at(context: Context): Long = prefs(context).getLong(KEY_AT, 0)

    /** The text as it would be kept (trimmed), or null when it is over what a boost can carry. */
    fun clean(text: String): String? {
        val t = BoostRules.jsTrim(text)
        return t.takeIf { BoostRules.utf8Bytes(it) <= BoostRules.MAX_MESSAGE_BYTES }
    }

    /** Saves the message (empty clears it). False, and nothing saved, when it is too long. */
    fun save(context: Context, text: String): Boolean {
        val t = clean(text) ?: return false
        if (t == load(context)) return true
        // Clearing it is an edit too, so the other phones clear it as well.
        val at = maxOf(System.currentTimeMillis(), at(context) + 1)
        write(context, t, at)
        _edits.value++
        return true
    }

    /** What the account's backup holds, put on this phone (not an edit of its own). */
    fun applyBackup(context: Context, text: String, at: Long) {
        val t = clean(text) ?: return
        write(context, t, at)
    }

    /** Logging out: the phone starts without one, as stations go back to the defaults. */
    fun clear(context: Context) {
        prefs(context).edit { clear() }
        _changes.value++
    }

    private fun write(context: Context, text: String, at: Long) {
        prefs(context).edit {
            if (text.isEmpty()) remove(KEY) else putString(KEY, text)
            putLong(KEY_AT, at)
        }
        _changes.value++
    }
}
