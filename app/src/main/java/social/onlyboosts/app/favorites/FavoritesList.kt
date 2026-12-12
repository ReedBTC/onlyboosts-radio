package social.onlyboosts.app.favorites

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/**
 * The entries of a PC 2.0 Favorites list (kind 10333), read only. The shapes (docs/favorites.md, What The List Is):
 *
 *   ["i", "podcast:guid:F"]                          a feed (show or album)
 *   ["i", "podcast:guid:F", "podcast:item:guid:X"]   item X of feed F (episode or song)
 *   ["i", "podcast:publisher:guid:P"]                an artist
 *   ["i", "podcast:item:guid:X"]                     legacy: an item of the feed entry above it
 *
 * A ["medium", m] tag is a hint for the entries after it, until the next one. The index's medium wins over it.
 * Writing goes through the merge port (stage 2, step 2), never through this class.
 */
data class FavoritesList(
    val feeds: List<Entry.Feed>,
    val items: List<Entry.Item>,
    val publishers: List<Entry.Publisher>,
) {
    sealed interface Entry {
        val mediumHint: String?
        data class Feed(val feedGuid: String, override val mediumHint: String?) : Entry
        data class Item(val feedGuid: String, val itemGuid: String, override val mediumHint: String?) : Entry
        data class Publisher(val publisherGuid: String, override val mediumHint: String?) : Entry
    }

    val size get() = feeds.size + items.size + publishers.size

    operator fun plus(other: FavoritesList) = FavoritesList(
        (feeds + other.feeds).distinctBy { it.feedGuid },
        (items + other.items).distinctBy { it.feedGuid to it.itemGuid },
        (publishers + other.publishers).distinctBy { it.publisherGuid },
    )

    companion object {
        val EMPTY = FavoritesList(emptyList(), emptyList(), emptyList())

        private const val FEED = "podcast:guid:"
        private const val ITEM = "podcast:item:guid:"
        private const val PUBLISHER = "podcast:publisher:guid:"

        fun fromTags(tags: List<List<String>>): FavoritesList {
            val feeds = mutableListOf<Entry.Feed>()
            val items = mutableListOf<Entry.Item>()
            val publishers = mutableListOf<Entry.Publisher>()
            var medium: String? = null
            var lastFeed: String? = null
            for (t in tags) {
                if (t.isEmpty()) continue
                if (t[0] == "medium" && t.size >= 2) { medium = t[1]; continue }
                if (t[0] != "i" || t.size < 2) continue
                val a = t[1]
                val b = t.getOrNull(2)
                when {
                    a.startsWith(FEED) && b != null && b.startsWith(ITEM) ->
                        items += Entry.Item(a.removePrefix(FEED), b.removePrefix(ITEM), medium)
                    a.startsWith(FEED) -> {
                        lastFeed = a.removePrefix(FEED)
                        feeds += Entry.Feed(lastFeed, medium)
                    }
                    a.startsWith(PUBLISHER) -> publishers += Entry.Publisher(a.removePrefix(PUBLISHER), medium)
                    a.startsWith(ITEM) && lastFeed != null -> items += Entry.Item(lastFeed, a.removePrefix(ITEM), medium)
                }
            }
            return FavoritesList(feeds.distinctBy { it.feedGuid }, items.distinctBy { it.feedGuid to it.itemGuid },
                publishers.distinctBy { it.publisherGuid })
        }

        /** The private half's plaintext is a JSON array of tags. Null when it isn't. */
        fun fromPrivatePlaintext(plaintext: String): FavoritesList? = try {
            if (plaintext.isBlank()) EMPTY
            else fromTags((Json.parseToJsonElement(plaintext) as JsonArray).map { tag ->
                (tag as JsonArray).map { (it as JsonPrimitive).content }
            })
        } catch (e: Exception) {
            null
        }
    }
}
