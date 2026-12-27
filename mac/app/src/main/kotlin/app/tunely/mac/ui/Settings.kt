package app.tunely.mac.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.tunely.data.ProxyPorts
import app.tunely.data.ShareLinks
import app.tunely.data.Store
import app.tunely.mac.LoginItem
import app.tunely.mac.MacHost
import app.tunely.mac.Updates
import app.tunely.vpn.ProxyDoors
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

@Composable
fun SettingsPage(host: MacHost, actions: Actions, updates: Updates?, login: LoginItem?) {
    val vault by Store.vault.collectAsState()
    val theme by Store.theme.collectAsState()
    val whole by host.wholeMac.collectAsState()
    var atLogin by remember { mutableStateOf(login?.on == true) }
    PageFrame("Settings") {
        Caption("General")
        Rows(
            *listOfNotNull<@Composable () -> Unit>(
                { Setting("Appearance") { Choice(listOf(0 to "Like the Mac", 1 to "Light", 2 to "Dark"), theme) { Store.setTheme(it) } } },
                if (login?.supported == true) ({
                    Toggle("Open at login", "Tunely opens in the menu bar with the Mac, and connects what ran before. macOS asks for your password once for the VPN.", atLogin) { on ->
                        actions.save {
                            login.on = on
                            atLogin = on
                        }
                    }
                }) else null,
            ).toTypedArray(),
        )
        Caption("Proxy")
        ProxyPanel(actions)
        Caption("Connecting this Mac")
        Rows(
            {
                Setting(
                    "What it covers",
                    if (whole) "While the firewall is on, all traffic of this Mac. macOS asks for an administrator's password the first time after Tunely opens."
                    else "While the firewall is on, only programs that follow the Mac's proxy settings, such as Safari and Chrome. It needs no password.",
                ) {
                    Choice(listOf(true to "Every program", false to "Browsers"), whole) { if (vault.running.isEmpty()) { host.setWholeMac(it); actions.tunnels.guard() } else actions.say("Stop the connections first") }
                }
            },
            { Toggle("Local network goes direct", "Printers, routers and other devices near you", vault.bypassLan) { on -> actions.save { Store.setBypassLan(on) } } },
            { Toggle("IPv6", "Off, Tunely uses IPv4 only", vault.ipv6) { on -> actions.save { Store.setIpv6(on) } } },
        )
        Caption("Your connections")
        Rows({
            Setting("Move or back up", "One link for each connection, with its passwords and keys, for Tunely on any device. Keyhan's licence stays out.") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action("Import") { importFile(actions) }
                    Action("Export", enabled = vault.profiles.any { !it.isKeyhan }) { exportAll(actions) }
                }
            }
        })
        if (updates != null) {
            Caption("Updates")
            UpdatePanel(updates)
        }
    }
}

/** The ports that lead to the VPN's connection, whichever that is; see [ProxyDoors]. */
@Composable
private fun ProxyPanel(actions: Actions) {
    val vault by Store.vault.collectAsState()
    val taken by ProxyDoors.taken.collectAsState()
    var socks by remember(vault.proxyPorts) { mutableStateOf("${vault.proxyPorts.socks}") }
    var http by remember(vault.proxyPorts) { mutableStateOf("${vault.proxyPorts.http}") }
    val ports = ProxyPorts(socks.toIntOrNull() ?: 0, http.toIntOrNull() ?: 0)
    val problem = ports.problem
    Panel {
        Note(
            "While the VPN is connected, programs that you point at these ports of 127.0.0.1 use it, also with the firewall off. " +
                "A connection with a port of its own is reached there instead. Apps that the firewall blocks are refused.",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Field("SOCKS5 port", socks, { socks = it.filter(Char::isDigit).take(5) }, Modifier.weight(1f))
            Field("HTTP port", http, { http = it.filter(Char::isDigit).take(5) }, Modifier.weight(1f))
        }
        if (problem != null) Note(problem, Status.Bad)
        else if (ports != vault.proxyPorts) Action("Save ports", strong = true) { actions.save { Store.setProxyPorts(ports) } }
        if (taken.isNotEmpty()) Note("Another program has port ${taken.sorted().joinToString(" and ")}, so Tunely can't use it. Choose another one.", Status.Bad)
    }
}

private fun exportAll(actions: Actions) {
    val file = pickFile("Export connections", save = "tunely-connections.txt") ?: return
    actions.say(
        try {
            // Nobody else on this Mac may read it: it has the passwords.
            Files.deleteIfExists(file.toPath())
            Files.createFile(file.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
            file.writeText(ShareLinks.encodeAll(Store.profiles) + "\n")
            "Exported. Keep the file private: it has passwords and keys"
        } catch (e: Exception) {
            "Not exported: ${e.message}"
        },
    )
}
