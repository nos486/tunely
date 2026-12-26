package app.tunely.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.tunely.data.AdSettings
import app.tunely.data.DnsRoute
import app.tunely.data.DnsSettings
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.vpn.AppRouter
import app.tunely.vpn.DnsResolver
import app.tunely.vpn.DnsUpstream
import app.tunely.vpn.LookedUp
import app.tunely.vpn.NameLog
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

/** What the DNS tab is made of. */
enum class DnsPart(val title: String) { SERVER("Server"), REQUESTS("Requests"), ADS("Ad blocker") }

/** How a DNS server is asked. */
private enum class DnsKind(val title: String, val text: String) {
    DOH("DoH", "Encrypted, and looks like any website from outside. The best choice where DNS is watched or changed."),
    DOT("DoT", "Encrypted, on a port of its own (853), which some networks block."),
    PLAIN("Plain", "Not encrypted: the network sees every name, and can answer with something false."),
}

private fun kindOf(spec: String?): DnsKind = when (spec?.let { DnsUpstream.parse(it) }) {
    is DnsUpstream.Dot -> DnsKind.DOT
    is DnsUpstream.Plain -> DnsKind.PLAIN
    else -> DnsKind.DOH
}

/** A public DNS server. By address where that works: then no network sees a name that it could block. */
private class PublicDns(val name: String, val text: String, val doh: String?, val dot: String, val plain: String) {
    fun at(kind: DnsKind): String? = when (kind) {
        DnsKind.DOH -> doh
        DnsKind.DOT -> dot
        DnsKind.PLAIN -> plain
    }
}

private val publicDns = listOf(
    PublicDns("Cloudflare", "1.1.1.1, fast almost everywhere", "https://1.1.1.1/dns-query", "tls://1.1.1.1", "1.1.1.1"),
    PublicDns("Google", "8.8.8.8", "https://dns.google/dns-query", "tls://8.8.8.8", "8.8.8.8"),
    // Its DoH is only for HTTP/2 since December 2025.
    PublicDns("Quad9", "9.9.9.9, also blocks harmful sites", null, "tls://9.9.9.9", "9.9.9.9"),
)

/** The server that is asked when [spec] doesn't answer: another company's, and no less encrypted. */
private fun backupFor(spec: String): String {
    val google = publicDns.first { it.name == "Google" }.let { spec == it.doh || spec == it.dot || spec == it.plain }
    val other = publicDns.first { it.name == if (google) "Cloudflare" else "Google" }
    return when (kindOf(spec)) {
        // On another port as well.
        DnsKind.DOH -> other.dot
        DnsKind.DOT -> if (google) other.doh!! else other.dot
        DnsKind.PLAIN -> other.plain
    }
}

/** [spec] in words, such as "Cloudflare (DoH)". */
private fun serverTitle(spec: String): String {
    val kind = kindOf(spec)
    return "${publicDns.firstOrNull { it.at(kind) == spec }?.name ?: DnsUpstream.parse(spec)?.host ?: spec} (${kind.title})"
}

/** Who looks names up now. */
private fun dnsNow(vault: Vault): String {
    val dns = vault.effectiveDns
    val first = dns.servers.firstOrNull()?.let(::serverTitle) ?: "No server"
    return when {
        vault.chain.lastOrNull()?.vpn == true -> if (dns.route == DnsRoute.REMOTE) "The VPN's own server" else first
        vault.namesHere && vault.dns.alone -> vault.dns.servers.firstOrNull()?.let(::serverTitle) ?: "No server"
        else -> "The network's own server"
    }
}

/** All about looking up names: the server, the latest requests, and the ad blocker. */
@Composable
fun DnsTab(part: DnsPart, onPart: (DnsPart) -> Unit) {
    val vault by Store.vault.collectAsState()
    val kept = rememberSaveableStateHolder()
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                TabTopBar("DNS", dnsNow(vault)) { if (part == DnsPart.REQUESTS) IconAction(TnIcons.Trash, "Clear the list", { NameLog.clear() }) }
                Segmented(DnsPart.entries.map { it.title }, part.ordinal, { onPart(DnsPart.entries[it]) }, Modifier.padding(start = Ds.screen, end = Ds.screen, bottom = 8.dp))
            }
        },
    ) { pad ->
        val padding = PaddingValues(start = Ds.screen, end = Ds.screen, top = pad.calculateTopPadding() + 6.dp, bottom = pad.calculateBottomPadding() + 24.dp)
        kept.SaveableStateProvider(part) {
            when (part) {
                DnsPart.SERVER -> DnsServerPart(vault, padding)
                DnsPart.REQUESTS -> NamesPart(vault, padding)
                DnsPart.ADS -> AdBlockPart(padding)
            }
        }
    }
}

/** The first part of the tab as a page of its own, for a connection's settings. */
@Composable
fun DnsPage(onBack: () -> Unit) {
    val vault by Store.vault.collectAsState()
    Scaffold(containerColor = MaterialTheme.colorScheme.background, topBar = { BackTopBar("DNS server", onBack) }) { pad ->
        DnsServerPart(vault, PaddingValues(start = Ds.screen, end = Ds.screen, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 24.dp))
    }
}

/** Which server is asked, and which way. Each choice holds at once. */
@Composable
private fun DnsServerPart(vault: Vault, padding: PaddingValues) {
    val dns = vault.dns
    fun set(next: DnsSettings) = applyDns(Store.effectiveDns()) { Store.setDns(next) }
    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(padding),
        verticalArrangement = Arrangement.spacedBy(Ds.gapXl),
    ) {
        if (AppRouter.supported) Alone(vault, ::set) else Note("To use your DNS server without a VPN too, Android 10 or newer is needed.")
        Servers(dns, inUse = dns.alone || vault.effectiveDns.route != DnsRoute.REMOTE, ::set)
        SectionCard("While a VPN is connected") {
            DnsWays(dns.route) { set(dns.copy(route = it)) }
            if (vault.effectiveDns != dns && vault.chain.isNotEmpty()) Note("The connection that is on has DNS settings of its own, and those hold now.")
        }
        var more by rememberSaveable { mutableStateOf(false) }
        AdvancedSection("Test and cache", "Look a name up with the server above", more, { more = it }) {
            DnsTest(dns, dns.servers.isNotEmpty())
            Line()
            DnsCache(dns.cache) { set(dns.copy(cache = it)) }
        }
    }
}

/** What Tunely does about names without a connection, as the Intra app does. */
@Composable
private fun Alone(vault: Vault, set: (DnsSettings) -> Unit) {
    val dns = vault.dns
    val vpnOnly = vault.appRoutes.vpnOnly.isNotEmpty()
    Panel(color = if (dns.alone) Fill.active else Fill.panel) {
        ListRow(
            ALONE_TITLE,
            if (dns.alone) "The DNS server below is asked directly while no VPN is connected, as the Intra app does. If it can't be reached, sites don't open."
            else "Off: without a VPN, the Wi-Fi or mobile network's own DNS server is asked. On, the server below is asked instead, as the Intra app does.",
            trailing = { Toggle(dns.alone, { set(dns.copy(alone = it)) }, Modifier.semantics { contentDescription = ALONE_TITLE }) },
        )
        if (dns.alone) {
            Line()
            ListRow(
                SPLIT_TITLE,
                "Intra's trick, without a VPN: a site that doesn't answer is tried again with its name cut in two, so a simple filter can't read it. " +
                    "It takes more battery, because all traffic then passes through Tunely. It doesn't help where the filter puts the pieces together, or blocks the site's address.",
                trailing = { Toggle(dns.split, { set(dns.copy(split = it)) }, Modifier.semantics { contentDescription = SPLIT_TITLE }) },
            )
        }
    }
    if (dns.alone) {
        if (!vault.on) FirewallHint(vault)
        PrivateDnsNote()
        if (kindOf(dns.servers.firstOrNull()) == DnsKind.PLAIN) Note("A plain DNS server is not encrypted, so the network can still see and change what is asked. Choose DoH or DoT below.")
        if (vpnOnly) Note("Not used while some apps may only use the VPN: their names have to go through it, and Android doesn't always say whose a name is. The others' names are then looked up by the network's DNS server.")
    }
}

internal const val ALONE_TITLE = "My DNS server without a VPN"
internal const val SPLIT_TITLE = "Open sites blocked by name"

@Composable
private fun Servers(dns: DnsSettings, inUse: Boolean, set: (DnsSettings) -> Unit) = SectionCard("DNS server") {
    val first = dns.servers.firstOrNull()
    var kind by rememberSaveable { mutableStateOf(kindOf(first)) }
    val known = publicDns.firstOrNull { it.at(kindOf(first)) == first }
    var typing by rememberSaveable { mutableStateOf(known == null) }
    val backup = dns.servers.size > 1

    fun use(spec: String, second: Boolean = backup) = set(dns.copy(servers = listOfNotNull(spec, if (second) backupFor(spec) else null)))

    if (!inUse) Muted("Not asked now. Turn on \"$ALONE_TITLE\" above, or choose another way below for when a VPN is connected.")
    Segmented(DnsKind.entries.map { it.title }, kind.ordinal, {
        kind = DnsKind.entries[it]
        // The same company, asked the new way.
        if (!typing) known?.at(kind)?.let { spec -> use(spec) }
    })
    Muted(kind.text)
    publicDns.forEach { p ->
        val spec = p.at(kind) ?: return@forEach
        Option(p.name, p.text, !typing && spec == first) {
            typing = false
            use(spec)
        }
    }
    Option("My own", if (known == null && first != null) dns.servers.joinToString(", ") else "Any other server, also of your company or at home", typing) { typing = true }
    if (!typing) {
        SwitchRow("Backup server", if (first == null) "Another one is asked if this one doesn't answer." else "${serverTitle(dns.servers.getOrNull(1) ?: backupFor(first))} is asked if this one doesn't answer.", backup) { on -> if (first != null) use(first, on) }
        return@SectionCard
    }
    var text by rememberSaveable { mutableStateOf(dns.servers.joinToString("\n")) }
    val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val bad = lines.filter { DnsUpstream.parse(it) == null }
    Field(
        value = text,
        onValueChange = { text = it },
        label = { Text("One per line, tried in order") },
        textStyle = TextStyle(fontFamily = Mono, fontSize = 12.5.sp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth(),
        supportingText = {
            Text(
                if (bad.isNotEmpty()) "Can't read: ${bad.joinToString(", ")}" else "https://host/dns-query (DoH) · tls://host (DoT) · 1.1.1.1 · tcp://1.1.1.1",
                color = if (bad.isNotEmpty()) StatusColors.Bad else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
    TonalButton(
        onClick = {
            set(dns.copy(servers = lines))
            kind = kindOf(lines.first())
        },
        enabled = lines.isNotEmpty() && bad.isEmpty() && lines != dns.servers, modifier = Modifier.fillMaxWidth(),
    ) { Text(if (lines == dns.servers) "In use" else "Use these") }
}

private val clock = DateTimeFormatter.ofPattern("HH:mm:ss")

/** The latest names that were looked up, new ones as they come. */
@Composable
private fun NamesPart(vault: Vault, padding: PaddingValues) {
    var query by rememberSaveable { mutableStateOf("") }
    var show by rememberSaveable { mutableStateOf(0) }
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    val owner = LocalLifecycleOwner.current
    val all by produceState(remember { NameLog.latest() }, owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = NameLog.latest()
                delay(1_000)
            }
        }
    }
    val fits = all.filter { (show == 0 || it.blocked) && it.name.contains(query.trim(), ignoreCase = true) }
    fun change(next: AdSettings) {
        Store.setAds(next)
        DnsResolver.clearCache()
    }
    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = padding) {
        item(key = "search") {
            Column(verticalArrangement = Arrangement.spacedBy(Ds.gapM)) {
                SearchField(query, "Search names") { query = it }
                Segmented(listOf("All", "Blocked"), show, { show = it })
            }
        }
        val vpn = vault.chain.lastOrNull()?.vpn == true
        val unseen = when {
            !vault.on && !vpn -> "Names are not seen now, because the firewall and the VPN are off."
            vpn && vault.effectiveDns.route == DnsRoute.REMOTE ->
                if (vault.ads.on) "The VPN's own server looks names up now, so only what apps then connect to is listed. To see every request, choose \"Through the VPN\" under Server."
                else "The VPN's own server looks names up now, so few or none are seen here. To see them, choose \"Through the VPN\" under Server."
            !vpn && !vault.namesHere -> "The network's own server looks names up now. To see them here, turn on \"$ALONE_TITLE\" under Server, or the ad blocker."
            else -> null
        }
        if (unseen != null) item(key = "unseen") { Note(unseen, Tone.Warn, Modifier.padding(top = Ds.gapM)) }
        else if (fits.isEmpty()) item(key = "none") { Muted(if (all.isEmpty()) "Nothing yet. Open an app, and the names it asks for appear here." else "Nothing here fits.", Modifier.padding(start = 4.dp, top = 14.dp)) }
        rows(fits, { it.id }) { r, modifier -> NameRow(r, vault.ads, open == r.id, modifier, { open = if (open == r.id) null else r.id }, ::change) }
        item(key = "hint") {
            Column(Modifier.padding(start = 4.dp, end = 4.dp, top = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Muted("The last 500 names, kept in memory only and gone when Tunely ends. Android asks for all apps, so which app it was is not known. For that, see Live under Firewall.")
                Muted("Battery: this list costs next to nothing. Tunely sees the names in any case while it looks them up.")
            }
        }
    }
}

@Composable
private fun NameRow(r: LookedUp, ads: AdSettings, open: Boolean, modifier: Modifier, onClick: () -> Unit, change: (AdSettings) -> Unit) = RowFrame(modifier, "Show what can be done", onClick) {
    Column(Modifier.weight(1f)) {
        Text(r.name, fontFamily = Mono, fontSize = 12.5.sp, maxLines = if (open) 4 else 1, overflow = TextOverflow.Ellipsis)
        val by = when (r.by) {
            null -> null
            NameLog.CACHE -> "From the cache"
            NameLog.NETWORK -> "The network's server"
            else -> serverTitle(r.by!!)
        }
        Muted(
            listOfNotNull(clock.format(Instant.ofEpochMilli(r.at).atZone(ZoneId.systemDefault())), by, "${r.ms} ms".takeIf { by != null && r.by != NameLog.CACHE }, "${r.times} times".takeIf { r.times > 1 }).joinToString(" · "),
            lines = 1,
        )
        if (open) {
            r.error?.let { Muted("No answer: $it", color = StatusColors.Bad) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                if (!ads.on) Muted("To block this name, turn on the ad blocker.")
                else if (r.name in ads.allowed || r.name !in ads.blocked && !r.blocked) TonalButton(onClick = { change(ads.block(r.name)) }) { Text("Block this name") }
                else TonalButton(onClick = { change(ads.allow(r.name)) }) { Text("Allow this name") }
            }
        }
    }
    if (r.blocked) Text("Blocked", fontSize = Ds.textMeta, color = StatusColors.Bad)
    else if (r.error != null) Text("No answer", fontSize = Ds.textMeta, color = StatusColors.Warn)
}
