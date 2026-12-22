package social.onlyboosts.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import social.onlyboosts.app.account.AccountStore
import social.onlyboosts.app.account.Profile
import social.onlyboosts.app.nostr.Bech32
import social.onlyboosts.app.nostr.LocalKey

/**
 * Log in with a pasted nsec (Reed, 2026-12-22), for a listener without a signer app. Two steps: paste the key, then
 * confirm the account it opens, so a wrong paste is caught before anything happens. The key lives only in this
 * dialog's memory until [onLogIn]: never in saved screen state, never logged.
 */
@Composable
fun PasteKeyDialog(onLogIn: (LocalKey.Parsed.Key) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    // remember, not rememberSaveable: saved state can be written to disk, and a key never is.
    var text by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<LocalKey.Parsed.Key?>(null) }

    val key = found
    if (key != null) {
        ConfirmAccount(key, onLogIn = { onLogIn(key) }, onBack = { found = null })
        return
    }

    fun next() {
        when (val p = LocalKey.parse(text)) {
            is LocalKey.Parsed.Key -> {
                clearClipboardIfKey(context, p)
                text = ""
                problem = null
                found = p
            }
            LocalKey.Parsed.Npub -> problem = "That is your public key (npub). Paste your private key, which starts with nsec."
            LocalKey.Parsed.Encrypted -> problem = "Password-protected keys (ncryptsec) can't be used yet. Paste the plain key, which starts with nsec."
            LocalKey.Parsed.NotAKey -> problem = "That isn't a private key. A private key starts with nsec1 and is 63 characters long."
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paste Your Private Key") },
        text = {
            Column {
                Text(
                    "The app keeps your key on this phone, encrypted, and never sends it anywhere. Logging out deletes it. " +
                        "Amber is the safer choice: it keeps your key out of every app, this one included.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; problem = null },
                    label = { Text("nsec1…") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (text.isNotBlank()) next() }),
                    trailingIcon = {
                        IconButton(onClick = { clipboardText(context)?.let { text = it; problem = null } }) {
                            Icon(Icons.Outlined.ContentPaste, contentDescription = "Paste")
                        }
                    },
                    isError = problem != null,
                    modifier = Modifier.fillMaxWidth(),
                )
                problem?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(onClick = ::next, enabled = text.isNotBlank()) { Text("Continue") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** The account the key opens, with its name and picture when the relays have them (a new key has neither). */
@Composable
private fun ConfirmAccount(key: LocalKey.Parsed.Key, onLogIn: () -> Unit, onBack: () -> Unit) {
    val profile by produceState<Profile?>(null, key.pubkey) { value = try { AccountStore.profile(key.pubkey) } catch (e: Exception) { null } }
    val npub = remember(key.pubkey) { Bech32.npubFromHex(key.pubkey) }
    AlertDialog(
        onDismissRequest = onBack,
        title = { Text("Log In as This Account?") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Person, null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.secondary)
                        profile?.picture?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(profile?.name ?: "No Name Found", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(npub.take(16) + "…" + npub.takeLast(8), fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("If this isn't your account, go back and check the key.", style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton(onClick = onLogIn) { Text("Log In") } },
        dismissButton = { TextButton(onClick = onBack) { Text("Back") } },
    )
}

private fun clipboard(context: Context) = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager

private fun clipboardText(context: Context): String? = try {
    clipboard(context)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
} catch (e: Exception) {
    null
}

/** Clears the clipboard when it still holds the key just read, so it doesn't sit there for the next app to paste. */
private fun clearClipboardIfKey(context: Context, key: LocalKey.Parsed.Key) {
    val cm = clipboard(context) ?: return
    try {
        if (cm.primaryClipDescription?.hasMimeType("text/*") != true) return
        val held = clipboardText(context) ?: return
        if ((LocalKey.parse(held) as? LocalKey.Parsed.Key)?.pubkey != key.pubkey) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) cm.clearPrimaryClip() else cm.setPrimaryClip(ClipData.newPlainText("", ""))
    } catch (e: Exception) {
        // Nothing to clear, or the clipboard isn't ours to read right now.
    }
}
