package social.onlyboosts.app.ui

import social.onlyboosts.app.data.AlbumRef
import social.onlyboosts.app.data.Pin
import social.onlyboosts.app.data.Pins
import social.onlyboosts.app.data.Song
import social.onlyboosts.app.dontrecommend.PrivateListWriter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Snooze
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.RadioButton
import androidx.compose.ui.graphics.vector.ImageVector
import social.onlyboosts.app.boost.BoostRules
import social.onlyboosts.app.radio.RadioSettings
import social.onlyboosts.app.radio.StationItem
import social.onlyboosts.app.wallet.WalletConnection
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import social.onlyboosts.app.downloads.Downloads
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import social.onlyboosts.app.boost.DefaultBoostMessage
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import social.onlyboosts.app.favorites.FavoritesRepository
import social.onlyboosts.app.nostr.AmberSigner
import social.onlyboosts.app.account.Signers

/**
 * The Account tab (Reed, 2026-12-21): who is logged in with Nostr, or how to log in; the listener's lists; every
 * setting; and Log Out. Home keeps no settings of its own.
 */
@Composable
fun AccountScreen(
    vm: AccountViewModel,
    wallet: WalletConnection.Status,
    balance: WalletConnection.Balance,
    onWallet: () -> Unit,
    onRefreshWallet: () -> Unit,
    /** Opens Your Favorites. */
    onFavorites: () -> Unit,
) {
    var managing by rememberSaveable { mutableStateOf<String?>(null) }
    // Auto Boost Settings in the player's menu: this tab opens at its Auto Boost section, over any list open here.
    val showAutoBoost by social.onlyboosts.app.boost.AutoBoostStore.settingsOpen.collectAsStateWithLifecycle()
    LaunchedEffect(showAutoBoost) { if (showAutoBoost) managing = null }
    managing?.let { d ->
        BackHandler { managing = null }
        PrivateListScreen(vm, d, onBack = { managing = null })
        return
    }
    val account by vm.account.collectAsStateWithLifecycle()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val settings by vm.radioSettings.collectAsStateWithLifecycle()
    val lists by vm.lists.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val login = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) vm.onLoginResult(r.data)
    }
    // Read again whenever it changes: an edit here, the backup bringing another phone's, or a logout clearing it.
    val messageChanges by DefaultBoostMessage.changes.collectAsStateWithLifecycle()
    val defaultMessage = remember(messageChanges) { DefaultBoostMessage.load(context) }
    var editingMessage by rememberSaveable { mutableStateOf(false) }
    var askingLogOut by rememberSaveable { mutableStateOf(false) }
    var pastingKey by rememberSaveable { mutableStateOf(false) }
    // The balance is asked for when this tab opens and again after a boost (the boost marks it out of date); never on a timer.
    LaunchedEffect(wallet.connected, balance.at) { if (wallet.connected) onRefreshWallet() }

    val scroll = rememberScrollState()
    var autoBoostAt by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(showAutoBoost, autoBoostAt) {
        val y = autoBoostAt
        if (showAutoBoost && y != null) { scroll.animateScrollTo(y); social.onlyboosts.app.boost.AutoBoostStore.settingsOpen.value = false }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(scroll).padding(vertical = 20.dp)) {
        Text("Account", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 20.dp))
        Spacer(Modifier.height(16.dp))
        val acct = account
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Person, null, Modifier.size(34.dp), tint = MaterialTheme.colorScheme.secondary)
                if (acct != null) profile?.picture?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                if (acct == null) {
                    Text("Not Logged In", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Log in with Nostr to back up your stations and pins, bring your favorites from OnlyBoosts and the other apps that share them, get recommendations and boost under your own name.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(profile?.name ?: "Logged In", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(acct.npub.take(16) + "…" + acct.npub.takeLast(8), fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (acct.signerPackage == AmberSigner.VIEW_ONLY) {
                        Text("View only: the app can read your lists but not change them.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (Signers.isLocalKey(acct)) {
                        Text("Your key is kept on this phone, encrypted.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (acct == null) {
            Spacer(Modifier.height(8.dp))
            if (vm.signers().isNotEmpty()) {
                SettingRow(Icons.AutoMirrored.Outlined.Login, "Log In With Amber", "Amber keeps your key; the app never sees it.", accent = true) {
                    login.launch(vm.loginIntent())
                }
            } else {
                SettingRow(Icons.Outlined.Download, "Get Amber", "Install Amber, add your key to it, then come back here.", accent = true) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AmberSigner.GET_AMBER_URL)))
                }
            }
            // For a listener whose key isn't in a signer app (Reed, 2026-12-22). Amber stays first.
            SettingRow(Icons.Outlined.Key, "Paste Your Private Key", "The app keeps your nsec on this phone, encrypted.") {
                pastingKey = true
            }
        }
        message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        }
        val canList = acct != null && acct.signerPackage != AmberSigner.VIEW_ONLY

        if (acct != null) {
            SectionLabel("Your Lists")
            SettingRow(Icons.Outlined.FavoriteBorder, "Your Favorites", "The songs, albums and playlists you have favorited", chevron = true, onClick = onFavorites)
            if (canList) {
                SettingRow(Icons.Outlined.Block, "Don't Recommend", "Left out of the stations and of recommendations",
                    value = lists.dontRecommend?.entries?.size?.toString(), chevron = true) { managing = PrivateListWriter.DONT_RECOMMEND }
            }
            // The backup of the stations and Home's pins (Reed, 2026-12-21); a tap tries again now.
            val backup by social.onlyboosts.app.backup.Backup.status.collectAsStateWithLifecycle()
            val unsaved by social.onlyboosts.app.backup.Backup.pending.collectAsStateWithLifecycle()
            val (icon, detail) = when (backup.state) {
                social.onlyboosts.app.backup.Backup.State.VIEW_ONLY ->
                    Icons.Outlined.CloudOff to "Kept on this phone only: a view-only login can't back them up."
                social.onlyboosts.app.backup.Backup.State.PROBLEM -> Icons.Outlined.CloudOff to (backup.text ?: "Not backed up.")
                social.onlyboosts.app.backup.Backup.State.SAVING -> Icons.Outlined.CloudSync to "Backing up to Nostr…"
                else -> if (unsaved) Icons.Outlined.CloudSync to "Backing up to Nostr…"
                    else Icons.Outlined.CloudDone to "Backed up to Nostr, readable only by you."
            }
            SettingRow(icon, "Stations And Pins", detail) { social.onlyboosts.app.backup.Backup.saveNow() }
        }

        // Every setting, under the lists and above Log Out (Reed, 2026-12-21). A wallet needs no Nostr login (Reed,
        // 2026-12-12), so this shows logged out too.
        SectionLabel("Settings")
        WalletRow(wallet, balance, onWallet)
        // A message every boost starts with, editable each time (Reed, 2026-12-19).
        SettingRow(
            Icons.Outlined.ChatBubbleOutline, "Default Boost Message",
            defaultMessage.takeIf { it.isNotEmpty() }?.let { "“" + (if (it.length > 80) it.take(80).trimEnd() + "…" else it) + "”" }
                ?: "Fills the message box on every boost. You can change it each time.",
            chevron = true,
        ) { editingMessage = true }
        if (canList) {
            val writing by vm.writing.collectAsStateWithLifecycle()
            SwitchRow(
                Icons.Outlined.Sync, "Save Favorites To Nostr",
                "Favorite and Don't Recommend save to your lists on Nostr, the same lists OnlyBoosts and other apps use. Turn this off to keep the app from changing them.",
                writing, vm::setWriting,
            )
            // A playlist plays every song in it unless the listener turns this on (Reed, 2026-12-20).
            val skip = settings.skipDontRecommendInPlaylists
            SwitchRow(
                Icons.AutoMirrored.Outlined.PlaylistPlay, "Skip Don't Recommend In Playlists",
                if (skip) "Songs and albums on your Don't Recommend list are left out of playlists too."
                else "A playlist plays every song in it. Turn this on to leave out the songs and albums on your Don't Recommend list.",
                skip, vm::setSkipDontRecommendInPlaylists,
            )
        }
        // For a tester whose app stopped by itself (2026-12-20). The app sends nothing: this opens Android's
        // share sheet with the text, for the listener to read and send to whoever asked.
        SettingRow(
            Icons.Outlined.BugReport, "Share A Problem Report",
            "If the app closed by itself, this is what Android and the app recorded about it. You choose who gets it.",
        ) {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "OB Radio problem report")
                .putExtra(Intent.EXTRA_TEXT, social.onlyboosts.app.ProblemReport.text(context))
            try {
                context.startActivity(Intent.createChooser(send, "Share A Problem Report"))
            } catch (e: android.content.ActivityNotFoundException) {
                android.widget.Toast.makeText(context, "No app on this phone can share text.", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        Column(Modifier.fillMaxWidth().onGloballyPositioned { autoBoostAt = it.positionInParent().y.toInt() }) {
            AutoBoostSection(wallet.connected || social.onlyboosts.app.boost.AutoBoostStore.debugFakes != null, acct)
        }
        if (acct != null) {
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(Modifier.padding(horizontal = 20.dp))
            Spacer(Modifier.height(4.dp))
            val unsaved by social.onlyboosts.app.backup.Backup.pending.collectAsStateWithLifecycle()
            SettingRow(Icons.AutoMirrored.Outlined.Logout, "Log Out", null, danger = true) {
                // A pasted key is deleted by logging out, so that is always asked first.
                if (unsaved || Signers.isLocalKey(acct)) askingLogOut = true else vm.logOut()
            }
        }
    }

    // Logging out puts the stations and pins back to what a phone starts with (Reed, 2026-12-21); anything the
    // account has not got yet would be lost, so that is asked first.
    if (askingLogOut) {
        val unsaved = social.onlyboosts.app.backup.Backup.pending.collectAsStateWithLifecycle().value
        val pastedKey = account?.let(Signers::isLocalKey) == true
        val notSaved = "Some changes to your stations or pins haven't reached Nostr yet. Logging out erases them from this phone; " +
            "what's already backed up comes back when you log in again."
        val keyGoes = "Logging out deletes your private key from this phone, and the app can't show it to you again. " +
            "Make sure you have it saved somewhere else before you go on."
        AlertDialog(
            onDismissRequest = { askingLogOut = false },
            title = { Text(if (pastedKey) "Your Key Will Be Deleted" else "Not Backed Up Yet") },
            text = { Text(if (pastedKey && unsaved) "$keyGoes\n\n$notSaved" else if (pastedKey) keyGoes else notSaved) },
            confirmButton = {
                TextButton(onClick = { askingLogOut = false; vm.logOut() }) {
                    Text(if (unsaved) "Log Out Anyway" else "Log Out", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                if (unsaved) {
                    TextButton(onClick = { askingLogOut = false; social.onlyboosts.app.backup.Backup.saveNow() }) { Text("Back Up First") }
                } else {
                    TextButton(onClick = { askingLogOut = false }) { Text("Cancel") }
                }
            },
        )
    }

    if (pastingKey) {
        PasteKeyDialog(
            onLogIn = { key -> pastingKey = false; vm.logInWithKey(key) },
            onDismiss = { pastingKey = false },
        )
    }

    if (editingMessage) {
        DefaultMessageDialog(
            defaultMessage,
            onSave = { text -> if (DefaultBoostMessage.save(context, text)) editingMessage = false },
            onDismiss = { editingMessage = false },
        )
    }
}

/**
 * Auto boost's settings (Reed, 2026-12-29): the switch, Only My Favorites, the sats per song, the day's limit and what
 * today has sent. The settings ride the Nostr backup; what today has sent stays on this phone.
 */
@Composable
private fun AutoBoostSection(walletReady: Boolean, acct: social.onlyboosts.app.account.Account?) {
    val context = LocalContext.current
    val s by social.onlyboosts.app.boost.AutoBoostStore.settings.collectAsStateWithLifecycle()
    val today by social.onlyboosts.app.boost.AutoBoostStore.today.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    SectionLabel("Auto Boost")
    SwitchRow(
        autoBoostIcon(), "Auto Boost",
        when {
            !s.enabled -> "Send a few sats to a song's artists each time one plays to its end."
            !walletReady -> "On, but no wallet is connected, so nothing is sent."
            s.favoritesOnly -> "Sends ${BoostRules.fmt(s.sats)} sats to a favorite song's artists each time one plays to its end."
            else -> "Sends ${BoostRules.fmt(s.sats)} sats to a song's artists each time one plays to its end."
        },
        s.enabled, { social.onlyboosts.app.boost.AutoBoostStore.setEnabled(context, it) },
        iconTint = if (s.enabled) AutoBoostGreen else null, colors = autoBoostSwitchColors(),
    )
    // Right under the switch, where it is read first (Reed, 2026-12-29: "make it clear that these ones don't go to Nostr").
    val canRecord = social.onlyboosts.app.boost.QuietRecords.canRecord(acct)
    val recording = s.records && canRecord
    Text(
        if (recording) "Auto boosts don't show in anyone's Nostr feed, and they aren't counted on OnlyBoosts yet. Each one is saved on Nostr (Auto Boosts on Nostr, below). Artists see each one as an auto boost."
        else "Auto boosts aren't shared to Nostr, and they aren't counted on OnlyBoosts. Artists see each one as an auto boost.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 64.dp, end = 20.dp, bottom = 4.dp),
    )
    SwitchRow(
        Icons.Outlined.FavoriteBorder, "Only My Favorites", ONLY_FAVORITES_HELP,
        s.favoritesOnly, { social.onlyboosts.app.boost.AutoBoostStore.setFavoritesOnly(context, it) },
        colors = autoBoostSwitchColors(),
    )
    // Auto Boosts on Nostr (Reed, 2027-01-01; named so, not "Record on Nostr", which sounded like recording audio), off until turned on here, after the dialog says what it means.
    var confirmRecords by rememberSaveable { mutableStateOf(false) }
    val amber = acct != null && canRecord && !Signers.isLocalKey(acct)
    SwitchRow(
        Icons.Outlined.History, "Auto Boosts on Nostr",
        when {
            acct == null -> "Log in with Nostr to save your auto boosts on Nostr."
            !canRecord -> "This login can't sign, so auto boosts can't be saved on Nostr."
            recording && amber -> "Each auto boost is saved on Nostr under your account. In Amber, always allow event kind 3369, or each one waits until you open the app."
            recording -> "Each auto boost is saved on Nostr under your account."
            else -> "Save each auto boost on Nostr, in public: the song, the sats that arrived and when you heard it."
        },
        recording,
        { on ->
            if (canRecord) {
                if (on) confirmRecords = true else social.onlyboosts.app.boost.AutoBoostStore.setRecords(context, false)
            }
        },
        colors = autoBoostSwitchColors(), enabled = canRecord,
    )
    if (confirmRecords) {
        AutoBoostsOnNostrDialog(
            amber = amber,
            onTurnOn = { social.onlyboosts.app.boost.AutoBoostStore.setRecords(context, true); confirmRecords = false },
            onDismiss = { confirmRecords = false },
        )
    }
    SettingRow(Icons.Outlined.Bolt, "Sats Per Song", "A song with more splits than this is skipped.", value = "${BoostRules.fmt(s.sats)} sats") { editing = "sats" }
    SettingRow(
        Icons.Outlined.Today, "Daily Limit",
        "Today: ${BoostRules.fmt(social.onlyboosts.app.boost.AutoBoostStore.todaySats(today))} of ${BoostRules.fmt(s.dailyLimit)} sats",
        value = "${BoostRules.fmt(s.dailyLimit)} sats",
    ) { editing = "limit" }
    when (editing) {
        "sats" -> AutoBoostNumberDialog(
            "Sats Per Song", s.sats, social.onlyboosts.app.boost.AutoBoostRules::validSats, social.onlyboosts.app.boost.AutoBoostRules::satsProblem,
            onSave = { social.onlyboosts.app.boost.AutoBoostStore.setSats(context, it); editing = null }, onDismiss = { editing = null },
        )
        "limit" -> AutoBoostNumberDialog(
            "Daily Limit", s.dailyLimit, { social.onlyboosts.app.boost.AutoBoostRules.validLimit(it, s.sats) },
            { social.onlyboosts.app.boost.AutoBoostRules.limitProblem(it, s.sats) },
            onSave = { social.onlyboosts.app.boost.AutoBoostStore.setDailyLimit(context, it); editing = null }, onDismiss = { editing = null },
        )
    }
}

/** A setting that is on or off: a tap anywhere on the row flips it. */
@Composable
private fun SwitchRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit,
    iconTint: androidx.compose.ui.graphics.Color? = null,
    colors: androidx.compose.material3.SwitchColors? = null,
    enabled: Boolean = true,
) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = iconTint ?: MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(20.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        if (colors != null) Switch(checked = checked, onCheckedChange = onChange, colors = colors, enabled = enabled)
        else Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

/**
 * What Auto Boosts on Nostr means, said before it is turned on (the spec's rule 3 and its Privacy section: the records are
 * a public listening history with times, and there is no way back).
 */
@Composable
private fun AutoBoostsOnNostrDialog(amber: Boolean, onTurnOn: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Auto Boosts on Nostr") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Each auto boost that goes through is saved on Nostr under your account: the song, the sats that arrived, and when you heard it.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "It isn't a post: it doesn't show in anyone's feed, and it doesn't notify the artist. However, anyone can look them up, so together they are a public history of what you listened to and when. Once one is sent, it can't be taken back.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Nothing is saved for a boost that failed or couldn't be confirmed, or while you're logged out.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (amber) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Amber signs each one. When it asks, choose to always allow event kind 3369 for OnlyBoosts Radio; otherwise each one waits on this phone until you open the app.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onTurnOn) { Text("Turn On") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 4.dp),
    )
}

/** One line of the settings list: an icon, what it is, and its value or an arrow. */
@Composable
private fun SettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    value: String? = null,
    chevron: Boolean = false,
    accent: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val titleColor = when {
        danger -> MaterialTheme.colorScheme.error
        accent -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (danger || accent) titleColor else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(20.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = titleColor, fontWeight = if (accent) FontWeight.SemiBold else null)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        value?.let {
            Spacer(Modifier.width(12.dp))
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (chevron || accent) {
            Spacer(Modifier.width(4.dp))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The wallet: its name and lightning address, and its balance on the right. Tapping opens the wallet window. */
@Composable
private fun WalletRow(wallet: WalletConnection.Status, balance: WalletConnection.Balance, onClick: () -> Unit) {
    if (!wallet.connected) {
        SettingRow(Icons.Outlined.AccountBalanceWallet, "Connect a Wallet", "Pay boosts from your own wallet", chevron = true, onClick = onClick)
        return
    }
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.AccountBalanceWallet, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(20.dp))
        Column(Modifier.weight(1f)) {
            Text(wallet.alias ?: "Your Wallet", style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(wallet.lud16 ?: "Connected with Nostr Wallet Connect", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End) {
            val sats = balance.sats
            when {
                sats != null -> {
                    Text(BoostRules.fmt(sats) + " sats", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Balance", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                balance.failed -> Text("Balance\nunavailable", style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            }
        }
    }
}

/** A setting with a few answers: one tap picks and closes. */
@Composable
private fun DefaultMessageDialog(current: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var draft by rememberSaveable { mutableStateOf(current) }
    val bytes = BoostRules.utf8Bytes(BoostRules.jsTrim(draft))
    val tooLong = bytes > BoostRules.MAX_MESSAGE_BYTES
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Default Boost Message") },
        text = {
            Column {
                Text(
                    "Every boost starts with this message. You can change or delete it before you send. Leave it empty for none.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = draft, onValueChange = { draft = it }, minLines = 3, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Say something to the artist.") },
                )
                Text(
                    "$bytes/${BoostRules.MAX_MESSAGE_BYTES}", style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    color = if (tooLong) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(draft) }, enabled = !tooLong) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun FavoritesScreen(
    vm: AccountViewModel, onPlay: () -> Unit, onGoToAccount: () -> Unit,
    /** The song playing now, marked in the list. */
    playingId: String?, isPlaying: Boolean,
    /** A tap on a favorite song: Your Favorite Songs from that song on (Reed, 2026-12-21). */
    onPlaySong: (String) -> Unit,
    /** Play Album, or a tap on one of its songs: the album as a list, from the top or from that song. */
    onPlayAlbum: (guid: String, title: String, songIds: List<String>, startSongId: String?) -> Unit,
    /** The albums pinned to Home, and Pin To Home or Unpin From Home for one (Reed, 2026-12-20). */
    pinnedAlbums: Set<String>,
    onPin: (Pin, Boolean) -> Unit,
    /** Back to Home, where the Favorites screen opens from (it left the bottom bar, Reed 2026-12-20). */
    onBack: (() -> Unit)? = null,
) {
    val state by vm.favorites.collectAsStateWithLifecycle()
    val account by vm.account.collectAsStateWithLifecycle()
    val decrypt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) vm.onDecryptResult(r.data)
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (onBack != null && state !is FavoritesState.Loaded) {
            IconButton(onClick = onBack, modifier = Modifier.padding(8.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        }
        when (val s = state) {
            FavoritesState.LoggedOut -> Centered {
                Icon(Icons.Outlined.FavoriteBorder, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.height(16.dp))
                Text("Favorites", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text("Log in to see the songs, albums and artists you've favorited.", textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                Button(onClick = onGoToAccount) { Text("Log In") }
            }
            FavoritesState.Loading -> Centered {
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                Text("Reading your favorites from the relays", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            is FavoritesState.Failed -> Centered {
                Text(s.message, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Button(onClick = { vm.refreshFavorites() }) { Text("Try Again") }
            }
            is FavoritesState.Loaded -> FavoritesList(
                s.snapshot,
                downloads = Downloads.status.collectAsStateWithLifecycle().value,
                downloaded = Downloads.done.collectAsStateWithLifecycle().value,
                onDownloads = vm::setDownloads,
                onMobileData = vm::setDownloadsOnMobileData,
                onShuffle = onPlay,
                playingId = playingId,
                isPlaying = isPlaying,
                onPlaySong = onPlaySong,
                onPlayAlbum = onPlayAlbum,
                pinnedAlbums = pinnedAlbums,
                onPin = onPin,
                onRefresh = { vm.refreshFavorites() },
                onBack = onBack,
                // A pasted key opens the private part in the background; there is no signer app to open it with.
                onUnlock = if (account?.let(Signers::isLocalKey) == true) null
                    else ({ s.snapshot.lockedCiphertext?.let { ct -> vm.decryptIntent(ct)?.let { decrypt.launch(it) } } }),
            )
        }
    }
}

@Composable
private fun FavoritesList(
    snap: FavoritesRepository.Snapshot,
    downloads: Downloads.Status,
    downloaded: Set<String>,
    onDownloads: (Boolean) -> Unit,
    onMobileData: (Boolean) -> Unit,
    onShuffle: () -> Unit,
    playingId: String?,
    isPlaying: Boolean,
    onPlaySong: (String) -> Unit,
    onPlayAlbum: (guid: String, title: String, songIds: List<String>, startSongId: String?) -> Unit,
    pinnedAlbums: Set<String>,
    onPin: (Pin, Boolean) -> Unit,
    onRefresh: () -> Unit,
    onBack: (() -> Unit)?,
    /** Null for a pasted key: a private part it can't open has no other way to be opened. */
    onUnlock: (() -> Unit)?,
) {
    val byId = remember(snap) { snap.playable.associateBy { it.id } }
    var openAlbums by rememberSaveable { mutableStateOf(emptyList<String>()) }
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                onBack?.let { IconButton(onClick = it, modifier = Modifier.padding(end = 4.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } }
                Text("Favorites", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onRefresh) { Text("Refresh") }
            }
            Spacer(Modifier.height(8.dp))
            // The songs favorited one by one, never the rest of a favorite album (Reed, 2026-12-21), as on Home.
            val favoriteSongs = remember(snap) {
                val ids = snap.songs.mapTo(HashSet()) { it.key.replace('|', '\n') }
                snap.playable.count { it.id in ids }
            }
            Button(onClick = onShuffle, enabled = favoriteSongs > 0) {
                Icon(Icons.Filled.Shuffle, null)
                Spacer(Modifier.width(8.dp))
                Text(if (favoriteSongs == 0) "Nothing to Play Yet" else if (favoriteSongs == 1) "Shuffle 1 Song" else "Shuffle %,d Songs".format(favoriteSongs))
            }
            Spacer(Modifier.height(12.dp))
            DownloadsCard(downloads, onDownloads, onMobileData)
            if (!snap.trusted) {
                Spacer(Modifier.height(12.dp))
                Note("Not enough relays answered, so this may not be your newest list. Refresh to read it again.")
            }
            if (snap.lockedCiphertext != null) {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Lock, null, tint = MaterialTheme.colorScheme.secondary)
                    Spacer(Modifier.width(8.dp))
                    if (onUnlock != null) {
                        Text("Part of your list is private.", modifier = Modifier.weight(1f))
                        TextButton(onClick = onUnlock) { Text("Open With Amber") }
                    } else {
                        Text("Part of your list is private and couldn't be opened with this key.", modifier = Modifier.weight(1f))
                    }
                }
            }
            if (!snap.found && snap.trusted) {
                Spacer(Modifier.height(24.dp))
                Note("You haven't favorited anything yet. Favorites you add on OnlyBoosts or another app that shares them will show up here.")
            }
        }
        section(
            "Songs", snap.songs,
            isDownloaded = { it.key.replace('|', '\n') in downloaded },
            playing = { it.key.replace('|', '\n') == playingId },
            isPlaying = isPlaying,
            // Every song answers a tap: one whose audio the app couldn't find says so rather than doing nothing.
            onTap = { row -> { onPlaySong(row.key.replace('|', '\n')) } },
            // Each song's ⋮ (Reed, 2027-01-01); one the app couldn't find still has Song Info and Don't Recommend.
            menuOf = { row ->
                val id = row.key.replace('|', '\n')
                byId[id]?.forMenu() ?: NowPlaying(id, row.title, row.subtitle.orEmpty(), "", row.image, null, null, null, null)
            },
        )
        albumSection(
            "Albums (${snap.albums.size})", "Albums", snap.albums,
            songsOf = { key -> snap.albumSongs[key].orEmpty().mapNotNull { byId[it] } },
            open = openAlbums, onToggle = { key -> openAlbums = if (key in openAlbums) openAlbums - key else openAlbums + key },
            playingId = playingId, isPlaying = isPlaying,
            // An album's song starts the album there; the album then plays on, and stops at its end.
            onPlaySong = { song ->
                snap.albumSongs[song.albumGuid]?.takeIf { it.isNotEmpty() }?.let { ids ->
                    onPlayAlbum(song.albumGuid, snap.albums.firstOrNull { it.key == song.albumGuid }?.title ?: song.album, ids, song.id)
                }
            },
            onPlayAlbum = { key ->
                snap.albumSongs[key]?.takeIf { it.isNotEmpty() }?.let { ids ->
                    onPlayAlbum(key, snap.albums.firstOrNull { it.key == key }?.title.orEmpty(), ids, null)
                }
            },
            // A favorite album can be pinned to Home; singles are listed among Songs and are never pinned.
            pinOf = { row, songs -> PinChoice(row.key in pinnedAlbums) { on -> onPin(albumPin(row, songs), on) } },
        )
        section("Artists", snap.artists)
        if (snap.otherCount > 0) {
            item {
                Spacer(Modifier.height(16.dp))
                Note("${snap.otherCount} podcast ${if (snap.otherCount == 1) "favorite stays" else "favorites stay"} on your list; this app shows music only.")
            }
        }
        if (snap.playlistCount > 0) {
            item {
                Spacer(Modifier.height(if (snap.otherCount > 0) 8.dp else 16.dp))
                val n = snap.playlistCount
                Note("Your $n favorite ${if (n == 1) "playlist is" else "playlists are"} on the Playlists tab. The radio plays the songs and albums you favorite, not whole playlists.")
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.section(
    title: String,
    rows: List<FavoritesRepository.Row>,
    /** Rows on this phone get the downloaded mark. */
    isDownloaded: (FavoritesRepository.Row) -> Boolean = { false },
    /** The row playing now gets the moving bars, as in Recently Played. */
    playing: (FavoritesRepository.Row) -> Boolean = { false },
    isPlaying: Boolean = false,
    /** What a tap on the row does, if anything. */
    onTap: (FavoritesRepository.Row) -> (() -> Unit)? = { null },
    /** A song row's ⋮ menu, which a long press opens too; none for other rows. */
    menuOf: ((FavoritesRepository.Row) -> NowPlaying)? = null,
) {
    if (rows.isEmpty()) return
    item {
        Spacer(Modifier.height(20.dp))
        Text("$title (${rows.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
    }
    items(rows, key = { title + it.key }) { row ->
        val now = playing(row)
        val menuOpen = remember { mutableStateOf(false) }
        val menu = menuOf?.invoke(row)
        val tap = onTap(row)?.let { go ->
            Modifier.clip(RoundedCornerShape(12.dp)).combinedClickable(
                onClickLabel = "Play ${row.title}", onClick = go,
                onLongClickLabel = menu?.let { "More for ${row.title}" }, onLongClick = menu?.let { { menuOpen.value = true } },
            )
        } ?: Modifier
        Row(Modifier.fillMaxWidth().then(tap).padding(vertical = 6.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.secondaryContainer)) {
                row.image?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                if (now) {
                    Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.45f)))
                    PlayingBars(isPlaying, Color.White, Modifier.align(Alignment.Center).size(20.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    row.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (now) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
                row.subtitle?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (isDownloaded(row)) {
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Filled.DownloadDone, contentDescription = "Downloaded", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            }
            menu?.let { SongMenuButton(it, menuOpen) }
        }
    }
}

/** A favorite album as a pin: what Home draws, and the album's songs in its own order. */
internal fun albumPin(row: FavoritesRepository.Row, songs: List<Song>) = Pins.ofAlbum(albumRef(row, songs), songs)

/** A favorite album as an album to open; its feed's address comes with its songs. */
internal fun albumRef(row: FavoritesRepository.Row, songs: List<Song>?) =
    AlbumRef(row.key, row.title, row.subtitle, row.image ?: songs?.firstOrNull()?.artUrl, songs?.firstNotNullOfOrNull { it.feedUrl })

/**
 * Favorite albums (Reed, 2026-12-18): a tap opens the album's songs underneath it, like a drawer, and a tap on one
 * of them plays it. The ⋮ menu plays the whole album in order. Either way the radio carries on afterwards.
 */
internal fun androidx.compose.foundation.lazy.LazyListScope.albumSection(
    heading: String,
    /** Keeps the list's keys apart when two album sections share a screen. */
    keyPrefix: String,
    rows: List<FavoritesRepository.Row>,
    /** The album's songs in its feed's order; null while they are still being read. */
    songsOf: (String) -> List<Song>?,
    open: List<String>,
    onToggle: (String) -> Unit,
    playingId: String?,
    isPlaying: Boolean,
    onPlaySong: (Song) -> Unit,
    onPlayAlbum: (String) -> Unit,
    /** Pin To Home for an album, where the screen offers it (favorite albums; Reed, 2026-12-20); null where it does not. */
    pinOf: ((FavoritesRepository.Row, List<Song>) -> PinChoice?)? = null,
    /** The album's heart, as Discover Albums shows it (Reed, 2026-12-22: search's albums had none); null for none. */
    heartOf: (@Composable (String) -> HeartChoice?)? = null,
) {
    if (rows.isEmpty()) return
    item(key = keyPrefix + "Heading") {
        Spacer(Modifier.height(20.dp))
        Text(heading, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
    }
    for (row in rows) {
        val songs = songsOf(row.key)
        val isOpen = row.key in open
        item(key = keyPrefix + row.key) {
            var menu by remember { mutableStateOf(false) }
            val heart = heartOf?.invoke(row.key)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .clickable(onClickLabel = if (isOpen) "Hide songs" else "Show songs") { onToggle(row.key) }
                    .padding(vertical = 6.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.secondaryContainer)) {
                    row.image?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(row.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val count = if (songs.isNullOrEmpty()) null else if (songs.size == 1) "1 song" else "${songs.size} songs"
                    listOfNotNull(row.subtitle, count).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Icon(
                    if (isOpen) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                heart?.let { HeartButton(it, Modifier.size(44.dp)) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More for ${row.title}") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Play Album") },
                            leadingIcon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                            enabled = songs == null || songs.isNotEmpty(),
                            onClick = { menu = false; onPlayAlbum(row.key) },
                        )
                        heart?.let { h -> HeartMenuItem(h) { menu = false } }
                        if (!songs.isNullOrEmpty()) pinOf?.invoke(row, songs)?.let { PinMenuItem(it) { menu = false } }
                        AddToStationMenuItem(StationItem.album(albumRef(row, songs))) { menu = false }
                    }
                }
            }
        }
        if (isOpen) {
            if (songs == null) {
                item(key = keyPrefix + "Loading" + row.key) {
                    CircularProgressIndicator(Modifier.padding(start = 64.dp, top = 8.dp, bottom = 8.dp).size(20.dp), strokeWidth = 2.dp)
                }
            } else if (songs.isEmpty()) {
                item(key = keyPrefix + "Empty" + row.key) {
                    Text(
                        "This album's songs couldn't be read from its feed just now.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 64.dp, top = 4.dp, bottom = 8.dp),
                    )
                }
            }
            items(songs.orEmpty(), key = { keyPrefix + "Song" + row.key + it.id }) { song ->
                val now = song.id == playingId
                val menuOpen = remember { mutableStateOf(false) }
                // A song's row, a step smaller and set in from the album's, so it reads as the album's list
                // (Reed, 2026-12-20): its own picture, then its name.
                Row(
                    Modifier.fillMaxWidth().padding(start = 28.dp).clip(RoundedCornerShape(10.dp))
                        .combinedClickable(
                            onClickLabel = "Play ${song.title}", onClick = { onPlaySong(song) },
                            onLongClickLabel = "More for ${song.title}", onLongClick = { menuOpen.value = true },
                        )
                        .padding(vertical = 5.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.secondaryContainer)) {
                        (song.artUrl ?: row.image)?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                        if (now) {
                            Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.45f)))
                            PlayingBars(isPlaying, Color.White, Modifier.align(Alignment.Center).size(18.dp))
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        song.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (now) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    SongMenuButton(song.forMenu(), menuOpen)
                }
            }
        }
    }
}

/** Downloaded Favorites: one switch, what it has done, and whether mobile data may be used. */
@Composable
private fun DownloadsCard(st: Downloads.Status, onSet: (Boolean) -> Unit, onMobileData: (Boolean) -> Unit) {
    var confirmOff by remember { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (st.on) Icons.Filled.DownloadDone else Icons.Outlined.Download, contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Download Favorites", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(Downloads.describe(st), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = st.on, onCheckedChange = { if (it) onSet(true) else confirmOff = true })
            }
            if (st.on) {
                Row(Modifier.padding(start = 36.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Use Mobile Data", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(checked = st.mobileData, onCheckedChange = onMobileData)
                }
                Text(
                    "Songs download while the app is open or playing.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 36.dp),
                )
            }
        }
    }
    if (confirmOff) {
        AlertDialog(
            onDismissRequest = { confirmOff = false },
            title = { Text("Remove Downloads?") },
            text = {
                Text(
                    if (st.done > 0) "The ${st.done} ${if (st.done == 1) "song" else "songs"} downloaded to this phone will be removed. " +
                        "Turning this back on downloads them again."
                    else "Nothing more will download.",
                )
            },
            confirmButton = { TextButton(onClick = { confirmOff = false; onSet(false) }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmOff = false }) { Text("Keep") } },
        )
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { content() }
}

/** One private list, laid out like Recently Played: cover, song and artist, with Remove on the right (Reed, 2026-12-14). */
@Composable
internal fun PrivateListScreen(vm: AccountViewModel, dTag: String, onBack: () -> Unit) {
    val lists by vm.lists.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val rows by vm.listRows.collectAsStateWithLifecycle()
    val list = lists.dontRecommend
    val tags = list?.entries?.values?.toList().orEmpty()
    // Names come from the phone first, then one call to the site; asked again only when the list opens.
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(tags) { if (tags.isNotEmpty()) vm.nameRows(tags, retry = first); first = false }
    LazyColumn(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(vertical = 12.dp),
    ) {
        item {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                Spacer(Modifier.width(4.dp))
                Text("Don't Recommend", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            Text(
                "These are left out of the radio and of recommendations. Only you can read this list.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) }
            Spacer(Modifier.height(8.dp))
            val empty = when {
                list == null -> dontRecommendLine(null, lists.read)
                tags.isEmpty() -> "Nothing here yet. Tap Don't Recommend on the player to add the song playing."
                else -> null
            }
            empty?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
            // Where it couldn't be read, a pressed read: it may ask the signer, and never writes.
            if (list == null && lists.read == ListRead.FAILED) {
                TextButton(onClick = vm::retryLists, modifier = Modifier.padding(horizontal = 12.dp)) { Text("Try Again") }
            }
        }
        items(tags, key = { it.joinToString("|") }) { tag ->
            val key = social.onlyboosts.app.dontrecommend.PrivateList.keyOf(tag)
            val row = key?.let { rows[it] }
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.secondaryContainer)) {
                    row?.image?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(row?.title ?: vm.placeholderFor(tag), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    row?.subtitle?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                TextButton(enabled = !busy, onClick = { vm.removeListEntry(dTag, tag) }) { Text("Remove") }
            }
        }
    }
}
