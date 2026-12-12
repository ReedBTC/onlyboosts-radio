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
    val sats: Long,
    val boosts: Int,
    val boosters: Int,
    val rank: Int,
) {
    val id: String get() = idOf(albumGuid, itemGuid)

    companion object {
        fun idOf(albumGuid: String, itemGuid: String) = "$albumGuid\n$itemGuid"
    }
}
