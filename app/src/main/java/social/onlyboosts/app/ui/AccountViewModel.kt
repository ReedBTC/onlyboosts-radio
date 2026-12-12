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
import social.onlyboosts.app.favorites.FavoritesRepository
import social.onlyboosts.app.nostr.AmberSigner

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
    private var loadJob: Job? = null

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
                    ),
                )
            } catch (e: Exception) {
                FavoritesState.Failed("Couldn't load your favorites. Check your connection and try again.")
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
