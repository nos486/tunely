package app.tunely.mac.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.tunely.data.AuthType
import app.tunely.data.Profile
import app.tunely.data.Store
import app.tunely.mac.Os
import app.tunely.ssh.KeyTools
import app.tunely.ui.TnIcons
import app.tunely.ui.simpleNow
import app.tunely.xray.BadLinkException
import app.tunely.xray.SocksForm
import app.tunely.xray.XrayLinks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val KEY_COMMENT = "tunely@mac"

/** Saves [p] and, if it runs, connects it again with its new settings. */
fun saveConnection(p: Profile, actions: Actions, onDone: () -> Unit) = actions.save {
    Store.upsert(p)
    actions.tunnels.restart(p.id)
    onDone()
}

/** The form for a connection. */
@Composable
fun Editor(saved: Profile, actions: Actions, onClose: () -> Unit) {
    if (saved.isKeyhan) return KeyhanEditor(saved, actions, onClose)
    if (saved.isPacketVpn) return VpnEditor(saved, actions, onClose)
    var p by remember(saved.id) { mutableStateOf(saved) }
    var port by remember(saved.id) { mutableStateOf(saved.port.toString()) }
    var proxyPort by remember(saved.id) { mutableStateOf(if (saved.proxyPort > 0) saved.proxyPort.toString() else "") }
    var keepAlive by remember(saved.id) { mutableStateOf(saved.keepAliveSec.toString()) }
    val ownDns = remember(saved.id) { OwnDns(saved) }
    var problem by remember(saved.id) { mutableStateOf("") }
    val isNew = Store.profile(saved.id) == null
    // Which form this is stays, whatever is typed.
    val socks = remember(saved.id) { saved.isSocks }
    var form by remember(saved.id) { mutableStateOf(SocksForm.of(saved.xrayLink)) }

    /** The connection as typed, or null with [problem] set. */
    fun checked(): Profile? {
        problem = ""
        val own = if (proxyPort.isBlank()) 0 else proxyPort.trim().toIntOrNull()?.takeIf { it in 1024..65535 }
        if (own == null) problem = "The proxy port is a number from 1024 to 65535"
        val dns = ownDns.checked { problem = it }
        if (p.isXray) {
            val link = if (socks) form.link else p.xrayLink.trim()
            if (socks) form.problem(own ?: 0)?.let {
                problem = it
                return null
            }
            val node = try {
                XrayLinks.parse(link)
            } catch (e: BadLinkException) {
                problem = e.message ?: "The link could not be read"
                return null
            }
            if (problem.isNotEmpty()) return null
            return p.copy(xrayLink = link, host = node.host, port = node.port, name = p.name.trim().ifEmpty { node.name.ifBlank { node.host } }, proxyPort = own!!, dns = dns)
        }
        val number = port.trim().toIntOrNull()?.takeIf { it in 1..65535 }
        val alive = keepAlive.trim().toIntOrNull()?.takeIf { it in 1..600 }
        problem = when {
            p.host.isBlank() -> "Enter the server's address"
            number == null -> "The port is a number from 1 to 65535"
            p.username.isBlank() -> "Enter the username"
            p.authType == AuthType.KEY && p.privateKey.isBlank() -> "Add a private key, or choose Password"
            alive == null -> "Keepalive is a number of seconds from 1 to 600"
            else -> problem
        }
        if (problem.isNotEmpty()) return null
        return p.copy(host = p.host.trim(), port = number!!, username = p.username.trim(), name = p.name.trim(), proxyPort = own!!, keepAliveSec = alive!!, dns = dns)
    }

    PageFrame(if (isNew) (if (socks) "New SOCKS5 proxy" else if (p.isXray) "New V2Ray connection" else "New SSH connection") else saved.displayName, if (isNew) "" else "Edit", onBack = onClose, actions = {
        Action("Cancel", onClick = onClose)
        Action("Save", strong = true) { checked()?.let { saveConnection(it, actions, onClose) } }
    }) {
        if (problem.isNotEmpty()) Banner(problem, Status.Bad)
        if (socks) SocksPanels(p, form, { form = it }) { p = it }
        else if (p.isXray) XrayForm(p) { p = it } else SshForm(p, port, { port = it }, actions) { p = it }

        if (simpleNow) return@PageFrame
        Caption("More")
        if (p.isSsh) {
            JumpHosts(p) { p = it }
        }
        Rows(
            *listOfNotNull<@Composable () -> Unit>(
                {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Field("Port of its proxy on this ${Os.DEVICE}", proxyPort, { proxyPort = it }, Modifier.weight(1f), hint = "The main proxy's")
                        if (p.isSsh) Field("Keepalive, in seconds", keepAlive, { keepAlive = it }, Modifier.weight(1f))
                    }
                },
                if (p.isSsh) ({ Toggle("Compression", "Can help on slow links", p.compression) { p = p.copy(compression = it) } }) else null,
            ).toTypedArray(),
        )
        OwnDnsPanel(ownDns)
    }
}

@Composable
private fun XrayForm(p: Profile, onChange: (Profile) -> Unit) {
    val node = remember(p.xrayLink) { if (p.xrayLink.isBlank()) null else runCatching { XrayLinks.parse(p.xrayLink.trim()) } }
    Panel {
        Field("Link", p.xrayLink, { onChange(p.copy(xrayLink = it)) }, Modifier.fillMaxWidth(), hint = "vless://, vmess://, trojan:// or ss://", lines = 5)
        node?.onSuccess { n ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Dot(Status.Good)
                Note(listOf(n.summary(), "${n.host}:${n.port}", if (n.sni.isNotBlank()) "SNI ${n.sni}" else "").filter { it.isNotEmpty() }.joinToString("  ·  "))
            }
        }?.onFailure { Note(it.message ?: "The link could not be read", Status.Bad) }
        Field("Name", p.name, { onChange(p.copy(name = it)) }, Modifier.fillMaxWidth(), hint = node?.getOrNull()?.name?.ifBlank { null } ?: "Optional")
    }
}

@Composable
private fun SocksPanels(p: Profile, f: SocksForm, onForm: (SocksForm) -> Unit, onChange: (Profile) -> Unit) {
    Panel {
        Field("Name", p.name, { onChange(p.copy(name = it)) }, Modifier.fillMaxWidth(), hint = "Optional")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Field("Address", f.host, { onForm(f.copy(host = it)) }, Modifier.weight(3f), hint = "Name or address")
            Field("Port", f.port, { onForm(f.copy(port = it)) }, Modifier.weight(1f))
        }
        if (f.onThisDevice) Note("A proxy of another program on this ${Os.DEVICE}. Set that program to Direct, or its own traffic comes back here and nothing gets through.", Status.Warn)
        else Note("SOCKS5 does not encrypt anything itself. Calls and some games need UDP, which not every proxy carries.")
    }
    Caption("Sign in")
    Panel {
        Field("Username", f.username, { onForm(f.copy(username = it)) }, Modifier.fillMaxWidth(), hint = "Optional")
        Field("Password", f.password, { onForm(f.copy(password = it)) }, Modifier.fillMaxWidth(), secret = true)
    }
}

@Composable
private fun SshForm(p: Profile, port: String, onPort: (String) -> Unit, actions: Actions, onChange: (Profile) -> Unit) {
    val scope = rememberCoroutineScope()
    val key = remember(p.privateKey, p.passphrase) { if (p.privateKey.isBlank()) null else runCatching { KeyTools.inspect(p.privateKey, p.passphrase, KEY_COMMENT) } }
    Panel {
        Field("Name", p.name, { onChange(p.copy(name = it)) }, Modifier.fillMaxWidth(), hint = "Optional")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Field("Server", p.host, { onChange(p.copy(host = it)) }, Modifier.weight(3f), hint = "Name or address")
            Field("Port", port, onPort, Modifier.weight(1f))
        }
        Field("Username", p.username, { onChange(p.copy(username = it)) }, Modifier.fillMaxWidth())
    }
    Caption("Sign in")
    Panel {
        Row { Choice(listOf(AuthType.PASSWORD to "Password", AuthType.KEY to "Private key"), p.authType) { onChange(p.copy(authType = it)) } }
        if (p.authType == AuthType.PASSWORD) {
            Field("Password", p.password, { onChange(p.copy(password = it)) }, Modifier.fillMaxWidth(), secret = true)
            return@Panel
        }
        Field("Private key", p.privateKey, { onChange(p.copy(privateKey = it, keyLabel = "")) }, Modifier.fillMaxWidth(), hint = "-----BEGIN OPENSSH PRIVATE KEY-----", lines = 5)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Action("Choose a file") {
                val file = pickFile("Choose a private key, such as ~/.ssh/id_ed25519") ?: return@Action
                val text = runCatching { if (file.length() > 1 shl 16) "" else file.readText() }.getOrDefault("")
                if (text.isBlank()) actions.say("The file could not be read") else onChange(p.copy(privateKey = text.trim() + "\n", keyLabel = file.name))
            }
            Action("Make a new one") {
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { KeyTools.generate(KEY_COMMENT) } }.onSuccess {
                        onChange(p.copy(privateKey = it.privateKey, passphrase = "", keyLabel = "Tunely ${it.type} key"))
                        actions.copy(it.publicLine, "Copied its public key. Add it to ~/.ssh/authorized_keys on the server")
                    }.onFailure { actions.say("No key was made: ${it.message}") }
                }
            }
            key?.getOrNull()?.publicLine?.let { line -> Action("Copy public key") { actions.copy(line) } }
        }
        when {
            key == null -> {}
            key.isFailure -> Note("This is not a private key that Tunely can read", Status.Bad)
            else -> key.getOrThrow().let { k ->
                Note(if (k.unlocked) "${k.type} key  ·  ${k.fingerprint.orEmpty()}" else "${k.type} key, locked: enter its passphrase", if (k.unlocked) Status.Good else Status.Warn)
            }
        }
        if (key?.getOrNull()?.encrypted == true || p.passphrase.isNotEmpty()) Field("Its passphrase", p.passphrase, { onChange(p.copy(passphrase = it)) }, Modifier.fillMaxWidth(), secret = true)
    }
}

/** Saved SSH servers to go through first, like ssh -J. */
@Composable
private fun JumpHosts(p: Profile, onChange: (Profile) -> Unit) {
    val hops = p.jumpIds.mapNotNull(Store::profile)
    val others = Store.profiles.filter { it.isSsh && it.door == null && it.id != p.id && it.id !in p.jumpIds }
    Panel {
        Setting("Jump hosts", if (hops.isEmpty()) "Connects straight to the server. Add saved SSH servers to go through first." else "Goes through each in order, with its own login") {
            MenuOf({ others.map { o -> MenuChoice(o.displayName, o.address) { onChange(p.copy(jumpIds = p.jumpIds + o.id)) } }.ifEmpty { listOf(MenuChoice("Save another SSH server first", enabled = false) {}) } }) { open ->
                Action("Add", icon = TnIcons.Plus, onClick = open)
            }
        }
        hops.forEachIndexed { i, h ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Tag("${i + 1}", accent)
                Column(Modifier.weight(1f)) {
                    Text(h.displayName)
                    Note(h.address)
                }
                IconAction(TnIcons.Close, "Remove") { onChange(p.copy(jumpIds = p.jumpIds - h.id)) }
            }
        }
    }
}
