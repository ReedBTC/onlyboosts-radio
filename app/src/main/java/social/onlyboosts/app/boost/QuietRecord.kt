package social.onlyboosts.app.boost

import social.onlyboosts.app.favorites.FavoritesWriter

/**
 * The public record of one auto boost that went through: kind 3369, the "quiet record" of PC20-Nostr's
 * `nip-value-playback-events.md` (updated 2026-12-30; Reed, 2027-01-01: "I would like to adopt his spec for how we
 * store auto boosts on Nostr"). One record per auto boost, never per split. It is not a post: no text, no `p` tag,
 * none of the boost `t` tags, so no feed shows it and nobody is notified; but anyone can read it, so it is off until
 * the listener turns it on (Auto Boosts on Nostr, in the Auto Boost settings), signed only by the listener's own key, and
 * never written logged out.
 *
 * What is built here is the event to sign. Signing, waiting and sending are [QuietRecorder]'s.
 */
object QuietRecord {
    const val KIND = 3369
    const val ACTION = Boostagram.ACTION_AUTO
    /** The spec's cap on a name in the sentence (the boost note's rule 8). */
    const val NAME_MAX = 120
    /** A guid longer than this is not sent; a shortened guid would name another item (the boost note's rule 16). */
    const val GUID_MAX = 512

    /** One auto boost that settled, with what the player knew about the song when it ended. */
    data class Paid(
        val albumGuid: String,
        val itemGuid: String,
        val title: String,
        val artist: String,
        val album: String,
        /** The playlist it played from (a real playlist, never a station or a song list), or null. */
        val playlistGuid: String?,
        val playlistTitle: String?,
        /** What settled, in millisats ([settledMsat]). */
        val msat: Long,
        /** Unix seconds when the payment settled: the event's `created_at`. */
        val settledAt: Long,
        /** Unix seconds: when the song was heard, start and end (the spec's rule 13). */
        val heardFrom: Long,
        val heardTo: Long,
        /** Seconds into the song where it ended: the boostagram's `ts`. */
        val position: Long?,
        /** The boostagram's `sender_name`, as the payment carried it. */
        val senderName: String?,
        val appName: String = Boostagram.APP_NAME,
    )

    /**
     * Millisats that settled: the splits that were paid, added up (test vector 1). Null, and so no record, when any
     * split is not known either way (test vector 2: a signed record can't be corrected later) or when nothing settled.
     */
    fun settledMsat(legs: List<Leg>): Long? {
        if (legs.isEmpty() || legs.any { it.status == LegStatus.UNCERTAIN || it.status == LegStatus.PENDING }) return null
        val sats = legs.filter { it.status == LegStatus.PAID }.sumOf { it.sats }
        return (sats * 1000).takeIf { it > 0 }
    }

    /** The event to sign, or null when there is nothing to record. */
    fun template(p: Paid): FavoritesWriter.Template? {
        val album = p.albumGuid.trim()
        val item = p.itemGuid.trim()
        if (album.isEmpty() || item.isEmpty() || album.length > GUID_MAX || item.length > GUID_MAX) return null
        if (p.msat <= 0) return null
        // The paid pair first, the song's own feed before it; then where it was heard, when that is another place: a
        // playlist, as a feed alone (rule 8; test vector 6). A song on its own album names no second place.
        val playlist = p.playlistGuid?.trim()?.takeIf { it.isNotEmpty() && it.length <= GUID_MAX && it != album }
        val tags = mutableListOf(
            listOf("i", "podcast:guid:$album"),
            listOf("i", "podcast:item:guid:$item"),
        )
        if (playlist != null) tags += listOf("i", "podcast:guid:$playlist")
        tags += listOf("k", "podcast:guid")
        tags += listOf("k", "podcast:item:guid")
        tags += listOf("amount", p.msat.toString())
        tags += listOf("action", ACTION)
        val from = minOf(p.heardFrom, p.heardTo)
        tags += listOf("start", from.toString())
        tags += listOf("end", p.heardTo.toString())
        p.position?.takeIf { it >= 0 }?.let { tags += listOf("position", it.toString()) }
        val app = clean(p.appName)
        if (app.isNotEmpty()) tags += listOf("app", app)
        p.senderName?.let(::clean)?.takeIf { it.isNotEmpty() }?.let { tags += listOf("name", it) }
        Boostagram.episodeLink(item, p.title)?.let { tags += listOf("r", it) }
        val where = if (playlist != null) p.playlistTitle.orEmpty() else p.album
        tags += listOf("alt", alt(p.msat, p.title, p.artist, where, app))
        return FavoritesWriter.Template(KIND, tags, "", p.settledAt)
    }

    /**
     * The sentence, the boost note's with its own start (rule 11):
     * `<N> sats streamed to <what>[ by <artist>][ from <where>][ via <app>]`. N is the millisats ÷ 1000, rounded down,
     * digits only. A name that comes out empty is left out with its word; `by` is left out when it equals the title.
     */
    fun alt(msat: Long, title: String, artist: String, where: String, app: String): String {
        val what = clean(title)
        val by = clean(artist).takeIf { it.isNotEmpty() && what.isNotEmpty() && !it.equals(what, ignoreCase = true) }
        val place = clean(where).takeIf { what.isNotEmpty() }
        val sb = StringBuilder().append(msat / 1000).append(" sats streamed")
        if (what.isNotEmpty()) sb.append(" to ").append(what)
        if (by != null) sb.append(" by ").append(by)
        if (!place.isNullOrEmpty()) sb.append(" from ").append(place)
        val via = clean(app)
        if (via.isNotEmpty()) sb.append(" via ").append(via)
        return sb.toString()
    }

    /** Feed text made safe for one line: each run of whitespace one space, trimmed, at most [NAME_MAX] characters. */
    fun clean(s: String): String {
        val one = s.replace(Regex("\\s+"), " ").trim()
        if (one.length <= NAME_MAX) return one
        // Never split a surrogate pair.
        var end = NAME_MAX
        if (Character.isHighSurrogate(one[end - 1])) end--
        return one.substring(0, end).trim()
    }
}
