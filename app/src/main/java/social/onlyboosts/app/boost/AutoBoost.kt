package social.onlyboosts.app.boost

import kotlinx.coroutines.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AUTO BOOST (Reed, 2026-12-29): while the listener plays music, a song that finishes on its own sends a few sats to
 * its splits. "More like a stream than a boost": no Nostr note, Amber is never asked, and OnlyBoosts counts it
 * nowhere; the artists still get the sats, and each keysend record says `action` "auto", which Helipad marks with
 * its clock ("Automated boost").
 *
 * Everything here is plain Kotlin, so the tests can walk it: the settings, the day's [AutoBoostLedger], the line the
 * artist reads, and the [AutoBoostRunner] that pays one finished song. [AutoBoostStore] keeps them on the phone.
 */
data class AutoBoostSettings(
    val enabled: Boolean = false,
    /** Sats for every song that plays to its end. */
    val sats: Long = AutoBoostRules.DEFAULT_SATS,
    /** No more than this goes out in auto boosts in one day (the phone's calendar day). */
    val dailyLimit: Long = AutoBoostRules.DEFAULT_DAILY_LIMIT,
    /** The setup sheet was confirmed once; after that the switch turns it on straight away. */
    val introduced: Boolean = false,
    /**
     * Only My Favorites (Reed, 2026-12-30: "only auto boost my favorites"): a song pays only if its own heart is on, or
     * its album's. Off by default, so auto boost works as it did until the listener turns it on.
     */
    val favoritesOnly: Boolean = false,
    /**
     * Auto Boosts on Nostr (Reed, 2027-01-01): each auto boost that went through is also kept on Nostr as a public record
     * ([QuietRecord]), under the listener's own key. Off until the listener turns it on, as the spec requires.
     */
    val records: Boolean = false,
)

object AutoBoostRules {
    /** V4V Music's default and Reed's own pick, 2026-12-29. */
    const val DEFAULT_SATS = 33L
    /** V4V Music's minimum (Reed, 2026-12-29). */
    const val MIN_SATS = 10L
    const val MAX_SATS = 10_000L
    /** About a hundred songs at the default (Reed, 2026-12-29: "I might listen to 100 songs in a day"; 3,333 his pick). */
    const val DEFAULT_DAILY_LIMIT = 3_333L
    const val MAX_DAILY_LIMIT = 1_000_000L

    /** An amount per song the settings accept, or null. */
    fun validSats(n: Long?): Long? = n?.takeIf { it in MIN_SATS..MAX_SATS }

    /** A daily limit the settings accept for [sats] a song: at least one song's worth. */
    fun validLimit(n: Long?, sats: Long): Long? = n?.takeIf { it in sats..MAX_DAILY_LIMIT }

    /**
     * What the amount box says about [n] when it can't be saved; null while it is fine or empty. The limits are shown
     * only to someone who goes past them (Reed, 2026-12-29: "I would not even bother surfacing the limits unless
     * someone tries to exceed them").
     */
    fun satsProblem(n: Long?): String? = when {
        n == null -> null
        n < MIN_SATS -> "The minimum is $MIN_SATS sats."
        n > MAX_SATS -> "The maximum is ${BoostRules.fmt(MAX_SATS)} sats."
        else -> null
    }

    /** The same for the daily limit, which is at least one song's worth ([sats]). */
    fun limitProblem(n: Long?, sats: Long): String? = when {
        n == null -> null
        n < sats -> "The minimum is ${BoostRules.fmt(sats)} sats, one song's worth."
        n > MAX_DAILY_LIMIT -> "The maximum is ${BoostRules.fmt(MAX_DAILY_LIMIT)} sats."
        else -> null
    }

    /**
     * The line every split carries, in its boostagram's `message` and as a Lightning address's comment, in the words
     * of V4V Music's own auto boosts, which Helipad shows under the clock. [senderName] is the listener's Nostr name
     * when logged in and known; otherwise the line names nobody.
     */
    fun message(senderName: String?, title: String, artist: String): String {
        val sb = StringBuilder("Auto boost")
        val from = senderName?.let(BoostRules::jsTrim).orEmpty()
        if (from.isNotEmpty()) sb.append(" from ").append(from)
        val song = BoostRules.jsTrim(title)
        if (song.isNotEmpty()) sb.append(" for \"").append(song).append('"')
        val by = BoostRules.jsTrim(artist)
        if (song.isNotEmpty() && by.isNotEmpty()) sb.append(" by ").append(by)
        sb.append(" sent from ").append(Boostagram.APP_NAME)
        return sb.toString()
    }
}

/** A song that played to its end, as the player saw it. */
data class FinishedSong(
    /** Album guid, newline, item guid. */
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val feedUrl: String?,
    /** Where it ended, in seconds: the boostagram's `ts`. */
    val endedAtSec: Double?,
    /** The playlist it played from, a real playlist only (never a station or a song list), and its title. */
    val playlistGuid: String? = null,
    val playlistTitle: String? = null,
    /** Unix seconds: when it started to be heard and when it ended, for its record; 0 when not known. */
    val heardFromSec: Long = 0,
    val heardToSec: Long = 0,
)

/**
 * Today's auto boost sats against the daily limit, kept on the phone. ⚠️ AN AMOUNT IS RESERVED BEFORE ANYTHING IS
 * PAID, so an app killed mid-payment has already counted it. A split that sent nothing (FAILED or SKIPPED) gives its
 * sats back; PAID and UNCERTAIN keep theirs, since an unconfirmed split may well have gone. A new day starts at zero.
 */
class AutoBoostLedger(private val store: Store, private val today: () -> String) {
    interface Store {
        fun read(): Day?
        fun write(day: Day)
    }

    data class Day(val day: String, val sats: Long)

    @Synchronized fun spentToday(): Long = store.read()?.takeIf { it.day == today() }?.sats ?: 0

    /** Reserves [sats] toward today: the day it counts on, or null when it would pass [limit]. */
    @Synchronized fun reserve(sats: Long, limit: Long): String? {
        val day = today()
        val spent = spentToday()
        if (sats <= 0 || spent + sats > limit) return null
        store.write(Day(day, spent + sats))
        return day
    }

    /** Sats a split never sent, back to the day they were reserved on (a payment that ran past midnight keeps them). */
    @Synchronized fun giveBack(day: String, sats: Long) {
        if (sats <= 0) return
        val cur = store.read() ?: return
        if (cur.day != day || day != today()) return
        store.write(Day(day, (cur.sats - sats).coerceAtLeast(0)))
    }
}

/**
 * Pays ONE song that finished. Its own runner, apart from the boost window: it never touches `BoostSession` (whose
 * minimum is the site's 21), `Boosts.active` (which reopens an unclosed boost) or the boost journal (which holds the
 * one manual boost that must never be overwritten). Nothing it does is retried, and nothing is ever re-paid.
 *
 * The checks, in order, each one ending it quietly: the switch; Only My Favorites, where it is on; a connected wallet; a song with a boost target that
 * the site does not exclude; the day's limit; no boost already paying (the listener's own, or another auto boost);
 * then ONE fresh `/api/value` read (OB-web, 2026-12-29: one per song finished is fine; never cached for money). A
 * read that fails pays nothing. A song with more splits than sats is skipped, never raised (the one-sat rule).
 */
class AutoBoostRunner(
    private val settings: () -> AutoBoostSettings,
    /** The connected wallet, or null. */
    private val wallet: () -> BoostWallet?,
    /** The listener's own boost is sending. */
    private val manualBoostPaying: () -> Boolean,
    private val excluded: suspend (albumGuid: String, itemGuid: String) -> Boolean,
    /** `/api/value`, fresh. Null when the song has nothing to pay; throws when it could not be read. */
    private val fetchSplits: suspend (albumGuid: String, itemGuid: String, feedUrl: String?) -> ValueApi.Splits?,
    private val engineFor: (BoostWallet) -> BoostEngine,
    private val ledger: AutoBoostLedger,
    private val sender: () -> Sender,
    /** Whether the song (album guid, newline, item guid) is a favorite now: its own heart or its album's. */
    private val isFavorite: (songId: String) -> Boolean = { false },
    private val newUuid: () -> String = BoostEngine::newBoostUuid,
    private val log: (String) -> Unit = {},
) {
    /** Who the record names: the listener's Nostr name and key when logged in, else nobody. */
    data class Sender(val name: String?, val pubkey: String)

    enum class Skip { OFF, NOT_A_FAVORITE, NO_WALLET, NOT_A_SONG, EXCLUDED, LIMIT, BUSY, FETCH_FAILED, NO_SPLITS, TOO_MANY_SPLITS }

    data class Outcome(
        val skip: Skip? = null,
        /** Sats the splits confirmed. */
        val landedSats: Long = 0,
        /** Sats not confirmed either way: counted toward the day, never sent again. */
        val uncertainSats: Long = 0,
        val legs: List<Leg> = emptyList(),
        /** Who the payment named: its `sender_name` and key, as it carried them (for its record). */
        val senderName: String? = null,
        val senderPubkey: String = "",
    )

    private val running = AtomicBoolean(false)

    suspend fun songFinished(song: FinishedSong): Outcome {
        val s = settings()
        if (!s.enabled) return skipped(Skip.OFF)
        // Decided as the song ends, by the hearts as they are now (Reed, 2026-12-30).
        if (s.favoritesOnly && !isFavorite(song.id)) return skipped(Skip.NOT_A_FAVORITE)
        val w = wallet() ?: return skipped(Skip.NO_WALLET)
        val parts = song.id.split('\n')
        if (parts.size != 2 || parts.any { it.isBlank() }) return skipped(Skip.NOT_A_SONG)
        val (albumGuid, itemGuid) = parts
        if (excluded(albumGuid, itemGuid)) return skipped(Skip.EXCLUDED)
        val sats = s.sats
        if (AutoBoostRules.validSats(sats) == null) return skipped(Skip.OFF)
        if (ledger.spentToday() + sats > s.dailyLimit) return skipped(Skip.LIMIT)
        if (manualBoostPaying()) return skipped(Skip.BUSY)
        if (!running.compareAndSet(false, true)) return skipped(Skip.BUSY)
        try {
            val splits = try {
                fetchSplits(albumGuid, itemGuid, song.feedUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return skipped(Skip.FETCH_FAILED)
            } ?: return skipped(Skip.NO_SPLITS)
            val count = splits.recipients.count { it.splitWeight > 0 }
            if (count == 0 || splits.totalWeight <= 0) return skipped(Skip.NO_SPLITS)
            // Every split gets at least one sat; an amount that can't give each one is not raised to fit.
            if (count > sats) return skipped(Skip.TOO_MANY_SPLITS)
            val day = ledger.reserve(sats, s.dailyLimit) ?: return skipped(Skip.LIMIT)
            val who = sender()
            val ctx = BoostEngine.Context(
                message = AutoBoostRules.message(who.name, song.title, song.artist),
                senderName = who.name?.let(BoostRules::jsTrim)?.takeIf { it.isNotEmpty() } ?: Boostagram.DEFAULT_SENDER_NAME,
                senderPubkey = who.pubkey,
                meta = BoostMeta(showTitle = song.album, episodeTitle = song.title, podcastGuid = albumGuid, itemGuid = itemGuid,
                    feedUrl = song.feedUrl.orEmpty(), artist = song.artist),
                boost = BoostIdentity(newUuid(), sats, splits.totalWeight),
                action = Boostagram.ACTION_AUTO,
                ts = song.endedAtSec,
            )
            // ⚠️ From here the reservation stands unless a split provably sent nothing. An exception out of the pass
            // (or the app closing) leaves it counted: what went out is not known, and nothing pays it again.
            val legs = engineFor(w).pay(splits.recipients, splits.totalWeight, sats, ctx) { }
            val back = legs.filter { it.status == LegStatus.FAILED || it.status == LegStatus.SKIPPED }.sumOf { it.sats }
            ledger.giveBack(day, back)
            val landed = legs.filter { it.status == LegStatus.PAID }.sumOf { it.sats }
            val uncertain = legs.filter { it.status == LegStatus.UNCERTAIN }.sumOf { it.sats }
            log("auto boost: ${legs.count { it.status == LegStatus.PAID }}/${legs.size} splits paid, $landed of $sats sats")
            return Outcome(landedSats = landed, uncertainSats = uncertain, legs = legs, senderName = ctx.senderName, senderPubkey = who.pubkey)
        } finally {
            running.set(false)
        }
    }

    private fun skipped(why: Skip): Outcome {
        log("auto boost skipped: $why")
        return Outcome(skip = why)
    }
}
