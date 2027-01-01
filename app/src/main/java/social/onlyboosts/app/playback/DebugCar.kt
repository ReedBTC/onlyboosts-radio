package social.onlyboosts.app.playback

import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionToken
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch

/**
 * Debug builds only (MainActivity's `debug_car` extra): browses the player's library as Android Auto does and logs
 * every tab and item, then with `debug_car_play <title>` plays the item of that name the way a car's tap does, so the
 * car lists can be checked on the emulator without a car. Names and titles only; no ids, no keys.
 */
object DebugCar {
    private const val TAG = "DebugCar"

    @OptIn(UnstableApi::class)
    fun walk(context: Context, play: String?) {
        val app = context.applicationContext
        MainScope().launch {
            val browser = try {
                MediaBrowser.Builder(app, SessionToken(app, ComponentName(app, RadioService::class.java))).buildAsync().await()
            } catch (e: Exception) {
                Log.w(TAG, "no connection: ${e.javaClass.simpleName}"); return@launch
            }
            try {
                val root = browser.getLibraryRoot(null).await().value ?: run { Log.w(TAG, "no root"); return@launch }
                var toPlay: androidx.media3.common.MediaItem? = null
                for (tab in browser.getChildren(root.mediaId, 0, 100, null).await().value.orEmpty()) {
                    Log.i(TAG, "tab ${tab.mediaMetadata.title}")
                    for (item in browser.getChildren(tab.mediaId, 0, 100, null).await().value.orEmpty()) {
                        val m = item.mediaMetadata
                        Log.i(TAG, "  ${m.title} | ${m.subtitle ?: "-"} | ${if (m.isPlayable == true) "playable" else "folder"} | ${item.mediaId.split(':').take(3).joinToString(":")}")
                        if (play != null && m.title?.toString() == play) toPlay = item
                        // Found again by its id, as a car asks for an item it listed before.
                        if (browser.getItem(item.mediaId).await().value?.mediaMetadata?.title != m.title) Log.w(TAG, "  not found again: ${m.title}")
                    }
                }
                if (play != null) {
                    val item = toPlay ?: run { Log.w(TAG, "nothing named $play"); return@launch }
                    browser.setMediaItem(item)
                    browser.prepare()
                    browser.play()
                    delay(6000)
                    Log.i(TAG, "played $play: now ${browser.currentMediaItem?.mediaMetadata?.title}, ${browser.mediaItemCount} songs handed over, playing=${browser.isPlaying}")
                }
            } catch (e: Exception) {
                Log.w(TAG, "failed: ${e.javaClass.simpleName} ${e.message}")
            } finally {
                browser.release()
            }
        }
    }
}
