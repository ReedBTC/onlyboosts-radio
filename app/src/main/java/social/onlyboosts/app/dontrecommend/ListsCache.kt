package social.onlyboosts.app.dontrecommend

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import social.onlyboosts.app.data.Song
import social.onlyboosts.app.favorites.Merge
import java.io.File

/**
 * The last trusted read of the two lists, as entry keys, for the radio service (which cannot ask the signer).
 * App-private storage, excluded from backup, never logged.
 */
data class ListsCache(val dontRecommend: Set<String>, val lessOften: Map<String, Long?>) {
    private fun keysOf(song: Song) = listOf(Merge.itemClaim("podcast:item:guid:${song.itemGuid}", song.albumGuid), Merge.feedIdOf(song.albumGuid))

    fun excludes(song: Song) = keysOf(song).any { it in dontRecommend }

    /** The song itself is on the list (not its album). */
    fun excludesSong(song: Song) = keysOf(song).first() in dontRecommend

    fun lessOften(song: Song, nowS: Long) = keysOf(song).any { k -> lessOften.containsKey(k) && (lessOften[k]?.let { it > nowS } ?: true) }

    companion object {
        private const val FILE = "private-lists.json"
        val EMPTY = ListsCache(emptySet(), emptyMap())

        fun load(context: Context): ListsCache = try {
            val o = Json.parseToJsonElement(File(context.filesDir, FILE).readText()).jsonObject
            ListsCache(
                (o["dont"] as JsonArray).map { (it as JsonPrimitive).content }.toSet(),
                (o["less"] as JsonObject).mapValues { (it.value as? JsonPrimitive)?.longOrNull },
            )
        } catch (e: Exception) {
            EMPTY
        }

        fun save(context: Context, dont: PrivateList.Parsed?, less: PrivateList.Parsed?) {
            val old = load(context)
            val o = JsonObject(mapOf(
                "dont" to JsonArray((dont?.keys ?: old.dontRecommend).map(::JsonPrimitive)),
                "less" to JsonObject(
                    if (less != null) less.keys.associateWith { k -> less.until[k]?.let(::JsonPrimitive) ?: JsonNull }
                    else old.lessOften.mapValues { it.value?.let(::JsonPrimitive) ?: JsonNull },
                ),
            ))
            val file = File(context.filesDir, FILE)
            val tmp = File(file.path + ".tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(file)
        }

        fun clear(context: Context) { File(context.filesDir, FILE).delete() }
    }
}
