package social.onlyboosts.app.boost

import android.content.Context

/**
 * The member's default boost message (Reed, 2026-12-19). It fills the boost window's message box, where it can be
 * changed or deleted before sending; nothing is ever sent that the member did not see in that box.
 *
 * This phone's copy only: the website has no such setting, so nothing shared changes. If the site adds one, the
 * key in `onlyboosts:settings` is agreed with OB-web first.
 */
object DefaultBoostMessage {
    private const val PREFS = "boost_message"
    private const val KEY = "default"

    fun load(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null).orEmpty()

    /** The text as it would be kept (trimmed), or null when it is over what a boost can carry. */
    fun clean(text: String): String? {
        val t = BoostRules.jsTrim(text)
        return t.takeIf { BoostRules.utf8Bytes(it) <= BoostRules.MAX_MESSAGE_BYTES }
    }

    /** Saves the message (empty clears it). False, and nothing saved, when it is too long. */
    fun save(context: Context, text: String): Boolean {
        val t = clean(text) ?: return false
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (t.isEmpty()) prefs.remove(KEY) else prefs.putString(KEY, t)
        prefs.apply()
        return true
    }
}
