package social.onlyboosts.app.playback

import android.content.Context
import androidx.core.content.edit
import social.onlyboosts.app.BuildConfig

/**
 * DEBUG BUILDS ONLY: when set (from MainActivity, behind BuildConfig.DEBUG, by the adb extra `debug_audio`), every
 * song plays this local silent file instead of its enclosure, so listener tests never count as a download.
 *
 * A debug build remembers it across restarts, so a resume after the process died (the system's resume card, a headset
 * button) is silent too; `--es debug_audio off` clears it. Release builds never read or write it.
 */
object DebugAudio {
    @Volatile var url: String? = null

    /**
     * DEBUG BUILDS ONLY, the adb extra `debug_check`: an address asked in place of OnlyBoosts when the app checks
     * whether the connection works (ConnectionCheck), so a test can make that check fail. Remembered like [url];
     * `--es debug_check off` clears it.
     */
    @Volatile var checkUrl: String? = null

    /** From the launch extra: an address to play in place of every song, or "off". */
    fun set(context: Context, value: String) {
        if (!BuildConfig.DEBUG) return
        url = value.takeIf { it != OFF }
        prefs(context).edit { if (value == OFF) remove(KEY) else putString(KEY, value) }
    }

    fun setCheck(context: Context, value: String) {
        if (!BuildConfig.DEBUG) return
        checkUrl = value.takeIf { it != OFF }
        prefs(context).edit { if (value == OFF) remove(KEY_CHECK) else putString(KEY_CHECK, value) }
    }

    /** What an earlier launch set, when this process has not been told. */
    fun restore(context: Context) {
        if (!BuildConfig.DEBUG) return
        if (url == null) url = prefs(context).getString(KEY, null)
        if (checkUrl == null) checkUrl = prefs(context).getString(KEY_CHECK, null)
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("debug_audio", Context.MODE_PRIVATE)
    private const val KEY = "url"
    private const val KEY_CHECK = "check"
    private const val OFF = "off"
}
