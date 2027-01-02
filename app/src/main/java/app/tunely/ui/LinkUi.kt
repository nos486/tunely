package app.tunely.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tunely.data.PortTunnel
import app.tunely.data.SealedLink
import app.tunely.data.Store
import app.tunely.data.missingFor
import app.tunely.geo.GeoRules
import app.tunely.service.keepPorts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The link of a bridge for the phone that gives internet. Whether it is locked is kept with the bridge. */
@Composable
fun BridgeLinkScreen(id: String, onBack: () -> Unit) {
    val vault by Store.vault.collectAsState()
    val b = vault.bridges.firstOrNull { it.id == id } ?: return
    val h = remember(b, vault.profiles) { Handover.bridge(vault, b) }
    HandoverPage(h, b.code.takeIf { b.locked }, { Store.setBridgeLocked(id, it) }, onBack)
}

/** The tunnels of this phone as a link, all of them or some. */
@Composable
fun ExportTunnelsScreen(onBack: () -> Unit) {
    val vault by Store.vault.collectAsState()
    val all = vault.tunnels.filter { !it.bridge }
    var without by remember { mutableStateOf(emptySet<String>()) }
    val ids = all.map { it.id } - without
    val code = rememberSaveable { SealedLink.newCode() }
    var locked by rememberSaveable { mutableStateOf(true) }
    val h = remember(vault.tunnels, vault.profiles, ids) { Handover.tunnels(vault, ids) }
    HandoverPage(h, code.takeIf { locked }, { locked = it }, onBack, empty = ids.isEmpty()) {
        Caption("Which tunnels", Modifier.padding(start = 4.dp, top = 4.dp))
        Rows(all.map { t: PortTunnel ->
            @Composable {
                Box(Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
                    SwitchRow(vault.titleOf(t), vault.endsOf(t, "phone").let { (from, to) -> "$from → $to" }, t.id !in without) { on -> without = if (on) without - t.id else without + t.id }
                }
            }
        })
    }
}

/** The rules of a routing profile as a link. There is no login in it, so it starts unlocked. */
@Composable
fun ExportRulesScreen(id: String, onBack: () -> Unit) {
    val vault by Store.vault.collectAsState()
    if (vault.routeProfiles.none { it.id == id }) return
    val code = rememberSaveable { SealedLink.newCode() }
    var locked by rememberSaveable { mutableStateOf(false) }
    val h = remember(vault.routeProfiles, vault.groups, vault.profiles, id) { Handover.rules(vault, id) }
    HandoverPage(h, code.takeIf { locked }, { locked = it }, onBack)
}

/** A QR code and a link of [h], locked with [code] or open, and what is in them. */
@Composable
private fun HandoverPage(h: Handover, code: String?, onLock: (Boolean) -> Unit, onBack: () -> Unit, empty: Boolean = false, more: @Composable () -> Unit = {}) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    // Making the key out of the code takes a moment.
    val made by produceState<Result<String>?>(null, h, code) {
        value = null
        value = withContext(Dispatchers.Default) { runCatching { h.make(code) } }
    }
    val link = made?.getOrNull()
    val problem = made?.exceptionOrNull()
    val qr = remember(link) { link?.takeIf { it.length <= SealedLink.QR_MAX }?.let { runCatching { qrCode(h.web(it)) }.getOrNull() } }
    Scaffold(containerColor = MaterialTheme.colorScheme.background, topBar = { BackTopBar(h.title, onBack) }) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = Ds.screen, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(Ds.gapM), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when {
                empty -> Note("Choose at least one.")
                problem != null -> Note("${problem.message}", Tone.Bad)
                link == null -> Box(Modifier.size(300.dp), contentAlignment = Alignment.Center) { Spinner() }
                qr != null -> QrPicture(qr, Modifier.widthIn(max = 320.dp).fillMaxWidth())
                else -> Note("Too much for a QR code. Send it as a link.")
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(Ds.gapM)) {
                val ready = link != null && !empty
                PrimaryButton(enabled = ready, modifier = Modifier.weight(1f), onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, h.letter(link!!))
                    if (!SystemChecks.tryStart(ctx, Intent.createChooser(send, h.title))) Toast.makeText(ctx, "The link is too long to send. Copy it", Toast.LENGTH_LONG).show()
                }) {
                    Icon(TnIcons.Export, null, Modifier.padding(end = 8.dp).size(16.dp))
                    Text("Send link")
                }
                TonalButton(enabled = ready, modifier = Modifier.weight(1f), onClick = {
                    clipboard.setText(AnnotatedString(h.web(link!!)))
                    Toast.makeText(ctx, "Link copied", Toast.LENGTH_SHORT).show()
                }) {
                    Icon(TnIcons.Copy, null, Modifier.padding(end = 8.dp).size(16.dp))
                    Text("Copy")
                }
            }
            Muted(h.hint, Modifier.fillMaxWidth().padding(horizontal = 4.dp))
            Rows(listOfNotNull<@Composable () -> Unit>(
                {
                    Box(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) { SwitchRow("Lock with a code", "Tell them the code by phone, not in the same chat", code != null, onLock) }
                },
                code?.let { c ->
                    {
                        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Muted("Code")
                                Text(c, fontFamily = Mono, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                            }
                            IconAction(TnIcons.Copy, "Copy the code", { clipboard.setText(AnnotatedString(c)) }, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                },
            ))
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Ds.gapM)) {
                more()
                if (h.parts.isNotEmpty()) {
                    Caption("In this link", Modifier.padding(start = 4.dp, top = 4.dp))
                    Rows(h.parts.map { p -> @Composable { Box(Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) { ListRow(p.title, p.text) } } })
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** The ways that a link of Tunely comes in, when a tap on it did nothing. */
@Composable
internal fun ImportSheet(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var scanning by remember { mutableStateOf(false) }
    fun say(text: String) = Toast.makeText(ctx, text, Toast.LENGTH_LONG).show()
    if (scanning) QrScanner("Point the camera at the code on the other device.", onDismiss) { text ->
        if (Incoming.take(text)) null else "This is not a code of a bridge, tunnels or rules"
    } else MenuSheet("Import a link", onDismiss) {
        MenuOption(TnIcons.Paste, "Paste it", "Copy the link, or the whole message with it, first") {
            if (Incoming.take(clipboard.getText()?.text)) onDismiss() else say("There is no link of a bridge, tunnels or rules on the clipboard")
        }
        MenuOption(TnIcons.Qr, "Scan a QR code", "From the other device's screen") { scanning = true }
    }
}

/** Asks about a link that came in from anywhere, and adds what is in it. Over every page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IncomingHost() {
    val ctx = LocalContext.current
    val link = Incoming.link.collectAsState().value ?: return
    val vault by Store.vault.collectAsState()
    val locked = SealedLink.isLocked(link)
    var typed by remember(link) { mutableStateOf("") }
    /** The code to try, or "" for a link without one. */
    var trying by remember(link) { mutableStateOf<String?>(if (locked) null else "") }
    var opened by remember(link) { mutableStateOf<Opened?>(null) }
    var problem by remember(link) { mutableStateOf("") }
    LaunchedEffect(link, trying) {
        val code = trying ?: return@LaunchedEffect
        withContext(Dispatchers.Default) { runCatching { Opened.of(link, code) } }
            .onSuccess { opened = it }.onFailure { problem = it.message ?: "This link can't be read" }
        trying = null
    }
    fun add() {
        val o = opened ?: return
        try {
            o.add()
        } catch (e: Exception) {
            problem = e.message ?: "It could not be saved"
            return
        }
        Incoming.done()
        if (o.gift != null) {
            keepPorts(ctx)
            // Android asks this itself, with one tap to allow it. Without it, it would stop the bridge while the phone sleeps.
            if (!SystemChecks.ignoringBattery(ctx)) SystemChecks.requestIgnoreBattery(ctx)
        } else {
            GeoRules.sync(onlyMissing = true)
            Toast.makeText(ctx, o.bundle!!.added(), Toast.LENGTH_LONG).show()
        }
    }
    val notices = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { add() }

    ModalBottomSheet(
        onDismissRequest = Incoming::done, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(start = Ds.screen, end = Ds.screen, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(Ds.gapM), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val o = opened
            val icon = if (o?.gift != null) TnIcons.Bridge else if (o == null) TnIcons.Lock else if (o.bundle?.routes != null) TnIcons.Route else TnIcons.Proxy
            Box(Modifier.size(56.dp).background(Fill.active, RoundedCornerShape(Ds.radiusL)), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary) }
            Title(if (o?.gift != null) "Help another phone connect?" else if (o != null) o.bundle!!.question() else if (locked) "This link is locked" else "Opening the link")
            when {
                o == null -> if (locked) {
                    Center("Enter the code that the sender told you.")
                    Field(
                        typed, { typed = it; problem = "" }, Modifier.fillMaxWidth().semantics { contentDescription = "Code" }, label = { Text("Code") }, placeholder = { Text("ABCD-EFGH") }, singleLine = true,
                        textStyle = TextStyle(fontFamily = Mono, fontSize = 18.sp), keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                    )
                    if (problem.isNotEmpty()) Note(problem, Tone.Bad)
                    PrimaryButton(onClick = { trying = typed }, enabled = typed.isNotBlank() && trying == null, modifier = Modifier.fillMaxWidth()) { Text(if (trying == null) "Open" else "Opening…") }
                } else if (problem.isNotEmpty()) Note(problem, Tone.Bad) else Spinner()
                o.gift != null -> {
                    Center("This phone will give internet to the owner of “${o.gift.name}”.")
                    GiftFacts(o.gift.exit?.displayName)
                }
                else -> {
                    val b = o.bundle!!
                    Center(if (b.routes != null) "${b.routes!!.summary}. They are used at once. Your profiles stay as they are." else "They come in turned off, with the SSH servers and VPNs that they need.")
                    val missing = vault.missingFor(b)
                    if (missing.isNotEmpty()) Note("Not on this phone: ${missing.joinToString(", ")}. What the rules send there goes to the VPN instead.")
                    if (b.tunnels.isNotEmpty()) Rows(b.tunnels.map { t ->
                        @Composable { Box(Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) { ListRow(t.name.ifBlank { b.profiles.firstOrNull { it.id == t.server }?.displayName ?: "Tunnel" }, "Port ${t.forward.bindPort}") } }
                    })
                }
            }
            if (o != null) {
                if (problem.isNotEmpty()) Note(problem, Tone.Bad)
                PrimaryButton(modifier = Modifier.fillMaxWidth(), onClick = {
                    if (o.gift != null && Build.VERSION.SDK_INT >= 33 && !SystemChecks.notificationsAllowed(ctx)) notices.launch(Manifest.permission.POST_NOTIFICATIONS) else add()
                }) { Text(if (o.gift != null) "Add and turn on" else "Add") }
            }
            GhostButton(onClick = Incoming::done) { Text("Not now") }
        }
    }
}

@Composable
private fun Title(text: String) = Text(text, fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)

@Composable
private fun Center(text: String) = Text(text, fontSize = Ds.textName, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
