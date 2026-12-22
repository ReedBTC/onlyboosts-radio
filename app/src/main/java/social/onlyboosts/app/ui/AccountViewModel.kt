package social.onlyboosts.app.ui

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.withLock
import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import social.onlyboosts.app.account.Account
import social.onlyboosts.app.downloads.Downloads
import social.onlyboosts.app.account.AccountStore
import social.onlyboosts.app.account.Profile
import social.onlyboosts.app.account.Signers
import social.onlyboosts.app.nostr.LocalKey
import social.onlyboosts.app.nostr.LocalKeyStore
import social.onlyboosts.app.data.ChartRepository
import social.onlyboosts.app.data.ForYouRepository
import social.onlyboosts.app.radio.RadioSettings
import social.onlyboosts.app.dontrecommend.ListsCache
import social.onlyboosts.app.dontrecommend.LessOftenStore
import social.onlyboosts.app.dontrecommend.PrivateList
import social.onlyboosts.app.dontrecommend.PrivateListWriter
import social.onlyboosts.app.favorites.FavoritesRepository
import social.onlyboosts.app.favorites.FavoritesWriter
import social.onlyboosts.app.favorites.Merge
import social.onlyboosts.app.nostr.RelayPublisher
import social.onlyboosts.app.nostr.RelayReader
import social.onlyboosts.app.nostr.AmberSigner

/** A question the writer needs answered before it will save anything. */
sealed interface FavoriteCard {
    /** One heart's changes: one, or two for a single held as both its song and its album (one publish). */
    val changes: List<FavoritesWriter.Change>
    data class Shrunk(override val changes: List<FavoritesWriter.Change>, val info: FavoritesWriter.Shrunk) : FavoriteCard
    data class Uncheckable(override val changes: List<FavoritesWriter.Change>, val eventId: String) : FavoriteCard
    data class NeedsMode(override val changes: List<FavoritesWriter.Change>, val eventId: String?) : FavoriteCard
}

/** Don't Recommend on something that is also a favorite: ask before saving (Reed, 2026-12-12). */
data class AlsoUnfavorite(val change: PrivateList.Change, val favoriteChanges: List<FavoritesWriter.Change>, val what: String, val skip: Boolean)

/** A private list that lost most of itself since this phone last saw it: nothing saved until the member keeps it. */
data class ListShrunkCard(val dTag: String, val change: PrivateList.Change, val eventId: String, val from: Int, val to: Int)

/** One row on a private list, as the Account tab shows it: the song (or album, or artist), who made it, its cover. */
data class ListRow(val title: String, val subtitle: String?, val image: String?)

/** The two private lists as last read; null until read. */
data class PrivateLists(val dontRecommend: PrivateList.Parsed?, val lessOften: PrivateList.Parsed?)

sealed interface FavoritesState {
    data object LoggedOut : FavoritesState
    data object Loading : FavoritesState
    data class Loaded(val snapshot: FavoritesRepository.Snapshot) : FavoritesState
    data class Failed(val message: String) : FavoritesState
}

class AccountViewModel(private val app: Application) : AndroidViewModel(app) {
    init { AccountStore.load(app) }

    val account: StateFlow<Account?> = AccountStore.account
    private val _profile = MutableStateFlow<Profile?>(null)
    val profile: StateFlow<Profile?> = _profile
    private val _favorites = MutableStateFlow<FavoritesState>(FavoritesState.LoggedOut)
    val favorites: StateFlow<FavoritesState> = _favorites
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    /** A short note on the player, gone after a few seconds. */
    fun notice(text: String) { _message.value = text }

    init {
        // A message is a moment's note, not a label: it goes after a few seconds (Reed, 2026-12-12).
        viewModelScope.launch {
            _message.collectLatest { if (it != null) { delay(4_000); _message.value = null } }
        }
    }

    private val repo = FavoritesRepository(app)

    private val writerPrefs = app.getSharedPreferences("favorites_writer", android.content.Context.MODE_PRIVATE)
    private val settings = app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)

    /**
     * Saving favorites (and Don't Recommend) to Nostr. On unless the member turns it off (Reed, 2026-12-19, after a
     * tester's first try: a heart that asked them to find a switch first). It was opt-in while the writer was new
     * (2026-12-12, key "write_favorites"); that key is left behind, so everyone starts on with this one. What guards a
     * list is the writer itself (the site's rules: never write what could not be read, merge, ask before changing
     * who can see it), not this switch.
     */
    private val _writing = MutableStateFlow(settings.getBoolean(WRITE_KEY, true))
    val writing: StateFlow<Boolean> = _writing
    fun setWriting(on: Boolean) {
        settings.edit().putBoolean(WRITE_KEY, on).apply()
        _writing.value = on
    }

    /** Saves still running in the background (they queue; a tap never waits for one). */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    private var running = 0
    private val writes = kotlinx.coroutines.sync.Mutex()

    /**
     * What a tap asked for, shown at once while it saves ("fav:", "dont:" or "less:" + song id to on/off). Cleared
     * when the save ends; a save that fails puts the button back and says so.
     */
    private val _pending = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val pending: StateFlow<Map<String, Boolean>> = _pending
    private fun setPending(key: String, on: Boolean?) {
        _pending.value = if (on == null) _pending.value - key else _pending.value + (key to on)
    }

    /** Runs one save after the ones before it, in the background. */
    private fun queued(block: suspend () -> Unit) {
        running++
        _busy.value = true
        viewModelScope.launch {
            try {
                writes.withLock { block() }
            } finally {
                running--
                _busy.value = running > 0
            }
        }
    }
    // Play Less Often is this phone's own (no relay, no signer); Don't Recommend is read from the relays.
    private val _lists = MutableStateFlow(PrivateLists(null, LessOftenStore.load(app)))
    val lists: StateFlow<PrivateLists> = _lists
    private val _listCard = MutableStateFlow<ListShrunkCard?>(null)
    val listCard: StateFlow<ListShrunkCard?> = _listCard

    /** Every Keep answered this session, per account, passed together so two cards never alternate (as the site's keepsFor). */
    private val sessionKeeps = HashMap<String, MutableList<FavoritesWriter.Keep>>()
    private fun keepsFor(pubkey: String) = sessionKeeps.getOrPut(pubkey) { mutableListOf() }

    fun answerListCard(keep: Boolean) {
        val c = _listCard.value ?: return
        _listCard.value = null
        if (!keep) { _message.value = "Nothing was saved."; return }
        runListChange(c.dTag, c.change, skip = c.change.add && c.dTag == PrivateListWriter.DONT_RECOMMEND, keep = FavoritesWriter.Keep("shrunk", c.eventId, c.from))
    }

    private val _alsoUnfavorite = MutableStateFlow<AlsoUnfavorite?>(null)
    val alsoUnfavorite: StateFlow<AlsoUnfavorite?> = _alsoUnfavorite

    /** Set by the screen: the radio is told when a list changed, and whether to skip the song playing now. */
    var onListsChanged: (skipCurrent: Boolean) -> Unit = {}

    private fun listWriter(acct: Account, dTag: String) = PrivateListWriter(writer(acct).deps, dTag)

    /** Reads both lists (opening them through the signer) and hands them to the radio. Changes nothing. */
    private suspend fun readLists(acct: Account) {
        if (acct.signerPackage == AmberSigner.VIEW_ONLY) return
        val dont = listWriter(acct, PrivateListWriter.DONT_RECOMMEND).read()
        val d = dont.entries.takeIf { dont.status == FavoritesWriter.Status.UNCHANGED }
        _lists.value = _lists.value.copy(dontRecommend = d ?: _lists.value.dontRecommend)
        ListsCache.save(app, d, _lists.value.lessOften)
    }

    /** The rows named so far, by entry key. Kept for the session, so taking an entry off never asks the site again. */
    private val _listRows = MutableStateFlow<Map<String, ListRow>>(emptyMap())
    val listRows: StateFlow<Map<String, ListRow>> = _listRows
    /** Entries already asked of the site this session. */
    private val askedSite = HashSet<String>()

    /**
     * Names a list's rows: songs from what is already on the phone first (recently played, favorites, For You, the
     * charts), then one call to the site's resolve for the rest. [retry] asks again for rows the site couldn't name
     * before; it is set once when a list opens, so removing a row never sends a request.
     */
    fun nameRows(tags: List<PrivateList.Tag>, retry: Boolean) {
        val missing = tags.mapNotNull { t -> PrivateList.keyOf(t)?.let { it to t } }.filter { (k, _) -> k !in _listRows.value }
        if (missing.isEmpty()) return
        viewModelScope.launch {
            val local = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { localSongs() }
            val found = HashMap<String, ListRow>()
            val rest = mutableListOf<Pair<String, PrivateList.Tag>>()
            for ((k, t) in missing) {
                val row = songIdOf(t)?.let { local[it] }
                if (row != null) found[k] = row else rest.add(k to t)
            }
            if (found.isNotEmpty()) _listRows.value = _listRows.value + found
            val ask = rest.filter { (k, _) -> retry || k !in askedSite }
            if (ask.isEmpty()) return@launch
            askedSite += ask.map { it.first }
            val got = repo.lookup(
                feeds = ask.mapNotNull { (_, t) -> feedGuidOf(t).takeIf { itemGuidOf(t) == null } },
                items = ask.mapNotNull { (_, t) -> feedGuidOf(t)?.let { f -> itemGuidOf(t)?.let { f to it } } },
                publishers = ask.mapNotNull { (_, t) -> publisherGuidOf(t) },
            ) ?: return@launch
            val named = HashMap<String, ListRow>()
            for ((k, t) in ask) rowFrom(t, got)?.let { named[k] = it }
            if (named.isNotEmpty()) _listRows.value = _listRows.value + named
        }
    }

    /** Songs this phone already knows, by song id, with the artist and cover a row shows. Reads files; never the network. */
    private fun localSongs(): Map<String, ListRow> {
        val out = HashMap<String, ListRow>()
        fun add(id: String, title: String, artist: String, art: String?) {
            if (id !in out && title.isNotBlank()) out[id] = ListRow(title, artist.takeIf { it.isNotBlank() }, art)
        }
        social.onlyboosts.app.playback.PlayHistory.load(app)
        social.onlyboosts.app.playback.PlayHistory.songs.value.forEach { add(it.id, it.title, it.artist, it.artUrl) }
        val charts = RadioSettings.Start.entries.mapNotNull { it.range }.flatMap { ChartRepository(app, it).cachedSongs() }
        (FavoritesRepository.savedSongs(app) + ForYouRepository.savedSongs(app) + charts).forEach { add(it.id, it.title, it.artist, it.artUrl) }
        return out
    }

    private fun rowFrom(t: PrivateList.Tag, got: FavoritesRepository.Lookup): ListRow? {
        val f = feedGuidOf(t)
        val i = itemGuidOf(t)
        val p = publisherGuidOf(t)
        return when {
            f != null && i != null -> got.items["$f|$i"]?.let { item ->
                val album = got.feeds[f]
                item.title?.let { ListRow(it, album?.author ?: album?.title, item.image ?: album?.image) }
            }
            f != null -> got.feeds[f]?.let { a -> a.title?.let { ListRow(it, a.author?.let { by -> "Album by $by" } ?: "Album", a.image) } }
            p != null -> got.publishers[p]?.let { a -> a.title?.let { ListRow(it, "Artist", a.image) } }
            else -> null
        }
    }

    private fun feedGuidOf(t: PrivateList.Tag) = Merge.feedGuidOf(t.getOrNull(1))
    private fun itemGuidOf(t: PrivateList.Tag) =
        t.getOrNull(2)?.takeIf { it.startsWith(ITEM_PREFIX) }?.removePrefix(ITEM_PREFIX)
    private fun publisherGuidOf(t: PrivateList.Tag) =
        t.getOrNull(1)?.takeIf { it.startsWith(PUBLISHER_PREFIX) }?.removePrefix(PUBLISHER_PREFIX)

    /** What a row says before (or without) its name: a song, an album or an artist. */
    fun placeholderFor(t: PrivateList.Tag): String = when {
        feedGuidOf(t) != null && itemGuidOf(t) != null -> "A song"
        feedGuidOf(t) != null -> "An album"
        else -> "An artist"
    }

    private fun songIdOf(tag: PrivateList.Tag): String? {
        val f = Merge.feedGuidOf(tag.getOrNull(1)) ?: return null
        val i = tag.getOrNull(2)?.removePrefix("podcast:item:guid:") ?: return null
        return "$f\n$i"
    }

    private fun songTag(songId: String) =
        songId.split('\n').takeIf { it.size == 2 }?.let { (a, i) -> PrivateList.songTag(a, i) }

    /** Whether the song itself is on a list, as last read. */
    fun isDontRecommended(songId: String) = _pending.value["dont:$songId"] ?: songTag(songId)?.let { PrivateList.keyOf(it) in (_lists.value.dontRecommend?.keys ?: emptySet()) } == true
    fun isLessOften(songId: String): Boolean {
        _pending.value["less:$songId"]?.let { return it }
        val key = songTag(songId)?.let { PrivateList.keyOf(it) } ?: return false
        val l = _lists.value.lessOften ?: return false
        return key in l.keys && (l.until[key]?.let { it > System.currentTimeMillis() / 1000 } ?: true)
    }

    /** Why an action button can't act now, or null when it can (the Now Playing buttons say this when tapped). */
    fun whyNot(): String? = when {
        account.value == null -> NEEDS_LOGIN
        account.value?.signerPackage == AmberSigner.VIEW_ONLY -> "This login can only view."
        !_writing.value -> NEEDS_WRITING
        else -> null
    }

    /**
     * Don't Recommend this song (songs only, Reed 2026-12-12), or take it back off when it is already on the list.
     * Asks first when the song is a favorite.
     */
    fun dontRecommend(songId: String, title: String) {
        whyNot()?.let { _message.value = it; return }
        val tag = songTag(songId) ?: return
        val (albumGuid, itemGuid) = songId.split('\n')
        if (isDontRecommended(songId)) {
            runListChange(PrivateListWriter.DONT_RECOMMEND, PrivateList.Change(false, tag), skip = false)
            return
        }
        val change = PrivateList.Change(true, tag)
        if (isFavorite(songId)) {
            val (itemHeld, albumHeld) = held(songId)
            _alsoUnfavorite.value = AlsoUnfavorite(change, favoriteChanges(albumGuid, itemGuid, add = false, itemHeld, albumHeld), title, skip = true)
            return
        }
        onListsChanged(true)
        runListChange(PrivateListWriter.DONT_RECOMMEND, change, skip = true)
    }

    fun answerAlsoUnfavorite(remove: Boolean?) {
        val a = _alsoUnfavorite.value ?: return
        _alsoUnfavorite.value = null
        if (remove == null) return // dismissed: nothing at all
        onListsChanged(true)
        runListChange(PrivateListWriter.DONT_RECOMMEND, a.change, skip = a.skip, thenUnfavorite = if (remove) a.favoriteChanges else null)
    }

    /**
     * Play this song less often, or take it back off. How much less and for how long are the member's settings
     * (Reed, 2026-12-14). Saved on this phone only, at once, with nothing to sign (Reed, 2026-12-12). It also moves
     * on to the next song.
     */
    fun playLessOften(songId: String) {
        val tag = songTag(songId) ?: return
        if (isLessOften(songId)) {
            lessOften(PrivateList.Change(false, tag))
            _message.value = "Back to its usual turn on the radio."
            return
        }
        val s = RadioSettings.load(app)
        onListsChanged(true)
        lessOften(PrivateList.Change(true, tag, until = s.lessOftenFor.seconds?.let { System.currentTimeMillis() / 1000 + it }))
        _message.value = "That song will come up ${RadioSettings.everyLabel(s.lessOftenEvery).lowercase()} ${s.lessOftenFor.phrase}."
    }

    /** The Play Less Often settings on the Account tab; phone-only, like the list. */
    val radioSettings: StateFlow<RadioSettings.Settings> = RadioSettings.settings.also { RadioSettings.load(app) }
    fun setLessOftenLength(length: RadioSettings.LessOftenFor) = RadioSettings.setLessOftenFor(app, length)
    fun setLessOftenEvery(every: Int) = RadioSettings.setLessOftenEvery(app, every)

    /** Whether Don't Recommend songs are left out of playlists too (off by default; Reed, 2026-12-20). */
    fun setSkipDontRecommendInPlaylists(skip: Boolean) {
        RadioSettings.setSkipDontRecommendInPlaylists(app, skip)
        // A playlist playing now follows the setting from its next song.
        onListsChanged(false)
    }

    private fun lessOften(change: PrivateList.Change) {
        _lists.value = _lists.value.copy(lessOften = LessOftenStore.change(app, change))
        ListsCache.save(app, _lists.value.dontRecommend, _lists.value.lessOften)
        onListsChanged(false)
    }

    /** From the lists on the Account tab: take an entry off. */
    fun removeListEntry(dTag: String, tag: PrivateList.Tag) =
        if (dTag == PrivateListWriter.PLAY_LESS_OFTEN) lessOften(PrivateList.Change(false, tag))
        else whyNot()?.let { _message.value = it } ?: runListChange(dTag, PrivateList.Change(false, tag), skip = false)

    private fun runListChange(
        dTag: String, change: PrivateList.Change, skip: Boolean, thenUnfavorite: List<FavoritesWriter.Change>? = null, keep: FavoritesWriter.Keep? = null,
    ) {
        val acct = account.value ?: return
        val pendingKey = (if (dTag == PrivateListWriter.DONT_RECOMMEND) "dont:" else "less:") + (songIdOf(change.tag) ?: "")
        setPending(pendingKey, change.add)
        queued {
            val r = listWriter(acct, dTag).sync(listOf(change), keep)
            setPending(pendingKey, null)
            val name = if (dTag == PrivateListWriter.DONT_RECOMMEND) "Don't Recommend" else "Play Less Often"
            when (r.status) {
                FavoritesWriter.Status.PUBLISHED, FavoritesWriter.Status.UNCHANGED -> {
                    _lists.value = if (dTag == PrivateListWriter.DONT_RECOMMEND) _lists.value.copy(dontRecommend = r.entries)
                    else _lists.value.copy(lessOften = r.entries)
                    ListsCache.save(app, _lists.value.dontRecommend, _lists.value.lessOften)
                    _message.value = if (change.add) "Saved: that song won't be recommended again." else "Taken off $name."
                    // The song was already skipped at the tap; this only brings the radio's pool up to date.
                    onListsChanged(false)
                    // Two writes, two outcomes (OB-web): the favorites change is its own, and said as its own.
                    thenUnfavorite?.let { runChange(it) }
                }
                FavoritesWriter.Status.SHRUNK -> _listCard.value = ListShrunkCard(dTag, change, r.eventId!!, r.shrunkFrom ?: 0, r.shrunkTo ?: 0)
                else -> _message.value = "Nothing was saved to $name" + (if (thenUnfavorite != null) " or Favorites" else "") +
                    ". " + messageFor(FavoritesWriter.Result(r.status)).removePrefix("Nothing was saved. ")
            }
        }
    }
    private val _card = MutableStateFlow<FavoriteCard?>(null)
    val card: StateFlow<FavoriteCard?> = _card

    private fun writer(acct: Account) = FavoritesWriter(
        FavoritesWriter.Deps(
            pubkey = acct.pubkey,
            store = object : FavoritesWriter.Store {
                override fun get(key: String) = writerPrefs.getString(key, null)
                override fun put(key: String, value: String?) {
                    writerPrefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
                }
            },
            signer = Signers.of(app, acct),
            read = { pk, extra -> RelayReader.readNewest(pk, Merge.KIND, extraRelays = extra, waitWhenEmpty = true) },
            writeRelays = { pk -> cachedWriteRelays(pk) },
            publish = { ev, relays -> RelayPublisher.publish(ev, relays) },
        ),
    )

    /** Whether a song (its id: album guid, newline, item guid) is on the list as read. */
    fun isFavorite(songId: String): Boolean {
        _pending.value["fav:$songId"]?.let { return it }
        val (itemHeld, albumHeld) = held(songId)
        return itemHeld || albumHeld
    }

    /**
     * What the list holds for this song's heart: the song entry, and (for a single on the list as its album) the
     * album entry. The site's single rule (docs/favorites.md, The Heart): filled on either.
     */
    private fun held(songId: String): Pair<Boolean, Boolean> {
        val snap = (favorites.value as? FavoritesState.Loaded)?.snapshot ?: return false to false
        val albumGuid = songId.substringBefore('\n')
        return (songId.replace('\n', '|') in snap.itemKeys) to (snap.singleAlbumSong[albumGuid] == songId)
    }

    /**
     * Whether a playlist is on the list as read: a feed entry under its guid (the site's playlist favorite,
     * docs/favorites.md "A Playlist Favorite").
     */
    fun isPlaylistFavorite(guid: String): Boolean {
        _pending.value["fav-feed:$guid"]?.let { return it }
        return (favorites.value as? FavoritesState.Loaded)?.snapshot?.feedKeys?.contains(guid) == true
    }

    /**
     * The heart on a playlist. The screen offers it only where Podcast Index holds the playlist (the site's gate);
     * one already on the list can always be taken off.
     */
    fun togglePlaylistFavorite(guid: String) {
        whyNot()?.let { _message.value = it; return }
        if (guid.isBlank()) return
        runChange(listOf(playlistChange(guid, add = !isPlaylistFavorite(guid))))
    }

    /**
     * Whether an album is on the list as read: a feed entry under its guid. A single is not asked about here; its
     * heart is its song's ([isFavorite]).
     */
    fun isAlbumFavorite(guid: String): Boolean = isPlaylistFavorite(guid)

    /**
     * The heart on a whole album (PLAN.md Albums): one feed-level entry in the list's music run, the website's rule. A
     * single's heart is its song's and never comes here (the site's single rule, docs/favorites.md).
     */
    fun toggleAlbumFavorite(guid: String) {
        whyNot()?.let { _message.value = it; return }
        if (guid.isBlank()) return
        runChange(listOf(albumChange(guid, add = !isAlbumFavorite(guid))))
    }

    /**
     * The first-open invitation to log in (Reed, 2026-12-20): true once, for a listener who is not logged in. It is
     * marked as asked either way, so a member who logs out later is not asked as if the app were new.
     */
    fun takeLoginPrompt(): Boolean {
        if (settings.getBoolean(KEY_LOGIN_PROMPTED, false)) return false
        settings.edit().putBoolean(KEY_LOGIN_PROMPTED, true).apply()
        return account.value == null
    }

    /** Whether the heart can act now: logged in with a signer, writing on, and the list read and readable. */
    fun canFavorite(): Boolean {
        val acct = account.value ?: return false
        val snap = (favorites.value as? FavoritesState.Loaded)?.snapshot ?: return false
        return _writing.value && acct.signerPackage != AmberSigner.VIEW_ONLY && snap.trusted && snap.lockedCiphertext == null
    }

    /** Downloaded Favorites: the switch, with the list as last read so turning it on starts at once. */
    fun setDownloads(on: Boolean) =
        Downloads.setOn(app, on, (favorites.value as? FavoritesState.Loaded)?.snapshot)

    fun setDownloadsOnMobileData(on: Boolean) = Downloads.setMobileData(app, on)

    fun toggleFavorite(songId: String) {
        whyNot()?.let { _message.value = it; return }
        val (albumGuid, itemGuid) = songId.split('\n').takeIf { it.size == 2 } ?: return
        val (itemHeld, albumHeld) = held(songId)
        runChange(favoriteChanges(albumGuid, itemGuid, add = !isFavorite(songId), itemHeld, albumHeld))
    }

    /** The member's answer to a card. */
    fun answerCard(keep: Boolean, mode: String? = null) {
        val c = _card.value ?: return
        _card.value = null
        if (!keep) { _message.value = "Nothing was saved."; return }
        when (c) {
            is FavoriteCard.Shrunk -> {
                account.value?.let { keepsFor(it.pubkey) += FavoritesWriter.Keep("shrunk", c.info.current.id, c.info.from) }
                runChange(c.changes)
            }
            is FavoriteCard.Uncheckable -> {
                account.value?.let { keepsFor(it.pubkey) += FavoritesWriter.Keep("uncheckable", c.eventId) }
                runChange(c.changes)
            }
            is FavoriteCard.NeedsMode -> runChange(c.changes, mode = mode, userChose = true, expect = c.eventId)
        }
    }

    private fun runChange(
        changes: List<FavoritesWriter.Change>,
        keep: List<FavoritesWriter.Keep> = emptyList(),
        mode: String? = null,
        userChose: Boolean = false,
        expect: String? = null,
    ) {
        val acct = account.value ?: return
        if (changes.isEmpty()) return
        // One heart, one direction: every change in it adds, or every change removes.
        val add = changes.first().add
        val song = changes.firstOrNull { it.kind == "item" } ?: changes.first()
        val songId = changes.firstNotNullOfOrNull { c -> c.itemId?.removePrefix("podcast:item:guid:")?.let { "${Merge.feedGuidOf(c.feedId)}\n$it" } }
            ?: (_favorites.value as? FavoritesState.Loaded)?.snapshot?.singleAlbumSong?.get(Merge.feedGuidOf(song.id ?: song.feedId))
        songId?.let { setPending("fav:$it", add) }
        // A playlist's or an album's heart: one feed entry, no song behind it.
        val feedGuid = changes.singleOrNull()?.takeIf { it.kind == "feed" && songId == null }?.let { Merge.feedGuidOf(it.id) }
        feedGuid?.let { setPending("fav-feed:$it", add) }
        queued {
            val w = writer(acct)
            if (userChose && mode != null) w.saveMode(mode)
            val r = w.sync(changes, mode = if (userChose) mode else w.loadMode(), userChose = userChose, keep = keep + keepsFor(acct.pubkey), expectEvent = expect)
            _message.value = null
            if (r.status == FavoritesWriter.Status.PUBLISHED && songId != null) {
                // The heart stays as tapped while the list reloads behind it.
                (_favorites.value as? FavoritesState.Loaded)?.let { l ->
                    val k = songId.replace('\n', '|')
                    val keys = if (add) l.snapshot.itemKeys + k else l.snapshot.itemKeys - k
                    val singles = if (add) l.snapshot.singleAlbumSong else l.snapshot.singleAlbumSong - songId.substringBefore('\n')
                    _favorites.value = FavoritesState.Loaded(l.snapshot.copy(itemKeys = keys, singleAlbumSong = singles))
                }
            }
            if (r.status == FavoritesWriter.Status.PUBLISHED && feedGuid != null) {
                // The heart stays as tapped while the list reloads behind it; a playlist or an album taken off leaves its tab at once.
                (_favorites.value as? FavoritesState.Loaded)?.let { l ->
                    _favorites.value = FavoritesState.Loaded(l.snapshot.copy(
                        feedKeys = if (add) l.snapshot.feedKeys + feedGuid else l.snapshot.feedKeys - feedGuid,
                        playlists = if (add) l.snapshot.playlists else l.snapshot.playlists.filter { it.key != feedGuid },
                        albums = if (add) l.snapshot.albums else l.snapshot.albums.filter { it.key != feedGuid },
                    ))
                }
            }
            songId?.let { setPending("fav:$it", null) }
            feedGuid?.let { setPending("fav-feed:$it", null) }
            when (r.status) {
                FavoritesWriter.Status.PUBLISHED -> {
                    _message.value = if (add) "Added to your favorites." else "Removed from your favorites."
                    favoritesChanged = true
                    refreshFavorites()
                }
                FavoritesWriter.Status.UNCHANGED -> refreshFavorites()
                FavoritesWriter.Status.SHRUNK -> _card.value = FavoriteCard.Shrunk(changes, r.shrunk!!)
                FavoritesWriter.Status.UNCHECKABLE -> _card.value = FavoriteCard.Uncheckable(changes, r.uncheckable!!.current.id)
                FavoritesWriter.Status.NEEDS_MODE -> _card.value = FavoriteCard.NeedsMode(changes, r.event?.id)
                else -> _message.value = messageFor(r)
            }
        }
    }

    /**
     * The member's NIP-65 write relays, read once per ten minutes rather than on every tap: each read waits on
     * several relays, and every save needs the list. Only the relay set is cached, never the list itself.
     */
    private val relayCache = HashMap<String, Pair<Long, List<String>>>()
    private suspend fun cachedWriteRelays(pk: String): List<String> {
        val now = System.currentTimeMillis()
        relayCache[pk]?.takeIf { now - it.first < 10 * 60_000 }?.let { return it.second }
        val got = RelayReader.writeRelays(pk)
        relayCache[pk] = now to got
        return got
    }

    companion object {
        private const val KEY_LOGIN_PROMPTED = "login_prompted"
        private const val ITEM_PREFIX = "podcast:item:guid:"
        private const val PUBLISHER_PREFIX = "podcast:publisher:guid:"
        /** Messages the player shows with a button to the Account tab beside them. */
        const val NEEDS_LOGIN = "Log in to use this."
        const val NEEDS_WRITING = "Turn on Save Favorites To Nostr to use this."
        private const val WRITE_KEY = "save_to_nostr"

        /**
         * A playlist heart's change (the site's rule, docs/favorites.md "A Playlist Favorite"): an ordinary feed
         * entry whose medium is `musicL`, spelled exactly so. The merge puts it in the list's existing musicL run;
         * a folded "musicl" would open a second run beside Boost Me Bitch's. Removing it is an ordinary feed remove.
         */
        internal fun playlistChange(guid: String, add: Boolean) =
            FavoritesWriter.Change(add = add, kind = "feed", id = Merge.feedIdOf(guid), medium = PLAYLIST_MEDIUM)

        /** A whole album: a feed entry in the list's music run (docs/favorites.md); the remove matches [favoriteChanges]'. */
        internal fun albumChange(guid: String, add: Boolean) =
            FavoritesWriter.Change(add = add, kind = "feed", id = Merge.feedIdOf(guid), medium = ALBUM_MEDIUM)

        /** Never case-folded, never rewritten. */
        const val PLAYLIST_MEDIUM = "musicL"
        const val ALBUM_MEDIUM = "music"

        /**
         * A song heart's changes (the site's changesFor, docs/favorites.md, The Heart). Add writes the song entry
         * alone. Remove takes off exactly what the list holds of the song entry and, for a single on the list as its
         * album, the album entry: both in one publish when both are there, and nothing else. A stored favorite is
         * never rewritten.
         */
        internal fun favoriteChanges(albumGuid: String, itemGuid: String, add: Boolean, itemHeld: Boolean, albumHeld: Boolean): List<FavoritesWriter.Change> {
            val item = FavoritesWriter.Change(
                add = add, kind = "item", feedId = Merge.feedIdOf(albumGuid), itemId = "podcast:item:guid:$itemGuid", medium = "music",
            )
            if (add) return listOf(item)
            val album = FavoritesWriter.Change(add = false, kind = "feed", id = Merge.feedIdOf(albumGuid), medium = "music")
            return when {
                itemHeld && albumHeld -> listOf(item, album)
                albumHeld -> listOf(album)
                else -> listOf(item)
            }
        }
    }

    private fun messageFor(r: FavoritesWriter.Result): String = "Nothing was saved. " + when (r.status) {
        FavoritesWriter.Status.DEGRADED -> "Not enough relays answered to be sure of your list. Try again in a moment."
        FavoritesWriter.Status.PRIVATE_UNREAD -> if (pastedKey()) "The private part of your list couldn't be opened with this key."
            else "Open the private part of your list with Amber first (Your Favorites, from Home)."
        FavoritesWriter.Status.SIGNER_TIMEOUT -> if (pastedKey()) "The app didn't finish signing in time." else "Amber didn't answer in time."
        FavoritesWriter.Status.SIGN_FAILED -> if (pastedKey()) "The app couldn't sign the change with your key." else "Amber didn't sign the change."
        FavoritesWriter.Status.NO_NIP44 -> "Your signer can't encrypt the private part of your list."
        FavoritesWriter.Status.NOT_LANDED -> "No relay accepted the change."
        FavoritesWriter.Status.MIXED_LIST -> "Your list is marked public but holds private entries; sort that out on onlyboosts.social first."
        FavoritesWriter.Status.LIST_CHANGED -> "Your list changed while the question was open. Try again."
        FavoritesWriter.Status.FUTURE_LIST -> "Your newest list is dated in the future; check this phone's clock."
        FavoritesWriter.Status.TOO_LARGE -> "The private part of your list is at the most a signer can encrypt."
        else -> "The app stopped to protect your list (${r.status.name.lowercase().replace('_', ' ')})."
    }
    private var loadJob: Job? = null
    private val forYou = ForYouRepository(app)
    private var favoritesChanged = false

    init { account.value?.let { onLoggedIn(it) } }

    fun signers(): List<String> = AmberSigner.installedSigners(app)

    fun loginIntent(): Intent = AmberSigner.loginIntent(signers().firstOrNull())

    fun onLoginResult(data: Intent?) {
        val (pubkey, pkg) = AmberSigner.parseLoginResult(data) ?: run {
            _message.value = "The login didn't finish. Try again."
            return
        }
        val signer = pkg ?: signers().firstOrNull() ?: AmberSigner.AMBER_PACKAGE
        val acct = Account(pubkey, signer)
        AccountStore.logIn(app, acct)
        _message.value = null
        onLoggedIn(acct)
    }

    private fun pastedKey(): Boolean = account.value?.let(Signers::isLocalKey) == true

    /**
     * Logs in with a pasted key (Reed, 2026-12-22), after the listener has confirmed the account. The key is saved,
     * encrypted, before the account appears, since the backup acts as soon as it does; then the same as an Amber login.
     */
    fun logInWithKey(key: LocalKey.Parsed.Key) {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                try { LocalKeyStore.save(app, key.secretHex); true } catch (e: Exception) { false }
            }
            if (!saved) {
                _message.value = "The app couldn't keep your key on this phone, so you aren't logged in. Try again."
                return@launch
            }
            val acct = Account(key.pubkey, LocalKey.SIGNER)
            AccountStore.logIn(app, acct)
            _message.value = null
            onLoggedIn(acct)
        }
    }

    fun logOut() {
        loadJob?.cancel()
        // Stations and pins go back to what a phone starts with; the account's backup keeps them (Reed, 2026-12-21).
        account.value?.let { social.onlyboosts.app.backup.Backup.resetPhone(app, it.pubkey) }
        AccountStore.logOut(app)
        // Logging out of Nostr disconnects the wallet too (Reed, 2026-12-13); a wallet connected with no login stays.
        social.onlyboosts.app.wallet.WalletConnection.disconnect(app)
        FavoritesRepository.clearSaved(app)
        Downloads.clear(app)
        forYou.clear()
        sessionKeeps.clear()
        // The switch is per person: the next account to log in starts from the default (on), not from this one's choice.
        settings.edit().remove(WRITE_KEY).apply()
        _writing.value = true
        ListsCache.clear(app)
        _lists.value = PrivateLists(null, LessOftenStore.load(app))
        ListsCache.save(app, null, _lists.value.lessOften)
        FavoritesWriter.forgetOpenedHalves()
        _profile.value = null
        _listRows.value = emptyMap()
        askedSite.clear()
        Boosts.profileName = null
        _favorites.value = FavoritesState.LoggedOut
    }

    private fun onLoggedIn(acct: Account) {
        viewModelScope.launch {
            _profile.value = AccountStore.profile(acct.pubkey)
            Boosts.profileName = _profile.value?.name
        }
        refreshFavorites()
    }

    fun refreshFavorites(privatePlaintext: Pair<String, String>? = null) {
        val acct = account.value ?: return
        loadJob?.cancel()
        if (_favorites.value !is FavoritesState.Loaded) _favorites.value = FavoritesState.Loading
        loadJob = viewModelScope.launch {
            _favorites.value = try {
                FavoritesState.Loaded(
                    repo.load(
                        acct.pubkey,
                        decryptInBackground = { ct -> Signers.decryptToSelfInBackground(app, acct, ct) },
                        privatePlaintext = privatePlaintext,
                        floor = writer(acct).loadCopy()?.event,
                    ),
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                // A newer read replaced this one (every save starts one): it must not mark the list unreadable, which
                // would empty every heart until the newer read lands.
                throw e
            } catch (e: Exception) {
                FavoritesState.Failed("Couldn't load your favorites. Check your connection and try again.")
            }
            // For You follows the favorites: seeded from a trusted read only, at most every ten minutes after a change.
            val snap = (_favorites.value as? FavoritesState.Loaded)?.snapshot
            // The list just shown becomes this phone's floor, as the site does on every page load, so a press on
            // a fresh install still has something to compare against. Never prompts the signer.
            if (snap?.relayRead != null && acct.signerPackage != AmberSigner.VIEW_ONLY) {
                try { writer(acct).observe(snap.relayRead, snap.writeRelays, snap.opened) } catch (e: Exception) {}
            }
            if (snap != null) {
                try { Downloads.sync(app, snap) } catch (e: Exception) {}
            }
            if (snap != null && snap.trusted) {
                val changed = favoritesChanged
                favoritesChanged = false
                try { readLists(acct) } catch (e: Exception) {}
                // After the lists: For You asks without what the member has turned down (the last trusted read).
                try {
                    forYou.refreshIfDue(
                        acct.pubkey,
                        ForYouRepository.Seeds(snap.seedAlbums, snap.seedSongs),
                        ForYouRepository.excludeOf(ListsCache.load(app).dontRecommend),
                        changed,
                    )
                } catch (e: Exception) {}
            }
        }
    }

    /** The ciphertext the member was last asked to open on screen: its answer applies to that ciphertext only. */
    private var unlocking: String? = null
    private var unlockingId: String? = null

    /** Null for a pasted key: it opens everything in the background, so there is no signer app to ask. */
    fun decryptIntent(ciphertext: String): Intent? =
        account.value?.takeIf { !Signers.isLocalKey(it) }?.let {
            AmberSigner.decryptIntent(it.signerPackage, ciphertext, it.pubkey).also { i ->
                unlocking = ciphertext
                unlockingId = i.getStringExtra("id")
            }
        }

    fun onDecryptResult(data: Intent?) {
        val plain = AmberSigner.parseResult(data) ?: return
        // Only the answer to the latest unlock request, matched by its id (as SignerPrompts does).
        if (data?.getStringExtra("id") == null || data.getStringExtra("id") != unlockingId) return
        val ct = unlocking ?: return
        unlocking = null
        unlockingId = null
        refreshFavorites(privatePlaintext = ct to plain)
    }
}
