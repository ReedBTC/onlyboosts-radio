package social.onlyboosts.app.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import social.onlyboosts.app.BuildConfig
import social.onlyboosts.app.boost.HttpGet
import social.onlyboosts.app.boost.OkHttpGet
import java.io.File

/**
 * The DeMu list (decentralized music) for a station's DeMu Only switch: Boost Me Bitch's list, as its curator keeps it
 * (Reed, 2026-12-21: "let him curate that for us"), read from OnlyBoosts' own copy (`/api/v1/demu`), never from that
 * site. Its `feeds` are album guids (podcast:guid), lowercased.
 *
 * Read at most once a day and kept on the phone; a stale copy is always preferred to nothing, and an answer that is
 * not a good list never replaces the copy (an empty list means "something went wrong", never "no DeMu music").
 */
class DeMu(
    private val file: File,
    private val http: HttpGet = OkHttpGet,
    private val origin: String = BuildConfig.API_ORIGIN,
    private val now: () -> Long = System::currentTimeMillis,
) {
    constructor(context: Context) : this(File(context.filesDir, "demu.json"))

    @Serializable
    private class Saved(val fetchedAt: Long, val feeds: List<String>)

    @Serializable
    private class Answer(val feeds: List<String> = emptyList())

    /** The album guids on the list, lowercased; null when the phone has never had a copy and can't get one now. */
    suspend fun feeds(): Set<String>? = withContext(Dispatchers.IO) {
        lock.withLock {
            val saved = read()
            if (saved != null && now() - saved.fetchedAt in 0 until MAX_AGE_MS) return@withLock saved.feeds.toSet()
            fetch()?.let { feeds ->
                try { file.writeText(json.encodeToString(Saved.serializer(), Saved(now(), feeds))) } catch (e: Exception) {}
                return@withLock feeds.toSet()
            }
            saved?.feeds?.toSet()
        }
    }

    private fun read(): Saved? =
        try { json.decodeFromString(Saved.serializer(), file.readText()).takeIf { it.feeds.isNotEmpty() } } catch (e: Exception) { null }

    private suspend fun fetch(): List<String>? {
        val r = try { http.get("$origin/api/v1/demu", CAP_BYTES, TIMEOUT_MS) } catch (e: CancellationException) { throw e } catch (e: Exception) { return null }
        if (r.status != 200 || r.body == null) return null
        val feeds = try { json.decodeFromString(Answer.serializer(), r.body).feeds } catch (e: Exception) { return null }
        return feeds.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct().takeIf { it.isNotEmpty() }
    }

    companion object {
        const val MAX_AGE_MS = 24 * 3600 * 1000L
        private const val CAP_BYTES = 1_000_000
        private const val TIMEOUT_MS = 20_000L
        private val json = Json { ignoreUnknownKeys = true }
        private val lock = Mutex()

        /** Whether [song]'s album is on [feeds]. */
        fun holds(feeds: Set<String>, song: Song): Boolean = song.albumGuid.trim().lowercase() in feeds
    }
}
