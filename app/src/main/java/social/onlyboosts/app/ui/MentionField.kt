package social.onlyboosts.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import social.onlyboosts.app.boost.BoostRules
import social.onlyboosts.app.boost.Mentions
import social.onlyboosts.app.nostr.PrimalSearch

/** A boost message's picked mentions, kept across a rotation with the text they belong to. */
val MentionMapSaver = listSaver<Mentions.MentionMap, String>(
    save = { m -> m.entries().flatMap { listOf(it.first, it.second) } },
    restore = { l -> Mentions.MentionMap(l.chunked(2).filter { it.size == 2 }.map { it[0] to it[1] }) },
)

private const val DEBOUNCE_MS = 250L

/**
 * The boost message, with @mentions as the site's boost window has them (docs/mentions.md, MentionAutocomplete.jsx):
 * type @ and part of a name, pick a person from the list under the field (most followed first, from Primal's cache),
 * and the field shows `@label` while [map] keeps the pubkey behind it for [Mentions.MentionMap.expand].
 *
 * ⚠️ THE CAP IS THE EXPANDED TEXT, IN BYTES: a mention costs 69 of the 300. So the counter reads the expansion, an
 * edit whose expansion would not fit is refused (a deletion always goes through), and a pick that would not fit is
 * declined with a line under the field rather than inserted and cut, since a mention cut mid-npub names nobody.
 * A just-typed `:)` becomes 🙂, the site's small surprise in every composer.
 */
@Composable
fun MentionMessageField(
    value: TextFieldValue, onValueChange: (TextFieldValue) -> Unit, map: Mentions.MentionMap, placeholder: String,
) {
    var notice by remember { mutableStateOf("") }
    var items by remember { mutableStateOf(emptyList<Mentions.Profile>()) }
    val caret = if (value.selection.collapsed) value.selection.start else -1
    val range = if (caret >= 0) Mentions.mentionQueryAt(value.text, caret, map::has) else null
    val query = range?.query.orEmpty()

    // The lead-in the caret sits in, looked up a quarter second after the last keystroke. A new keystroke cancels
    // the wait, so a late answer to a lead-in the typist has left never shows.
    LaunchedEffect(query, range?.start) {
        if (range == null || query.isEmpty()) { items = emptyList(); return@LaunchedEffect }
        delay(DEBOUNCE_MS)
        items = PrimalSearch.searchUsers(query)
    }

    fun pick(p: Mentions.Profile) {
        val r = range ?: return
        val label = map.label(p)
        val ins = Mentions.insertMention(value.text, r, label)
        if (Mentions.sentBytes(map, ins.text) > BoostRules.MAX_MESSAGE_BYTES) {
            notice = "No room for @$label: a mention takes ${Mentions.MENTION_BYTES} of the ${BoostRules.MAX_MESSAGE_BYTES}."
            return
        }
        notice = ""
        items = emptyList()
        onValueChange(TextFieldValue(ins.text, TextRange(ins.caret)))
    }

    OutlinedTextField(
        value = value,
        onValueChange = { next ->
            if (next.text == value.text) { onValueChange(next); return@OutlinedTextField }
            val at = if (next.selection.collapsed) next.selection.start else -1
            val typed = Mentions.emoticonAt(next.text, at)?.let { TextFieldValue(it.text, TextRange(it.caret)) } ?: next
            if (typed.text.length < value.text.length || Mentions.sentBytes(map, typed.text) <= BoostRules.MAX_MESSAGE_BYTES) {
                notice = ""
                onValueChange(typed)
            }
        },
        minLines = 3, modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(placeholder) },
    )
    val showing = range != null && query.isNotEmpty() && items.isNotEmpty()
    if (showing) MentionMenu(items, ::pick)
    val bytes = Mentions.sentBytes(map, value.text)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            notice, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            "$bytes/${BoostRules.MAX_MESSAGE_BYTES}", style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End,
            color = if (bytes > BoostRules.MAX_MESSAGE_BYTES) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The people a lead-in might mean, under the field: picture, name, and handle or NIP-05 with the follower count. */
@Composable
private fun MentionMenu(items: List<Mentions.Profile>, onPick: (Mentions.Profile) -> Unit) {
    // The keyboard covers the bottom of the screen, where this list opens, so the form scrolls it into view.
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(items) { requester.bringIntoView() }
    Column(
        Modifier.fillMaxWidth().padding(top = 4.dp).bringIntoViewRequester(requester)
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (p in items) {
            val primary = p.displayName.ifEmpty { p.name }.ifEmpty { p.npub.take(12) }
            val bits = buildList {
                if (p.name.isNotEmpty() && p.name != primary) add("@${p.name}") else if (p.nip05.isNotEmpty()) add(p.nip05)
                Mentions.formatFollowers(p.followers).takeIf { it.isNotEmpty() }?.let { add(if (it == "1") "1 follower" else "$it followers") }
            }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onPick(p) }.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(32.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
                    p.picture?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Spacer(Modifier.size(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(primary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (bits.isNotEmpty()) {
                        Text(
                            bits.joinToString(" · "), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(2.dp))
}
