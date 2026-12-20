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

    /** From the launch extra: an address to play in place of every song, or "off". */
    fun set(context: Context, value: String) {
        if (!BuildConfig.DEBUG) return
        url = value.takeIf { it != OFF }
        prefs(context).edit { if (value == OFF) remove(KEY) else putString(KEY, value) }
    }

    /** What an earlier launch set, when this process has not been told. */
    fun restore(context: Context) {
        if (!BuildConfig.DEBUG || url != null) return
        url = prefs(context).getString(KEY, null)
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences("debug_audio", Context.MODE_PRIVATE)
    private const val KEY = "url"
    private const val OFF = "off"
}
