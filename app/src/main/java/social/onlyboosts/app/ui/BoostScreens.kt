package social.onlyboosts.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import social.onlyboosts.app.account.AccountStore
import social.onlyboosts.app.account.Signers
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.delay
import social.onlyboosts.app.boost.BoostAmounts
import social.onlyboosts.app.boost.BoostFigures
import social.onlyboosts.app.boost.BoostPhase
import social.onlyboosts.app.boost.BoostRules
import social.onlyboosts.app.boost.BoostSession
import social.onlyboosts.app.boost.BoostState
import social.onlyboosts.app.boost.Leg
import social.onlyboosts.app.boost.LegStatus
import social.onlyboosts.app.boost.NoteRoute
import social.onlyboosts.app.boost.ShareState
import kotlin.random.Random

private fun fmt(n: Long) = BoostRules.fmt(n)

/**
 * The boost window: the website's boost modal (ExternalBoostModal), written for Android. It stays on screen
 * from the press until the booster is done: the form, then the splits ticking off one by one, then the note.
 */
@Composable
fun BoostDialog(vm: BoostViewModel, signedIn: Boolean, profileName: String?, onLogIn: () -> Unit) {
    val target by vm.target.collectAsStateWithLifecycle()
    val t = target ?: return
    val session by vm.session.collectAsStateWithLifecycle()
    val s = session
    // Closing while it pays just closes (a tester's report, Reed 2027-01-01): the payments keep going, and the status
    // line on the player and over the tabs ([BoostStatusPill]) shows how far it got and opens it again.
    val close = { vm.close() }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        OnlyBoostsTheme {
            Surface(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 24.dp).imePadding(),
                shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface,
            ) {
                Box {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("⚡ Boost song", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            TextButton(onClick = close) { Text("✕", fontSize = 18.sp) }
                        }
                        Spacer(Modifier.height(6.dp))
                        Subject(t)
                        Spacer(Modifier.height(14.dp))
                        if (s == null) FormPhase(vm, signedIn, profileName, onLogIn) else ProgressPhase(s, onDone = { vm.close() })
                    }
                    if (s != null) Confetti(s)
                }
            }
        }
    }
    val walletOpen by vm.walletSheet.collectAsStateWithLifecycle()
    if (walletOpen) WalletDialog(vm)
}

// ── The status line, while the boost window is closed ───────────────────────────────────────────────────────

/** What the status line says, and whether the boost went through whole (it then closes itself). */
data class BoostStatus(val text: String, val sending: Boolean, val whole: Boolean)

/**
 * The line for a boost whose window is closed: still paying, finished whole, or finished with something for the
 * booster to see (a split that failed or isn't confirmed, an invoice to pay, a note that didn't post). Null in the form.
 */
internal fun boostStatus(s: BoostState, paying: Boolean, notePosts: Boolean, recovered: Boolean): BoostStatus? {
    val f = BoostFigures(s)
    if (paying) return BoostStatus(if (f.activeCount > 0) "Sending your boost: ${f.paidCount} of ${f.activeCount} paid" else "Sending your boost…", sending = true, whole = false)
    if (s.phase != BoostPhase.DONE) return null
    val paidWhole = !recovered && f.allPaid && !f.stillChecking
    return when {
        paidWhole && (!notePosts || s.shareState == ShareState.SHARED) -> BoostStatus("Boost sent", sending = false, whole = true)
        paidWhole && s.shareState != ShareState.ERROR && (s.shareState == ShareState.SIGNING || !s.watchSettled) ->
            BoostStatus("Boost paid. Posting it…", sending = true, whole = false)
        f.stillChecking -> BoostStatus("Checking your boost with your wallet…", sending = true, whole = false)
        else -> BoostStatus("Your boost needs a look. Tap to see it.", sending = false, whole = false)
    }
}

/** The status of the boost in progress while its window is closed; null when there is none or the window is open. */
@Composable
fun rememberBoostStatus(vm: BoostViewModel): BoostStatus? {
    val session by vm.session.collectAsStateWithLifecycle()
    val open by vm.target.collectAsStateWithLifecycle()
    val s = session ?: return null
    val st by s.state.collectAsStateWithLifecycle()
    val status = boostStatus(st, s.paying(), s.noteRoute != NoteRoute.NONE, s.recovered)
    // A boost that went through whole says so for a moment, then closes itself as Done would; anything else waits
    // for the booster to open it.
    LaunchedEffect(s, status?.whole, open) {
        if (status?.whole == true && open == null) {
            delay(BOOST_SENT_SHOWS_MS)
            if (vm.target.value == null && Boosts.active.value === s) Boosts.dismiss()
        }
    }
    return status.takeIf { open == null }
}

private const val BOOST_SENT_SHOWS_MS = 6_000L

/** The status line itself: a tap opens the boost. */
@Composable
fun BoostStatusPill(status: BoostStatus, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClickLabel = "Open the boost", onClick = onOpen).padding(horizontal = 14.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (status.sending) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
        else Text("⚡", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.width(8.dp))
        Text(status.text, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Subject(t: BoostTarget) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
    ) {
        Text("♪ ${t.title}${if (t.artist.isNotEmpty()) " - ${t.artist}" else ""}", fontWeight = FontWeight.SemiBold)
        if (t.album.isNotEmpty() && t.album != t.title) Text(t.album, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ── The form ────────────────────────────────────────────────────────────────────────────────────────────────

@Composable
private fun FormPhase(vm: BoostViewModel, signedIn: Boolean, profileName: String?, onLogIn: () -> Unit) {
    val splits by vm.splits.collectAsStateWithLifecycle()
    when (val sp = splits) {
        // The form shows at once; only its Boost button waits for the splits (a tester's report, Reed 2027-01-01).
        SplitsState.Loading, is SplitsState.Ready -> Form(vm, sp, signedIn, profileName, onLogIn)
        is SplitsState.None -> {
            Muted("This song doesn’t have a Podcasting 2.0 value block, so there’s no split to boost to.")
            sp.reason?.let { Muted("OnlyBoosts said: $it.") }
            Spacer(Modifier.height(10.dp)); OutlinedButton(onClick = { vm.close() }, Modifier.fillMaxWidth()) { Text("Close") }
        }
        is SplitsState.Failed -> {
            Muted(sp.message)
            Spacer(Modifier.height(10.dp)); OutlinedButton(onClick = { vm.retrySplits() }, Modifier.fillMaxWidth()) { Text("Try again") }
        }
    }
}

@Composable
/** [sp] is Loading or Ready: while it loads, everything can be filled in and only the Boost button waits. */
private fun Form(vm: BoostViewModel, sp: SplitsState, signedIn: Boolean, profileName: String?, onLogIn: () -> Unit) {
    val ready = sp as? SplitsState.Ready
    val amounts by vm.amounts.collectAsStateWithLifecycle()
    val wallet by vm.wallet.collectAsStateWithLifecycle()
    val awaiting by vm.awaitingWallet.collectAsStateWithLifecycle()
    val error by vm.formError.collectAsStateWithLifecycle()
    var amount by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    // The default boost message from Settings starts the box; the member can change or delete it (Reed, 2026-12-19).
    var message by rememberSaveable(stateSaver = androidx.compose.ui.text.input.TextFieldValue.Saver) {
        val text = social.onlyboosts.app.boost.DefaultBoostMessage.load(context)
        mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(text, androidx.compose.ui.text.TextRange(text.length)))
    }
    // The people picked into the message: the field shows @label, and the boost sends nostr:npub1… (MentionField.kt).
    val mentions = rememberSaveable(saver = MentionMapSaver) { social.onlyboosts.app.boost.Mentions.MentionMap() }
    var anonymous by rememberSaveable { mutableStateOf(false) }
    var fromName by rememberSaveable { mutableStateOf("") }
    var privateBoost by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    val usingProfile = signedIn && !anonymous

    Row(verticalAlignment = Alignment.CenterVertically) {
        Label("Amount (sats)", Modifier.weight(1f))
        if (signedIn && !editing) Text("Edit", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
            textDecoration = TextDecoration.Underline, modifier = Modifier.clickable { editing = true }.padding(4.dp))
    }
    if (editing) AmountEditor(amounts, onCancel = { editing = false }, onSave = { list -> vm.saveAmounts(list).also { if (it == null) editing = false } })
    else FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Little numbers that everybody knows are sat totals (Reed, 2026-12-12). The picked one is filled.
        for (n in amounts) {
            val on = amount == n.toString()
            Text(
                fmt(n),
                fontWeight = FontWeight.SemiBold,
                color = if (on) Color.White else MaterialTheme.colorScheme.primary,
                textDecoration = if (on) null else TextDecoration.Underline,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(if (on) BrandDd else Color.Transparent)
                    .clickable { amount = n.toString(); vm.formError.value = "" }.padding(horizontal = 6.dp, vertical = 3.dp),
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = amount, onValueChange = { v -> amount = v.filter { it.isDigit() }.take(9) },
        placeholder = { Text("Or type any amount") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )

    if (signedIn) {
        Spacer(Modifier.height(14.dp)); Label("Boost as")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice(profileName?.takeIf { it.isNotBlank() } ?: "Your npub", !anonymous, Modifier.weight(1f)) { anonymous = false }
            Choice("Anon", anonymous, Modifier.weight(1f)) { anonymous = true }
        }
    }
    if (!usingProfile) {
        Spacer(Modifier.height(14.dp)); Label("From")
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = fromName, onValueChange = { fromName = it.take(BoostRules.MAX_SENDER_NAME_CHARS) },
                placeholder = { Text(social.onlyboosts.app.boost.Boostagram.DEFAULT_SENDER_NAME) }, singleLine = true,
                modifier = Modifier.weight(1f),
            )
            if (!signedIn) {
                Text("or", Modifier.padding(horizontal = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = onLogIn) { Text("Log in") }
            }
        }
        Muted("Left blank, boosts are sent as “${social.onlyboosts.app.boost.Boostagram.DEFAULT_SENDER_NAME}”.")
    }

    Spacer(Modifier.height(14.dp)); Label("Message (optional)")
    MentionMessageField(
        message, onValueChange = { message = it }, map = mentions,
        placeholder = "Say something to the artist (rides along with the boost). Type @ to mention someone.",
    )

    if (usingProfile) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { privateBoost = !privateBoost }) {
            Checkbox(checked = privateBoost, onCheckedChange = { privateBoost = it })
            Column { Text("Private Boost", fontWeight = FontWeight.SemiBold); Muted("Do not share to nostr.") }
        }
    } else {
        // The app has no OnlyBoosts-signed note yet (a later build), so a boost without the member's own account
        // posts nothing. Said before the press, never discovered after it.
        Spacer(Modifier.height(8.dp))
        Muted(if (signedIn) "Boosting as Anon posts nothing to Nostr, so this boost stays out of the OnlyBoosts feeds and totals. Your sats and your message still reach the artist."
              else "Without a Nostr login nothing is posted to Nostr, so this boost stays out of the OnlyBoosts feeds and totals. Your sats and your message still reach the artist.")
    }

    val nodes = ready?.splits?.recipients?.filter { it.type == "node" }.orEmpty()
    if (ready != null && wallet.connected && wallet.keysend == "no" && nodes.isNotEmpty()) {
        val share = nodes.sumOf { it.splitWeight } / ready.splits.totalWeight
        Spacer(Modifier.height(8.dp))
        Warn(if (nodes.size == ready.splits.recipients.size) "Your wallet can’t pay these splits: they all go to node addresses, which need a wallet that can keysend, such as your own node or Alby Hub. Nothing would be sent."
             else "Your wallet can’t pay ${nodes.size} of ${ready.splits.recipients.size} splits (${if (share >= 0.995) 99 else maxOf(1, Math.round(share * 100).toInt())}% of this boost): they go to node addresses, which need a wallet that can keysend, such as your own node or Alby Hub. The rest will be sent.")
    }
    if (error.isNotEmpty()) { Spacer(Modifier.height(8.dp)); Text(error, color = MaterialTheme.colorScheme.error) }
    Spacer(Modifier.height(14.dp))
    Button(
        // The expanded message, never the field: a note that still says @name mentions nobody (docs/mentions.md).
        onClick = { vm.press(BoostForm(amount.toLongOrNull() ?: 0, mentions.expand(message.text), anonymous, fromName, privateBoost)) },
        enabled = ready != null,
        modifier = Modifier.fillMaxWidth().height(50.dp),
        colors = ButtonDefaults.buttonColors(containerColor = BrandDd, contentColor = Color.White),
    ) {
        if (ready == null) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
            Spacer(Modifier.width(10.dp)); Text("Finding who this boost pays…")
        } else Text("⚡ Boost song", fontWeight = FontWeight.Bold)
    }
    if (!wallet.connected) {
        Spacer(Modifier.height(6.dp))
        Muted(if (awaiting) "Waiting for a wallet. Connect one and this boost sends itself." else "No wallet connected yet. We’ll ask for one when you press Boost.")
    } else {
        Spacer(Modifier.height(6.dp))
        Muted("Paying from ${wallet.alias ?: "your connected wallet"}.")
    }
}

@Composable
private fun AmountEditor(current: List<Long>, onCancel: () -> Unit, onSave: (List<Long>) -> String?) {
    var draft by remember { mutableStateOf(current) }
    var add by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    fun doAdd() {
        when (val r = BoostAmounts.add(draft, add)) {
            is BoostAmounts.Added -> { draft = r.amounts; add = ""; err = "" }
            is BoostAmounts.Refused -> err = r.error
        }
    }
    Column(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)).padding(12.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (n in draft) Row(
                Modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.secondaryContainer).padding(start = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(fmt(n), fontWeight = FontWeight.SemiBold)
                Text("×", Modifier.clickable { draft = draft - n; err = "" }.padding(horizontal = 8.dp, vertical = 4.dp))
            }
            if (draft.isEmpty()) Muted("No amounts. Add one below.")
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = add, onValueChange = { v -> add = v.filter { it.isDigit() }.take(9); err = "" },
                placeholder = { Text("Add an amount") }, singleLine = true, modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { doAdd() }),
            )
            Spacer(Modifier.width(8.dp)); OutlinedButton(onClick = { doAdd() }) { Text("Add") }
        }
        if (err.isNotEmpty()) Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { draft = BoostAmounts.DEFAULTS; add = ""; err = "" }) { Text("Use the defaults") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onCancel) { Text("Cancel") }
            TextButton(onClick = {
                if (BoostAmounts.clean(draft) == null) err = "Add at least one amount." else onSave(draft)?.let { err = it }
            }) { Text("Save") }
        }
    }
}

// ── Sending and done ────────────────────────────────────────────────────────────────────────────────────────

@Composable
private fun ProgressPhase(session: BoostSession, onDone: () -> Unit) {
    val s by session.state.collectAsStateWithLifecycle()
    val f = BoostFigures(s)
    var tick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(s.phase, s.checking.isNotEmpty()) { while (true) { tick = System.currentTimeMillis(); delay(1000) } }
    var checkStart by remember { mutableLongStateOf(0L) }
    LaunchedEffect(s.checking.isNotEmpty()) { checkStart = if (s.checking.isNotEmpty()) System.currentTimeMillis() else 0L }

    if (session.recovered) {
        Text("Your last boost", fontWeight = FontWeight.Bold)
        Muted("The app closed while this boost was being sent. Here is where each split stood; any that were going out are being checked with your wallet. Nothing will be sent again.")
        Spacer(Modifier.height(8.dp))
    }
    if (s.phase == BoostPhase.SENDING) {
        Text("Sending your boost", fontWeight = FontWeight.Bold)
        Muted("Keep this window open.")
        val paying = s.legs.firstOrNull { it?.status == LegStatus.PAYING }
        val note = paying?.startedAt?.let { BoostSession.payStageText((tick - it) / 1000, paying.recipient.name.ifEmpty { paying.recipient.address }) }
        if (note != null) { Spacer(Modifier.height(4.dp)); Muted(note) }
    }
    if (f.allPaid) Text("⚡ Boost delivered!", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
    if (f.allSent) Text("⚡ Boost sent!", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
    if (s.phase == BoostPhase.DONE && !f.allPaid && !f.allSent) Text(summaryLine(session, s, f), fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(10.dp))

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        f.visible.forEachIndexed { n, (i, leg) ->
            if (n > 0) HorizontalDivider()
            LegRow(session, s, i, leg, f.unconfirmedCounted)
        }
    }

    val route = session.noteRouteValue()
    if (s.phase == BoostPhase.DONE && f.stillChecking) {
        Spacer(Modifier.height(8.dp))
        Muted(BoostSession.checkStageText(if (checkStart > 0) (tick - checkStart) / 1000 else 0) + if (route != NoteRoute.NONE) " The Nostr note waits for this." else "")
    }
    if (session.canAttest()) {
        Spacer(Modifier.height(10.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.secondaryContainer).padding(12.dp)) {
            Text(if (f.unconfirmedCount == 1L) "Your wallet never confirmed this payment, so it has not been posted. Open your wallet and check: if the payment is there, you can post it."
                 else "Your wallet never confirmed these ${f.unconfirmedCount} payments, so they have not been posted. Open your wallet and check: if all ${f.unconfirmedCount} are there, you can post them.",
                style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { session.attest() }, Modifier.fillMaxWidth()) { Text(session.attestLabel()) }
        }
    }
    if (s.phase == BoostPhase.DONE && route != NoteRoute.NONE && f.landedSats > 0 && !f.stillChecking) {
        Spacer(Modifier.height(12.dp))
        ShareBlock(session, s, f)
    }
    if (s.phase == BoostPhase.DONE && route == NoteRoute.NONE && f.paidSats > 0 && !f.stillChecking) {
        Spacer(Modifier.height(12.dp))
        Muted("Nothing was posted to Nostr. Your sats and your message reached the artist, and this boost stays out of the OnlyBoosts feeds and totals.")
    }
    if (s.phase == BoostPhase.DONE) {
        Spacer(Modifier.height(14.dp))
        OutlinedButton(onClick = onDone, Modifier.fillMaxWidth()) { Text("Done") }
    }
}

private fun summaryLine(session: BoostSession, s: BoostState, f: BoostFigures): String {
    val repayable = s.legs.indices.count { session.canRetry(it) }
    val qrOpen = s.legs.count { it?.status == LegStatus.FAILED && it.qr != null }
    val unpayable = f.visible.count { (_, l) -> l.status == LegStatus.FAILED && l.qr == null && l.unpayable != null }
    var onlyUnpayable = false
    val tail = when {
        f.stillChecking -> if (s.checking.size == 1) "Still confirming the last one." else "Still confirming the rest."
        repayable > 0 -> "Retry any that were declined."
        qrOpen > 0 -> "Pay the open invoice below to finish it."
        f.unconfirmedCount > 0 -> "Check your wallet before sending anything again; this may already have gone through."
        unpayable > 0 -> { onlyUnpayable = true; if (unpayable == 1) "One recipient could not take the payment; the reason is below." else "Some recipients could not take the payment; the reasons are below." }
        else -> "Check your wallet for the rest."
    }
    return when {
        f.landedCount == 0L -> if (onlyUnpayable) "Nothing was sent. $tail" else "Nothing confirmed yet. $tail"
        f.stillChecking -> "${f.paidCount - s.legs.count { it?.status == LegStatus.PAID && it.selfReported }} of ${f.activeCount} splits confirmed. $tail"
        else -> "${f.landedCount} of ${f.activeCount} splits sent. $tail"
    }
}

@Composable
private fun LegRow(session: BoostSession, s: BoostState, i: Int, leg: Leg, counted: Boolean) {
    val locked = s.shareState == ShareState.SHARED || s.shareState == ShareState.SIGNING
    val checking = i in s.checking
    val done = s.phase == BoostPhase.DONE
    val repayable = done && session.canRetry(i)
    val checkable = done && leg.status == LegStatus.UNCERTAIN && leg.paymentHash != null && !checking
    val calm = leg.status == LegStatus.UNCERTAIN && counted && !checking
    val showError = !checking && !calm && (leg.status == LegStatus.FAILED || leg.status == LegStatus.UNCERTAIN) && leg.error != null
    val stuck = done && leg.status == LegStatus.FAILED && leg.qr == null && i in s.retried && !locked && !checking
    val invoiceable = leg.recipient.type == "lnaddress"
    val canQr = stuck && invoiceable && !leg.noInvoice && leg.unpayable == null
    val qrBusy = i in s.qrBusy
    Column(Modifier.padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                when {
                    leg.status == LegStatus.PAID -> Text("✓", color = Color(0xFF2E9E5B), fontWeight = FontWeight.Bold)
                    leg.status == LegStatus.FAILED -> Text("✕", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                    leg.status == LegStatus.UNCERTAIN && checking -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    leg.status == LegStatus.UNCERTAIN && calm -> Text("✓", color = Color(0xFF2E9E5B), fontWeight = FontWeight.Bold)
                    leg.status == LegStatus.UNCERTAIN -> Text("!", color = Color(0xFFC98A00), fontWeight = FontWeight.Bold)
                    leg.status == LegStatus.PAYING -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    else -> Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.outlineVariant))
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(leg.recipient.name.ifEmpty { leg.recipient.address.ifEmpty { "Recipient" } }, Modifier.weight(1f), maxLines = 1,
                color = if (leg.status == LegStatus.PENDING) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            Text("${fmt(leg.sats)} sats", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                checking -> Text("  Checking…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                repayable || checkable -> TextButton(
                    onClick = { if (repayable) session.retry(i) else session.check(i) }, enabled = !locked && !qrBusy,
                ) { Text(if (repayable) "Retry" else "Check again") }
            }
        }
        if (showError) Text(leg.error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 30.dp))
        if (calm) Text("Sent. Your wallet has not confirmed this one yet; it still counts toward your boost.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 30.dp))
        if (leg.status == LegStatus.PAID && leg.selfReported) Text("You marked this paid from another wallet.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 30.dp))
        if (canQr) {
            OutlinedButton(onClick = { if (!qrBusy) session.requestQr(i) }, enabled = !qrBusy, modifier = Modifier.padding(start = 30.dp, top = 4.dp)) {
                Text(if (qrBusy) "Getting an invoice…" else "Pay this split from another wallet")
            }
            if (!qrBusy && leg.qrError != null) Text("Couldn’t get an invoice for another wallet. ${leg.qrError}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(start = 30.dp))
        }
        if (stuck && !canQr && !invoiceable) Muted("This split pays a Lightning node directly, so there is no invoice another wallet could pay.", Modifier.padding(start = 30.dp))
        if (stuck && !canQr && invoiceable && leg.unpayable == null) Muted("The recipient’s side would not issue an invoice, so another wallet would get the same answer.", Modifier.padding(start = 30.dp))
        if (leg.qr != null && leg.status == LegStatus.FAILED) QrPanel(session, i, leg, locked)
    }
}

@Composable
private fun QrPanel(session: BoostSession, i: Int, leg: Leg, locked: Boolean) {
    val qr = leg.qr ?: return
    val context = LocalContext.current
    val watching by session.qrWatching.collectAsStateWithLifecycle()
    if (locked) { Muted("Your note is going out without this split, so this invoice is withdrawn. Don’t pay it now.", Modifier.padding(start = 30.dp)); return }
    val watchable = qr.paymentHash != null && qr.verifyUrl?.startsWith("https://", true) == true
    val isWatching = i in watching
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(2000); copied = false } }
    Column(
        Modifier.padding(start = 30.dp, top = 6.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)).padding(10.dp),
    ) {
        Text("Scan this with another Lightning wallet to pay this split (${fmt(leg.sats)} sats). Retry is off for it now, so it can’t be paid twice.", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        val bitmap = remember(qr.invoice) { qrBitmap(qr.invoice.uppercase(), 600) }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(Modifier.background(Color.White, RoundedCornerShape(8.dp)).padding(10.dp)) {
                Image(bitmap.asImageBitmap(), contentDescription = "Lightning invoice", modifier = Modifier.size(190.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Lightning invoice", qr.invoice))
                copied = true
            }, Modifier.weight(1f)) { Text(if (copied) "Copied" else "Copy invoice") }
            OutlinedButton(onClick = {
                try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("lightning:${qr.invoice}"))) } catch (e: Exception) { }
            }, Modifier.weight(1f)) { Text("Open in a wallet") }
        }
        Spacer(Modifier.height(6.dp))
        when {
            !watchable -> Muted("This recipient’s provider doesn’t tell us when it’s paid. Once your other wallet shows it paid, press I paid this invoice.")
            isWatching -> Muted("Watching for the payment. Pay it before you post the note and it will count.")
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                Muted("No payment seen yet. If your other wallet shows it paid, press I paid this invoice.", Modifier.weight(1f))
                TextButton(onClick = { session.watchQr(i) }) { Text("Check for payment") }
            }
        }
        if (!watchable || !isWatching) {
            Button(onClick = { session.selfReport(i) }, Modifier.fillMaxWidth()) { Text(session.selfReportLabel()) }
        }
    }
}

private fun qrBitmap(text: String, size: Int): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
    val px = IntArray(size * size) { if (m[it % size, it / size]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
}

@Composable
private fun ShareBlock(session: BoostSession, s: BoostState, f: BoostFigures) {
    when (s.shareState) {
        ShareState.SHARED -> Text(
            "✓ Posted to your feed" + (if (s.postedSats != null && s.postedSats != f.intendedSats) " (${fmt(s.postedSats)} sats)" else "") + ".",
            color = Color(0xFF2E9E5B), fontWeight = FontWeight.SemiBold,
        )
        // A pasted key signs on the phone with nothing to approve (Reed, 2026-12-22).
        ShareState.SIGNING -> Text(
            if (AccountStore.account.collectAsStateWithLifecycle().value?.let(Signers::isLocalKey) == true) "Posting to Nostr…"
            else "Approve this in your signer to post it to Nostr…",
            fontWeight = FontWeight.SemiBold,
        )
        else -> Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp)) {
            Text(if (s.shareState == ShareState.ERROR) "The note didn’t post" else "Post this boost to Nostr?", fontWeight = FontWeight.SemiBold)
            Muted("Posts a note from your own account, tagged to this song. OnlyBoosts counts boosts it can find on Nostr, so this is what puts yours in the feeds and the totals.")
            if (s.shareState != ShareState.ERROR) {
                Spacer(Modifier.height(6.dp))
                Muted(if (f.credit.eligible) "Waiting on you because not every split landed. Most of your boost did, so the note can go out at the full amount. Retry what you can first."
                      else "Waiting on you because not every split landed. Retry what you can first; the note reports whatever has gone through when you press.")
            }
            if (f.credit.eligible) {
                Spacer(Modifier.height(8.dp))
                for ((key, sats, sub) in listOf(
                    Triple("intended", f.intendedSats, "Your full boost. Nearly all of it landed, so it counts in full."),
                    Triple("paid", f.landedSats, "What has landed so far, shown as ${f.landedCount} of ${f.activeCount} splits paid."),
                )) {
                    val on = s.noteChoice == key
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(10.dp))
                            .border(BorderStroke(if (on) 2.dp else 1.dp, if (on) BrandDd else MaterialTheme.colorScheme.outlineVariant), RoundedCornerShape(10.dp))
                            .clickable { session.chooseFigure(key) }.padding(10.dp),
                    ) {
                        Text("${fmt(sats)} sats", fontWeight = FontWeight.SemiBold)
                        Muted(sub)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "The note will say ${fmt(f.credit.sats)} sats" + (if (f.credit.short) " and ${f.landedCount} of ${f.activeCount} splits paid" else "") + ".",
                style = MaterialTheme.typography.bodySmall,
            )
            if (s.shareState == ShareState.ERROR && s.shareError.isNotEmpty()) Text(s.shareError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            Button(onClick = { session.share() }, Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = BrandDd, contentColor = Color.White)) {
                Text(if (s.shareState == ShareState.ERROR) "Try posting again" else "Post to Nostr")
            }
        }
    }
}

/** Confetti once, the first time a split lands (the site's fireConfetti). */
@Composable
private fun Confetti(session: BoostSession) {
    val s by session.state.collectAsStateWithLifecycle()
    val paid = s.phase == BoostPhase.DONE && s.legs.any { it?.status == LegStatus.PAID }
    var fired by remember(session) { mutableStateOf(false) }
    val progress = remember(session) { Animatable(0f) }
    LaunchedEffect(paid) {
        if (!paid || fired) return@LaunchedEffect
        fired = true
        progress.animateTo(1f, tween(2600, easing = LinearEasing))
    }
    if (!fired || progress.value >= 1f) return
    val pieces = remember(session) {
        List(90) { Triple(Random.nextFloat(), Random.nextFloat() * 0.4f + 0.6f, listOf(Brand, BrandDd, Color(0xFFFFC83D), Color(0xFF2E9E5B), Color(0xFFFF6B8B))[it % 5]) }
    }
    Canvas(Modifier.fillMaxSize()) {
        val p = progress.value
        pieces.forEachIndexed { n, (x, speed, color) ->
            val y = (p * speed * 1.3f - 0.15f) * size.height
            val sway = kotlin.math.sin((p * 6 + n) * 1.7f) * 18f
            drawRect(color, topLeft = Offset(x * size.width + sway, y), size = androidx.compose.ui.geometry.Size(9f, 14f), alpha = 1f - p * 0.6f)
        }
    }
}

// ── The wallet ──────────────────────────────────────────────────────────────────────────────────────────────

/** Connect a wallet by pasting or scanning its Nostr Wallet Connect string. Works without a Nostr login. */
@Composable
fun WalletDialog(vm: BoostViewModel) {
    val context = LocalContext.current
    val status by vm.wallet.collectAsStateWithLifecycle()
    val connecting by vm.connecting.collectAsStateWithLifecycle()
    val error by vm.walletError.collectAsStateWithLifecycle()
    // Never saved across a rotation: it is a spending credential.
    var text by remember { mutableStateOf("") }
    var scanNote by remember { mutableStateOf("") }
    Dialog(onDismissRequest = { vm.closeWalletSheet() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        OnlyBoostsTheme {
            Surface(Modifier.fillMaxWidth().padding(horizontal = 18.dp).imePadding(), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
                    Text("Wallet", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    if (status.connected) {
                        Text("Connected${status.alias?.let { " to $it" } ?: ""}.", fontWeight = FontWeight.SemiBold)
                        Muted("Boosts pay from this wallet. It stays connected until you disconnect it or log out of Nostr.")
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = { vm.disconnectWallet() }, Modifier.fillMaxWidth()) { Text("Disconnect") }
                        TextButton(onClick = { vm.closeWalletSheet() }, Modifier.fillMaxWidth()) { Text("Close") }
                        return@Column
                    }
                    Muted("Paste the Nostr Wallet Connect string from your wallet (Alby Hub, Primal, Coinos, and others), or scan its QR code. It starts with nostr+walletconnect://")
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("nostr+walletconnect://…") },
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                            clip?.getItemAt(0)?.coerceToText(context)?.toString()?.let { text = it.trim() }
                        }, Modifier.weight(1f)) { Text("Paste") }
                        OutlinedButton(onClick = {
                            scanNote = ""
                            val cantScan = "The scanner could not open on this phone. Copy the string from your wallet and press Paste instead."
                            // Google's scanner can throw before it starts instead of failing its task: seen on a phone
                            // running Android 16 on a Pixel 4a, where the app closed (rc30, 2026-12-30). Both ways
                            // end in the same note, and Paste still works.
                            try {
                                GmsBarcodeScanning.getClient(context).startScan().addOnSuccessListener { b ->
                                    b.rawValue?.let { text = it.trim() }
                                }.addOnFailureListener { scanNote = cantScan }
                            } catch (e: RuntimeException) {
                                android.util.Log.w("OBWallet", "scanner could not start: ${e.javaClass.simpleName}")
                                scanNote = cantScan
                            }
                        }, Modifier.weight(1f)) { Text("Scan") }
                    }
                    if (scanNote.isNotEmpty()) { Spacer(Modifier.height(8.dp)); Text(scanNote, style = MaterialTheme.typography.bodySmall) }
                    if (error.isNotEmpty()) { Spacer(Modifier.height(8.dp)); Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { vm.connectWallet(text) }, enabled = text.isNotBlank() && !connecting, modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = BrandDd, contentColor = Color.White),
                    ) { Text(if (connecting) "Connecting…" else "Connect") }
                    TextButton(onClick = { vm.closeWalletSheet() }, Modifier.fillMaxWidth()) { Text("Cancel") }
                    Muted("The string is stored encrypted on this phone only. It is never shared, backed up, or posted to Nostr.")
                }
            }
        }
    }
}

// ── Small pieces ────────────────────────────────────────────────────────────────────────────────────────────

@Composable
private fun Label(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.padding(bottom = 6.dp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)

@Composable
private fun Muted(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Warn(text: String) =
    Text(text, Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0x22FFB020)).padding(10.dp), style = MaterialTheme.typography.bodySmall)

@Composable
private fun Choice(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(10.dp))
            .border(BorderStroke(if (on) 2.dp else 1.dp, if (on) BrandDd else MaterialTheme.colorScheme.outlineVariant), RoundedCornerShape(10.dp))
            .background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1) }
}
