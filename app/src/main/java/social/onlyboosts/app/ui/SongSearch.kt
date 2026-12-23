package social.onlyboosts.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import social.onlyboosts.app.boost.OkHttpGet
import social.onlyboosts.app.data.MusicSearch
import social.onlyboosts.app.data.Song

/**
 * Discover Songs' search (Reed, 2026-12-23): songs only, from OnlyBoosts' index and Music Index, the same two song
 * lanes Home's search asks, with its pacing (a pause in typing, Music Index from three characters, one retry).
 */
class SongSearchViewModel : ViewModel() {
    sealed interface Lane {
        data object Idle : Lane
        data class Loading(val query: String) : Lane
        data class Ready(val query: String, val songs: List<Song>, val publishers: Map<String, String> = emptyMap()) : Lane
        data class Failed(val query: String) : Lane
    }

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query
    private val _boosted = MutableStateFlow<Lane>(Lane.Idle)
    val boosted: StateFlow<Lane> = _boosted
    private val _indexed = MutableStateFlow<Lane>(Lane.Idle)
    val indexed: StateFlow<Lane> = _indexed
    private var searching: Job? = null
    private var indexing: Job? = null

    fun setQuery(text: String) {
        val before = MusicSearch.normalize(_query.value)
        _query.value = text
        val q = MusicSearch.normalize(text)
        if (q == before) return
        searching?.cancel(); indexing?.cancel()
        if (q.length < MusicSearch.OUTSIDE_MIN_CHARS) _indexed.value = Lane.Idle
        if (q.length < MusicSearch.MIN_CHARS) { _boosted.value = Lane.Idle; return }
        searching = viewModelScope.launch { delay(SearchViewModel.DEBOUNCE_MS); run(q) }
    }

    /** The keyboard's Search key, or Try Again: search now. */
    fun submit() {
        val q = MusicSearch.normalize(_query.value)
        if (q.length < MusicSearch.MIN_CHARS) return
        searching?.cancel()
        searching = viewModelScope.launch { run(q) }
    }

    fun retryIndex() {
        val q = MusicSearch.normalize(_query.value)
        if (q.length < MusicSearch.OUTSIDE_MIN_CHARS) return
        indexing?.cancel()
        indexing = viewModelScope.launch { runIndex(q, retry = false) }
    }

    private suspend fun run(q: String) {
        if (q.length >= MusicSearch.OUTSIDE_MIN_CHARS) {
            indexing?.cancel()
            indexing = viewModelScope.launch { runIndex(q, retry = true) }
        }
        if ((_boosted.value as? Lane.Ready)?.query != q) _boosted.value = Lane.Loading(q)
        val got = try { MusicSearch.songs(OkHttpGet, q) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        if (MusicSearch.normalize(_query.value) != q) return
        _boosted.value = if (got == null) Lane.Failed(q) else Lane.Ready(q, got)
    }

    private suspend fun runIndex(q: String, retry: Boolean) {
        if ((_indexed.value as? Lane.Ready)?.query != q) _indexed.value = Lane.Loading(q)
        suspend fun ask() = try { MusicSearch.musicIndex(OkHttpGet, q) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        var got = ask()
        if ((got == null || !got.ok) && retry) { delay(SearchViewModel.RETRY_MS); got = ask() }
        if (MusicSearch.normalize(_query.value) != q) return
        _indexed.value = if (got == null || !got.ok) Lane.Failed(q) else Lane.Ready(q, got.songs, got.publishers)
    }
}
