package social.onlyboosts.app.ui

import social.onlyboosts.app.dontrecommend.PrivateListWriter
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import social.onlyboosts.app.downloads.Downloads
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import social.onlyboosts.app.favorites.FavoritesRepository
import social.onlyboosts.app.nostr.AmberSigner

@Composable
fun AccountScreen(vm: AccountViewModel, walletLabel: String, onWallet: () -> Unit) {
    var managing by rememberSaveable { mutableStateOf<String?>(null) }
    managing?.let { d ->
        BackHandler { managing = null }
        PrivateListScreen(vm, d, onBack = { managing = null })
        return
    }
    val account by vm.account.collectAsStateWithLifecycle()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val login = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) vm.onLoginResult(r.data)
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val acct = account
        if (acct == null) {
            Icon(Icons.Outlined.Person, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.secondary)
            Spacer(Modifier.height(16.dp))
            Text("Log In With Nostr", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Your favorites come with you from OnlyBoosts and the other apps that share them. " +
                    "The app logs in through Amber, which keeps your key; the app never sees it.",
                textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
            if (vm.signers().isNotEmpty()) {
                Button(onClick = { login.launch(vm.loginIntent()) }) { Text("Log In With Amber") }
            } else {
                Button(onClick = {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AmberSigner.GET_AMBER_URL)))
                }) { Text("Get Amber") }
                Spacer(Modifier.height(8.dp))
                Text("Install Amber, add your key to it, then come back here.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            message?.let { Spacer(Modifier.height(12.dp)); Text(it, color = MaterialTheme.colorScheme.error) }
            // A wallet needs no Nostr login (Reed, 2026-12-12).
            Spacer(Modifier.height(24.dp))
            OutlinedButton(onClick = onWallet) { Text(walletLabel) }
        } else {
            Box(Modifier.size(96.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Person, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.secondary)
                profile?.picture?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
            Spacer(Modifier.height(16.dp))
            Text(profile?.name ?: "Logged in", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(acct.npub.take(16) + "…" + acct.npub.takeLast(8), fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(24.dp))
            if (acct.signerPackage != AmberSigner.VIEW_ONLY) {
                val writing by vm.writing.collectAsStateWithLifecycle()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Save Favorites To Nostr", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Shows a heart on Now Playing that adds and removes favorites on your shared list. " +
                                "This is in testing: try it with a test account first.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = writing, onCheckedChange = vm::setWriting)
                }
                Spacer(Modifier.height(16.dp))
                run {
                    val lists by vm.lists.collectAsStateWithLifecycle()
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { managing = PrivateListWriter.DONT_RECOMMEND }) {
                            Text("Don't Recommend" + (lists.dontRecommend?.let { " (${it.entries.size})" } ?: ""))
                        }
                        OutlinedButton(onClick = { managing = PrivateListWriter.PLAY_LESS_OFTEN }) {
                            Text("Play Less Often" + (lists.lessOften?.let { " (${it.entries.size})" } ?: ""))
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
            OutlinedButton(onClick = onWallet) { Text(walletLabel) }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = vm::logOut) { Text("Log Out") }
        }
    }
}

@Composable
fun FavoritesScreen(vm: AccountViewModel, onPlay: () -> Unit, onGoToAccount: () -> Unit) {
    val state by vm.favorites.collectAsStateWithLifecycle()
    val decrypt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) vm.onDecryptResult(r.data)
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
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
                onRefresh = { vm.refreshFavorites() },
                onUnlock = { s.snapshot.lockedCiphertext?.let { ct -> vm.decryptIntent(ct)?.let { decrypt.launch(it) } } },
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
    onRefresh: () -> Unit,
    onUnlock: () -> Unit,
) {
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Favorites", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onRefresh) { Text("Refresh") }
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = onShuffle, enabled = snap.playable.isNotEmpty()) {
                Icon(Icons.Filled.Shuffle, null)
                Spacer(Modifier.width(8.dp))
                Text(if (snap.playable.isEmpty()) "Nothing to Play Yet" else "Shuffle ${snap.playable.size} Songs")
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
                    Text("Part of your list is private.", modifier = Modifier.weight(1f))
                    TextButton(onClick = onUnlock) { Text("Open With Amber") }
                }
            }
            if (!snap.found && snap.trusted) {
                Spacer(Modifier.height(24.dp))
                Note("You haven't favorited anything yet. Favorites you add on OnlyBoosts or another app that shares them will show up here.")
            }
        }
        section("Songs", snap.songs) { it.key.replace('|', '\n') in downloaded }
        section("Albums", snap.albums)
        section("Artists", snap.artists)
        if (snap.otherCount > 0) {
            item {
                Spacer(Modifier.height(16.dp))
                Note("${snap.otherCount} podcast ${if (snap.otherCount == 1) "favorite stays" else "favorites stay"} on your list; this app shows music only.")
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.section(
    title: String,
    rows: List<FavoritesRepository.Row>,
    /** Rows on this phone get the downloaded mark. */
    isDownloaded: (FavoritesRepository.Row) -> Boolean = { false },
) {
    if (rows.isEmpty()) return
    item {
        Spacer(Modifier.height(20.dp))
        Text("$title (${rows.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
    }
    items(rows, key = { title + it.key }) { row ->
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.secondaryContainer)) {
                row.image?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(row.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                row.subtitle?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (isDownloaded(row)) {
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Filled.DownloadDone, contentDescription = "Downloaded", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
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

/** One private list: what is on it, with a way to take each entry off (and, for Play Less Often, how long). */
@Composable
private fun PrivateListScreen(vm: AccountViewModel, dTag: String, onBack: () -> Unit) {
    val lists by vm.lists.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val less = dTag == PrivateListWriter.PLAY_LESS_OFTEN
    val list = if (less) lists.lessOften else lists.dontRecommend
    val tags = list?.entries?.values?.toList() ?: emptyList()
    var names by remember { mutableStateOf<Map<List<String>, String>>(emptyMap()) }
    LaunchedEffect(tags) { if (tags.isNotEmpty()) names = vm.namesFor(tags) }
    val fmt = remember { java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM) }
    LazyColumn(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (less) "Play Less Often" else "Don't Recommend", style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onBack) { Text("Done") }
            }
            Text(
                if (less) "These come up half as often on the radio. This list is kept on this phone only."
                else "These are left out of the radio and of recommendations. Only you can read this list.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            message?.let { Spacer(Modifier.height(8.dp)); Text(it, style = MaterialTheme.typography.bodySmall) }
            Spacer(Modifier.height(12.dp))
            if (list == null) Text("This list hasn't been read yet. Turn on Save Favorites To Nostr, open the Favorites tab, then come back.")
            else if (tags.isEmpty()) Text("Nothing here yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(tags, key = { it.joinToString("|") }) { tag ->
            val key = social.onlyboosts.app.dontrecommend.PrivateList.keyOf(tag)
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Text(names[tag] ?: "…", style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (less) {
                    val until = list?.until?.get(key)
                    Text(if (until == null) "For good" else "Until " + fmt.format(java.util.Date(until * 1000)),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row {
                    if (less) {
                        TextButton(enabled = !busy, onClick = { vm.setLessOftenFor(tag, AccountViewModel.WEEK_S) }) { Text("A Week") }
                        TextButton(enabled = !busy, onClick = { vm.setLessOftenFor(tag, AccountViewModel.MONTH_S) }) { Text("A Month") }
                        TextButton(enabled = !busy, onClick = { vm.setLessOftenFor(tag, null) }) { Text("For Good") }
                    }
                    TextButton(enabled = !busy, onClick = { vm.removeListEntry(dTag, tag) }) { Text("Remove") }
                }
            }
        }
    }
}
