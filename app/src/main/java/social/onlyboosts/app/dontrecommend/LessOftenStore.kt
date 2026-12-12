package social.onlyboosts.app.dontrecommend

import android.content.Context
import social.onlyboosts.app.favorites.Merge
import java.io.File

/**
 * Play Less Often lives on this phone only (Reed, 2026-12-12): no Nostr event, no signer. Stored as the same tag
 * array the list would hold, in app-private storage excluded from backup, and edited with the same set merge.
 */
object LessOftenStore {
    private const val FILE = "play-less-often.json"

    fun load(context: Context): PrivateList.Parsed = try {
        PrivateList.parse(Merge.decodePlaintext(File(context.filesDir, FILE).readText()) ?: emptyList())
    } catch (e: Exception) {
        PrivateList.parse(emptyList())
    }

    fun change(context: Context, change: PrivateList.Change): PrivateList.Parsed {
        val nowS = System.currentTimeMillis() / 1000
        val tags = PrivateList.merge(load(context), emptySet(), listOf(change), nowS)
        val file = File(context.filesDir, FILE)
        val tmp = File(file.path + ".tmp")
        tmp.writeText(Merge.encodePlaintext(tags))
        tmp.renameTo(file)
        return PrivateList.parse(tags)
    }
}
