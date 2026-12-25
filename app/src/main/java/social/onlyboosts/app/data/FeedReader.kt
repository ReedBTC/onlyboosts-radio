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
        /** The artist's publisher feed, as the album names it (`podcast:remoteItem medium="publisher"`), and its title. */
        val publisherGuid: String? = null,
        val publisherTitle: String? = null,
    )

    @Serializable
    data class Item(val guid: String, val title: String, val audioUrl: String, val image: String?)

    @Serializable
    private data class Cached(val fetchedAt: Long, val feed: Feed, val v: Int = 1)

    suspend fun read(feedUrl: String): Feed? = withContext(Dispatchers.IO) {
        val file = File(dir, sha256Hex(feedUrl).take(32) + ".json")
        val cached = try { json.decodeFromString<Cached>(file.readText()) } catch (e: Exception) { null }
        // A copy written before the artist was read (v 1) is read again once; it still answers if the feed doesn't.
        if (cached != null && cached.v >= CACHE_VERSION && System.currentTimeMillis() - cached.fetchedAt < MAX_AGE_MS) return@withContext cached.feed
        val fresh = try { fetch(feedUrl) } catch (e: Exception) { null }
        if (fresh != null) {
            file.writeText(json.encodeToString(Cached.serializer(), Cached(System.currentTimeMillis(), fresh, CACHE_VERSION)))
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
        var publisherGuid: String? = null; var publisherTitle: String? = null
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
                    "podcast:remoteItem" -> if (!inItem && publisherGuid == null &&
                        p.getAttributeValue(null, "medium").equals("publisher", ignoreCase = true)) {
                        publisherGuid = p.getAttributeValue(null, "feedGuid")?.trim()?.takeIf { it.isNotEmpty() }
                        publisherTitle = p.getAttributeValue(null, "title")?.trim()?.takeIf { it.isNotEmpty() }
                    }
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
        return Feed(guid, title, author, image, medium, items, publisherGuid, publisherTitle)
    }

    /**
     * What Song Info shows from the feed: the song's description (else the album's), its release date and the
     * feed's website. Read fresh when the sheet opens and never stored with the song lists. All plain text.
     */
    data class Details(
        val description: String?,
        val aboutAlbum: Boolean,
        val released: java.time.LocalDate?,
        val website: String?,
        /** The artist's publisher feed, as the album names it, for Song Info's link to the artist (Reed, 2026-12-25). */
        val publisherGuid: String? = null,
        val publisherTitle: String? = null,
    )

    suspend fun details(feedUrl: String, itemGuid: String): Details? = withContext(Dispatchers.IO) {
        if (!feedUrl.startsWith("https://") && !feedUrl.startsWith("http://")) return@withContext null
        val conn = URL(feedUrl).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", ChartRepository.USER_AGENT)
            if (conn.responseCode != 200) return@withContext null
            conn.inputStream.use { parseDetails(LimitedStream(it, MAX_BYTES), itemGuid) }
        } finally {
            conn.disconnect()
        }
    }

    private fun parseDetails(input: InputStream, itemGuid: String): Details {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(input, null)
        var channelText: String? = null; var website: String? = null
        var publisherGuid: String? = null; var publisherTitle: String? = null
        var inItem = false; var inImage = false
        var guid: String? = null; var text: String? = null; var summary: String? = null; var date: String? = null
        // The song's own text, once its item is read. The artist is named in the channel, usually before the items;
        // when the song comes first, the rest is read for the artist, and a feed that breaks after the song still
        // gives the song's text.
        var found: Details? = null
        fun withArtist(d: Details) = d.copy(website = d.website ?: website, publisherGuid = publisherGuid, publisherTitle = publisherTitle)
        fun textOf(): String? = try { p.nextText() } catch (e: Exception) { null }
        try {
            while (p.next() != XmlPullParser.END_DOCUMENT) {
                when (p.eventType) {
                    XmlPullParser.START_TAG -> when (p.name) {
                        "item" -> { inItem = true; guid = null; text = null; summary = null; date = null }
                        "podcast:remoteItem" -> if (!inItem && publisherGuid == null &&
                            p.getAttributeValue(null, "medium").equals("publisher", ignoreCase = true)) {
                            publisherGuid = p.getAttributeValue(null, "feedGuid")?.trim()?.takeIf { it.isNotEmpty() }
                            publisherTitle = p.getAttributeValue(null, "title")?.trim()?.takeIf { it.isNotEmpty() }
                            if (publisherGuid != null) found?.let { return withArtist(it) }
                        }
                        "image" -> if (!inItem) inImage = true
                        "guid" -> if (inItem) guid = textOf()?.trim()
                        // The fullest text wins: content:encoded, then description, then itunes:summary.
                        "content:encoded" -> textOf()?.takeIf { it.isNotBlank() }?.let { if (inItem) text = it else if (channelText == null) channelText = it }
                        "description" -> textOf()?.takeIf { it.isNotBlank() }?.let { if (inItem) { if (text == null) text = it } else if (!inImage && channelText == null) channelText = it }
                        "itunes:summary" -> textOf()?.takeIf { it.isNotBlank() }?.let { if (inItem) summary = it else if (channelText == null) channelText = it }
                        "pubDate" -> if (inItem) date = textOf()?.trim()
                        "link" -> if (!inItem && !inImage && website == null) textOf()?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let { website = it }
                    }
                    XmlPullParser.END_TAG -> when (p.name) {
                        "image" -> inImage = false
                        "item" -> {
                            inItem = false
                            if (guid == itemGuid && found == null) {
                                val own = plainText(text ?: summary)
                                val album = plainText(channelText)
                                val d = Details(own ?: album, own == null && album != null, releaseDate(date), website)
                                if (publisherGuid != null) return withArtist(d)
                                found = d
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            if (found == null) throw e
        }
        return withArtist(found ?: Details(plainText(channelText), channelText != null, null, website))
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
        /** Feed text as plain text: markup and entities resolved, never rendered as HTML. Capped for the sheet. */
        fun plainText(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val text = if (Regex("<[a-zA-Z/!][^>]*>").containsMatchIn(raw) || raw.contains('&')) {
                androidx.core.text.HtmlCompat.fromHtml(raw, androidx.core.text.HtmlCompat.FROM_HTML_MODE_COMPACT).toString()
            } else raw
            return text.replace('\u00a0', ' ').replace(Regex("[ \t]+\n"), "\n").replace(Regex("\n{3,}"), "\n\n").trim()
                .take(6000).ifEmpty { null }
        }

        /** An RSS pubDate (RFC 822), or null when the feed wrote something else. */
        fun releaseDate(raw: String?): java.time.LocalDate? = try {
            if (raw.isNullOrBlank()) null
            else java.time.ZonedDateTime.parse(raw.trim(), java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toLocalDate()
        } catch (e: Exception) { null }

        const val MAX_AGE_MS = 24 * 60 * 60 * 1000L
        /** 2: the album's artist is read (2026-12-23). */
        private const val CACHE_VERSION = 2
        const val MAX_BYTES = 10L * 1024 * 1024
    }
}
