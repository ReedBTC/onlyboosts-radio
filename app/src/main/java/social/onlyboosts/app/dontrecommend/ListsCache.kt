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
 *
 * Since 2026-12-30 it also keeps the entries themselves and whose list it is ([pubkey]), so the app shows the list
 * from the phone the moment it opens, before Nostr answers (Reed: "I don't want it disappearing randomly"). That copy
 * is for showing only: every change still reads the list from Nostr first.
 */
data class ListsCache(val dontRecommend: Set<String>, val pubkey: String? = null, val tags: List<PrivateList.Tag>? = null) {
    private fun keysOf(song: Song) = listOf(Merge.itemClaim("podcast:item:guid:${song.itemGuid}", song.albumGuid), Merge.feedIdOf(song.albumGuid))

    fun excludes(song: Song) = keysOf(song).any { it in dontRecommend }

    /** The song itself is on the list (not its album). */
    fun excludesSong(song: Song) = keysOf(song).first() in dontRecommend

    /** The list as last read, for the member [pubkey] only; null when this phone holds no copy of theirs. */
    fun listFor(pubkey: String): PrivateList.Parsed? =
        tags?.takeIf { this.pubkey != null && this.pubkey == pubkey }?.let { PrivateList.parse(it) }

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
            val tags = try {
                (o["tags"] as? JsonArray)?.map { t -> (t as JsonArray).map { (it as JsonPrimitive).content } }
            } catch (e: Exception) { null }
            ListsCache(
                (o["dont"] as JsonArray).map { (it as JsonPrimitive).content }.toSet(),
                (o["pk"] as? JsonPrimitive)?.content, tags,
            )
        } catch (e: Exception) {
            EMPTY
        }

        /** A trusted read of [pubkey]'s list; [dont] null keeps what is saved. */
        fun save(context: Context, dont: PrivateList.Parsed?, pubkey: String) {
            val text = encode(load(context), dont, pubkey)
            val file = File(context.filesDir, FILE)
            val tmp = File(file.path + ".tmp")
            tmp.writeText(text)
            tmp.renameTo(file)
        }

        /** The file's text after a trusted read of [pubkey]'s list, [dont]; null keeps [old]. */
        internal fun encode(old: ListsCache, dont: PrivateList.Parsed?, pubkey: String): String {
            val o = if (dont == null) JsonObject(buildMap {
                put("dont", JsonArray(old.dontRecommend.map(::JsonPrimitive)))
                old.pubkey?.let { put("pk", JsonPrimitive(it)) }
                old.tags?.let { put("tags", tagsJson(it)) }
            }) else JsonObject(mapOf(
                "dont" to JsonArray(dont.keys.map(::JsonPrimitive)),
                "pk" to JsonPrimitive(pubkey),
                "tags" to tagsJson(dont.entries.values.toList()),
            ))
            return o.toString()
        }

        private fun tagsJson(tags: List<PrivateList.Tag>) = JsonArray(tags.map { t -> JsonArray(t.map(::JsonPrimitive)) })

        fun clear(context: Context) { File(context.filesDir, FILE).delete() }
    }
}
