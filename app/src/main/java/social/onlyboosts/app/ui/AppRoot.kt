package social.onlyboosts.app.ui

import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.filled.DownloadDone
import social.onlyboosts.app.downloads.Downloads
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import social.onlyboosts.app.playback.PlayHistory
import social.onlyboosts.app.playback.Played
import androidx.compose.material.icons.outlined.Snooze
import androidx.compose.material.icons.filled.Snooze
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.filled.Block
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.filled.MoreVert
import kotlin.math.roundToInt
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import coil3.toBitmap
import coil3.request.SuccessResult
import coil3.SingletonImageLoader
import social.onlyboosts.app.data.ArtCache
import social.onlyboosts.app.radio.PickReason
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Leaderboard
import androidx.palette.graphics.Palette
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.lerp
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.animateColorAsState
import androidx.compose.material3.TextButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.filled.Favorite
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import social.onlyboosts.app.radio.RadioSettings
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.material.icons.filled.Home
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import coil3.compose.AsyncImage
import social.onlyboosts.app.R

private enum class Tab(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Filled.Home),
    Favorites("Favorites", Icons.Outlined.FavoriteBorder),
    Playlists("Playlists", Icons.AutoMirrored.Outlined.PlaylistPlay),
    Account("Account", Icons.Outlined.Person),
}

@OptIn(UnstableApi::class)
@Composable
fun AppRoot(vm: PlayerViewModel = viewModel(), accountVm: AccountViewModel = viewModel(), boostVm: BoostViewModel = viewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var nowPlayingOpen by rememberSaveable { mutableStateOf(false) }

    FavoriteCards(accountVm)
    LaunchedEffect(accountVm, vm) { accountVm.onListsChanged = { skip -> vm.listsChanged(skip) } }
    Box(Modifier.fillMaxSize()) {
        Scaffold(
            bottomBar = {
                Column {
                    ui.nowPlaying?.let { np ->
                        MiniPlayer(np, ui, onOpen = { nowPlayingOpen = true }, onToggle = vm::togglePlay, onSkip = vm::skip)
                    }
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        Tab.entries.forEach { t ->
                            NavigationBarItem(
                                selected = tab == t,
                                onClick = { tab = t },
                                icon = { Icon(t.icon, contentDescription = null) },
                                label = { Text(t.label) },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                when (tab) {
                    // Play Radio opens the full player straight away (Reed, 2026-12-12).
                    Tab.Home -> {
                        val settings by vm.radioSettings.collectAsStateWithLifecycle()
                        val covers by vm.covers.collectAsStateWithLifecycle()
                        val favState by accountVm.favorites.collectAsStateWithLifecycle()
                        val acct by accountVm.account.collectAsStateWithLifecycle()
                        val saved by vm.savedFavorites.collectAsStateWithLifecycle()
                        val favCount = when {
                            acct == null -> 0
                            else -> (favState as? FavoritesState.Loaded)?.snapshot?.playable?.size ?: saved
                        }
                        LaunchedEffect(favCount, settings.start) { vm.loadCovers() }
                        HomeScreen(
                            ui, settings, covers, favoritesCount = favCount, loggedIn = acct != null,
                            // While Shuffle Favorites plays, the card switches to the radio.
                            onPlay = { if (ui.nowPlaying == null || ui.shufflingFavorites) vm.playRadio(); nowPlayingOpen = true },
                            onStart = vm::setRadioStart,
                            onTimes = vm::setFavoriteTimes,
                        )
                    }
                    Tab.Favorites -> FavoritesScreen(
                        accountVm,
                        onPlay = { vm.playFavorites(); nowPlayingOpen = true },
                        onGoToAccount = { tab = Tab.Account },
                    )
                    Tab.Playlists -> Placeholder(Icons.AutoMirrored.Outlined.PlaylistPlay, "Playlists", "Coming soon.")
                    Tab.Account -> {
                        val w by boostVm.wallet.collectAsStateWithLifecycle()
                        AccountScreen(
                            accountVm,
                            walletLabel = if (w.connected) "Wallet: ${w.alias ?: "Connected"}" else "Connect a Wallet",
                            onWallet = { boostVm.walletSheet.value = true },
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = nowPlayingOpen && ui.nowPlaying != null,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
        ) {
            ui.nowPlaying?.let { np ->
                val played by vm.history.collectAsStateWithLifecycle()
                val downloaded by Downloads.done.collectAsStateWithLifecycle()
                NowPlayingScreen(
                    np, ui,
                    downloaded = np.id in downloaded,
                    favorite = favoriteState(accountVm, np.id),
                    actions = { SongActions(accountVm, np, favoriteState(accountVm, np.id), onBoost = { boostVm.open(np) }) },
                    history = { close ->
                        HistorySheet(
                            accountVm, PlayHistory.past(played, np.id),
                            onBoost = { p -> close(); boostVm.open(p.toNowPlaying()) },
                            onAccount = { close(); nowPlayingOpen = false; tab = Tab.Account },
                            onDismiss = close,
                        )
                    },
                    onClose = { nowPlayingOpen = false },
                    onAccount = { nowPlayingOpen = false; tab = Tab.Account },
                    onToggle = vm::togglePlay,
                    onSkip = vm::skip,
                    onPrevious = vm::previous,
                    onSeek = vm::seekTo,
                )
            }
        }
    }
    BackHandler(enabled = nowPlayingOpen) { nowPlayingOpen = false }

    val acct by accountVm.account.collectAsStateWithLifecycle()
    val profile by accountVm.profile.collectAsStateWithLifecycle()
    BoostDialog(
        boostVm, signedIn = acct != null, profileName = profile?.name,
        onLogIn = { boostVm.close(); nowPlayingOpen = false; tab = Tab.Account },
    )
    // The wallet sheet opened from the Account tab, with no boost window behind it.
    val walletOpen by boostVm.walletSheet.collectAsStateWithLifecycle()
    val boostOpen by boostVm.target.collectAsStateWithLifecycle()
    if (walletOpen && boostOpen == null) WalletDialog(boostVm)
}

/**
 * Home (Reed, 2026-12-13): the radio first, as a card made from its own covers, then the radio's settings. More of
 * the app can join this tab later.
 */
@Composable
private fun HomeScreen(
    ui: PlayerUi,
    settings: RadioSettings.Settings,
    covers: List<String>,
    favoritesCount: Int,
    loggedIn: Boolean,
    onPlay: () -> Unit,
    onStart: (RadioSettings.Start) -> Unit,
    onTimes: (Int) -> Unit,
) {
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.ic_mark), contentDescription = null, modifier = Modifier.size(36.dp))
            Spacer(Modifier.width(10.dp))
            Text("OnlyBoosts", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(20.dp))
        RadioCard(ui, covers, radioLine(settings, favoritesCount), onPlay)
        ui.message?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(28.dp))
        Text("Radio Settings", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            if (ui.shufflingFavorites) "Shuffle Favorites is playing; these apply the next time the radio plays."
            else "A change is heard from the next song.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Text("Start From", style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RadioSettings.Start.entries.forEach { st ->
                val enabled = st != RadioSettings.Start.FAVORITES || favoritesCount > 0
                FilterChip(
                    selected = settings.start == st, enabled = enabled, onClick = { onStart(st) },
                    label = { Text(if (st.range != null) "Top 100, ${st.label}" else st.label) },
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        val favoritesOnly = settings.start == RadioSettings.Start.FAVORITES && favoritesCount > 0
        Text("How Often Favorites Play", style = MaterialTheme.typography.labelLarge)
        Text(
            "Compared with any other song on the radio.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RadioSettings.TIMES.forEach { n ->
                FilterChip(
                    selected = settings.favoriteTimes == n, enabled = favoritesCount > 0 && !favoritesOnly, onClick = { onTimes(n) },
                    label = { Text(if (n == 1) "Normal" else "${n}x") },
                )
            }
        }
        val note = when {
            !loggedIn -> "Log in on the Account tab to add your favorites to the radio."
            favoritesCount == 0 -> "Favorite songs to add them to the radio."
            favoritesOnly -> "With favorites only, every song is a favorite."
            else -> null
        }
        note?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** What the radio plays, in a line, for the card. */
internal fun radioLine(settings: RadioSettings.Settings, favoritesCount: Int): String {
    val pool = settings.start.pool
    return when {
        settings.start == RadioSettings.Start.FAVORITES && favoritesCount > 0 ->
            "Only your $favoritesCount favorite ${if (favoritesCount == 1) "song" else "songs"}, shuffled."
        settings.start == RadioSettings.Start.FAVORITES -> "The top 100 songs of the past year, shuffled, until you have favorites."
        favoritesCount > 0 -> "Your $favoritesCount favorite ${if (favoritesCount == 1) "song" else "songs"} and $pool, shuffled."
        else -> pool.replaceFirstChar { it.uppercase() } + ", shuffled. Press play and let it run."
    }
}

/** The radio, as a card made from its own covers: what it plays, what is playing, and one big button. */
@Composable
private fun RadioCard(ui: PlayerUi, covers: List<String>, line: String, onPlay: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().aspectRatio(1.2f).clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(listOf(Brand, BrandDd)))
            .clickable(onClick = onPlay),
    ) {
        if (covers.isNotEmpty()) {
            Column(Modifier.matchParentSize()) {
                repeat(2) { r ->
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        repeat(3) { c ->
                            val url = covers.getOrNull((r * 3 + c) % covers.size)
                            AsyncImage(url, contentDescription = null, modifier = Modifier.weight(1f).fillMaxHeight(), contentScale = ContentScale.Crop)
                        }
                    }
                }
            }
        }
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(0f to BrandDd.copy(alpha = 0.05f), 0.35f to BrandDd.copy(alpha = 0.35f), 0.7f to BrandDd.copy(alpha = 0.9f), 1f to BrandDd),
            ),
        )
        Column(Modifier.align(Alignment.BottomStart).padding(start = 20.dp, end = 100.dp, bottom = 20.dp)) {
            Text("RADIO", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.85f), letterSpacing = 2.sp, fontWeight = FontWeight.Bold)
            Text("OnlyBoosts Radio", style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(2.dp))
            Text(line, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.92f), maxLines = 3, overflow = TextOverflow.Ellipsis)
            ui.nowPlaying?.takeUnless { ui.shufflingFavorites }?.let { np ->
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.GraphicEq, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "${np.title} · ${np.artist}", style = MaterialTheme.typography.labelLarge, color = Color.White,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Box(
            Modifier.align(Alignment.BottomEnd).padding(20.dp).size(64.dp).clip(CircleShape).background(Color.White)
                .clickable(enabled = ui.connected && !ui.starting, onClick = onPlay),
            contentAlignment = Alignment.Center,
        ) {
            when {
                ui.starting -> CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp, color = BrandDd)
                ui.nowPlaying != null && !ui.shufflingFavorites ->
                    Icon(Icons.Filled.GraphicEq, contentDescription = "Now Playing", tint = BrandDd, modifier = Modifier.size(32.dp))
                else -> Icon(Icons.Filled.PlayArrow, contentDescription = "Play Radio", tint = BrandDd, modifier = Modifier.size(40.dp))
            }
        }
    }
}

@Composable
private fun Placeholder(icon: ImageVector, title: String, body: String) {
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.secondary)
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(body, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MiniPlayer(np: NowPlaying, ui: PlayerUi, onOpen: () -> Unit, onToggle: () -> Unit, onSkip: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
      Column {
        ui.durationMs?.let { d ->
            LinearProgressIndicator(
                progress = { (ui.positionMs.toFloat() / d).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                drawStopIndicator = {},
                gapSize = 0.dp,
            )
        }
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Artwork(np.artUrl, Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(np.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    np.artist, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            PlayPauseButton(ui, onToggle, size = 40)
            IconButton(onClick = onSkip) { Icon(Icons.Filled.SkipNext, contentDescription = "Skip") }
        }
      }
    }
}

@Composable
private fun NowPlayingScreen(
    np: NowPlaying,
    ui: PlayerUi,
    /** The song is on this phone (Downloaded Favorites). */
    downloaded: Boolean,
    favorite: HeartState,
    actions: @Composable () -> Unit,
    /** The Recently Played sheet; it calls its argument to close. */
    history: @Composable (close: () -> Unit) -> Unit,
    onClose: () -> Unit,
    onAccount: () -> Unit,
    onToggle: () -> Unit,
    onSkip: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    val tint = rememberArtTint(np.artUrl)
    // Now Playing is always dark: light status and navigation bar icons while it is open, whatever the phone's theme.
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(view) {
        val window = (view.context as? android.app.Activity)?.window
        val bars = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        val wasLight = bars?.isAppearanceLightStatusBars
        val wasLightNav = bars?.isAppearanceLightNavigationBars
        bars?.isAppearanceLightStatusBars = false
        bars?.isAppearanceLightNavigationBars = false
        onDispose {
            wasLight?.let { bars.isAppearanceLightStatusBars = it }
            wasLightNav?.let { bars.isAppearanceLightNavigationBars = it }
        }
    }
    val top by animateColorAsState(tint ?: NowPlayingBase, tween(600), label = "tint")
    var historyOpen by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val dismissPx = with(density) { 160.dp.toPx() }
    val scope = rememberCoroutineScope()
    val drag = remember { Animatable(0f) }
    // Swipe down to close, the way every music app's full player closes.
    val dragState = rememberDraggableState { delta -> scope.launch { drag.snapTo((drag.value + delta).coerceAtLeast(0f)) } }
    MaterialTheme(colorScheme = NowPlayingColors, typography = MaterialTheme.typography) {
    Surface(
        Modifier.fillMaxSize()
            .offset { IntOffset(0, drag.value.roundToInt()) }
            .draggable(
                dragState, Orientation.Vertical,
                onDragStopped = { velocity ->
                    if (drag.value > dismissPx || velocity > 2500f) onClose() else drag.animateTo(0f)
                },
            ),
        color = NowPlayingBase,
    ) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(top, NowPlayingBase))))
        Column(
            Modifier.fillMaxSize().statusBarsPadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Close")
                }
                Spacer(Modifier.weight(1f))
                Text("OnlyBoosts Radio", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { historyOpen = true }) {
                    Icon(Icons.Outlined.History, contentDescription = "Recently Played")
                }
            }
            Spacer(Modifier.height(16.dp))
            // The art takes what room is left, so the controls and the buttons under them never get squeezed.
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Artwork(
                    np.artUrl,
                    Modifier.aspectRatio(1f, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(16.dp)),
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(np.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(np.artist, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (np.album.isNotBlank() && np.album != np.title) {
                Text(np.album, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (downloaded) {
                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.DownloadDone, contentDescription = null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(4.dp))
                    Text("On this phone", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
            Spacer(Modifier.height(8.dp))
            figuresLine(np)?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.SemiBold)
            }
            // Why this song: a favorite, For You, or its place on the chart (Reed, 2026-12-14).
            PickReason.line(np.reason, np.rank, np.rankRange)?.let { line ->
                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    val icon = when (np.reason) {
                        PickReason.FAVORITE -> Icons.Filled.Favorite
                        PickReason.FOR_YOU -> Icons.Outlined.AutoAwesome
                        else -> Icons.Outlined.Leaderboard
                    }
                    Icon(icon, contentDescription = null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(4.dp))
                    Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.height(8.dp))
            SeekBar(ui, onSeek)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onPrevious, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", modifier = Modifier.size(36.dp))
                }
                Spacer(Modifier.width(16.dp))
                PlayPauseButton(ui, onToggle, size = 72)
                Spacer(Modifier.width(16.dp))
                IconButton(onClick = onSkip, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Filled.SkipNext, contentDescription = "Skip", modifier = Modifier.size(36.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
            // A fixed slot for messages, right above the buttons that make them, so one appearing never moves anything else.
            Box(Modifier.fillMaxWidth().height(36.dp), contentAlignment = Alignment.Center) {
                favorite.message?.let {
                    val toAccount = when (it) {
                        AccountViewModel.NEEDS_LOGIN -> "Log In"
                        AccountViewModel.NEEDS_WRITING -> "Open Account"
                        else -> null
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(it, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (toAccount != null) TextButton(onClick = onAccount, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text(toAccount) }
                    }
                }
            }
            actions()
            Spacer(Modifier.height(16.dp))
        }
        if (historyOpen) history { historyOpen = false }
    }
    }
}

@Composable
private fun SeekBar(ui: PlayerUi, onSeek: (Long) -> Unit) {
    val duration = ui.durationMs
    if (duration == null) {
        Text("Live", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
        return
    }
    // While dragging, the thumb follows the finger; the song only jumps on release.
    var dragging by remember { mutableStateOf<Float?>(null) }
    val fraction = dragging ?: (ui.positionMs.toFloat() / duration).coerceIn(0f, 1f)
    Column(Modifier.fillMaxWidth()) {
        Slider(
            value = fraction,
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { onSeek((it * duration).toLong()) }
                dragging = null
            },
        )
        Row(Modifier.fillMaxWidth()) {
            val shown = (fraction * duration).toLong()
            Text(formatTime(shown), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text("-" + formatTime(duration - shown), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun formatTime(ms: Long): String {
    val total = (ms.coerceAtLeast(0) / 1000)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

@Composable
private fun PlayPauseButton(ui: PlayerUi, onToggle: () -> Unit, size: Int) {
    val active = ui.isPlaying || ui.buffering
    IconButton(onClick = onToggle, modifier = Modifier.size(size.dp)) {
        if (ui.buffering) {
            CircularProgressIndicator(Modifier.size((size * 0.55).dp), strokeWidth = 2.dp)
        } else {
            Icon(
                if (active) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (active) "Pause" else "Play",
                modifier = Modifier.size((size * 0.6).dp),
            )
        }
    }
}

@Composable
private fun Artwork(url: String?, modifier: Modifier) {
    Box(modifier.background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.ic_mark), contentDescription = null, modifier = Modifier.fillMaxSize(0.4f))
        if (url != null) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

/** The three figures, always in this order: sats, boosts, boosters. */
private fun figuresLine(np: NowPlaying): String? {
    val sats = np.sats ?: return null
    fun n(v: Long, one: String, many: String) = "%,d %s".format(v, if (v == 1L) one else many)
    return listOf(
        n(sats, "sat", "sats"),
        n((np.boosts ?: 0).toLong(), "boost", "boosts"),
        n((np.boosters ?: 0).toLong(), "booster", "boosters"),
    ).joinToString("  ·  ")
}

/** The heart on Now Playing. */
data class HeartState(val visible: Boolean, val enabled: Boolean, val on: Boolean, val busy: Boolean, val message: String?)

@Composable
private fun favoriteState(vm: AccountViewModel, songId: String): HeartState {
    val account by vm.account.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val writing by vm.writing.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    // Read so this recomposes when they change.
    account; favorites
    return HeartState(
        visible = writing && account != null,
        enabled = vm.canFavorite(),
        on = vm.isFavorite(songId),
        busy = busy,
        message = message,
    )
}

/** The writer's questions: nothing is saved until the member answers. */
@Composable
fun FavoriteCards(vm: AccountViewModel) {
    val also by vm.alsoUnfavorite.collectAsStateWithLifecycle()
    also?.let { a ->
        AlertDialog(
            onDismissRequest = { vm.answerAlsoUnfavorite(null) },
            title = { Text("Remove From Favorites Too?") },
            text = {
                Text(
                    "${a.what} is in your Favorites. Don't Recommend keeps it out of recommendations, but a favorite " +
                        "still plays. Remove it from your Favorites as well?",
                )
            },
            confirmButton = { TextButton(onClick = { vm.answerAlsoUnfavorite(true) }) { Text("Remove From Favorites Too") } },
            dismissButton = { TextButton(onClick = { vm.answerAlsoUnfavorite(false) }) { Text("Keep In Favorites") } },
        )
    }
    val listCard by vm.listCard.collectAsStateWithLifecycle()
    listCard?.let { c ->
        val name = if (c.dTag == social.onlyboosts.app.dontrecommend.PrivateListWriter.DONT_RECOMMEND) "Don't Recommend" else "Play Less Often"
        AlertDialog(
            onDismissRequest = { vm.answerListCard(false) },
            title = { Text("Your $name List Got Smaller") },
            text = {
                Text(
                    "Since this phone last saw it, your $name list went from ${c.from} to ${c.to} entries. If you or " +
                        "another app removed them, keep the list as it is now. If not, choose Not Now and nothing is saved.",
                )
            },
            confirmButton = { TextButton(onClick = { vm.answerListCard(true) }) { Text("Keep ${c.to}") } },
            dismissButton = { TextButton(onClick = { vm.answerListCard(false) }) { Text("Not Now") } },
        )
    }
    val card by vm.card.collectAsStateWithLifecycle()
    when (val c = card) {
        null -> {}
        is FavoriteCard.Shrunk -> AlertDialog(
            onDismissRequest = { vm.answerCard(false) },
            title = { Text("Your Favorites List Got Smaller") },
            text = {
                Text(
                    "Your list holds ${c.info.to} favorites now, down from ${c.info.from}" +
                        (if (c.info.reference == null) " (the most this phone has seen)" else "") +
                        ". Another app may have overwritten it. Nothing will be saved on top of it until you decide. " +
                        "Putting an earlier version back is coming to the app; for now it can be done on onlyboosts.social.",
                )
            },
            confirmButton = { TextButton(onClick = { vm.answerCard(true) }) { Text("Keep ${c.info.to}") } },
            dismissButton = { TextButton(onClick = { vm.answerCard(false) }) { Text("Not Now") } },
        )
        is FavoriteCard.Uncheckable -> AlertDialog(
            onDismissRequest = { vm.answerCard(false) },
            title = { Text("Your Favorites List Changed Elsewhere") },
            text = {
                Text(
                    "Your list changed in a way this phone can't check, because its private part can't be opened here. " +
                        "Nothing will be saved on top of it until you decide.",
                )
            },
            confirmButton = { TextButton(onClick = { vm.answerCard(true) }) { Text("Keep It") } },
            dismissButton = { TextButton(onClick = { vm.answerCard(false) }) { Text("Not Now") } },
        )
        is FavoriteCard.NeedsMode -> AlertDialog(
            onDismissRequest = { vm.answerCard(false) },
            title = { Text("Public Or Private") },
            text = {
                Text(
                    "Your list doesn't say whether it is public or private. Public favorites can be seen by anyone; " +
                        "private ones are encrypted so only you can read them.",
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { vm.answerCard(true, "public") }) { Text("Public") }
                    TextButton(onClick = { vm.answerCard(true, "private") }) { Text("Private") }
                }
            },
            dismissButton = { TextButton(onClick = { vm.answerCard(false) }) { Text("Not Now") } },
        )
    }
}

private val NowPlayingBase = Color(0xFF0E1114)

/** Now Playing is dark whatever the system theme, with the artwork's color behind it. */
private val NowPlayingColors = darkColorScheme(
    primary = Color(0xFF4CC9F5),
    onPrimary = Color(0xFF00283A),
    secondary = Color(0xFF8AD8F7),
    background = NowPlayingBase,
    surface = NowPlayingBase,
    onBackground = Color(0xFFF2F5F7),
    onSurface = Color(0xFFF2F5F7),
    onSurfaceVariant = Color(0xFFB5BEC7),
    surfaceVariant = Color(0xFF2A3138),
)

/** A dark color from the artwork, or null until it is known. */
@Composable
private fun rememberArtTint(url: String?): Color? {
    val context = LocalContext.current
    var color by remember(url) { mutableStateOf<Color?>(null) }
    LaunchedEffect(url) {
        if (url == null) return@LaunchedEffect
        val bitmap = (SingletonImageLoader.get(context).execute(ArtCache.tintRequest(context, url)) as? SuccessResult)?.image?.toBitmap() ?: return@LaunchedEffect
        val palette = withContext(Dispatchers.Default) { Palette.from(bitmap).generate() }
        val swatch = palette.darkVibrantSwatch ?: palette.vibrantSwatch ?: palette.darkMutedSwatch ?: palette.dominantSwatch
        color = swatch?.let { lerp(Color(it.rgb), NowPlayingBase, 0.45f) }
    }
    return color
}

/**
 * The last songs that played, newest first, each with Favorite and Boost only (Reed, 2026-12-13). Don't Recommend
 * and Play Less Often stay on the song playing now.
 */
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistorySheet(
    vm: AccountViewModel,
    songs: List<Played>,
    onBoost: (Played) -> Unit,
    onAccount: () -> Unit,
    onDismiss: () -> Unit,
) {
    val lists by vm.lists.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    lists; pending; favorites // read so the hearts follow the list and the taps still saving
    // Opens all the way: ten rows fit, and half a list would hide the older songs.
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text(
                "Recently Played", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 8.dp, bottom = 8.dp),
            )
            message?.let {
                val toAccount = when (it) {
                    AccountViewModel.NEEDS_LOGIN -> "Log In"
                    AccountViewModel.NEEDS_WRITING -> "Open Account"
                    else -> null
                }
                Row(Modifier.padding(start = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f, fill = false))
                    if (toAccount != null) TextButton(onClick = onAccount, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text(toAccount) }
                }
            }
            if (songs.isEmpty()) {
                Text(
                    "The songs you play will show up here.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(8.dp),
                )
            }
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (p in songs) {
                    val fav = vm.isFavorite(p.id)
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp, horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Artwork(p.artUrl, Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(p.artist, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { vm.toggleFavorite(p.id) }) {
                            Icon(
                                if (fav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                contentDescription = if (fav) "Remove ${p.title} from Favorites" else "Favorite ${p.title}",
                                tint = if (fav) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        IconButton(onClick = { onBoost(p) }) {
                            Icon(Icons.Outlined.Bolt, contentDescription = "Boost ${p.title}")
                        }
                    }
                }
            }
        }
    }
}

/**
 * The four things a listener does all the time, side by side under the play controls, all the same size
 * (Reed, 2026-12-12): Don't Recommend, Play Less Often, Favorite and Boost. Songs only.
 */
@Composable
private fun SongActions(vm: AccountViewModel, np: NowPlaying, heart: HeartState, onBoost: () -> Unit) {
    val lists by vm.lists.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    lists; pending // read so the buttons follow the lists and the taps still saving
    val dont = vm.isDontRecommended(np.id)
    val less = vm.isLessOften(np.id)
    val fav = vm.isFavorite(np.id)
    // Labels never change and always show: two lines each, so every button is the same size.
    Row(Modifier.fillMaxWidth()) {
        ActionButton(if (dont) Icons.Filled.Block else Icons.Outlined.Block, "Don't\nRecommend", dont, Modifier.weight(1f)) {
            vm.dontRecommend(np.id, np.title)
        }
        ActionButton(if (less) Icons.Filled.Snooze else Icons.Outlined.Snooze, "Play Less\nOften", less, Modifier.weight(1f)) {
            vm.playLessOften(np.id)
        }
        ActionButton(if (fav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, "Favorite\n", fav, Modifier.weight(1f)) {
            vm.toggleFavorite(np.id)
        }
        ActionButton(Icons.Outlined.Bolt, "Boost\n", false, Modifier.weight(1f), onClick = onBoost)
    }
}

@Composable
private fun ActionButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(56.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .background(if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label.replace('\n', ' ').trim(), tint = color, modifier = Modifier.size(30.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            label, style = MaterialTheme.typography.labelMedium, color = color, textAlign = TextAlign.Center,
            minLines = 2, maxLines = 2, softWrap = false,
        )
    }
}
