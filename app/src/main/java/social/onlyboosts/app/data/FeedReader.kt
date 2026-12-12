package social.onlyboosts.app.data

import android.content.Context
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.xmlpull.v1.XmlPullParser
import social.onlyboosts.app.nostr.sha256Hex
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads a music feed's RSS on the phone, for the songs a favorite album holds and the audio a favorite song needs.
 * The feed is the artist's own, on the artist's host, so this costs the OnlyBoosts server nothing (OB-back's
 * advice). Feed text is only ever shown as plain text. Each feed is kept for a day.
 */
class FeedReader(context: Context) {
    private val dir = File(context.cacheDir, "feeds").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    data class Feed(
        val guid: String?,
        val title: String,
        val author: String,
        val image: String?,
        val medium: String?,
        val items: List<Item>,
    )

    @Serializable
    data class Item(val guid: String, val title: String, val audioUrl: String, val image: String?)

    @Serializable
    private data class Cached(val fetchedAt: Long, val feed: Feed)

    suspend fun read(feedUrl: String): Feed? = withContext(Dispatchers.IO) {
        val file = File(dir, sha256Hex(feedUrl).take(32) + ".json")
        val cached = try { json.decodeFromString<Cached>(file.readText()) } catch (e: Exception) { null }
        if (cached != null && System.currentTimeMillis() - cached.fetchedAt < MAX_AGE_MS) return@withContext cached.feed
        val fresh = try { fetch(feedUrl) } catch (e: Exception) { null }
        if (fresh != null) {
            file.writeText(json.encodeToString(Cached.serializer(), Cached(System.currentTimeMillis(), fresh)))
            fresh
        } else {
            cached?.feed
        }
    }

    private fun fetch(feedUrl: String): Feed? {
        if (!feedUrl.startsWith("https://") && !feedUrl.startsWith("http://")) return null
        val conn = URL(feedUrl).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", ChartRepository.USER_AGENT)
            if (conn.responseCode != 200) return null
            return conn.inputStream.use { parse(LimitedStream(it, MAX_BYTES)) }
        } finally {
            conn.disconnect()
        }
    }

    private fun parse(input: InputStream): Feed {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(input, null)
        var title = ""; var author = ""; var image: String? = null; var guid: String? = null; var medium: String? = null
        val items = mutableListOf<Item>()
        var inItem = false
        var iTitle = ""; var iGuid: String? = null; var iAudio: String? = null; var iImage: String? = null
        var inImage = false
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "item" -> { inItem = true; iTitle = ""; iGuid = null; iAudio = null; iImage = null }
                    "title" -> if (inItem) iTitle = p.nextText().trim() else if (!inImage && title.isEmpty()) title = p.nextText().trim()
                    "guid" -> if (inItem) iGuid = p.nextText().trim()
                    "enclosure" -> if (inItem) iAudio = p.getAttributeValue(null, "url")
                    "itunes:image" -> p.getAttributeValue(null, "href")?.let { if (inItem) iImage = it else if (image == null) image = it }
                    "image" -> if (!inItem) inImage = true
                    "url" -> if (inImage && image == null) image = p.nextText().trim()
                    "itunes:author" -> if (!inItem && author.isEmpty()) author = p.nextText().trim()
                    "podcast:guid" -> if (!inItem) guid = p.nextText().trim()
                    "podcast:medium" -> if (!inItem) medium = p.nextText().trim()
                }
                XmlPullParser.END_TAG -> when (p.name) {
                    "image" -> inImage = false
                    "item" -> {
                        inItem = false
                        val g = iGuid; val a = iAudio
                        if (g != null && a != null && (a.startsWith("https://") || a.startsWith("http://"))) {
                            items += Item(g, iTitle.ifEmpty { "Untitled" }, a, iImage)
                        }
                    }
                }
            }
        }
        return Feed(guid, title, author, image, medium, items)
    }

    /** Stops a runaway feed from filling the phone's memory. */
    private class LimitedStream(private val inner: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int = if (left <= 0) -1 else inner.read().also { if (it >= 0) left-- }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = inner.read(b, off, minOf(len.toLong(), left).toInt())
            if (n > 0) left -= n
            return n
        }
    }

    companion object {
        const val MAX_AGE_MS = 24 * 60 * 60 * 1000L
        const val MAX_BYTES = 10L * 1024 * 1024
    }
}
