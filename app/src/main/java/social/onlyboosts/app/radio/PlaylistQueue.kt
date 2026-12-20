package social.onlyboosts.app.radio

import social.onlyboosts.app.data.PlaylistTrack
import social.onlyboosts.app.data.Song
import kotlin.random.Random

/**
 * What a playlist plays, and in what order (PLAN.md, Playing A Playlist). A playlist is not a station: it plays its
 * songs once, in the curator's order or shuffled, and stops (Reed, 2026-12-20).
 */
object PlaylistQueue {
    /** One entry that can play, at the curator's [position]. */
    data class Entry(val position: Int, val song: Song)

    /**
     * The entry as a song the player can take, or null when it cannot be played here: no audio address (the site has
     * not resolved the song's feed; the app never reads album feeds to find it), a live stream, anything the site
     * says is longer than a song, and an entry the index files as something other than music (a podcast episode a
     * curator put in a list; the repository already leaves those out of every list, so this is the second lock on
     * the same door). An entry the index does not hold has no medium and plays.
     */
    fun songOf(t: PlaylistTrack): Song? {
        val item = t.itemGuid ?: return null
        val album = t.albumGuid ?: return null
        val audio = t.audioUrl ?: return null
        if (!t.isMusic) return null
        if (SongRules.isStream(audio)) return null
        if (t.durationS != null && SongRules.isTooLong(t.durationS * 1000L)) return null
        return Song(
            itemGuid = item, albumGuid = album, title = t.title, artist = t.artist, album = t.album, artUrl = t.artUrl,
            audioUrl = audio, sats = t.sats, boosts = t.boosts, boosters = t.boosters, feedUrl = t.feedUrl,
        )
    }

    /**
     * The play order. In order: every playable entry as the curator listed it, so a song listed twice plays twice.
     * Shuffled: each song once, in a random order, with the entry at [first] (when given and playable) in front, for
     * a resume. [skip] leaves an entry out: a song the listener's setting keeps out, or one found unplayable earlier.
     */
    fun order(
        tracks: List<PlaylistTrack>,
        shuffle: Boolean,
        skip: (Entry) -> Boolean = { false },
        first: Int? = null,
        random: Random = Random.Default,
    ): List<Entry> = arrange(tracks.mapNotNull { t -> songOf(t)?.let { Entry(t.position, it) } }, shuffle, skip, first, random)

    /**
     * A favorited album's songs as entries, numbered from 1 in the album's own order (Reed, 2026-12-20). [songIds] is
     * that order; [saved] is what the phone holds of the member's favorites, by song id. A song the phone no longer
     * holds, or a live stream, is left out. The album's screen and the player both number the songs here, so a tap
     * on a song starts at that song.
     */
    fun albumEntries(songIds: List<String>, saved: Map<String, Song>): List<Entry> =
        songIds.distinct().mapNotNull { saved[it] }.filter { !SongRules.isStream(it.audioUrl) }.mapIndexed { i, s -> Entry(i + 1, s) }

    /** As [order], for entries already known to be songs: an album played the way a playlist is. */
    fun arrange(
        all: List<Entry>,
        shuffle: Boolean,
        skip: (Entry) -> Boolean = { false },
        first: Int? = null,
        random: Random = Random.Default,
    ): List<Entry> {
        val entries = all.filterNot(skip)
        if (!shuffle) return entries
        val once = entries.distinctBy { it.song.id }.shuffled(random)
        val lead = first?.let { p -> entries.firstOrNull { it.position == p } } ?: return once
        return listOf(lead) + once.filter { it.song.id != lead.song.id }
    }

    /** Where an in-order play from the entry at [position] starts: that entry, or the next playable one after it. */
    fun startIndex(entries: List<Entry>, position: Int?): Int {
        if (position == null) return 0
        val i = entries.indexOfFirst { it.position >= position }
        return if (i < 0) 0 else i
    }

    /**
     * The part of the order handed to the player at first: a few songs behind [start], so Previous works after a tap
     * in the middle of a playlist, and the next [ahead]. The rest is added as it plays.
     */
    data class Window(val from: Int, val to: Int)

    fun window(size: Int, start: Int, behind: Int, ahead: Int): Window =
        Window((start - behind).coerceAtLeast(0), (start + ahead).coerceAtMost(size))
}
