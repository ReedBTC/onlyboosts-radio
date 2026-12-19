package social.onlyboosts.app.data

import kotlinx.serialization.Serializable

/**
 * One song from the OnlyBoosts index. A song is an item in a music feed; the feed is its album.
 * [id] joins the album's feed guid and the item guid, because item guids are only unique within
 * their feed. It is an in-app key only and is never published.
 */
@Serializable
data class Song(
    val itemGuid: String,
    val albumGuid: String,
    val title: String,
    val artist: String,
    val album: String,
    val artUrl: String?,
    val audioUrl: String,
    /** The index's figures; null for a song the index has no figures for (a favorite it hasn't seen boosted). */
    val sats: Long? = null,
    val boosts: Int? = null,
    val boosters: Int? = null,
    val rank: Int? = null,
    /** The chart period [rank] is for (the API's `range`: 1m, 1y, all). */
    val rankRange: String? = null,
    /** The album's RSS address, when known: OnlyBoosts' value lookup needs it for feeds Podcast Index can't find by guid. */
    val feedUrl: String? = null,
    /** Why For You picked it (the site's `because`); null on every other song, and on For You lists saved before it. */
    val because: Because? = null,
) {
    val id: String get() = idOf(albumGuid, itemGuid)

    /** [kind] is [FAVORITE] or [BOOST] with the seed's [title] (a song or an album), or [POPULAR]: the site's fill. */
    @Serializable
    data class Because(val kind: String, val title: String?) {
        companion object {
            const val FAVORITE = "favorite"
            const val BOOST = "boost"
            const val POPULAR = "popular"
        }
    }

    companion object {
        fun idOf(albumGuid: String, itemGuid: String) = "$albumGuid\n$itemGuid"
    }
}
