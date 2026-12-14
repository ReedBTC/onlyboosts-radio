package social.onlyboosts.app.data

import android.content.Context
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.size.Scale

/**
 * Cover art through Coil's caches.
 *
 * The covers of the song playing and the next [AHEAD] are loaded ahead into memory at the size Now Playing shows
 * them, so a skip shows the new cover at once instead of the OnlyBoosts mark while it downloads (Reed, 2026-12-14).
 * Each cover is downloaded once: its tint copy is made only after the full one is in Coil's disk cache. Covers average
 * about 0.6 MB. Downloaded favorites have their covers saved to disk only, for listening with no connection.
 */
object ArtCache {
    /** How many songs after the one playing have their covers loaded ahead. */
    const val AHEAD = 4

    private const val TINT_PX = 128

    /**
     * Covers asked for recently, so the songs still in the window are not asked for again on every skip. One that
     * fails is forgotten, to be tried again on the next skip.
     */
    private val recent = ArrayDeque<String>()
    private const val RECENT = AHEAD * 3

    /**
     * The small copy Now Playing reads its tint from. It has its own memory-cache key: under the cover's own key it
     * would replace the full-size copy, and the next screen to show the cover would decode it again.
     */
    fun tintRequest(context: Context, url: String): ImageRequest =
        ImageRequest.Builder(context).data(url).memoryCacheKey("tint:$url").size(TINT_PX).allowHardware(false).build()

    /** Loads these covers into memory (and Coil's disk cache) at Now Playing's size, with their tint copies. */
    fun ahead(context: Context, urls: List<String>) {
        val fresh = synchronized(recent) {
            urls.distinct().filter { it.isWebUrl() && it !in recent }.onEach {
                recent.addLast(it)
                if (recent.size > RECENT) recent.removeFirst()
            }
        }
        if (fresh.isEmpty()) return
        val loader = SingletonImageLoader.get(context)
        // Now Playing's cover is the screen's width less its margins; one this size serves it and every smaller one.
        val px = context.resources.displayMetrics.widthPixels
        fresh.forEach { url ->
            loader.enqueue(
                ImageRequest.Builder(context).data(url).size(px).scale(Scale.FILL).precision(Precision.INEXACT)
                    .listener(
                        // Started together, both would download the file; now the tint copy reads it from disk.
                        onSuccess = { _, _ -> loader.enqueue(tintRequest(context, url)) },
                        onError = { _, _ -> synchronized(recent) { recent.remove(url) } },
                    )
                    .build(),
            )
        }
    }

    /** Saves these covers to Coil's disk cache only: decoded small and kept out of memory. */
    fun toDisk(context: Context, urls: List<String>) {
        val loader = SingletonImageLoader.get(context)
        urls.distinct().filter { it.isWebUrl() }.forEach { url ->
            loader.enqueue(
                ImageRequest.Builder(context).data(url).size(TINT_PX).memoryCachePolicy(CachePolicy.DISABLED).build(),
            )
        }
    }

    private fun String.isWebUrl() = startsWith("https://") || startsWith("http://")
}
