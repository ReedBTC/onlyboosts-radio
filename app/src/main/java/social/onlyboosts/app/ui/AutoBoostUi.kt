package social.onlyboosts.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.ui.draw.clip
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import social.onlyboosts.app.R
import social.onlyboosts.app.account.AccountStore
import social.onlyboosts.app.boost.AutoBoostRules
import social.onlyboosts.app.boost.AutoBoostSettings
import social.onlyboosts.app.boost.AutoBoostStore
import social.onlyboosts.app.boost.BoostRules
import social.onlyboosts.app.wallet.WalletConnection

/**
 * Auto boost on screen (Reed, 2026-12-29): the switch in the player's ⋮ menu and in the Account tab, the setup sheet
 * the first time it is turned on, and while it is on, a green ring and Helipad's clock on the player's Boost button
 * with a line saying what happens at the end of the song. Green because the app's blue already means a favorite.
 *
 * ⚠️ THE CLOCK ONLY EVER SHOWS ON THE BOOST BUTTON OR BESIDE THE WORDS "AUTO BOOST": the player's Recently Played
 * button is a clock too.
 */
val AutoBoostGreen = Color(0xFF4CAF50)

@Composable
fun autoBoostIcon(): ImageVector = ImageVector.vectorResource(R.drawable.ic_auto_boost)

@Composable
fun autoBoostSwitchColors(): SwitchColors = SwitchDefaults.colors(
    checkedThumbColor = Color.White, checkedTrackColor = AutoBoostGreen, checkedBorderColor = AutoBoostGreen,
)

/** What the player shows about auto boost: off, or on with an amount, or on with the day's limit used up. */
data class AutoBoostView(val on: Boolean, val sats: Long, val limitReached: Boolean)

/**
 * On, with a wallet to pay from; null when the player shows nothing about it. [favorite]: the song is a favorite (its
 * heart or its album's); with Only My Favorites on, any other song shows nothing, as it will send nothing.
 */
@Composable
fun autoBoostView(favorite: Boolean): AutoBoostView? {
    val s by AutoBoostStore.settings.collectAsStateWithLifecycle()
    val today by AutoBoostStore.today.collectAsStateWithLifecycle()
    val wallet by WalletConnection.status.collectAsStateWithLifecycle()
    if (!s.enabled || !(wallet.connected || AutoBoostStore.debugFakes != null)) return null
    if (s.favoritesOnly && !favorite) return null
    return AutoBoostView(true, s.sats, AutoBoostStore.todaySats(today) + s.sats > s.dailyLimit)
}

/** What Only My Favorites does, under its switch. */
const val ONLY_FAVORITES_HELP = "Only songs you've hearted, or songs on albums you've hearted, are auto boosted."

/** The short line under the switch: what it does now. */
fun autoBoostSummary(s: AutoBoostSettings, walletReady: Boolean): String = when {
    !s.enabled -> "Off"
    !walletReady -> "On, but no wallet is connected"
    s.favoritesOnly -> "${BoostRules.fmt(s.sats)} sats per favorite song"
    else -> "${BoostRules.fmt(s.sats)} sats per song"
}

/**
 * What a long press on the player's Boost says it did (Reed, 2026-12-30). [favorite] is whether the song playing
 * counts as a favorite, for Only My Favorites.
 */
fun autoBoostToggledText(s: AutoBoostSettings, walletReady: Boolean, favorite: Boolean): String = when {
    !s.enabled -> "Auto boost off"
    !walletReady -> "Auto boost on, but no wallet is connected"
    s.favoritesOnly && !favorite -> "Auto boost on, for favorite songs only. This song isn't one."
    else -> "Auto boost on: ${autoBoostSummary(s, walletReady)}"
}

/**
 * A long press on the player's Boost turns auto boost on or off, as the ⋮ menu's switch does (Reed, 2026-12-30):
 * the first time, it opens the setup sheet instead, so nothing is sent before the listener has seen the amounts.
 * Otherwise a short message says what it did.
 */
@Composable
fun rememberAutoBoostLongPress(favorite: Boolean): () -> Unit {
    val context = LocalContext.current
    val fav by androidx.compose.runtime.rememberUpdatedState(favorite)
    return androidx.compose.runtime.remember(context) {
        {
            val was = AutoBoostStore.settings.value
            AutoBoostStore.setEnabled(context, !was.enabled)
            if (was.enabled || was.introduced) {
                val ready = WalletConnection.status.value.connected || AutoBoostStore.debugFakes != null
                android.widget.Toast.makeText(context, autoBoostToggledText(AutoBoostStore.settings.value, ready, fav), android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
}

/** The player's ⋮ menu row: the clock, "Auto Boost", what it does, and a switch. */
@Composable
fun AutoBoostMenuItem(onDone: () -> Unit) {
    val context = LocalContext.current
    val s by AutoBoostStore.settings.collectAsStateWithLifecycle()
    val wallet by WalletConnection.status.collectAsStateWithLifecycle()
    val ready = wallet.connected || AutoBoostStore.debugFakes != null
    val toggle = { on: Boolean -> AutoBoostStore.setEnabled(context, on); onDone() }
    DropdownMenuItem(
        text = {
            Column {
                Text("Auto Boost")
                Text(autoBoostSummary(s, ready), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        leadingIcon = { Icon(autoBoostIcon(), contentDescription = null, tint = if (s.enabled) AutoBoostGreen else MaterialTheme.colorScheme.onSurfaceVariant) },
        trailingIcon = { Switch(checked = s.enabled, onCheckedChange = { toggle(it) }, colors = autoBoostSwitchColors()) },
        onClick = { toggle(!s.enabled) },
    )
    // Under it, the way to the sats per song, the daily limit and Only My Favorites (Reed, 2026-12-30: "I want people
    // to be able to find that they have settings").
    DropdownMenuItem(
        text = { Text("Auto Boost Settings") },
        leadingIcon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
        onClick = { onDone(); AutoBoostStore.settingsOpen.value = true },
    )
}

/** The player's line, in the slot above the buttons: the clock, and what happens when this song ends. */
@Composable
fun AutoBoostPlayerLine(v: AutoBoostView) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(autoBoostIcon(), contentDescription = null, Modifier.size(14.dp), tint = AutoBoostGreen)
        Spacer(Modifier.width(6.dp))
        // One line at any text size: it shrinks to fit rather than lose its end.
        val style = MaterialTheme.typography.bodySmall
        Text(
            if (v.limitReached) "Auto boost: today's limit reached" else "Auto boost: ${BoostRules.fmt(v.sats)} sats at the end",
            style = style, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize, stepSize = 0.5.sp),
        )
    }
}

/** Recently Played's mark on a song whose auto boost landed. */
@Composable
fun AutoBoostedMark(sats: Long) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(autoBoostIcon(), contentDescription = null, Modifier.size(12.dp), tint = AutoBoostGreen)
        Spacer(Modifier.width(4.dp))
        Text("Auto boosted ${BoostRules.fmt(sats)} sats", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * The first time auto boost is turned on: what it does, the amount and the day's limit (editable), and the exact
 * line each artist reads. With no wallet connected it says so and offers to connect one instead.
 */
@Composable
fun AutoBoostSetupDialog(songTitle: String?, songArtist: String?, onConnectWallet: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val s by AutoBoostStore.settings.collectAsStateWithLifecycle()
    val wallet by WalletConnection.status.collectAsStateWithLifecycle()
    val account by AccountStore.account.collectAsStateWithLifecycle()
    val ready = wallet.connected || AutoBoostStore.debugFakes != null
    var satsText by rememberSaveable { mutableStateOf(s.sats.toString()) }
    var limitText by rememberSaveable { mutableStateOf(s.dailyLimit.toString()) }
    var favoritesOnly by rememberSaveable { mutableStateOf(s.favoritesOnly) }
    val sats = AutoBoostRules.validSats(satsText.trim().toLongOrNull())
    val limit = sats?.let { AutoBoostRules.validLimit(limitText.trim().toLongOrNull(), it) }
    val example = AutoBoostRules.message(
        if (account != null) Boosts.profileName else null,
        songTitle?.takeIf { it.isNotBlank() } ?: "Song Title", songArtist?.takeIf { it.isNotBlank() } ?: "Artist",
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(autoBoostIcon(), contentDescription = null, tint = AutoBoostGreen) },
        title = { Text("Auto Boost") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "When a song plays to its end, the app sends its artists a few sats from your wallet, split the way they set. " +
                        "Skipped songs send nothing. " +
                        // Record on Nostr can arrive on from another phone's backup before this sheet is ever seen.
                        if (s.records && social.onlyboosts.app.boost.QuietRecords.canRecord(account)) "Auto boosts aren't posted to Nostr, and they aren't counted on OnlyBoosts yet; Record on Nostr, in the settings, keeps a public record of each one."
                        else "Auto boosts aren't shared to Nostr, and they aren't counted on OnlyBoosts.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                val satsProblem = AutoBoostRules.satsProblem(satsText.trim().toLongOrNull())
                NumberField("Sats Per Song", satsText, { satsText = it },
                    satsProblem ?: "A song with more splits than this is skipped.", isError = satsProblem != null)
                Spacer(Modifier.height(8.dp))
                val limitProblem = sats?.let { AutoBoostRules.limitProblem(limitText.trim().toLongOrNull(), it) }
                NumberField("Daily Limit", limitText, { limitText = it },
                    limitProblem ?: "Auto boost stops for the day once this much has gone.", isError = limitProblem != null)
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { favoritesOnly = !favoritesOnly }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Only My Favorites", style = MaterialTheme.typography.bodyLarge)
                        Text(ONLY_FAVORITES_HELP, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = favoritesOnly, onCheckedChange = { favoritesOnly = it }, colors = autoBoostSwitchColors())
                }
                Spacer(Modifier.height(12.dp))
                Text("What the Artist Sees", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                Text(
                    example, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)).padding(10.dp),
                )
                if (!ready) {
                    Spacer(Modifier.height(12.dp))
                    Text("Auto boost pays from your wallet, and none is connected yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            if (ready) {
                TextButton(onClick = { if (sats != null && limit != null) AutoBoostStore.turnOn(context, sats, limit, favoritesOnly) }, enabled = sats != null && limit != null) { Text("Turn On") }
            } else {
                TextButton(onClick = onConnectWallet) { Text("Connect a Wallet") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A whole number of sats, digits only. [help] is the line under it, if any. */
@Composable
fun NumberField(label: String, value: String, onChange: (String) -> Unit, help: String?, isError: Boolean) {
    OutlinedTextField(
        value = value, onValueChange = { t -> onChange(t.filter(Char::isDigit).take(7)) },
        label = { Text(label) }, suffix = { Text("sats") }, singleLine = true, isError = isError,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        supportingText = help?.let { h -> { Text(h) } }, modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * One number, for the Account tab's Sats Per Song and Daily Limit. [problem] says what is wrong with a number that
 * can't be saved, and only then is there a line under the box.
 */
@Composable
fun AutoBoostNumberDialog(title: String, current: Long, valid: (Long?) -> Long?, problem: (Long?) -> String?, onSave: (Long) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(current.toString()) }
    val n = valid(text.trim().toLongOrNull())
    val wrong = problem(text.trim().toLongOrNull())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { NumberField(title, text, { text = it }, wrong, isError = wrong != null) },
        confirmButton = { TextButton(onClick = { n?.let(onSave) }, enabled = n != null) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
