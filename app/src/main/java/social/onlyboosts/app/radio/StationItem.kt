package social.onlyboosts.app.radio

import social.onlyboosts.app.data.AlbumRef
import social.onlyboosts.app.data.Song

/**
 * Something put into a station from elsewhere in the app (PLAN.md Stations, Add to Station and New Station From This):
 * a playlist or an album, which comes in as a source, or one song, which goes into Songs You Added.
 */
sealed interface StationItem {
    /** What it is called; a station made from it starts with this name. */
    val title: String

    data class Source(val source: StationSource) : StationItem {
        override val title: String get() = source.title.orEmpty()
    }

    data class Track(val song: Song) : StationItem {
        override val title: String get() = song.title
    }

    companion object {
        /** An album as a source, as the editor's Add a Source makes it, so a station knows it already has it. */
        fun album(ref: AlbumRef) = Source(
            StationSource(StationSource.Kind.ALBUM, ref = ref.guid, title = ref.title, subtitle = ref.artist, artUrl = ref.artUrl, feedUrl = ref.feedUrl),
        )
    }
}

/** Whether [item] is in this station already: the same playlist or album as a source, or the song among those added. */
fun Station.holds(item: StationItem): Boolean = when (item) {
    is StationItem.Source -> sources.any { it.key == item.source.key }
    is StationItem.Track -> sources.any { s -> s.kind == StationSource.Kind.SONGS && s.songs.any { it.id == item.song.id } }
}

/**
 * This station with [item] in it. A song goes into Songs You Added, which is made if there is none, and leaves the
 * station's removed songs: adding a song taken out of a station puts it back.
 */
fun Station.with(item: StationItem): Station {
    if (holds(item)) return this
    return when (item) {
        is StationItem.Source -> copy(sources = sources + item.source)
        is StationItem.Track -> {
            val song = item.song
            val back = removed.filterNot { it.id == song.id }
            val at = sources.indexOfFirst { it.kind == StationSource.Kind.SONGS }
            if (at < 0) copy(sources = sources + StationSource(StationSource.Kind.SONGS, songs = listOf(song)), removed = back)
            else copy(sources = sources.mapIndexed { i, s -> if (i == at) s.copy(songs = s.songs + song) else s }, removed = back)
        }
    }
}

/** This station without [item]. Songs You Added goes once its last song is taken out. */
fun Station.without(item: StationItem): Station = when (item) {
    is StationItem.Source -> copy(sources = sources.filterNot { it.key == item.source.key })
    is StationItem.Track -> copy(sources = sources.mapNotNull { s ->
        if (s.kind != StationSource.Kind.SONGS) s
        else s.copy(songs = s.songs.filterNot { it.id == item.song.id }).takeIf { it.songs.isNotEmpty() }
    })
}

/** What a station made from [this] starts with. */
fun StationItem.startingSources(): List<StationSource> = when (this) {
    is StationItem.Source -> listOf(source)
    is StationItem.Track -> listOf(StationSource(StationSource.Kind.SONGS, songs = listOf(song)))
}
