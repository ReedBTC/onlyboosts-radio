package social.onlyboosts.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What a tester can send when the app stops by itself (a tester, 2026-12-20: "it crashed for some reason", with nothing
 * to go on). Two things, both already on the phone: the trace of the last error nothing caught, written here as the
 * app goes down, and Android's own record of why the app's process last ended (a crash, "isn't responding", the
 * system short of memory, the listener closing it). The app sends neither anywhere: Settings hands the text to
 * Android's share sheet, where the listener reads it and picks who gets it.
 *
 * No key, wallet link, invoice, Nostr id or address is ever written: an error's own words are [scrub]bed first, and
 * a trace is otherwise only the names of the code that was running.
 */
object ProblemReport {
    private const val FILE = "last-error.txt"
    private const val MAX_MESSAGE = 300
    private const val MAX_FRAMES = 30
    private const val MAX_CAUSES = 5
    // Enough that ordinary stops since (an update, the listener closing it) do not push the one that matters out.
    private const val MAX_EXITS = 10

    @Volatile private var installed = false

    /** From the app's first moment: the last uncaught error is written down before Android closes the app as usual. */
    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                file(app).writeText(trace(thread.name, error, System.currentTimeMillis()))
            } catch (e: Throwable) {
                // Nothing here may stand between the error and Android's own handling of it.
            }
            previous?.uncaughtException(thread, error)
        }
    }

    // Left out of backups with everything else the app keeps; here because it is no setting of the listener's.
    private fun file(context: Context) = File(context.noBackupFilesDir, FILE)

    /** The report as text: the app and the phone, Android's record of the last stops, and the last error recorded. */
    fun text(context: Context, now: Long = System.currentTimeMillis()): String = buildString {
        appendLine("OB Radio ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("Report made ${stamp(now)}")
        appendLine()
        appendLine("How The App Last Stopped (Android's record)")
        val exits = exits(context)
        if (exits.isEmpty()) appendLine("Nothing recorded.") else exits.forEach { appendLine("- $it") }
        appendLine()
        appendLine("Last Error The App Recorded")
        val saved = try { file(context).takeIf { it.exists() }?.readText() } catch (e: Exception) { null }
        append(saved?.trim()?.takeIf { it.isNotEmpty() } ?: "None recorded.")
        appendLine()
    }

    private fun exits(context: Context): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return listOf("This version of Android keeps no record.")
        return try {
            val am = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
            am.getHistoricalProcessExitReasons(context.packageName, 0, MAX_EXITS).map { exitLine(it.timestamp, it.reason, it.description, it.pss) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    internal fun exitLine(at: Long, reason: Int, description: String?, pssKb: Long): String {
        val words = description?.let(::scrub)?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        val memory = if (pssKb > 0) ", using ${pssKb / 1024} MB" else ""
        return "${stamp(at)}: ${reasonName(reason)}$words$memory"
    }

    internal fun reasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "crash"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "crash in native code"
        ApplicationExitInfo.REASON_ANR -> "not responding"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "closed by Android, short of memory"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "closed by Android, using too much"
        ApplicationExitInfo.REASON_SIGNALED -> "closed by a signal"
        ApplicationExitInfo.REASON_EXIT_SELF -> "the app closed itself"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "failed to start"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "closed by the listener"
        ApplicationExitInfo.REASON_USER_STOPPED -> "stopped by the listener"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "a permission changed"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "something it depended on stopped"
        ApplicationExitInfo.REASON_OTHER -> "closed by Android"
        // Newer Android's reasons, by number so that older phones need not know their names.
        14 -> "frozen by Android"
        15 -> "the app's state changed"
        16 -> "the app was updated"
        else -> "reason $reason"
    }

    /** An uncaught error as text: when, on which thread, each error in the chain with its words and where it was. */
    internal fun trace(thread: String, error: Throwable, at: Long): String = buildString {
        appendLine("${stamp(at)}, thread ${scrub(thread)}")
        var e: Throwable? = error
        var depth = 0
        while (e != null && depth < MAX_CAUSES) {
            if (depth > 0) append("Caused by: ")
            append(e.javaClass.name)
            e.message?.let { append(": ").append(scrub(it)) }
            appendLine()
            e.stackTrace.take(MAX_FRAMES).forEach { appendLine("    at ${it.className}.${it.methodName}(${it.fileName ?: "?"}:${it.lineNumber})") }
            if (e.stackTrace.size > MAX_FRAMES) appendLine("    ... ${e.stackTrace.size - MAX_FRAMES} more")
            e = e.cause?.takeIf { it !== e }
            depth++
        }
    }

    /**
     * An error's own words with anything that could be a secret or name a person taken out: a wallet link, a secret
     * in an address, a Nostr key or id, an invoice, a Lightning or email address, any long run of hex (a key, an
     * event id, a payment hash). Cut short after that. A song's or a feed's guid has dashes and stays.
     */
    internal fun scrub(text: String): String {
        var s = text
        for ((pattern, with) in SCRUB) s = pattern.replace(s, with)
        return if (s.length > MAX_MESSAGE) s.take(MAX_MESSAGE) + "…" else s
    }

    private val SCRUB = listOf(
        Regex("""nostr\+walletconnect:\S+""", RegexOption.IGNORE_CASE) to "[wallet link]",
        Regex("""\b(secret|token|key|password|preimage|sig)=[^&\s"']+""", RegexOption.IGNORE_CASE) to "$1=[removed]",
        Regex("""\b(nsec|ncryptsec|npub|nprofile|nevent|naddr|note)1[0-9a-z]{20,}""", RegexOption.IGNORE_CASE) to "[nostr id]",
        Regex("""\bln(bc|tb|bcrt|url)[0-9a-z]{20,}""", RegexOption.IGNORE_CASE) to "[invoice]",
        Regex("""[\w.+-]+@[\w-]+(\.[\w-]+)+""") to "[address]",
        Regex("""\b[0-9a-fA-F]{32,}\b""") to "[hex]",
    )

    private fun stamp(at: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(at))
}
