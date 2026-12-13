package social.onlyboosts.app.playback

/**
 * DEBUG BUILDS ONLY: when set (from MainActivity, behind BuildConfig.DEBUG, by the adb extra `debug_audio`), every
 * song plays this local silent file instead of its enclosure, so listener tests never count as a download.
 */
object DebugAudio {
    @Volatile var url: String? = null
}
