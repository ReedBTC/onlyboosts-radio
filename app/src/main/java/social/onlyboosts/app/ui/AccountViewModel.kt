package social.onlyboosts.app.ui

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import social.onlyboosts.app.account.Account
import social.onlyboosts.app.account.AccountStore
import social.onlyboosts.app.account.Profile
import social.onlyboosts.app.data.ForYouRepository
import social.onlyboosts.app.favorites.FavoritesRepository
import social.onlyboosts.app.favorites.FavoritesWriter
import social.onlyboosts.app.favorites.Merge
import social.onlyboosts.app.nostr.AmberWriterSigner
import social.onlyboosts.app.nostr.RelayPublisher
import social.onlyboosts.app.nostr.RelayReader
import social.onlyboosts.app.nostr.AmberSigner

/** A question the writer needs answered before it will save anything. */
sealed interface FavoriteCard {
    val change: FavoritesWriter.Change
    data class Shrunk(override val change: FavoritesWriter.Change, val info: FavoritesWriter.Shrunk) : FavoriteCard
    data class Uncheckable(override val change: FavoritesWriter.Change, val eventId: String) : FavoriteCard
    data class NeedsMode(override val change: FavoritesWriter.Change, val eventId: String?) : FavoriteCard
}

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

    private val repo = FavoritesRepository(app)

    private val writerPrefs = app.getSharedPreferences("favorites_writer", android.content.Context.MODE_PRIVATE)
    private val settings = app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)

    /** Saving favorites to Nostr is off until the member turns it on (testing, 2026-12-12). */
    private val _writing = MutableStateFlow(settings.getBoolean("write_favorites", false))
    val writing: StateFlow<Boolean> = _writing
    fun setWriting(on: Boolean) {
        settings.edit().putBoolean("write_favorites", on).apply()
        _writing.value = on
    }

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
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
            signer = AmberWriterSigner(app, acct.signerPackage, acct.pubkey),
            read = { pk, extra -> RelayReader.readNewest(pk, Merge.KIND, extraRelays = extra, waitWhenEmpty = true) },
            writeRelays = { pk -> RelayReader.writeRelays(pk) },
            publish = { ev, relays -> RelayPublisher.publish(ev, relays) },
        ),
    )

    /** Whether a song (its id: album guid, newline, item guid) is on the list as read. */
    fun isFavorite(songId: String): Boolean {
        val snap = (favorites.value as? FavoritesState.Loaded)?.snapshot ?: return false
        return songId.replace('\n', '|') in snap.itemKeys
    }

    /** Whether the heart can act now: logged in with a signer, writing on, and the list read and readable. */
    fun canFavorite(): Boolean {
        val acct = account.value ?: return false
        val snap = (favorites.value as? FavoritesState.Loaded)?.snapshot ?: return false
        return _writing.value && acct.signerPackage != AmberSigner.VIEW_ONLY && snap.trusted && snap.lockedCiphertext == null && !_busy.value
    }

    fun toggleFavorite(songId: String) {
        val (albumGuid, itemGuid) = songId.split('\n').takeIf { it.size == 2 } ?: return
        val change = FavoritesWriter.Change(
            add = !isFavorite(songId), kind = "item",
            feedId = Merge.feedIdOf(albumGuid), itemId = "podcast:item:guid:$itemGuid", medium = "music",
        )
        runChange(change)
    }

    /** The member's answer to a card. */
    fun answerCard(keep: Boolean, mode: String? = null) {
        val c = _card.value ?: return
        _card.value = null
        if (!keep) { _message.value = "Nothing was saved."; return }
        when (c) {
            is FavoriteCard.Shrunk -> runChange(c.change, keep = listOf(FavoritesWriter.Keep("shrunk", c.info.current.id, c.info.from)))
            is FavoriteCard.Uncheckable -> runChange(c.change, keep = listOf(FavoritesWriter.Keep("uncheckable", c.eventId)))
            is FavoriteCard.NeedsMode -> runChange(c.change, mode = mode, userChose = true, expect = c.eventId)
        }
    }

    private fun runChange(
        change: FavoritesWriter.Change,
        keep: List<FavoritesWriter.Keep> = emptyList(),
        mode: String? = null,
        userChose: Boolean = false,
        expect: String? = null,
    ) {
        val acct = account.value ?: return
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            val w = writer(acct)
            if (userChose && mode != null) w.saveMode(mode)
            val r = w.sync(listOf(change), mode = if (userChose) mode else w.loadMode(), userChose = userChose, keep = keep, expectEvent = expect)
            _busy.value = false
            _message.value = null
            when (r.status) {
                FavoritesWriter.Status.PUBLISHED -> {
                    _message.value = if (change.add) "Added to your favorites." else "Removed from your favorites."
                    favoritesChanged = true
                    refreshFavorites()
                }
                FavoritesWriter.Status.UNCHANGED -> refreshFavorites()
                FavoritesWriter.Status.SHRUNK -> _card.value = FavoriteCard.Shrunk(change, r.shrunk!!)
                FavoritesWriter.Status.UNCHECKABLE -> _card.value = FavoriteCard.Uncheckable(change, r.uncheckable!!.current.id)
                FavoritesWriter.Status.NEEDS_MODE -> _card.value = FavoriteCard.NeedsMode(change, r.event?.id)
                else -> _message.value = messageFor(r)
            }
        }
    }

    private fun messageFor(r: FavoritesWriter.Result): String = "Nothing was saved. " + when (r.status) {
        FavoritesWriter.Status.DEGRADED -> "Not enough relays answered to be sure of your list. Try again in a moment."
        FavoritesWriter.Status.PRIVATE_UNREAD -> "Open the private part of your list with Amber first (Favorites tab)."
        FavoritesWriter.Status.SIGNER_TIMEOUT -> "Amber didn't answer in time."
        FavoritesWriter.Status.SIGN_FAILED -> "Amber didn't sign the change."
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

    fun logOut() {
        loadJob?.cancel()
        AccountStore.logOut(app)
        FavoritesRepository.clearSaved(app)
        forYou.clear()
        FavoritesWriter.forgetOpenedHalves()
        _profile.value = null
        _favorites.value = FavoritesState.LoggedOut
    }

    private fun onLoggedIn(acct: Account) {
        viewModelScope.launch { _profile.value = AccountStore.profile(acct.pubkey) }
        refreshFavorites()
    }

    fun refreshFavorites(privatePlaintext: String? = null) {
        val acct = account.value ?: return
        loadJob?.cancel()
        if (_favorites.value !is FavoritesState.Loaded) _favorites.value = FavoritesState.Loading
        loadJob = viewModelScope.launch {
            _favorites.value = try {
                FavoritesState.Loaded(
                    repo.load(
                        acct.pubkey,
                        decryptInBackground = { ct -> AmberSigner.decryptToSelfInBackground(app, acct.signerPackage, ct, acct.pubkey) },
                        privatePlaintext = privatePlaintext,
                        floor = writer(acct).loadCopy()?.event,
                    ),
                )
            } catch (e: Exception) {
                FavoritesState.Failed("Couldn't load your favorites. Check your connection and try again.")
            }
            // For You follows the favorites: seeded from a trusted read only, at most every ten minutes after a change.
            val snap = (_favorites.value as? FavoritesState.Loaded)?.snapshot
            if (snap != null && snap.trusted) {
                val changed = favoritesChanged
                favoritesChanged = false
                try { forYou.refreshIfDue(acct.pubkey, snap.seedAlbums, changed) } catch (e: Exception) {}
            }
        }
    }

    fun decryptIntent(ciphertext: String): Intent? =
        account.value?.let { AmberSigner.decryptIntent(it.signerPackage, ciphertext, it.pubkey) }

    fun onDecryptResult(data: Intent?) {
        val plain = AmberSigner.parseResult(data) ?: return
        refreshFavorites(privatePlaintext = plain)
    }
}
