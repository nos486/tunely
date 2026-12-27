package app.tunely.mac.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tunely.Attention
import app.tunely.data.AdSettings
import app.tunely.data.DnsRoute
import app.tunely.data.DnsSettings
import app.tunely.data.Profile
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.mac.MacHost
import app.tunely.mac.Os
import app.tunely.ui.ALONE_TITLE
import app.tunely.ui.DnsKind
import app.tunely.ui.DnsPart
import app.tunely.ui.SPLIT_TITLE
import app.tunely.ui.TnIcons
import app.tunely.ui.backupFor
import app.tunely.ui.dnsNow
import app.tunely.ui.dnsPresets
import app.tunely.ui.dnsWays
import app.tunely.ui.kindOf
import app.tunely.ui.publicDns
import app.tunely.ui.serverTitle
import app.tunely.vpn.DnsResolver
import app.tunely.vpn.DnsUpstream
import app.tunely.vpn.DnsWire
import app.tunely.vpn.LookedUp
import app.tunely.vpn.NameLog
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** All about looking up names: the server, the latest requests, and the ad blocker. The same as on Android. */
@Composable
fun DnsPage(host: MacHost, actions: Actions) {
    val vault by Store.vault.collectAsState()
    val whole by host.wholeMac.collectAsState()
    val part = actions.dnsPart
    // Without the tunnel, names never come to Tunely by themselves.
    PageFrame("DNS", dnsNow(if (whole) vault else vault.copy(dns = vault.dns.copy(alone = false))), actions = {
        if (part == DnsPart.REQUESTS) IconAction(TnIcons.Trash, "Clear the list") { NameLog.clear() }
    }, scroll = false) {
        Choice(DnsPart.entries.map { it to it.title }, part) { actions.dnsPart = it }
        if (!whole) AppsNeedVpn(actions)
        when (part) {
            DnsPart.SERVER -> Scrolling { ServerPart(vault, actions) }
            DnsPart.REQUESTS -> NamesPart(vault, whole, actions)
            DnsPart.ADS -> Scrolling { AdsPart(vault, whole, actions) }
        }
    }
}

/** Which server is asked, and which way. Each choice holds at once. */
@Composable
private fun ServerPart(vault: Vault, actions: Actions) {
    val dns = vault.dns
    fun set(next: DnsSettings) = actions.save { Store.setDns(next) }
    Alone(vault, actions, ::set)
    Caption("DNS server")
    Servers(dns, inUse = dns.alone || vault.effectiveDns.route != DnsRoute.REMOTE, ::set)
    Caption("While a VPN is connected")
    Panel {
        DnsWays(dns.route) { set(dns.copy(route = it)) }
        if (vault.effectiveDns != dns && vault.vpnEntry != null) Note("The connection that is on has DNS settings of its own, and those hold now.")
    }
    Caption("Test and cache")
    DnsTest(dns, dns.servers.isNotEmpty())
    DnsCache(dns.cache) { set(dns.copy(cache = it)) }
}

/** What Tunely does about names without a connection, as the Intra app does. */
@Composable
private fun Alone(vault: Vault, actions: Actions, set: (DnsSettings) -> Unit) {
    val dns = vault.dns
    Panel(active = dns.alone) {
        Toggle(
            ALONE_TITLE,
            if (dns.alone) "The DNS server below is asked directly while no VPN is connected, as the Intra app does. If it can't be reached, sites don't open."
            else "Off: without a VPN, the network's own DNS server is asked. On, the server below is asked instead, as the Intra app does.",
            dns.alone,
        ) { set(dns.copy(alone = it)) }
        if (dns.alone) {
            Line()
            Toggle(
                SPLIT_TITLE,
                "Intra's trick, without a VPN: a site that doesn't answer is tried again with its name cut in two, so a simple filter can't read it. " +
                    "It takes more battery, because all traffic then passes through Tunely. It doesn't help where the filter puts the pieces together, or blocks the site's address.",
                dns.split,
            ) { set(dns.copy(split = it)) }
        }
    }
    if (!dns.alone) return
    if (!vault.on) WallHint(vault, actions)
    if (kindOf(dns.servers.firstOrNull()) == DnsKind.PLAIN) Banner("A plain DNS server is not encrypted, so the network can still see and change what is asked. Choose DoH or DoT below.", Status.Warn)
    if (vault.appRoutes.vpnOnly.isNotEmpty()) Banner(
        "Not used while some apps may only use the VPN: their names have to go through it, and the system doesn't say whose a name is. The others' names are then looked up by the network's DNS server.", Status.Warn,
    )
}

@Composable
private fun Servers(dns: DnsSettings, inUse: Boolean, set: (DnsSettings) -> Unit) = Panel {
    val first = dns.servers.firstOrNull()
    var kind by remember { mutableStateOf(kindOf(first)) }
    val known = publicDns.firstOrNull { it.at(kindOf(first)) == first }
    var typing by remember { mutableStateOf(known == null) }
    val backup = dns.servers.size > 1

    fun use(spec: String, second: Boolean = backup) = set(dns.copy(servers = listOfNotNull(spec, if (second) backupFor(spec) else null)))

    if (!inUse) Note("Not asked now. Turn on \"$ALONE_TITLE\" above, or choose another way below for when a VPN is connected.")
    Setting("How it is asked", kind.text) {
        Choice(DnsKind.entries.map { it to it.title }, kind) {
            kind = it
            // The same company, asked the new way.
            if (!typing) known?.at(it)?.let { spec -> use(spec) }
        }
    }
    publicDns.forEach { p ->
        val spec = p.at(kind) ?: return@forEach
        Option(p.name, p.text, !typing && spec == first) {
            typing = false
            use(spec)
        }
    }
    Option("My own", if (known == null && first != null) dns.servers.joinToString(", ") else "Any other server, also of your company or at home", typing) { typing = true }
    if (!typing) {
        Toggle("Backup server", if (first == null) "Another one is asked if this one doesn't answer" else "${serverTitle(dns.servers.getOrNull(1) ?: backupFor(first))} is asked if this one doesn't answer", backup) { on ->
            if (first != null) use(first, on)
        }
        return@Panel
    }
    var text by remember { mutableStateOf(dns.servers.joinToString("\n")) }
    val lines = serversIn(text)
    val bad = badServers(lines)
    ServersField(text, bad) { text = it }
    Row {
        Action(if (lines == dns.servers) "In use" else "Use these", strong = lines != dns.servers, enabled = lines.isNotEmpty() && bad.isEmpty() && lines != dns.servers) {
            set(dns.copy(servers = lines))
            kind = kindOf(lines.first())
        }
    }
}

private fun serversIn(text: String): List<String> = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
private fun badServers(lines: List<String>): List<String> = lines.filter { DnsUpstream.parse(it) == null }

@Composable
private fun ServersField(text: String, bad: List<String>, onChange: (String) -> Unit) {
    Field("One per line, tried in order", text, onChange, Modifier.fillMaxWidth(), hint = "https://1.1.1.1/dns-query", lines = 3)
    if (bad.isNotEmpty()) Note("Can't read: ${bad.joinToString(", ")}", Status.Bad)
    else Note("https://host/dns-query (DoH) · tls://host (DoT) · 1.1.1.1 · tcp://1.1.1.1")
}

private val clock = DateTimeFormatter.ofPattern("HH:mm:ss")

/** The latest names that were looked up, new ones as they come. */
@Composable
private fun NamesPart(vault: Vault, whole: Boolean, actions: Actions) {
    var query by remember { mutableStateOf("") }
    var blocked by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<Long?>(null) }
    val watched by Attention.watched.collectAsState()
    val all by produceState(remember { NameLog.latest() }, watched) {
        while (watched) {
            value = NameLog.latest()
            delay(1_000)
        }
    }
    val fits = all.filter { (!blocked || it.blocked) && it.name.contains(query.trim(), ignoreCase = true) }
    fun change(next: AdSettings) {
        actions.save { Store.setAds(next) }
        DnsResolver.clearCache()
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("", query, { query = it }, Modifier.weight(1f), hint = "Search names", icon = TnIcons.Search)
        Choice(listOf(false to "All", true to "Blocked"), blocked) { blocked = it }
    }
    val vpn = vault.vpnEntry != null
    val unseen = when {
        !whole -> null
        !vault.on && !vpn -> "Names are not seen now, because the firewall and the VPN are off."
        vpn && vault.effectiveDns.route == DnsRoute.REMOTE ->
            if (vault.ads.on) "The VPN's own server looks names up now, so only what apps then connect to is listed. To see every request, choose \"Through the VPN\" under Server."
            else "The VPN's own server looks names up now, so few or none are seen here. To see them, choose \"Through the VPN\" under Server."
        !vpn && !vault.namesHere -> "The network's own server looks names up now. To see them here, turn on \"$ALONE_TITLE\" under Server, or the ad blocker."
        else -> null
    }
    if (unseen != null) Banner(unseen, Status.Warn)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
        if (unseen == null && fits.isEmpty()) item(key = "none") { Note(if (all.isEmpty()) "Nothing yet. Open an app, and the names it asks for appear here." else "Nothing here fits.") }
        group("", fits, { it.id }) { r -> NameRow(r, vault.ads, open == r.id, { open = if (open == r.id) null else r.id }, ::change) }
        item(key = "hint") {
            Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Note("The last 500 names, kept in memory only and gone when Tunely ends. The system asks for all apps, so which app it was is not known. For that, see Live under Firewall.")
                Note("Battery: this list costs next to nothing. Tunely sees the names in any case while it looks them up.")
            }
        }
    }
}

@Composable
private fun NameRow(r: LookedUp, ads: AdSettings, open: Boolean, onClick: () -> Unit, change: (AdSettings) -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Show what can be done", onClick = onClick).heightIn(min = 44.dp).padding(horizontal = 14.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Column(Modifier.weight(1f)) {
        Text(r.name, fontFamily = Mono, fontSize = 12.sp, maxLines = if (open) 4 else 1, overflow = TextOverflow.Ellipsis)
        if (open) r.error?.let { Note("No answer: $it", Status.Bad) }
        if (open && !ads.on) Note("To block this name, turn on the ad blocker.")
    }
    if (open && ads.on) {
        if (r.name in ads.allowed || r.name !in ads.blocked && !r.blocked) Action("Block this name") { change(ads.block(r.name)) }
        else Action("Allow this name") { change(ads.allow(r.name)) }
    }
    if (r.blocked) Tag("Blocked", Status.Bad) else if (r.error != null) Tag("No answer", Status.Warn)
    if (r.times > 1) Note("${r.times} times", lines = 1)
    val by = when (r.by) {
        null -> null
        NameLog.CACHE -> "From the cache"
        NameLog.NETWORK -> "The network's server"
        else -> serverTitle(r.by!!) + ", ${r.ms} ms"
    }
    if (by != null) Note(by, lines = 1)
    Box(Modifier.width(56.dp), Alignment.CenterEnd) { Note(clock.format(Instant.ofEpochMilli(r.at).atZone(ZoneId.systemDefault())), lines = 1) }
}

/** The ways that DNS can go while a connection has the VPN. */
@Composable
private fun DnsWays(route: DnsRoute, onRoute: (DnsRoute) -> Unit) = dnsWays.forEach { w -> Option(w.title, w.text, route == w.route) { onRoute(w.route) } }

@Composable
private fun DnsCache(on: Boolean, onChange: (Boolean) -> Unit) {
    var count by remember { mutableStateOf(DnsResolver.cacheSize) }
    Panel {
        Toggle("Keep answers", "A name is asked once and the answer is reused until it expires (its TTL, at most an hour)", on, onChange)
        Line()
        Setting("$count names cached") {
            Action("Clear") {
                DnsResolver.clearCache()
                count = 0
            }
        }
    }
}

/** Looks a name up with [settings]. */
@Composable
private fun DnsTest(settings: DnsSettings, ready: Boolean) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("google.com") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    Panel {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Name to look up", name, { name = it }, Modifier.weight(1f))
            Action(if (busy) "Looking it up…" else "Look it up", enabled = !busy && name.isNotBlank() && ready) {
                busy = true
                scope.launch {
                    result = withContext(Dispatchers.IO) { lookUp(name.trim(), settings) }
                    busy = false
                }
            }
        }
        result?.let { (ok, text) -> SelectionContainer { Text(text, fontFamily = Mono, fontSize = 12.sp, color = if (ok) Status.Good else Status.Bad) } }
    }
}

private fun lookUp(name: String, settings: DnsSettings): Pair<Boolean, String> = try {
    val start = System.currentTimeMillis()
    // Without a connection there is no other way than directly.
    val way = if (Store.vault.value.vpnEntry == null) settings.copy(route = DnsRoute.DIRECT) else settings
    val (answer, server) = DnsResolver.resolve(DnsWire.query(name, DnsWire.TYPE_A, 0x5456), way, useCache = false)
    val took = "${System.currentTimeMillis() - start} ms, $server"
    when (DnsWire.rcode(answer)) {
        DnsWire.RCODE_OK -> true to DnsWire.addresses(answer).joinToString(", ").ifEmpty { "No address for $name" } + "\n$took"
        DnsWire.RCODE_NXDOMAIN -> true to "$name does not exist\n$took"
        else -> false to "The server answered with error ${DnsWire.rcode(answer)}\n$took"
    }
} catch (e: Exception) {
    false to (e.message ?: e.javaClass.simpleName)
}

/** A connection's own DNS settings while they are being changed. */
class DnsDraft(first: DnsSettings) {
    var route by mutableStateOf(first.route)
    var text by mutableStateOf(first.servers.joinToString("\n"))
    var cache by mutableStateOf(first.cache)

    val servers: List<String> get() = serversIn(text)
    val value: DnsSettings get() = DnsSettings(route, servers, cache)

    /** Why these can't be used, or null. */
    val problem: String?
        get() {
            val bad = badServers(servers)
            return when {
                bad.isNotEmpty() -> "Not a DNS server: ${bad.joinToString(", ")}"
                route != DnsRoute.REMOTE && servers.isEmpty() -> "Enter at least one DNS server"
                else -> null
            }
        }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DnsForm(draft: DnsDraft) {
    Panel { DnsWays(draft.route) { draft.route = it } }
    if (draft.route == DnsRoute.REMOTE) return
    Panel {
        ServersField(draft.text, badServers(draft.servers)) { draft.text = it }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            dnsPresets.forEach { (name, server) ->
                val on = server in draft.servers
                Pill(name, on) { draft.text = (if (on) draft.servers - server else draft.servers + server).joinToString("\n") }
            }
        }
    }
    DnsCache(draft.cache) { draft.cache = it }
    DnsTest(draft.value, draft.problem == null)
}

/** The DNS settings of one connection, in its form. */
class OwnDns(p: Profile) {
    var on by mutableStateOf(p.dns != null)
    val draft = DnsDraft(p.dns ?: Store.vault.value.dns)

    /** Null for the ones that hold for all. */
    fun checked(onProblem: (String) -> Unit): DnsSettings? {
        if (!on) return null
        draft.problem?.let(onProblem)
        return draft.value
    }
}

@Composable
fun OwnDnsPanel(own: OwnDns) {
    Panel { Toggle("DNS settings of its own", "While it holds the VPN, instead of those of the DNS page", own.on) { own.on = it } }
    if (own.on) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { DnsForm(own.draft) }
}
