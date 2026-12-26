@file:OptIn(ExperimentalLayoutApi::class)

package app.tunely.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tunely.data.DnsRoute
import app.tunely.data.DnsSettings
import app.tunely.data.Store
import app.tunely.vpn.DnsResolver
import app.tunely.vpn.DnsUpstream
import app.tunely.vpn.DnsWire
import app.tunely.vpn.VpnBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class RouteOption(val route: DnsRoute, val title: String, val subtitle: String)

private val routeOptions = listOf(
    RouteOption(
        DnsRoute.REMOTE, "The VPN's own server (default)",
        "The VPN's last server looks names up, and not your DNS server.",
    ),
    RouteOption(
        DnsRoute.TUNNEL, "Through the VPN",
        "Your DNS server, asked through the VPN, so the network doesn't see it.",
    ),
    RouteOption(
        DnsRoute.FIRST_HOP, "Through the first connection only",
        "Your DNS server, asked through the first connection of the chain, and not the rest.",
    ),
    RouteOption(
        DnsRoute.DIRECT, "Directly, beside the VPN",
        "Your DNS server, asked from the phone's own network, not through the VPN.",
    ),
)

private val presets = listOf(
    "Cloudflare DoH" to "https://1.1.1.1/dns-query",
    "Cloudflare DoT" to "tls://1.1.1.1",
    "Google DoH" to "https://dns.google/dns-query",
    "Google DoT" to "tls://8.8.8.8",
    "Quad9 DoT" to "tls://9.9.9.9",
    "1.1.1.1" to "1.1.1.1",
    "8.8.8.8" to "8.8.8.8",
)

/** A connection's own DNS settings while they are edited. */
class DnsDraft(initial: DnsSettings) {
    var route by mutableStateOf(initial.route)
    var serversText by mutableStateOf(initial.servers.joinToString("\n"))
    var cache by mutableStateOf(initial.cache)

    val usesServers: Boolean get() = route != DnsRoute.REMOTE

    val lines: List<String> get() = serversText.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val bad: List<String> get() = lines.filter { DnsUpstream.parse(it) == null }

    fun value() = DnsSettings(route = route, servers = lines, cache = cache)

    /** Why these settings can't be saved, or null. */
    fun problem(): String? = when {
        bad.isNotEmpty() -> "Can't read: ${bad.joinToString(", ")}"
        usesServers && lines.isEmpty() -> "Add at least one DNS server, or don't use your own"
        else -> null
    }
}

/**
 * Saves DNS settings and makes a running VPN use them: the cache is cleared, and the VPN is
 * rebuilt when hev's mapped DNS has to be switched on or off.
 */
fun applyDns(old: DnsSettings, save: () -> Unit) {
    save()
    DnsResolver.clearCache()
    val next = Store.effectiveDns()
    if ((old.route == DnsRoute.REMOTE) != (next.route == DnsRoute.REMOTE)) VpnBridge.reloadDns()
}

/** Route, servers, cache and a lookup test for [draft], a connection's own DNS settings. */
@Composable
fun DnsEditor(draft: DnsDraft) {
    val lines = draft.lines
    val bad = draft.bad

    SectionCard("Which way DNS goes") {
        DnsWays(draft.route) { draft.route = it }
    }

    if (!draft.usesServers) return

    SectionCard("DNS servers") {
        Field(
            value = draft.serversText,
            onValueChange = { draft.serversText = it },
            label = { Text("One per line, tried in order") },
            textStyle = TextStyle(fontFamily = Mono, fontSize = 12.5.sp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
            supportingText = {
                Text(
                    if (bad.isNotEmpty()) "Can't read: ${bad.joinToString(", ")}"
                    else "1.1.1.1 · tcp://1.1.1.1 · https://host/dns-query (DoH) · tls://host (DoT)",
                    color = if (bad.isNotEmpty()) StatusColors.Bad else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
        )
        Caption("Add a known one")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            presets.forEach { (name, spec) ->
                Pill(name, selected = spec in lines) {
                    draft.serversText = if (spec in lines) lines.filter { it != spec }.joinToString("\n")
                    else (lines + spec).joinToString("\n")
                }
            }
        }
    }

    SectionCard("Cache") { DnsCache(draft.cache) { draft.cache = it } }

    SectionCard("Test") { DnsTest(draft.value(), lines.isNotEmpty() && bad.isEmpty()) }
}

/** The ways that DNS can go while a connection has the VPN. */
@Composable
internal fun DnsWays(route: DnsRoute, onRoute: (DnsRoute) -> Unit) = routeOptions.forEach { o -> Option(o.title, o.subtitle, o.route == route) { onRoute(o.route) } }

@Composable
internal fun DnsCache(on: Boolean, onChange: (Boolean) -> Unit) {
    var count by remember { mutableStateOf(DnsResolver.cacheSize) }
    SwitchRow("Keep answers", "A name is asked once and the answer is reused until it expires (its TTL, at most an hour).", on, onChange)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Muted("$count names cached", Modifier.weight(1f))
        GhostButton(onClick = {
            DnsResolver.clearCache()
            count = 0
        }) { Text("Clear") }
    }
}

/** Looks a name up with [settings]. */
@Composable
internal fun DnsTest(settings: DnsSettings, ready: Boolean) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("google.com") }
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    Field(
        value = name,
        onValueChange = { name = it },
        label = { Text("Name to look up") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth(),
    )
    TonalButton(
        onClick = {
            testing = true
            result = null
            scope.launch {
                result = withContext(Dispatchers.IO) { runDnsTest(name.trim(), settings) }
                testing = false
            }
        },
        enabled = !testing && ready && name.isNotBlank(),
        modifier = Modifier.fillMaxWidth(),
    ) { Text(if (testing) "Looking up…" else "Look it up") }
    result?.let { (ok, text) ->
        SelectionContainer {
            Text(text, fontFamily = Mono, fontSize = Ds.textMono, color = if (ok) StatusColors.Good else StatusColors.Bad)
        }
    }
}

/**
 * A connection's own DNS settings: off uses the global DNS server. Shown in the connection's
 * settings; [draft] is null while it uses the global ones.
 */
@Composable
fun ConnectionDnsSection(own: Boolean, onOwnChange: (Boolean) -> Unit, draft: DnsDraft, onOpenGlobal: () -> Unit) {
    SectionCard("DNS") {
        SwitchRow(
            "Own DNS settings",
            if (own) "Used while this connection holds the VPN, instead of the global DNS server."
            else "Off: uses the global DNS server (${globalSummary()}).",
            own,
            onOwnChange,
        )
        if (!own) GhostButton(onClick = onOpenGlobal) { Text("Open global DNS settings") }
    }
    if (own) DnsEditor(draft)
}

private fun globalSummary(): String = when (Store.vault.value.dns.route) {
    DnsRoute.REMOTE -> "far end of the chain"
    DnsRoute.TUNNEL -> "through the whole chain"
    DnsRoute.FIRST_HOP -> "through the first connection"
    DnsRoute.DIRECT -> "direct"
}

/** Asks [name] (A record) with [settings], bypassing the cache. Returns success and a line to show. */
private fun runDnsTest(name: String, settings: DnsSettings): Pair<Boolean, String> = try {
    val query = DnsWire.query(name, DnsWire.TYPE_A, (Math.random() * 65535).toInt())
    val start = System.currentTimeMillis()
    // Without a connection there is no other way than directly.
    val way = if (Store.chain.isEmpty()) settings.copy(route = DnsRoute.DIRECT) else settings
    val (answer, server) = DnsResolver.resolve(query, way, useCache = false)
    val ms = System.currentTimeMillis() - start
    val ips = DnsWire.addresses(answer)
    when (DnsWire.rcode(answer)) {
        DnsWire.RCODE_OK -> true to (if (ips.isEmpty()) "No address for $name" else ips.joinToString(", ")) + "\n$ms ms · $server"
        DnsWire.RCODE_NXDOMAIN -> true to "$name doesn't exist (NXDOMAIN)\n$ms ms · $server"
        else -> false to "The server answered with error ${DnsWire.rcode(answer)}\n$server"
    }
} catch (e: Exception) {
    false to (e.message ?: e.javaClass.simpleName)
}
