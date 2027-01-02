package app.tunely.mac

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.tunely.Host
import app.tunely.data.AdSettings
import app.tunely.data.movable
import app.tunely.data.firewallRules
import app.tunely.data.AppGroup
import app.tunely.data.AppMode
import app.tunely.data.AppRoutes
import app.tunely.data.Bridge
import app.tunely.data.ChainEntry
import app.tunely.data.DnsSettings
import app.tunely.data.ExitIp
import app.tunely.data.Exit
import app.tunely.data.Filter
import app.tunely.data.Forward
import app.tunely.data.ForwardType
import app.tunely.data.KeyhanLogin
import app.tunely.data.KeyhanServer
import app.tunely.data.FortiMode
import app.tunely.data.Kind
import app.tunely.data.LogBus
import app.tunely.data.OwnRule
import app.tunely.data.PortTunnel
import app.tunely.data.Profile
import app.tunely.data.TunnelRule
import app.tunely.data.Protocol
import app.tunely.data.RouteProfile
import app.tunely.data.SiteRules
import app.tunely.data.Store
import app.tunely.data.Templates
import app.tunely.data.Usage
import app.tunely.data.UsageHistory
import app.tunely.data.Used
import app.tunely.data.withGroup
import app.tunely.geo.AdBlock
import app.tunely.geo.AdListStatus
import app.tunely.geo.GeoRules
import app.tunely.mac.ui.Action
import app.tunely.mac.ui.Actions
import app.tunely.mac.ui.App
import app.tunely.mac.ui.AppSheetContent
import app.tunely.mac.ui.Editor
import app.tunely.mac.ui.Field
import app.tunely.mac.ui.FilterDraft
import app.tunely.mac.ui.FilterForm
import app.tunely.mac.ui.FirewallPart
import app.tunely.mac.ui.GroupForm
import app.tunely.mac.ui.KeyhanEditor
import app.tunely.mac.ui.Look
import app.tunely.mac.ui.ModeQuestion
import app.tunely.mac.ui.NewProfile
import app.tunely.mac.ui.Option
import app.tunely.mac.ui.OtherVpnBanner
import app.tunely.mac.ui.Over
import app.tunely.mac.ui.Page
import app.tunely.mac.ui.NewRuleSheet
import app.tunely.mac.ui.PickApps
import app.tunely.mac.ui.PickAppsSheet
import app.tunely.mac.ui.ProfileGroups
import app.tunely.mac.ui.showCards
import app.tunely.mac.ui.targetOf
import app.tunely.mac.ui.RequestSheetContent
import app.tunely.mac.ui.SheetCard
import app.tunely.mac.ui.ShortcutChoices
import app.tunely.mac.ui.Span
import app.tunely.mac.ui.Start
import app.tunely.mac.ui.Status
import app.tunely.service.ForwardStatus
import app.tunely.service.Phase
import app.tunely.service.TunnelHub
import app.tunely.service.TunnelStatus
import app.tunely.ui.DnsPart
import app.tunely.ui.PortForm
import app.tunely.ui.PortStart
import app.tunely.ui.ProxyPart
import app.tunely.ui.ShortcutPlace
import app.tunely.ui.Traffic
import app.tunely.vpn.NameLog
import app.tunely.vpn.Requests
import app.tunely.vpn.ProxyUse
import app.tunely.vpn.SharedProxy
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import javax.swing.SwingUtilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Draws each page without a window, into build/screens. */
class ScreensTest {
    @Test fun drawsEveryPage() {
        val dir = Files.createTempDirectory("tunely").toFile()
        val host = MacHost(dir, File(dir, "xray"), { ByteArray(32) }, fakeProxy(dir),
            meter = AppMeter(emptyList(), { ProcessBuilder("sleep", "100").start() }), vpn = FakeHelper(dir).vpn)
        host.setWholeMac(false)
        Host.current = host
        freshStore()
        GeoRules.init()
        val day = LocalDate.now().toEpochDay()
        val apps = listOf(Here.CHROME to 900, Here.TELEGRAM to 420, AppMeter.SYSTEM to 60, Here.SLACK to 35, Here.GIT to 4)
        File(dir, "usage.json").writeText(Json.encodeToString(UsageHistory.serializer(), UsageHistory(
            (0L..29L).associate { d -> day - d to apps.associate { (app, mb) -> app to Used(mb * 70_000L * (1 + d % 4), mb * 1_000_000L * (1 + d * 5 % 7)) } },
            apps.withIndex().associate { (i, a) -> a.first to System.currentTimeMillis() - i * 700_000L },
        )))
        Usage.init()
        val list = listOf(
            Profile(kind = Kind.SSH, name = "Office server", host = "203.0.113.7", username = "admin"),
            Profile(kind = Kind.XRAY, name = "Frankfurt", host = "de.example.com", port = 443, xrayLink = "vless://b831381d-6324-4d53-ad4f-8cda48b30811@de.example.com:443?type=ws&security=tls#Frankfurt"),
            Profile(kind = Kind.WIREGUARD, name = "Home", host = "home.example.com", port = 51820),
            Profile(kind = Kind.KEYHAN, keyhan = KeyhanLogin(fileName = "company.usf", params = "AAEC", userId = 7, servers = listOf(KeyhanServer("vpn.example.com", 1)))),
        )
        Store.setKeyhanOn(true)
        list.forEach(Store::upsert)
        Store.startNextTo(list[0].id, vpn = false)
        Store.startNextTo(list[1].id, vpn = true, via = list[0].id)
        TunnelHub.update(list[0].id) { it.copy(phase = Phase.CONNECTED, since = System.currentTimeMillis() - 754_000, sent = 1_200_000, received = 48_000_000, proxyPort = 52011) }
        TunnelHub.update(list[1].id) { it.copy(phase = Phase.CONNECTED, since = System.currentTimeMillis() - 750_000, sent = 1_100_000, received = 47_000_000, latencyMs = 142, proxyPort = 52012) }
        Store.setFirewall(true)
        host.follow(list[1], 52012)
        host.syncWall()
        LogBus.ok(list[1], "Tunnel up, 0 of 0 forwards ready")
        Store.putExitIp(list[1], ExitIp("198.51.100.24", "DE", System.currentTimeMillis()))
        for (i in 0..59) Traffic.sample(
            TunnelHub.status.value.mapValues { (_, s) -> s.copy(sent = s.sent + i * i * 900L, received = s.received + (i * 80_000L) + (i % 9) * (i % 7) * 60_000L) },
            now = System.currentTimeMillis() - (60 - i) * 1000,
        )

        // Ports and reverse tunnels, beside the VPN.
        val ports = listOf(
            PortTunnel("port", list[0].id, Forward("port", ForwardType.REMOTE, "0.0.0.0", 8080), on = true),
            PortTunnel("socks", list[0].id, Forward("socks", ForwardType.REMOTE_SOCKS, "127.0.0.1", 1080), on = true, rules = listOf(TunnelRule(Filter(target = list[1].id), "s-youtube"))),
            PortTunnel("db", list[0].id, Forward("db", ForwardType.LOCAL, "127.0.0.1", 5432, "10.0.0.8", 5432), on = true, name = "Company database"),
        )
        ports.forEachIndexed { i, t ->
            Store.putTunnel(t)
            val since = System.currentTimeMillis() - (i + 1) * 5_000_000L
            TunnelHub.update(t.key) { TunnelStatus(Phase.CONNECTED, since = since, forwards = mapOf(t.forward.id to ForwardStatus(true, ""))) }
        }

        val start = System.currentTimeMillis()
        Usage.report(emptyMap(), now = start)
        Usage.report(mapOf(Here.CHROME to Used(41_000, 2_300_000), Here.TELEGRAM to Used(3_000, 120_000)), now = start + 1_000)

        // Tiles for icons: those apps are not here.
        AppIcons.read = { app ->
            BufferedImage(96, 96, BufferedImage.TYPE_INT_ARGB).apply {
                createGraphics().apply {
                    color = Color.getHSBColor((app.hashCode() and 0xFFFF) / 65536f, 0.65f, 0.9f)
                    fillRoundRect(8, 8, 80, 80, 36, 36)
                    dispose()
                }
            }.toComposeImageBitmap()
        }
        val out = File(System.getProperty("tunely.screens")).apply { mkdirs() }
        Usage.history.value.last.keys.forEach { AppIcons.icon(it) }
        // Only shown: it starts nothing.
        val tunnels = Tunnels(host, CoroutineScope(Job().apply { cancel() }))
        // With few ways, before there are any rules.
        host.setWholeMac(true)
        Store.setTheme(2)
        for (width in listOf(820, 1240, 1800)) draw(File(out, "home-few-$width.png"), 1000, width) { App(host, tunnels) }
        host.setWholeMac(false)
        Store.setRule("s-youtube", list[0].id)
        Store.putOwnRule(OwnRule(name = "Office network", sites = listOf("10.20.0.0/16", "company.com"), target = list[0].id))
        Store.putOwnRule(OwnRule(sites = listOf("bank.example"), target = AppRoutes.DIRECT))
        Store.setApp(Here.CHROME, list[0].id)
        Store.setApp(Here.STEAM, AppRoutes.DIRECT)
        Store.setApp(Here.WEATHER, AppRoutes.BLOCK)
        Store.vault.value.appRoutes.apps.keys.forEach { AppIcons.icon(it) }
        for (mode in 1..2) {
            Store.setTheme(mode)
            for (page in Page.entries) {
                val png = draw(File(out, "${page.name.lowercase()}-${if (mode == 1) "light" else "dark"}.png")) { App(host, tunnels, first = page) }
                assertTrue(png.size > 5_000)
            }
        }
        // All of the first page, and as in a narrow window.
        host.setWholeMac(true)
        for (mode in 1..2) {
            Store.setTheme(mode)
            draw(File(out, "home-whole-$mode.png"), 1000) { App(host, tunnels) }
        }
        for (width in listOf(820, 1240, 1800)) draw(File(out, "home-many-$width.png"), 1000, width) { App(host, tunnels) }
        draw(File(out, "app-sheet.png"), 900) { Look(2) { Box(Modifier.fillMaxSize(), Alignment.Center) { SheetCard("Telegram", {}) { AppSheetContent(Here.TELEGRAM, host, Actions(tunnels)) } } } }
        draw(File(out, "pick-apps.png")) { Look(2) { Box(Modifier.fillMaxSize(), Alignment.Center) { SheetCard("Direct, without VPN", {}) { PickApps("They go around the VPN.", setOf(Here.STEAM)) {} } } } }
        Store.setAds(AdSettings(on = true))
        for (mode in 1..2) {
            Store.setTheme(mode)
            draw(File(out, "home-buttons-$mode.png"), 1000) { App(host, tunnels) }
        }
        draw(File(out, "home-buttons-edit.png"), 900) {
            Look(2) {
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    SheetCard("Buttons on Home", { Action("Done", strong = true) {} }) {
                        ShortcutChoices(Store.vault.value, TunnelHub.status.value, SharedProxy.State(), AdListStatus(), ShortcutPlace(computer = true, wall = null), Actions(tunnels))
                    }
                }
            }
        }
        Store.setAds(AdSettings())
        for ((name, way) in listOf("pick-vpn" to SiteRules.VPN, "pick-own" to list[0].id)) draw(File(out, "$name.png")) { Look(2) { PickAppsSheet(way, Actions(tunnels)) {} } }
        Store.setTheme(1)
        for (span in Span.entries) draw(File(out, "reports-${span.name.lowercase()}.png")) { App(host, tunnels, first = Page.REPORTS, span = span) }
        // The local network has the proxy too.
        Store.setShareProxy(true)
        showShared(SharedProxy.State(listOf("192.168.1.2"), 2))
        useProxy()
        proxyTraffic(System.currentTimeMillis())
        for (mode in 1..2) {
            Store.setTheme(mode)
            draw(File(out, "proxy-tunnels-$mode.png"), 1000) { App(host, tunnels, first = Page.PROXY, proxy = ProxyPart.TUNNELS) }
            draw(File(out, "proxy-$mode.png"), 1200) { App(host, tunnels, first = Page.PROXY) }
            draw(File(out, "proxy-user-$mode.png"), 900) { App(host, tunnels, first = Page.PROXY, over = Over.ProxyUser("192.168.1.20")) }
            draw(File(out, "proxy-new-$mode.png"), 1100) { App(host, tunnels, first = Page.PROXY, over = Over.Port(PortForm.new(Store.vault.value, PortStart.GIVE))) }
        }
        val bridge = Bridge(name = "Home bridge", host = "203.0.113.7", username = "me", port = 23456, secret = "s", giveKey = "g", useKey = "u", exit = list[0].id)
        Store.setTheme(2)
        draw(File(out, "bridge-none.png")) { App(host, tunnels, first = Page.PROXY, proxy = ProxyPart.BRIDGE) }
        draw(File(out, "bridge-new.png"), 1000) { App(host, tunnels, first = Page.PROXY, over = Over.NewBridge) }
        Store.putBridge(bridge)
        draw(File(out, "bridge.png"), 900) { App(host, tunnels, first = Page.PROXY, proxy = ProxyPart.BRIDGE) }
        draw(File(out, "bridge-link.png"), 1100) { App(host, tunnels, first = Page.PROXY, over = Over.BridgeLink(bridge.id)) }
        draw(File(out, "export-tunnels.png"), 1300) { App(host, tunnels, first = Page.PROXY, over = Over.ExportTunnels) }
        Store.deleteBridge(bridge.id)
        // The size of the pictures in the README.
        draw(File(out, "proxy-readme.png")) { App(host, tunnels, first = Page.PROXY) }
        draw(File(out, "proxy-main.png")) { App(host, tunnels, first = Page.PROXY, over = Over.MainProxy) }
        draw(File(out, "proxy-local.png"), 1000) { App(host, tunnels, first = Page.PROXY, over = Over.Port(ports[2])) }
        draw(File(out, "home-shared.png"), 1000, 1240) { App(host, tunnels) }
        draw(File(out, "home-readme.png"), 900, 1440) { App(host, tunnels) }
        showShared(SharedProxy.State())
        Store.setShareProxy(false)
        // The firewall, with requests as they come.
        Store.setFirewall(true)
        Store.setWatchAll(true)
        Store.setVpnOnly(setOf(Here.TELEGRAM))
        Store.putFilter(AppRoutes.EVERY, Filter("tracker.example"))
        Store.putFilter(Here.CHROME, Filter("video.example.com", 443, Protocol.UDP, list[0].id))
        Store.putFilter(Here.SLACK, Filter(port = 25, on = false))
        AdBlock.init()
        val asked = listOf(
            Triple(Here.CHROME, "www.example.com", 443), Triple(Here.CHROME, "video.example.com", 443),
            Triple(Here.TELEGRAM, "149.154.167.50", 443), Triple(AppMeter.SYSTEM, "time.example.com", 123),
            Triple(Here.WEATHER, "api.weather.example", 443), Triple(MacApps.OTHERS, "203.0.113.9", 8080),
            Triple(Here.SLACK, "a.very.long.name.of.some.server.somewhere.in.the.cloud.example.com", 443),
        ).mapIndexed { i, (app, site, to) ->
            Requests.begin(app, to != 123, site, to)!!.apply {
                way = if (app == AppMeter.SYSTEM) AppRoutes.DIRECT else if (i == 1) list[0].id else SiteRules.VPN
                sent(ByteArray(600 * (i + 1)), 600 * (i + 1))
                got(ByteArray(90_000), 9_000 * (i + 1))
                if (i == 4) refuse(Requests.Why.APP)
                if (i == 5) fail()
                if (i == 6) end()
            }
        }
        for (mode in 1..2) {
            Store.setTheme(mode)
            for (part in FirewallPart.entries) draw(File(out, "firewall-${part.name.lowercase()}-$mode.png"), 900) { App(host, tunnels, first = Page.FIREWALL, part = part) }
        }
        // The rules in an order of the user's own: the lists above the apps that go direct.
        Store.orderRules(Store.vault.value.firewallRules().filter { it.movable }.map { it.key }.sortedBy { !it.startsWith("own:") })
        draw(File(out, "rules-order.png"), 900) { App(host, tunnels, first = Page.FIREWALL, part = FirewallPart.RULES) }
        Store.orderRules(emptyList())
        for (part in listOf(FirewallPart.RULES, FirewallPart.LIVE)) draw(File(out, "${part.name.lowercase()}-readme.png")) { App(host, tunnels, first = Page.FIREWALL, part = part) }
        draw(File(out, "home-rules.png"), 1000, 1240) { App(host, tunnels) }
        // One more connection, only for the networks behind it.
        Store.putVpnNets(list[2], listOf("192.168.1.0/24"))
        Store.startForNets(list[2].id)
        TunnelHub.update(list[2].id) { it.copy(phase = Phase.CONNECTED, since = System.currentTimeMillis() - 60_000, proxyPort = 52013) }
        for (mode in 1..2) {
            Store.setTheme(mode)
            draw(File(out, "home-all-rules-$mode.png"), 1250, 1240) { App(host, tunnels) }
        }
        draw(File(out, "details-networks.png")) { App(host, tunnels, over = Over.Details(list[2].id)) }
        Store.removeFrom(list[2].id)
        TunnelHub.update(list[2].id) { it.copy(phase = Phase.OFF, proxyPort = 0) }
        // More than one network, and apps that are kept to one of them.
        val modem = Exit("usb0", "USB network")
        val other = Exit("eth0", "Cable", "192.168.1.9")
        showCards = listOf(
            Card("wlan0", "Wi-Fi", CardKind.WIFI, "192.168.1.20", 24, "192.168.1.1"), Card("eth0", "Cable", CardKind.CABLE, "192.168.1.21", 24, "192.168.1.1"),
            Card("usb0", "USB network", CardKind.USB, "192.168.8.100", 24, "192.168.8.1"),
        )
        Store.setExits(modem, listOf(Here.STEAM, Here.GIT))
        Store.setExit(Here.WEATHER, other)
        Store.setExit(Here.SLACK, Exit("wwan0", "Mobile data"))
        for (mode in 1..2) {
            Store.setTheme(mode)
            draw(File(out, "networks-$mode.png"), 1250) { App(host, tunnels, first = Page.FIREWALL) }
            draw(File(out, "networks-app-$mode.png"), 1100) { Look(mode) { Box(Modifier.fillMaxSize(), Alignment.Center) { SheetCard("Weather", {}) { AppSheetContent(Here.WEATHER, host, Actions(tunnels)) } } } }
        }
        draw(File(out, "networks-home.png"), 1000) { App(host, tunnels) }
        draw(File(out, "networks-home-wide.png"), 1000, 1800) { App(host, tunnels) }
        draw(File(out, "networks-gone.png"), 1100) { Look(2) { Box(Modifier.fillMaxSize(), Alignment.Center) { SheetCard("Slack", {}) { AppSheetContent(Here.SLACK, host, Actions(tunnels)) } } } }
        draw(File(out, "rule-new.png")) { Look(2) { NewRuleSheet(Actions(tunnels)) {} } }
        draw(File(out, "networks-pick.png")) { Look(2) { PickAppsSheet(targetOf(modem), Actions(tunnels)) {} } }
        draw(File(out, "networks-apps.png"), 1000) { App(host, tunnels, first = Page.APPS) }
        for (app in listOf(Here.STEAM, Here.GIT, Here.WEATHER, Here.SLACK)) Store.setApp(app, null)
        showCards = emptyList()
        // Names that were looked up.
        Store.setDns(DnsSettings(alone = true, split = true))
        Store.setAds(AdSettings(on = true, allowed = setOf("shop.example.com"), blocked = setOf("spy.example.net")))
        NameLog.clear()
        NameLog.add("www.example.com", by = "https://1.1.1.1/dns-query", ms = 34)
        NameLog.add("ads.tracker.example", blocked = true)
        NameLog.add("time.example.com", by = NameLog.CACHE)
        NameLog.add("a.very.long.name.of.some.server.somewhere.in.the.cloud.example.com", by = "tls://8.8.8.8", ms = 61)
        NameLog.add("gone.example.com", error = "Cloudflare (DoH): connection timed out")
        for (mode in 1..2) {
            Store.setTheme(mode)
            for (part in DnsPart.entries) draw(File(out, "dns-${part.name.lowercase()}-$mode.png"), 1250) { App(host, tunnels, first = Page.DNS, dns = part) }
        }
        draw(File(out, "dns-820.png"), 700, 820) { App(host, tunnels, first = Page.DNS, dns = DnsPart.REQUESTS) }
        draw(File(out, "firewall-live-820.png"), 700, 820) { App(host, tunnels, first = Page.FIREWALL, part = FirewallPart.LIVE) }
        val one = Requests.list().first { it.port == 443 && it.name == "video.example.com" }
        draw(File(out, "request.png"), 900) { Look(2) { Box(Modifier.fillMaxSize(), Alignment.Center) { SheetCard(one.host, {}) { RequestSheetContent(one, listOf("203.0.113.20", "203.0.113.21"), one.app, Actions(tunnels)) } } } }
        draw(File(out, "filter.png"), 900) { Look(2) { Box(Modifier.fillMaxSize(), Alignment.Center) { SheetCard("New filter", {}) { FilterForm(FilterDraft(Here.CHROME, null, "example.com:80,443"), Actions(tunnels)) } } } }
        asked.forEach { it.end() }
        val own = Store.vault.value.ownRules[0].id
        val overs = mapOf(
            "log" to Over.Log, "requests" to Over.Requests(Here.TELEGRAM),
            "details" to Over.Details(list[1].id), "details-ssh" to Over.Details(list[0].id),
            "edit-ssh" to Over.Edit(list[0]), "edit-v2ray" to Over.Edit(list[1]), "list" to Over.OwnList(own),
            "edit-openvpn" to Over.Edit(Profile(kind = Kind.OPENVPN, vpnConfig = "client\nremote vpn.example.com 1194 udp\nauth-user-pass\nca ca.crt\n")),
            "edit-ikev2" to Over.Edit(Profile(kind = Kind.IKEV2)),
            "edit-fortigate" to Over.Edit(Profile(kind = Kind.FORTINET)),
            "edit-fortigate-ipsec" to Over.Edit(Profile(kind = Kind.FORTINET, name = "Office", host = "vpn.example.com", port = 500, username = "sam", forti = FortiMode.IKEV1)),
            "edit-anyconnect" to Over.Edit(Profile(kind = Kind.ANYCONNECT, name = "Work", host = "vpn.example.com", port = 443, username = "sam", serverPin = "ab".repeat(32))),
        )
        for ((name, over) in overs) draw(File(out, "$name.png")) { App(host, tunnels, over = over) }
        // As on a Mac where a newer version was found.
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                val body = """{"version":"0.12.0","sha256":"","size":99000000}""".toByteArray()
                x.sendResponseHeaders(200, body.size.toLong())
                x.responseBody.use { it.write(body) }
            }
            start()
        }
        val updates = Updates(dir, "0.11.0", Here.tunely(dir), "http://127.0.0.1:${server.address.port}") {}
        updates.look(quiet = false)
        server.stop(0)
        for (page in listOf(Page.HOME, Page.SETTINGS)) {
            draw(File(out, "update-${page.name.lowercase()}.png")) { App(host, tunnels, first = page, updates = updates, login = LoginItem(Here.tunely(dir), dir)) }
        }
        draw(File(out, "edit-socks.png")) { Look(2) { Editor(Profile(kind = Kind.XRAY, name = "Work proxy", xrayLink = "socks5://me:secret@proxy.example.com:1080"), Actions(tunnels)) {} } }
        draw(File(out, "keyhan-light.png")) { Look(1) { KeyhanEditor(list[3], Actions(tunnels)) {} } }
        draw(File(out, "profile-new.png")) { Look(2) { Box(Modifier.fillMaxSize(), Alignment.Center) { SheetCard("New profile", {}) { NewProfile(host, Actions(tunnels)) } } } }
        Store.addRoutes(RouteProfile(name = "Only Chrome", appRoutes = AppRoutes(mapOf(Here.CHROME to SiteRules.VPN), othersBlocked = true)))
        draw(File(out, "profile-rules.png")) { App(host, tunnels, first = Page.FIREWALL, part = FirewallPart.RULES) }
        Store.useRoutes(RouteProfile.FIRST)
        // Groups of apps, as somebody abroad has them.
        val banks = AppGroup(name = "Iranian programs", added = setOf(Here.SLACK, Here.GIT))
        Store.putGroup(AppGroup(name = "Work", added = setOf(Here.TELEGRAM, Here.SLACK)))
        Store.putGroup(banks)
        draw(File(out, "profile-new-abroad.png"), 900) { Look(2) { Box(Modifier.fillMaxSize(), Alignment.Center) { SheetCard("New profile", {}) { NewProfile(host, Actions(tunnels), Start.ABROAD) } } } }
        val abroad = Templates.abroad("Abroad", list[2].id).withGroup(banks.id, list[2].id)
        Store.addRoutes(abroad)
        assertEquals(listOf(list[2].id, list[2].id, AppRoutes.DIRECT), listOf(Here.SLACK, Here.GIT, Here.TELEGRAM).map(Store.vault.value::wayOfApp))
        draw(File(out, "groups-apps.png")) { App(host, tunnels, first = Page.APPS) }
        draw(File(out, "groups-home.png"), 1000) { App(host, tunnels) }
        draw(File(out, "groups-profile.png"), 860) { Look(2) { Box(Modifier.fillMaxSize(), Alignment.Center) { SheetCard("Edit profile", {}) { ProfileGroups(abroad.id, Actions(tunnels)) } } } }
        draw(File(out, "groups-edit.png"), 860) { Look(2) { Box(Modifier.fillMaxSize(), Alignment.Center) { SheetCard("Edit group", {}) { GroupForm(banks, banks.name, {}, banks.apps, {}) } } } }
        draw(File(out, "groups-app-sheet.png"), 1000) { Look(2) { Box(Modifier.fillMaxSize(), Alignment.Center) { SheetCard("Slack", {}) { AppSheetContent(Here.SLACK, host, Actions(tunnels)) } } } }
        Store.deleteRoutes(abroad.id)
        assertEquals(RouteProfile.FIRST, Store.vault.value.routeProfile)
        Store.useRoutes(RouteProfile.FIRST)
        draw(File(out, "question.png")) {
            Look(2) {
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    SheetCard("Delete Frankfurt?", { Action("Cancel") {}; Action("Delete", color = Status.Bad) {} }) {
                        Text("This cannot be undone.")
                        Field("Code", "1234", {})
                        Option("Everything", "All of this ${Os.DEVICE}", true) {}
                    }
                }
            }
        }
        // Without the firewall, it is only a proxy.
        Store.setFirewall(false)
        host.syncWall()
        draw(File(out, "home-proxy-only.png")) { App(host, tunnels) }
        draw(File(out, "details-proxy-only.png")) { App(host, tunnels, over = Over.Details(list[1].id)) }
        Store.setFirewall(true)
        // Without the VPN, only the firewall stays.
        list.forEach { Store.removeFrom(it.id) }
        host.follow(null, 0)
        host.syncWall()
        assertEquals(WallState(up = true), host.wall.value)
        draw(File(out, "firewall-alone.png")) { App(host, tunnels, first = Page.FIREWALL) }
        draw(File(out, "home-off.png")) { App(host, tunnels) }
        draw(File(out, "other-vpn.png"), 160) { Look(2) { Column(Modifier.padding(20.dp), Arrangement.spacedBy(10.dp)) { for (o in listOf(OtherVpn("WireGuard", "x", true), OtherVpn())) OtherVpnBanner(o, {}) {} } } }
        list.forEach { Store.delete(it.id) }
        Store.setFirewall(false)
        host.syncWall()
        assertEquals(WallState(), host.wall.value)
        draw(File(out, "home-empty.png")) { App(host, tunnels) }
        draw(File(out, "firewall-off.png")) { App(host, tunnels, first = Page.FIREWALL) }
        // Simple, from its first question on.
        for (theme in 1..2) {
            Store.setTheme(theme)
            draw(File(out, "mode-question-$theme.png")) { Look(theme) { ModeQuestion {} } }
        }
        Store.setMode(AppMode.SIMPLE)
        draw(File(out, "simple-empty.png")) { App(host, tunnels) }
        list.take(3).forEach(Store::upsert)
        Store.putExitIp(list[1], ExitIp("198.51.100.24", "DE", System.currentTimeMillis()))
        Store.setPlan(listOf(ChainEntry(list[1].id, vpn = true)))
        assertEquals(false, Store.vault.value.on)
        draw(File(out, "simple-off.png")) { App(host, tunnels) }
        // One connection is all it takes: the firewall comes with it.
        Store.runPlan(listOf(ChainEntry(list[1].id, vpn = true)))
        assertEquals(true, Store.vault.value.on)
        TunnelHub.update(list[1].id) { it.copy(phase = Phase.CONNECTED, since = System.currentTimeMillis() - 750_000, proxyPort = 52012) }
        host.follow(list[1], 52012)
        host.syncWall()
        for (theme in 1..2) {
            Store.setTheme(theme)
            draw(File(out, "simple-$theme.png")) { App(host, tunnels) }
        }
        draw(File(out, "simple-vpn.png")) { App(host, tunnels, first = Page.VPN) }
        draw(File(out, "simple-edit.png")) { App(host, tunnels, over = Over.Edit(list[0])) }
        draw(File(out, "simple-settings.png")) { App(host, tunnels, first = Page.SETTINGS) }
        list.forEach { Store.removeFrom(it.id) }
        host.follow(null, 0)
        host.syncWall()
        host.close()
    }

    /** A few users of the proxy, with what they connect to. */
    private fun useProxy() {
        fun use(user: String, site: String, mb: Int, done: Boolean = false) = ProxyUse.visit(user, site, way = Store.vault.value.chain.last().id).apply {
            sent(mb * 40_000)
            received(mb * 1_000_000)
            if (done) cancel()
        }
        ProxyUse.heard("192.168.1.20", "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X)")
        ProxyUse.heard("192.168.1.31", "Mozilla/5.0 (Linux; Android 9; BRAVIA 4K)")
        use(ProxyUse.HERE, "github.com", 38)
        listOf("video.example.com" to 412, "chat.example.org" to 26, "cdn.example.net" to 9).forEach { (site, mb) -> use("192.168.1.20", site, mb) }
        use("192.168.1.20", "news.example.com", 3, done = true)
        use("192.168.1.31", "tv.example.com", 156, done = true)
        ProxyUse.collect()
    }

    /** The last minute of them. */
    private fun proxyTraffic(now: Long) {
        for (i in 0..60) Traffic.sampleProxy(
            mapOf(ProxyUse.HERE to Used(i * 4_000L, i * 60_000L), "192.168.1.20" to Used(i * i * 700L, (0..i).sumOf { (it % 9) * (it % 7) * 60_000L + 300_000 }), "192.168.1.31" to Used()),
            mapOf("proxy" to Used((0..i).sumOf { (it % 5) * 90_000L }, i * 9_000L), "socks" to Used((0..i).sumOf { (it % 5) * 90_000L }, i * 9_000L)),
            now - (60 - i) * 1000,
            mapOf(Store.vault.value.chain.last().id to Used(i * 4_000L + i * i * 700L, i * 60_000L + (0..i).sumOf { (it % 9) * (it % 7) * 60_000L + 300_000 })),
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun showShared(state: SharedProxy.State) {
        val field = SharedProxy::class.java.getDeclaredField("_state").apply { isAccessible = true }
        (field.get(SharedProxy) as MutableStateFlow<SharedProxy.State>).value = state
    }

    /** In the thread that also draws the real window: Compose is not made for two. */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun draw(to: File, height: Int = 760, width: Int = 1040, content: @Composable () -> Unit): ByteArray {
        lateinit var png: ByteArray
        SwingUtilities.invokeAndWait {
            val scene = ImageComposeScene(width, height, Density(1f)) { content() }
            scene.render(0)
            // What is laid out by the size that something got takes another.
            scene.render(1_000_000_000)
            png = scene.render(2_000_000_000).encodeToData(EncodedImageFormat.PNG)!!.bytes
            scene.close()
        }
        to.writeBytes(png)
        return png
    }
}
