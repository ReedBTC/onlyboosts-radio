package social.onlyboosts.app.dontrecommend

import social.onlyboosts.app.favorites.Merge

/**
 * The plaintext of a Don't Recommend or Play Less Often list (docs/dont-recommend.md): a tag array of NIP-73
 * `i` entries, the favorites entry shapes, merged as a plain set (OB-web's review, change 1), never with the
 * favorites merge. Entry identity is the favorites entry key. A Play Less Often entry may carry an expiry as its
 * own tag, `["until", "<unix seconds>", <the entry's identifiers>]`.
 */
object PrivateList {
    typealias Tag = List<String>

    data class Parsed(
        /** Entry key to its tag, in read order. */
        val entries: LinkedHashMap<String, Tag>,
        /** Entry key to its expiry, unix seconds. */
        val until: Map<String, Long>,
        /** Tags this writer cannot read: carried whole. */
        val foreign: List<Tag>,
    ) {
        val keys: Set<String> get() = entries.keys
    }

    fun keyOf(tag: Tag): String? = Merge.parseTags(listOf(tag)).entries.singleOrNull()?.key

    fun parse(tags: List<Tag>): Parsed {
        val entries = LinkedHashMap<String, Tag>()
        val until = HashMap<String, Long>()
        val foreign = mutableListOf<Tag>()
        for (t in tags) {
            when (t.getOrNull(0)) {
                "i" -> {
                    val key = keyOf(t)
                    if (key == null) foreign += t else if (key !in entries) entries[key] = t
                }
                "until" -> {
                    val at = t.getOrNull(1)?.toLongOrNull()
                    val key = keyOf(listOf("i") + t.drop(2))
                    if (at == null || key == null) foreign += t else until[key] = at
                }
                else -> foreign += t
            }
        }
        return Parsed(entries, until, foreign)
    }

    /** An entry's tag: a song names its album and itself, an album or show itself, an artist itself. */
    fun songTag(albumGuid: String, itemGuid: String): Tag = listOf("i", Merge.feedIdOf(albumGuid), "podcast:item:guid:$itemGuid")
    fun albumTag(albumGuid: String): Tag = listOf("i", Merge.feedIdOf(albumGuid))

    data class Change(val add: Boolean, val tag: Tag, /** Play Less Often: expiry in unix seconds, null = forever. */ val until: Long? = null)

    /**
     * `(read ∪ adds) − (baseline − held)`, where this device holds what it read (it adopts the list it shows) plus its
     * adds less its removes. Expired entries are dropped by any writer. Canonical order: artists, feeds, items,
     * each by key; then expiries by key; then foreign tags as read.
     */
    fun merge(read: Parsed, baseline: Set<String>, changes: List<Change>, nowS: Long): List<Tag> {
        val adds = LinkedHashMap<String, Change>()
        val removes = HashSet<String>()
        for (c in changes) {
            val key = keyOf(c.tag) ?: continue
            if (c.add) { adds[key] = c; removes -= key } else { removes += key; adds -= key }
        }
        val held = (read.keys + adds.keys) - removes
        val claimed = baseline + read.keys
        val gone = claimed - held
        val entries = LinkedHashMap<String, Tag>()
        for ((k, t) in read.entries) if (k !in gone) entries[k] = t
        for ((k, c) in adds) if (k !in gone) entries[k] = c.tag
        val until = HashMap<String, Long>()
        for ((k, at) in read.until) if (k in entries) until[k] = at
        for ((k, c) in adds) if (c.until != null) until[k] = c.until else until -= k
        for ((k, at) in until.toMap()) if (at <= nowS) { entries -= k; until -= k }
        return canonical(entries, until, read.foreign)
    }

    private fun band(t: Tag): Int = when {
        Merge.kindOf(t.getOrNull(1)) == "podcast:publisher:guid" -> 0
        t.size >= 3 -> 2
        else -> 1
    }

    private fun canonical(entries: Map<String, Tag>, until: Map<String, Long>, foreign: List<Tag>): List<Tag> {
        val sorted = entries.entries.sortedWith(compareBy({ band(it.value) }, { it.key }))
        val untilTags = until.entries.sortedBy { it.key }.mapNotNull { (k, at) ->
            entries[k]?.let { t -> listOf("until", at.toString()) + t.drop(1) }
        }
        return sorted.map { it.value } + untilTags + foreign
    }
}
