package social.onlyboosts.app.dontrecommend

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import social.onlyboosts.app.data.Song
import social.onlyboosts.app.favorites.Merge
import java.io.File

/**
 * The last trusted read of the Don't Recommend list, as entry keys, for the radio service (which cannot ask the
 * signer). App-private storage, excluded from backup, never logged. Play Less Often was taken out of the app (Reed,
 * 2026-12-24); a file saved before then still holds its "less" part, which is never read.
 */
data class ListsCache(val dontRecommend: Set<String>) {
    private fun keysOf(song: Song) = listOf(Merge.itemClaim("podcast:item:guid:${song.itemGuid}", song.albumGuid), Merge.feedIdOf(song.albumGuid))

    fun excludes(song: Song) = keysOf(song).any { it in dontRecommend }

    /** The song itself is on the list (not its album). */
    fun excludesSong(song: Song) = keysOf(song).first() in dontRecommend

    companion object {
        private const val FILE = "private-lists.json"
        val EMPTY = ListsCache(emptySet())

        fun load(context: Context): ListsCache = try {
            parse(File(context.filesDir, FILE).readText())
        } catch (e: Exception) {
            EMPTY
        }

        /** The saved file's text; anything but "dont" is left alone (an older file's "less" among it). */
        internal fun parse(text: String): ListsCache = try {
            val o = Json.parseToJsonElement(text).jsonObject
            ListsCache((o["dont"] as JsonArray).map { (it as JsonPrimitive).content }.toSet())
        } catch (e: Exception) {
            EMPTY
        }

        fun save(context: Context, dont: PrivateList.Parsed?) {
            val old = load(context)
            val o = JsonObject(mapOf("dont" to JsonArray((dont?.keys ?: old.dontRecommend).map(::JsonPrimitive))))
            val file = File(context.filesDir, FILE)
            val tmp = File(file.path + ".tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(file)
        }

        fun clear(context: Context) { File(context.filesDir, FILE).delete() }
    }
}
