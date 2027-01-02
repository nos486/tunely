package app.tunely

import app.tunely.data.AppMode
import app.tunely.data.DnsSettings
import app.tunely.vpn.NameLog
import app.tunely.data.DnsRoute
import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.PowerManager
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.tunely.data.AdList
import app.tunely.data.AppGroup
import app.tunely.data.firewallRules
import app.tunely.data.movable
import app.tunely.service.IranDirect
import app.tunely.data.AppRoutes
import app.tunely.data.ChainEntry
import app.tunely.data.Filter
import app.tunely.data.Forward
import app.tunely.data.ForwardType
import app.tunely.data.ExitIp
import app.tunely.data.Kind
import app.tunely.data.NetPin
import app.tunely.data.NetRule
import app.tunely.data.OnNewApp
import app.tunely.data.OwnRule
import app.tunely.data.PortTunnel
import app.tunely.data.Profile
import app.tunely.data.ProxyPorts
import app.tunely.data.Shortcuts
import app.tunely.data.SiteRules
import app.tunely.data.Store
import app.tunely.data.Usage
import app.tunely.data.UsageHistory
import app.tunely.data.Used
import app.tunely.data.Vault
import app.tunely.data.Bridge
import app.tunely.data.tunnelBundle
import app.tunely.ssh.BridgeOffline
import app.tunely.ssh.KeyTools
import app.tunely.ui.Incoming
import app.tunely.geo.AdBlock
import app.tunely.geo.GeoRules
import app.tunely.geo.NameSet
import app.tunely.service.DayUse
import app.tunely.service.ForwardStatus
import app.tunely.service.Hotspot
import app.tunely.service.NewApps
import app.tunely.service.Phase
import app.tunely.service.SpeedMeter
import app.tunely.service.TunnelHub
import app.tunely.service.TunnelStatus
import app.tunely.service.TunnelService
import app.tunely.ui.ConnectionsScreen
import app.tunely.ui.MainActivity
import app.tunely.ui.netProblem
import app.tunely.ui.qrCamera
import app.tunely.ui.Traffic
import app.tunely.update.UpdateController
import app.tunely.update.UpdateNotice
import app.tunely.update.UpdateState
import app.tunely.update.Updater
import app.tunely.vpn.AppMeter
import app.tunely.vpn.Requests
import app.tunely.vpn.ProxyUse
import app.tunely.vpn.SharedProxy
import app.tunely.vpn.VpnBridge
import app.tunely.vpn.VpnState
import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowVpnService
import org.robolectric.shadows.ShadowDialog

/** Taps through the app without a phone, and leaves pictures of its pages in build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h860dp-xhdpi")
class ScreensTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val out = File(System.getProperty("tunely.screens")!!).apply { mkdirs() }
    private lateinit var activity: MainActivity

    private val ssh = Profile(kind = Kind.SSH, name = "Office server", host = "203.0.113.7", username = "admin")
    private val v2ray = Profile(kind = Kind.XRAY, name = "Frankfurt", host = "de.example.com", port = 443, xrayLink = "vless://b831381d-6324-4d53-ad4f-8cda48b30811@de.example.com:443?type=ws&security=tls#Frankfurt")
    private val wireGuard = Profile(kind = Kind.WIREGUARD, name = "Amsterdam", host = "nl.example.com", port = 51820)
    private val ikev2 = Profile(kind = Kind.IKEV2, name = "Paris", host = "fr.example.com", port = 500)
    private val all = listOf(ssh, v2ray, wireGuard, ikev2)

    @Suppress("UNCHECKED_CAST")
    @Before fun start() {
        // The page moves all the time (the clock, the dots in the graph), so it is never idle.
        compose.mainClock.autoAdvance = false
        Host.current = object : Host by AndroidHost(ctx) {
            // There is no key store here.
            override fun encrypt(plain: ByteArray) = plain
            override fun decrypt(data: ByteArray) = data
            // The machine that runs this has networks with names like those of a hotspot.
            override fun sharedAddresses() = emptyList<java.net.InterfaceAddress>()
        }
        // The tests share one process, and these keep what the last one left.
        Usage.clear()
        ProxyUse.clear()
        Store.init()
        // As one from before there were modes: Advanced, and nothing turned on.
        vaultState().value = Vault()
        GeoRules.init()
        shadowOf(ctx as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(ctx.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(ctx.packageName, true)
    }

    @After fun clear() {
        vpnState().value = VpnState()
        Usage.stopped()
        all.forEach { p -> TunnelHub.update(p.id) { it.copy(phase = Phase.OFF, proxyPort = 0) } }
        Attention.watch(false)
        updateState().value = UpdateState.Idle
    }

    @Suppress("UNCHECKED_CAST")
    private fun vpnState() = field(VpnBridge, "_state") as MutableStateFlow<VpnState>

    @Suppress("UNCHECKED_CAST")
    private fun vaultState() = field(Store, "_vault") as MutableStateFlow<Vault>

    private fun field(of: Any, name: String): Any? = of.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(of)

    private fun install(pkg: String, name: String, color: Long, launcher: Boolean = true) {
        val pm = shadowOf(ctx.packageManager)
        val main = ComponentName(pkg, "$pkg.Main")
        pm.installPackage(PackageInfo().apply {
            packageName = pkg
            applicationInfo = ApplicationInfo().apply {
                packageName = pkg
                nonLocalizedLabel = name
                this.name = name
            }
        })
        pm.setApplicationIcon(pkg, GradientDrawable().apply { setColor(color.toInt()) })
        if (!launcher) return
        pm.addActivityIfNotPresent(main).applicationInfo.nonLocalizedLabel = name
        pm.addIntentFilterForActivity(main, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    /** Four connections and a phone full of apps; not connected yet. */
    private fun fill() {
        val apps = listOf(
            Triple("com.chat", "Chat", 0xFF2AABEE) to 900, Triple("com.video", "Video", 0xFFE53935) to 420, Triple("com.browser", "Browser", 0xFFF9A825) to 160,
            Triple("com.bank", "Bank", 0xFF2E7D32) to 0, Triple("com.work", "Work mail", 0xFF6A1B9A) to 35, Triple("com.game", "Game", 0xFFEF6C00) to 12, Triple("com.maps", "Maps", 0xFF00897B) to 0,
        )
        apps.forEach { (a, _) -> install(a.first, a.second, a.third) }
        val used = apps.filter { it.second > 0 }.map { (a, mb) -> a.first to mb } + (AppMeter.SYSTEM to 60)
        val day = LocalDate.now().toEpochDay()
        File(ctx.filesDir, "usage.json").writeText(Json.encodeToString(UsageHistory.serializer(), UsageHistory(
            (0L..29L).associate { d -> day - d to used.associate { (app, mb) -> app to Used(mb * 70_000L * (1 + d % 4), mb * 1_000_000L * (1 + d * 5 % 7)) } },
            used.withIndex().associate { (i, a) -> a.first to System.currentTimeMillis() - i * 700_000L },
        )))
        Usage.init()
        all.forEach(Store::upsert)
        Store.setPlan(listOf(ChainEntry(ssh.id), ChainEntry(v2ray.id, vpn = true)))
        Store.setApp("com.bank", AppRoutes.DIRECT)
        Store.setApp("com.work", wireGuard.id)
        Store.setApp("com.game", AppRoutes.BLOCK)
        Store.setRule("s-youtube", ssh.id)
        Store.putOwnRule(OwnRule(name = "Office network", sites = listOf("10.20.0.0/16", "company.com"), target = ssh.id))
        Store.putExitIp(v2ray, ExitIp("198.51.100.24", "DE", System.currentTimeMillis()))
        Store.putExitIp(wireGuard, ExitIp("192.0.2.80", "NL", System.currentTimeMillis()))
        val sub = Store.addSubscription("Cloud provider", "https://example.com/sub")
        assertEquals("Cloud provider", sub.displayName)
    }

    /** With the firewall on, as most use it. */
    private fun connect() {
        Store.setFirewall(true)
        val now = System.currentTimeMillis()
        Store.setChain(Store.vault.value.plan)
        listOf(ssh to 48_000_000L, v2ray to 47_000_000L, wireGuard to 3_000_000L).forEachIndexed { i, (p, bytes) ->
            TunnelHub.update(p.id) { it.copy(phase = Phase.CONNECTED, since = now - 754_000, sent = bytes / 40, received = bytes, latencyMs = 142, proxyPort = 52011 + i, countedAt = now + 3_600_000) }
        }
        vpnState().value = VpnState(ownerId = v2ray.id, up = true)
    }

    private fun open() {
        ActivityScenario.launch(MainActivity::class.java).onActivity { activity = it }
        settle(1_000)
    }

    /** A minute of traffic, up to now. */
    private fun traffic() {
        val now = System.currentTimeMillis()
        Traffic.restart(now)
        for (i in 0..59) Traffic.sample(
            TunnelHub.status.value.mapValues { (_, s) -> s.copy(sent = s.sent + i * i * 900L, received = s.received + i * 80_000L + (i % 9) * (i % 7) * 60_000L + if (Store.vault.value.shareProxy) i * 2_000_000L else 0) },
            now = now - (59 - i) * 1000,
        )
        if (Store.vault.value.shareProxy) proxyTraffic(now)
        val phone = (0..59).map { i -> Used(i * 2_600L, i * 90_000L + (i % 9) * (i % 7) * 60_000L) }
        @Suppress("UNCHECKED_CAST")
        (field(SpeedMeter, "_recent") as MutableStateFlow<List<Used>>).value = phone
        @Suppress("UNCHECKED_CAST")
        (field(SpeedMeter, "_reading") as MutableStateFlow<SpeedMeter.Reading>).value =
            SpeedMeter.Reading(phone.last(), DayUse(now, mobile = Used(41_000_000, 812_000_000), wifi = Used(12_000_000, 390_000_000)))
        if (vpnState().value.up) {
            Usage.started(null)
            Usage.report(sums, now = now - 1_000)
            sums = listOf("com.chat" to 2_300_000L, "com.video" to 640_000L, "com.browser" to 120_000L)
                .associate { (app, more) -> app to (sums[app] ?: Used()) + Used(more / 30, more) }
            Usage.report(sums, now = now)
        }
    }

    /** A few users of the proxy, with what they connect to. */
    private fun useProxy() {
        fun use(user: String, site: String, mb: Int, done: Boolean = false) = ProxyUse.visit(user, site, way = v2ray.id).apply {
            sent(mb * 40_000)
            received(mb * 1_000_000)
            if (done) cancel()
        }
        ProxyUse.heard("192.168.43.20", "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X)")
        ProxyUse.heard("192.168.43.31", "Mozilla/5.0 (Linux; Android 9; BRAVIA 4K)")
        use(ProxyUse.HERE, "github.com", 38)
        listOf("video.example.com" to 412, "chat.example.org" to 26, "cdn.example.net" to 9).forEach { (site, mb) -> use("192.168.43.20", site, mb) }
        use("192.168.43.20", "news.example.com", 3, done = true)
        use("192.168.43.31", "tv.example.com", 156, done = true)
        ProxyUse.collect()
    }

    /** The last minute of them. */
    private fun proxyTraffic(now: Long) {
        for (i in 0..60) Traffic.sampleProxy(
            mapOf(ProxyUse.HERE to Used(i * 4_000L, i * 60_000L), "192.168.43.20" to Used(i * i * 700L, (0..i).sumOf { (it % 9) * (it % 7) * 60_000L + 300_000 }), "192.168.43.31" to Used()),
            mapOf("proxy" to Used((0..i).sumOf { (it % 5) * 90_000L }, i * 9_000L), "socks" to Used((0..i).sumOf { (it % 5) * 90_000L }, i * 9_000L)),
            now - (60 - i) * 1000,
            mapOf(v2ray.id to Used(i * 4_000L + i * i * 700L, i * 60_000L + (0..i).sumOf { (it % 9) * (it % 7) * 60_000L + 300_000 })),
        )
    }

    private var sums = emptyMap<String, Used>()

    /** Lets [ms] pass on the page, and what it loads in the background arrive. */
    private fun settle(ms: Long = 700) = repeat(3) {
        compose.mainClock.advanceTimeBy(ms / 3)
        Thread.sleep(40)
        compose.waitForIdle()
    }

    private fun shoot(name: String, still: Boolean = true) {
        if (still) settle()
        compose.runOnIdle { traffic() }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(100)
        compose.runOnIdle {
            val page = activity.window.decorView
            val picture = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(picture)
            page.draw(canvas)
            ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView?.let {
                canvas.drawARGB(110, 0, 0, 0)
                it.draw(canvas)
            }
            File(out, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /** The first one on the page, or the last, which is in the sheet over it. */
    private fun tap(text: String, sheet: Boolean = false) {
        val nodes = compose.onAllNodes((hasText(text) or hasContentDescription(text)) and hasClickAction())
        (if (sheet) nodes.onLast() else nodes.onFirst()).performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }

    /** Opens a tab with the bar at the bottom. Its name can be on the page too. */
    private fun tab(name: String) {
        compose.onNode(hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }

    /** Opens a part of the Firewall tab. */
    private fun firewall(part: String) {
        tab("Firewall")
        tap(part)
    }

    /** Waits for [text], which is found out in the background and so may take a while on a busy computer. */
    private fun await(text: String) {
        repeat(50) {
            if (compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(60)
            settle()
        }
        error("\"$text\" did not appear")
    }

    /** Scrolls down until [text] is on the page. Compose's own way to do this waits for a clock that stands still here. */
    private fun scrollTo(text: String) {
        repeat(20) {
            if (compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()) return
            compose.onAllNodes(hasScrollToNodeAction()).onFirst().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 600f) }
            settle()
        }
        error("\"$text\" is not on the page")
    }

    @Test fun drawsEveryTab() {
        fill()
        connect()
        open()
        for ((mode, look) in listOf(1 to "light", 2 to "dark")) {
            Store.setTheme(mode)
            tab("Home")
            shoot("home-$look")
            for (name in listOf("VPN", "Apps", "Firewall", "DNS", "Reports")) {
                tab(name)
                shoot("${name.lowercase()}-$look")
            }
            for (part in listOf("Rules", "Live", "Overview")) {
                firewall(part)
                shoot("firewall-${part.lowercase()}-$look")
            }
            if (look == "light") {
                // The rules in an order of the user's own: the lists above the apps that go direct.
                firewall("Rules")
                val keys = Store.vault.value.firewallRules().filter { it.movable }.map { it.key }
                Store.orderRules(keys.sortedBy { !it.startsWith("own:") })
                settle()
                assertTrue(Store.vault.value.ruleOrder.isNotEmpty())
                shoot("firewall-order")
                tap("Usual order")
                assertTrue(Store.vault.value.ruleOrder.isEmpty())
            }
            tab("Home")
            tap("Settings")
            shoot("settings-$look")
            tap("Back")
            tap("Proxy")
            shoot("proxy-$look")
            tap("Back")
        }
        tab("Apps")
        scrollTo("Installed apps")
        // Only those that use this connection.
        tap("Amsterdam")
        compose.onAllNodesWithText("Work mail").onFirst().assertExists()
        compose.onAllNodesWithText("Video").assertCountEquals(0)
        shoot("apps-list")
        tab("Reports")
        tap("7 days")
        shoot("reports-week")
        // The part that was open is still there.
        tab("Firewall")
        tap("Overview")
        tab("VPN")
        scrollTo("Subscriptions")
        shoot("connections-end")
        // The one at the top. Subscriptions have an "Add" of their own.
        compose.onNode(hasContentDescription("Add") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        settle()
        shoot("connections-add")
    }

    /** What scrolls under the parts at the top of the Firewall tab stays hidden there. */
    @Test fun nothingShowsThroughTheTopOfTheFirewall() {
        fill()
        connect()
        open()
        firewall("Overview")
        shoot("firewall-top")
        val end = compose.onAllNodes(hasText("Overview") and hasClickAction()).onFirst().fetchSemanticsNode().boundsInWindow.bottom.toInt()
        fun picture(name: String) = BitmapFactory.decodeFile(File(out, "$name.png").path)
        fun Bitmap.rows(from: Int, to: Int) = IntArray(width * (to - from)).also { getPixels(it, 0, width, 0, from, width, to - from) }
        val before = picture("firewall-top")
        for (i in 1..4) {
            compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).onFirst().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 50f) }
            shoot("firewall-scrolled-$i")
            val after = picture("firewall-scrolled-$i")
            assertFalse("The page did not scroll", before.rows(end, before.height).contentEquals(after.rows(end, after.height)))
            assertTrue("Something shows through at the top", before.rows(0, end).contentEquals(after.rows(0, end)))
        }
    }

    @Test fun drawsPagesOverTheTabs() {
        fill()
        connect()
        open()
        scrollTo("Today")
        shoot("home-end")
        tab("VPN")
        scrollTo("Paris")
        tap("Paris")
        shoot("detail-other")
        tap("Edit")
        shoot("edit-ikev2")
    }

    @Test fun aFortiGateIsAdded() {
        fill()
        open()
        tab("VPN")
        compose.onNode(hasContentDescription("Add") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        settle()
        tap("FortiGate", sheet = true)
        shoot("edit-fortigate")
        tap("IPsec IKEv1")
        shoot("edit-fortigate-ipsec")
        tap("Save")
        // An empty address comes first.
        compose.onAllNodesWithText("Enter the server's address").onFirst().assertExists()
    }

    @Test fun aSocksProxyIsAddedAndGetsAnApp() {
        fill()
        open()
        tab("VPN")
        // The one at the top. Subscriptions have an "Add" of their own.
        compose.onNode(hasContentDescription("Add") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        settle()
        tap("SOCKS5 proxy", sheet = true)
        tap("Save")
        compose.onAllNodesWithText("Enter the proxy's address").onFirst().assertExists()
        fun type(label: String, text: String) = compose.onNode(hasText(label) and hasSetTextAction()).performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(text)) }.also { settle() }
        type("Address", "proxy.example.com")
        type("Username (optional)", "me")
        type("Password (optional)", "p@ss")
        shoot("edit-socks")
        tap("Save")
        val saved = Store.profiles.single { it.isSocks }
        assertEquals("socks5://me:p%40ss@proxy.example.com:1080", saved.xrayLink)
        assertEquals("SOCKS5 · proxy.example.com:1080", saved.address)
        // Like any other connection, it can be the way out of one app.
        Store.setApp("com.video", saved.id)
        assertEquals(saved.id, Store.vault.value.wayOfApp("com.video"))
        shoot("connections-socks")
    }

    @Test fun anAppForDevicesNearbySaysWhyItIsDirect() {
        fill()
        val home = "com.google.android.apps.chromecast.app"
        install(home, "Google Home", 0xFF4285F4)
        connect()
        Usage.started(null)
        Usage.report(mapOf(home to Used(1_000, 1_000)), now = System.currentTimeMillis() - 1_000)
        Usage.report(mapOf(home to Used(9_000_000, 90_000_000)), now = System.currentTimeMillis())
        open()
        tab("Reports")
        tap("Today")
        tap("Google Home")
        settle()
        compose.onAllNodesWithText("Automatic").onFirst().assertExists()
        compose.onAllNodesWithText("Like all other apps").assertCountEquals(0)
    }

    @Test fun anAppCanBeBlockedFromItsUsage() {
        fill()
        connect()
        open()
        tab("Reports")
        tap("Today")
        tap("Video")
        shoot("app-sheet")
        tap("Blocked", sheet = true)
        assertEquals(AppRoutes.BLOCK, Store.vault.value.appRoutes.apps["com.video"])
        shoot("app-sheet-blocked")
        tap("Direct", sheet = true)
        assertEquals(AppRoutes.DIRECT, Store.vault.value.appRoutes.apps["com.video"])
        shoot("app-sheet-direct")
        tap("Paris", sheet = true)
        assertEquals(ikev2.id, Store.vault.value.appRoutes.apps["com.video"])
        shoot("app-sheet-own")
        tap("Like all other apps", sheet = true)
        assertNull(Store.vault.value.appRoutes.apps["com.video"])
    }

    @Test fun anAppAndAConnectionAreKeptToOneNetwork() {
        fill()
        connect()
        open()
        tab("Reports")
        tap("Today")
        tap("Video")
        tap("Mobile data only", sheet = true)
        assertEquals(NetPin.MOBILE, Store.vault.value.appRoutes.pinned["com.video"])
        shoot("app-sheet-mobile")
        // The way to the VPN's connection starts with the office server.
        Store.upsert(ssh.copy(net = NetPin.WIFI))
        settle()
        assertTrue(netProblem("com.video", Store.vault.value)!!.contains("Office server"))
        shoot("app-sheet-conflict")
        tap("Direct", sheet = true)
        assertNull(netProblem("com.video", Store.vault.value))
        tap("Wi-Fi only", sheet = true)
        shoot("app-sheet-wifi-direct")
        tap("Any network", sheet = true)
        assertEquals(emptyMap<String, NetPin>(), Store.vault.value.appRoutes.nets)
    }

    @Test fun choosesAConnectionForEachNetwork() {
        fill()
        connect()
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, ShadowNetworkCapabilities.newInstance().also { shadowOf(it).addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR) })
        open()
        tab("VPN")
        shoot("net-switch-row")
        tap("Switch by network")
        // What runs now is offered.
        tap("Always")
        assertEquals(listOf(NetPin.MOBILE to v2ray.id), Store.vault.value.netRules.map { it.net to it.use })
        compose.onAllNodesWithText("Always").assertCountEquals(0)
        tap("Add a network")
        tap("One Wi-Fi")
        shoot("net-switch-wifi")
        compose.onNode(hasSetTextAction()).performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("Home")) }
        settle()
        tap("Amsterdam")
        tap("Save")
        assertEquals(listOf("", "Home"), Store.vault.value.netRules.map(NetRule::wifi))
        assertEquals(wireGuard.id, Store.vault.value.netRules.last().use)
        shoot("net-switch")
    }

    @Test fun anAppIsKeptToACable() {
        fill()
        connect()
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, ShadowNetworkCapabilities.newInstance().also { shadowOf(it).addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET) })
        open()
        tab("Firewall")
        tap("Wired only")
        tap("Maps")
        tap("Done")
        assertEquals(mapOf("com.maps" to NetPin.LAN), Store.vault.value.appRoutes.pinned)
        shoot("firewall-wired")
        tab("Reports")
        tap("Today")
        tap("Video")
        tap("Wired only", sheet = true)
        assertEquals(NetPin.LAN, Store.vault.value.appRoutes.pinned["com.video"])
        shoot("app-sheet-wired")
    }

    @Test fun aConnectionIsKeptToOneNetworkInItsSettings() {
        fill()
        connect()
        open()
        // Without a name to sign in with, it can't be saved.
        Store.upsert(ikev2.copy(username = "me"))
        settle()
        tab("VPN")
        scrollTo("Paris")
        tap("Paris")
        tap("Edit")
        tap("Wi-Fi")
        shoot("edit-network")
        tap("Save")
        assertEquals(NetPin.WIFI, Store.profile(ikev2.id)!!.net)
        TunnelHub.update(ssh.id) { it.copy(phase = Phase.RECONNECTING, message = "Waiting for Wi-Fi") }
        shoot("detail-wifi")
    }

    @Test fun aRuleForAppsIsDeletedOnItsOwnPage() {
        fill()
        connect()
        open()
        Store.setApp("com.bank", AppRoutes.DIRECT)
        firewall("Rules")
        // Not in the list, where a finger could hit it.
        compose.onAllNodes(hasContentDescription("Delete", substring = true)).assertCountEquals(0)
        tap("Bank")
        repeat(50) {
            if (compose.onAllNodes(hasContentDescription("Delete this rule")).fetchSemanticsNodes().isEmpty()) {
                Thread.sleep(60)
                settle()
            }
        }
        shoot("rule-page")
        tap("Delete this rule")
        shoot("rule-delete")
        tap("Delete", sheet = true)
        settle()
        assertNull(Store.vault.value.appRoutes.apps["com.bank"])
    }

    @Test fun iranianAppsGoDirectByARuleThatCanBeDeleted() {
        fill()
        listOf(Triple("ir.divar", "Divar", 0xFFA62626), Triple("cab.snapp.passenger", "Snapp", 0xFF21AA58), Triple("com.digikala", "Digikala", 0xFFEF4056)).forEach { (pkg, name, color) -> install(pkg, name, color) }
        Store.setApp("com.digikala", wireGuard.id)
        connect()
        open()
        tab("Apps")
        // The page looks for the phone's apps, and their group goes direct without a question.
        repeat(50) {
            if (Store.vault.value.appRoutes.groups[AppGroup.IRANIAN] == null) {
                Thread.sleep(60)
                settle()
            }
        }
        shoot("apps-iranian")
        compose.onAllNodesWithText("Send all direct").assertCountEquals(0)
        // An app's own choice still wins over that of its group.
        assertEquals(listOf(AppRoutes.DIRECT, AppRoutes.DIRECT, wireGuard.id), listOf("ir.divar", "cab.snapp.passenger", "com.digikala").map { Store.vault.value.wayOfApp(it) })
        // Deleted, the rule stays away, also when the phone's apps are looked through again.
        Store.removeRule(Store.vault.value.firewallRules().single { it.group?.id == AppGroup.IRANIAN })
        IranDirect.sync(ApplicationProvider.getApplicationContext())
        settle()
        assertNull(Store.vault.value.appRoutes.groups[AppGroup.IRANIAN])
        assertEquals(SiteRules.VPN, Store.vault.value.wayOfApp("ir.divar"))
    }

    @Test fun profilesAreMadeAndSwitched() {
        fill()
        connect()
        open()
        tap("Default")
        shoot("profiles-one")
        tap("New profile", sheet = true)
        shoot("profile-new")
        tap("Only some apps have internet")
        tap("Choose apps")
        tap("Chat")
        shoot("profile-apps")
        // Nothing changes before that.
        assertEquals("Default", Store.vault.value.currentRoutes.name)
        tap("Create")
        val made = Store.vault.value
        assertEquals("Profile 2", made.currentRoutes.name)
        assertEquals(listOf(SiteRules.VPN, AppRoutes.BLOCK, AppRoutes.BLOCK), listOf("com.chat", "com.video", "com.bank").map(made::wayOfApp))
        assertEquals(emptyMap<String, String>(), made.rules)
        shoot("home-profile")
        tab("Apps")
        scrollTo("All other apps")
        shoot("apps-profile")
        firewall("Rules")
        shoot("rules-profile")
        tap("Profile 2")
        shoot("profiles")
        tap("Default", sheet = true)
        assertEquals(listOf(SiteRules.VPN, AppRoutes.DIRECT, wireGuard.id), listOf("com.video", "com.bank", "com.work").map(Store.vault.value::wayOfApp))
        assertEquals(1, Store.vault.value.ownRules.size)
        tap("Default")
        tap("Edit Profile 2", sheet = true)
        shoot("profile-edit")
        tap("Delete this profile")
        tap("Delete", sheet = true)
        assertEquals(listOf("Default"), Store.vault.value.routeProfiles.map { it.name })
    }

    /** The user is abroad: Iranian apps and sites need a VPN to Iran, and nothing else does. */
    @Test fun groupsOfAppsGoTheWayTheProfileChose() {
        fill()
        Store.setTheme(2)
        listOf(Triple("ir.divar", "Divar", 0xFFA62626), Triple("cab.snapp.passenger", "Snapp", 0xFF21AA58), Triple("com.digikala", "Digikala", 0xFFEF4056)).forEach { (pkg, name, color) -> install(pkg, name, color) }
        connect()
        open()
        tap("Default")
        tap("New profile", sheet = true)
        tap("Abroad")
        compose.onAllNodes(hasText("Create") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Disabled)).assertCountEquals(1)
        tap("Amsterdam", sheet = true)
        shoot("profile-new-abroad")
        tap("Create")
        await("3 apps, new ones join by themselves")
        shoot("profile-abroad")
        val iranian = listOf("ir.divar", "cab.snapp.passenger", "com.digikala")
        fun ways(apps: List<String>) = apps.map(Store.vault.value::wayOfApp)
        assertEquals("Abroad", Store.vault.value.currentRoutes.name)
        assertEquals(List(3) { wireGuard.id }, ways(iranian))
        assertEquals(wireGuard.id, Store.vault.value.rules[SiteRules.IRAN])
        assertTrue(Store.vault.value.restDirect)
        tap("Back")

        // One that is installed later joins by itself.
        install("ir.balad", "Balad", 0xFF1565C0)
        NewApps.check(ctx)
        tab("Apps")
        await("4 apps, new ones join by themselves")
        assertEquals(wireGuard.id, Store.vault.value.wayOfApp("ir.balad"))
        shoot("apps-groups")

        // A group of the user's own.
        tap("Add a group")
        compose.onAllNodes(hasSetTextAction()).onFirst().performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("Work")) }
        settle()
        await("Chat")
        tap("Chat")
        shoot("group-new")
        tap("Create")
        tap("Work")
        shoot("group-way")
        tap("Blocked", sheet = true)
        assertEquals(AppRoutes.BLOCK, Store.vault.value.wayOfApp("com.chat"))
        // An app put into it later goes the same way.
        tap("Work")
        tap("Edit apps", sheet = true)
        await("Video")
        tap("Video")
        tap("Save")
        assertEquals(listOf(AppRoutes.BLOCK, AppRoutes.BLOCK), ways(listOf("com.chat", "com.video")))
        // The app's own choice wins.
        Store.setApp("com.chat", AppRoutes.DIRECT)
        assertEquals(listOf(AppRoutes.DIRECT, AppRoutes.BLOCK), ways(listOf("com.chat", "com.video")))

        // Only the profile in use changed.
        tab("Home")
        shoot("home-abroad")
        Store.useRoutes(Store.vault.value.routeProfiles.first { it.name == "Default" }.id)
        // There the group of Iranian apps has the rule that it came with.
        assertEquals(AppRoutes.DIRECT, Store.vault.value.wayOfApp("ir.divar"))
    }

    @Test fun theAppsOfTheVpnAreChosenLikeThoseOfAnyOtherWay() {
        fill()
        connect()
        open()
        // The connection on the way of the VPN; the first one with this name is in the big card.
        compose.onAllNodes(hasText("All other apps", substring = true) and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        settle()
        compose.onAllNodesWithText("Apps that use the VPN").onFirst().assertExists()
        await("Video")
        shoot("vpn-apps")
        tap("Video")
        compose.onAllNodesWithText("Goes direct from now on").assertCountEquals(1)
        shoot("vpn-apps-unticked")
        // The connection has its own row. To go there is to leave the page, which saves.
        tap("Frankfurt")
        compose.onAllNodesWithText("Uptime").onFirst().assertExists()
        assertEquals(AppRoutes.DIRECT, Store.vault.value.appRoutes.apps["com.video"])
        tap("Back")
        await("Game")
        tap("Game")
        assertEquals(AppRoutes.BLOCK, Store.vault.value.appRoutes.apps["com.game"])
        // As the phone's own back button does.
        activity.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
        settle()
        assertEquals(mapOf("com.bank" to AppRoutes.DIRECT, "com.work" to wireGuard.id, "com.video" to AppRoutes.DIRECT), Store.vault.value.appRoutes.apps)
        compose.onAllNodesWithText("Where traffic goes").onFirst().assertExists()
        shoot("home-vpn-apps")
    }

    @Test fun rulesOfAppsAreStationsInTheGraph() {
        fill()
        Store.setApp("com.video", SiteRules.VPN)
        Store.setVpnOnly(setOf("com.video", "com.work"))
        Store.setNet("com.bank", NetPin.WIFI)
        connect()
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        fun use(transport: Int) = shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, ShadowNetworkCapabilities.newInstance().also { shadowOf(it).addTransportType(transport) })
        use(NetworkCapabilities.TRANSPORT_WIFI)
        open()
        compose.onAllNodes(hasContentDescription("Wi-Fi only")).assertCountEquals(1)
        Store.setTheme(1)
        shoot("rules-light")
        Store.setTheme(2)
        shoot("rules-dark")
        // Two apps that have a way each.
        compose.onAllNodes(hasContentDescription("VPN only")).assertCountEquals(2)
        tap("Wi-Fi only")
        compose.onAllNodesWithText("1 chosen", substring = true).onFirst().assertExists()
        use(NetworkCapabilities.TRANSPORT_CELLULAR)
        tap("Back")
        compose.onAllNodes(hasContentDescription("Wi-Fi only, no connection")).assertCountEquals(1)
        shoot("rules-no-wifi")
        // With both rules, the station has two signs.
        Store.setNet("com.video", NetPin.MOBILE)
        Store.setNet("com.maps", NetPin.MOBILE)
        settle()
        shoot("rules-both")
    }

    /** The first page is a picture of the firewall's list: each rule stands on the way that it leads to. */
    @Test fun theGraphShowsEveryRule() {
        fill()
        Store.putVpnNets(ikev2, listOf("192.168.1.0/24"))
        Store.startForNets(ikev2.id)
        Store.setRule("s-tiktok", AppRoutes.BLOCK)
        Store.putFilter(AppRoutes.EVERY, Filter("tracker.example"))
        Store.putFilter("com.chat", Filter("files.example.com", 443, target = wireGuard.id))
        Store.putTunnel(PortTunnel(server = ssh.id, forward = Forward(type = ForwardType.REMOTE_SOCKS), on = true, name = "Web server"))
        connect()
        TunnelHub.update(ikev2.id) { it.copy(phase = Phase.CONNECTED, since = System.currentTimeMillis() - 60_000, proxyPort = 52020) }
        open()
        listOf("192.168.1.0/24", "TikTok", "tracker.example", "files.example.com:443", "Web server", "Local network", "Office network").forEach { text ->
            assertTrue(text, compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty())
        }
        compose.onAllNodesWithText("Only these networks, no apps").assertCountEquals(1)
        for (look in 1..2) {
            Store.setTheme(look)
            shoot("home-all-rules-$look")
        }
        // The page of the connection tells more, and has a way to stop it.
        compose.onAllNodes(hasText("Only these networks, no apps") and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        settle()
        shoot("detail-networks")
        compose.onAllNodesWithText("Networks behind it").onFirst().assertExists()
        tap("Back")
        // Without the VPN, only what holds then.
        Store.clearChain()
        vpnState().value = VpnState(walled = true)
        settle()
        shoot("home-all-rules-off")
        compose.onAllNodes(hasText("192.168.1.0/24", substring = true)).onFirst().assertExists()
        assertTrue(compose.onAllNodes(hasText("Office network", substring = true)).fetchSemanticsNodes().isEmpty())
    }

    @Test fun aWayThatOnlySitesTakeOpensThoseSites() {
        fill()
        connect()
        open()
        compose.onAllNodes(hasText("Only these sites", substring = true) and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        settle()
        compose.onAllNodesWithText("Sites for Office server").onFirst().assertExists()
        shoot("sites")
        tap("Apps")
        compose.onAllNodesWithText("Apps for Office server").onFirst().assertExists()
        tap("Back")
        tap("Office network")
        tap("Direct")
        tap("Save")
        compose.onAllNodesWithText("Office network").assertCountEquals(0)
        tap("Back")
        // Direct has an app and sites: its apps open, with a row for the sites.
        tap("Direct")
        await("Sites that go this way too")
        shoot("direct-apps")
        tap("Sites that go this way too")
        compose.onAllNodesWithText("Office network").onFirst().assertExists()
    }

    /** Samsung's weather app, for one, has no icon among the apps. */
    @Test fun aBlockedAppWithoutALauncherIconCanBeFoundAndKeptBlocked() {
        // Android was told before that Tunely may have the VPN.
        ShadowVpnService.setPrepareResult(null)
        fill()
        install("com.weather", "Weather", 0xFF1E88E5, launcher = false)
        Store.setApp("com.weather", AppRoutes.BLOCK)
        open()
        scrollTo("Blocked")
        tap("Blocked")
        compose.onAllNodesWithText("2 chosen").onFirst().assertExists()
        shoot("blocked-apps")
        // The firewall is off, so the page offers to turn it on.
        tap("Turn on")
        assertEquals(true, Store.vault.value.power)
        assertEquals(setOf("com.weather", "com.game"), Store.vault.value.wall(NetPin.ANY)?.apps)
        val started = generateSequence { shadowOf(ctx as Application).nextStartedService }.map { it.action }.filter { it != TunnelService.ACTION_METER }.toList()
        assertEquals(listOf(TunnelService.ACTION_WALL), started)
        tap("Weather")
        tap("Done")
        assertEquals(listOf("com.game"), Store.vault.value.appRoutes.appsOf(AppRoutes.BLOCK))
    }

    @Test fun theFirewallIsOnWithoutAVpnAndHoldsAllTheRules() {
        ShadowVpnService.setPrepareResult(null)
        fill()
        open()
        compose.onAllNodes(hasText("The VPN without it is only a proxy", substring = true)).onFirst().assertExists()
        tap("Turn the firewall on")
        assertEquals(true, Store.vault.value.on)
        assertEquals(emptyList<ChainEntry>(), Store.chain)
        compose.onAllNodesWithText("The firewall works without the VPN too.").onFirst().assertExists()
        vpnState().value = VpnState(walled = true)
        shoot("home-firewall")
        tab("Firewall")
        tap("Mobile data only")
        tap("Maps")
        tap("Done")
        tap("Wi-Fi only")
        tap("Video")
        tap("Done")
        assertEquals(mapOf("com.maps" to NetPin.MOBILE, "com.video" to NetPin.WIFI), Store.vault.value.appRoutes.pinned)
        tap("VPN only")
        // It went direct, which ends with this.
        tap("Bank")
        tap("Done")
        assertEquals(setOf("com.bank"), Store.vault.value.appRoutes.vpnOnly)
        assertEquals(SiteRules.VPN, Store.vault.value.wayOfApp("com.bank"))
        assertEquals("1 app blocked, 1 app only on Wi-Fi, 1 app only on mobile data, 1 app only through the VPN", Store.vault.value.appRoutes.firewallSummary)
        tap("Block")
        assertEquals(OnNewApp.BLOCK, Store.vault.value.onNewApp)
        shoot("firewall-limits")
        Store.setOthers(AppRoutes.BLOCK)
        settle()
        compose.onAllNodesWithText("All other apps are blocked too").onFirst().assertExists()
        shoot("firewall-walled")
        Store.setOthers(SiteRules.VPN)
        tab("Home")
        val runs = Store.vault.value.alone.map { it.id }
        assertTrue(runs.isNotEmpty())
        compose.onAllNodes(hasText("The VPN is off. Connecting for the 1 app", substring = true)).onFirst().assertExists()
        runs.forEach { id -> TunnelHub.update(id) { it.copy(phase = Phase.CONNECTED) } }
        settle()
        compose.onAllNodes(hasText("The VPN is off, but 1 app still goes through it.")).onFirst().assertExists()
        shoot("home-vpn-only")
        runs.forEach { id -> TunnelHub.update(id) { TunnelStatus() } }
        tap("Turn the firewall off")
        assertEquals(false, Store.vault.value.on)
        assertEquals(emptyList<ChainEntry>(), Store.vault.value.alone)
        assertEquals(emptyList<ChainEntry>(), Store.bootChain())
        shoot("home-all-off")
    }

    /** What the ad blocker has downloaded and counted. All tests share it, as it looks for this only once. */
    private fun adLists() {
        val today = java.time.LocalDate.now().toEpochDay()
        val names = NameSet.parse((1..150).joinToString("\n") { "ads$it.example" }).bytes()
        File(ctx.filesDir, "ads").apply { mkdirs() }.let { d ->
            File(d, "NORMAL.bin").writeBytes(names)
            File(d, "iran.bin").writeBytes(names)
            File(d, "counts.json").writeText("""{"days":{"$today":{"asked":4210,"blocked":815},"${today - 1}":{"asked":9120,"blocked":2044}},"names":{"ads1.example":412,"ads2.example":96}}""")
        }
        AdBlock.init()
    }

    @Test fun blocksAdsWithoutAVpn() {
        ShadowVpnService.setPrepareResult(null)
        adLists()
        fill()
        Store.setTheme(2)
        Store.setFirewall(true)
        open()
        tab("DNS")
        tap("Ad blocker")
        tap("Block ads and trackers")
        assertEquals(true, Store.vault.value.namesHere)
        assertEquals(true, AdBlock.blocks("x.ads1.example"))
        compose.onAllNodesWithText("815 blocked").onFirst().assertExists()
        shoot("ads")
        tap("Strong")
        assertEquals(AdList.PRO, Store.vault.value.ads.list)
        tap("Normal")
        tap("Allow")
        assertEquals(setOf("ads1.example"), Store.vault.value.ads.allowed)
        tap("Server")
        tap("My DNS server without a VPN")
        assertEquals(true, Store.vault.value.dns.alone)
        assertEquals(false, Store.vault.value.splits)
        tap("Open sites blocked by name")
        assertEquals(true, Store.vault.value.splits)
        shoot("dns")
        tap("DoT")
        assertEquals(listOf("tls://1.1.1.1", "tls://8.8.8.8"), Store.vault.value.dns.servers)
        tap("Quad9")
        assertEquals("tls://9.9.9.9", Store.vault.value.dns.servers.first())
        tap("DoH")
        tap("Cloudflare")
        assertEquals("https://1.1.1.1/dns-query", Store.vault.value.dns.servers.first())
        tap("Through the VPN")
        assertEquals(DnsRoute.TUNNEL, Store.vault.value.dns.route)
        NameLog.clear()
        NameLog.add("www.example.com", by = "https://1.1.1.1/dns-query", ms = 41)
        NameLog.add("www.example.com", by = NameLog.CACHE)
        NameLog.add("mail.example.org", by = "tls://8.8.8.8", ms = 87)
        NameLog.add("ads2.example", blocked = true)
        NameLog.add("slow.example.net", error = "timeout")
        NameLog.add("cdn.example.com", by = NameLog.CACHE)
        tap("Requests")
        tap("cdn.example.com")
        shoot("dns-requests")
        tap("Block this name")
        assertEquals(setOf("cdn.example.com"), Store.vault.value.ads.blocked)
        tap("Blocked")
        compose.onAllNodesWithText("mail.example.org").assertCountEquals(0)
        tab("Reports")
        await("815")
        shoot("reports-blocked")
    }

    @Test fun smallButtonsTurnThingsOnAndOff() {
        ShadowVpnService.setPrepareResult(null)
        fill()
        connect()
        adLists()
        val port = PortTunnel("port", ssh.id, Forward("port", ForwardType.REMOTE, "0.0.0.0", 8080), on = true)
        Store.putTunnel(port)
        TunnelHub.update(port.key) { TunnelStatus(Phase.CONNECTED, since = 1, forwards = mapOf(port.forward.id to ForwardStatus(true, ""))) }
        open()
        fun ads() = Store.vault.value.ads.on
        tap("Ad block")
        assertEquals(true, ads())
        // The hotspot is a part of the proxy, and has no button of its own.
        compose.onAllNodes(hasText("Hotspot") and hasClickAction()).assertCountEquals(0)
        compose.onAllNodesWithText("Edit").assertCountEquals(0)
        Store.setShareProxy(true)
        settle()
        compose.onAllNodesWithText("1 reverse tunnel up, hotspot off").onFirst().assertExists()
        shoot("home-buttons")
        // It lights up for an ad.
        repeat(8) { i ->
            Pulse.hit(Shortcuts.ADS)
            Pulse.hit(Shortcuts.rule(SiteRules.IRAN))
            shoot("home-buttons-lit-$i", still = false)
        }
        tap("Tunnels")
        assertEquals(false, Store.vault.value.tunnels.single().on)
        tap("Iran direct")
        assertNull(Store.vault.value.rules[SiteRules.IRAN])
        tap("Iran direct")
        assertEquals(AppRoutes.DIRECT, Store.vault.value.rules[SiteRules.IRAN])
        // They are chosen in the settings, up to six.
        tap("Settings")
        tap("Choose")
        shoot("home-buttons-edit")
        compose.onAllNodesWithText("Devices on the local network may use the VPN of this phone").assertCountEquals(0)
        tap("Sites of a service", sheet = true)
        tap("Your own list", sheet = true)
        val six = Store.vault.value.shortcuts
        assertEquals(listOf(Shortcuts.ADS, Shortcuts.TUNNELS, Shortcuts.rule(SiteRules.IRAN), Shortcuts.rule(SiteRules.IR_SITES), Shortcuts.rule("s-youtube")), six.take(5))
        assertEquals(Shortcuts.MAX, six.size)
        ShadowDialog.getLatestDialog().dismiss()
        settle()
        tap("Back")
        shoot("home-buttons-six")
        tap("Tunnels")
        assertEquals(true, Store.vault.value.tunnels.single().on)
        Store.setShortcuts(listOf(Shortcuts.ADS, Shortcuts.rule(SiteRules.IRAN), Shortcuts.rule("s-youtube")))
        // Nothing says "On" while it does nothing.
        Store.setFirewall(false)
        settle()
        compose.onAllNodesWithText("Firewall off").assertCountEquals(3)
        shoot("home-buttons-waiting")
        compose.onAllNodes(hasText("Ad block") and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnLongClick)
        settle()
        compose.onAllNodesWithText("How strict").onFirst().assertExists()
        TunnelHub.update(port.key) { TunnelStatus() }
    }

    @Test fun withoutTheFirewallAConnectionIsOnlyAProxy() {
        ShadowVpnService.setPrepareResult(null)
        fill()
        connect()
        open()
        tap("Turn the firewall off")
        assertEquals(false, Store.vault.value.on)
        assertEquals(2, Store.chain.size)
        vpnState().value = VpnState(ownerId = v2ray.id)
        settle()
        compose.onAllNodesWithText("Proxy only").onFirst().assertExists()
        compose.onAllNodes(hasText("127.0.0.1:1080 or :8080", substring = true)).onFirst().assertExists()
        shoot("home-proxy-only")
        tab("Firewall")
        shoot("firewall-off")
        tab("Apps")
        shoot("apps-off")
        tab("Home")
        tap("Proxy")
        tap("Main proxy")
        shoot("proxy-main")
        tap("Back")
        tap("Back")
        tab("VPN")
        tap("Frankfurt")
        compose.onAllNodes(hasText("127.0.0.1:1080 or :8080", substring = true)).onFirst().assertExists()
        shoot("detail-proxy-only")
        Store.setProxyPorts(ProxyPorts(2080, 2081))
        settle()
        compose.onAllNodes(hasText("127.0.0.1:2080 or :2081", substring = true)).onFirst().assertExists()
    }

    private fun bridge(exit: String = v2ray.id) = Bridge(
        name = "Home bridge", server = ssh.id, exit = exit, host = ssh.host, username = ssh.username, port = 23456, secret = "s".repeat(32),
        giveKey = KeyTools.generate("t", small = true).privateKey, useKey = KeyTools.generate("t", small = true).privateKey,
    )

    @Test fun aBridgeOnThePhoneThatMakesIt() {
        fill()
        Store.setTheme(2)
        open()
        compose.onAllNodes(hasText("Tunnels") and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnLongClick)
        settle()
        tap("Bridge")
        shoot("bridge-none")
        tap("Make a bridge")
        tap("Frankfurt")
        compose.onAllNodesWithText("Office server").onFirst().assertExists()
        shoot("bridge-new")
        tap("Back")
        val b = bridge()
        Store.putBridge(b)
        settle()
        shoot("bridge-off")
        Store.setChain(listOf(ChainEntry(b.id, vpn = true)))
        TunnelHub.update(b.id) { TunnelStatus(Phase.CONNECTED, since = System.currentTimeMillis() - 3 * 3_600_000L) }
        settle()
        waitFor("Connected for 3 h")
        shoot("bridge-on")
        TunnelHub.update(b.id) { TunnelStatus(Phase.RECONNECTING, lastError = BridgeOffline().message!!, nextRetryAt = System.currentTimeMillis() + 9_000) }
        settle()
        compose.onAllNodesWithText("Waiting for the other phone").onFirst().assertExists()
        shoot("bridge-waits")
        tap("Link for the other phone")
        waitFor("QR code")
        shoot("bridge-link")
        TunnelHub.update(b.id) { TunnelStatus() }
    }

    @Test fun aBridgeOnThePhoneThatHelps() {
        vaultState().value = Vault(mode = AppMode.ASK)
        Store.setTheme(2)
        val b = bridge()
        open()
        shoot("bridge-first")
        assertTrue(Incoming.take("Open this: https://example.com/open#" + b.link(Vault(listOf(ssh, v2ray))).removePrefix("tunely://")))
        settle()
        shoot("bridge-code")
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput(b.code.lowercase())
        settle()
        tap("Open")
        waitFor("Help another phone connect?")
        shoot("bridge-ask")
        tap("Add and turn on")
        val t = Store.vault.value.helping.single()
        assertTrue(t.on)
        assertEquals(AppMode.SIMPLE, Store.vault.value.mode)
        TunnelHub.update(t.key) { TunnelStatus(Phase.CONNECTED, since = System.currentTimeMillis() - 3 * 3_600_000L, forwards = mapOf(t.forward.id to ForwardStatus(true, ""))) }
        TunnelHub.update(t.exit) { TunnelStatus(Phase.CONNECTED) }
        settle()
        compose.onAllNodesWithText("Giving internet for 3 h").onFirst().assertExists()
        shoot("bridge-helps")
        tap("Turn the bridge off")
        assertFalse(Store.vault.value.helping.single().on)
        TunnelHub.update(t.key) { TunnelStatus() }
        TunnelHub.update(t.exit) { TunnelStatus() }
    }

    @Test fun tunnelsAndRulesInALink() {
        fill()
        Store.putTunnel(PortTunnel("db", ssh.id, Forward("db", ForwardType.LOCAL, "127.0.0.1", 5432, "10.0.0.8", 5432), on = true, name = "Company database"))
        val link = Store.vault.value.tunnelBundle().link()
        open()
        compose.onAllNodes(hasText("Tunnels") and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnLongClick)
        settle()
        tap("Export tunnels")
        waitFor("QR code")
        shoot("export-tunnels")
        Store.deleteTunnel("db")
        Incoming.take(link)
        waitFor("Add 1 tunnel?")
        shoot("import-tunnels")
        tap("Add")
        assertFalse(Store.vault.value.tunnels.single().on)
        assertEquals(ssh.id, Store.vault.value.tunnels.single().server)
    }

    /** What is worked out beside the page, until [what] is there, as text or as what something is. */
    private fun waitFor(what: String) {
        val end = System.currentTimeMillis() + 20_000
        while (compose.onAllNodes(hasText(what) or hasContentDescription(what)).fetchSemanticsNodes().isEmpty()) {
            assertTrue("no $what in ${compose.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.Text) }}", System.currentTimeMillis() < end)
            Thread.sleep(50)
            settle()
        }
    }

    @Suppress("UNCHECKED_CAST")
    @Test fun reverseTunnelsRunBesideTheVpn() {
        ShadowVpnService.setPrepareResult(null)
        fill()
        Store.setTheme(2)
        connect()
        val home = Profile(kind = Kind.SSH, name = "Home server", host = "home.example.com", username = "me")
        Store.upsert(home)
        val now = System.currentTimeMillis()
        fun up(t: PortTunnel, ago: Long) = TunnelHub.update(t.key) { TunnelStatus(Phase.CONNECTED, since = now - ago, forwards = mapOf(t.forward.id to ForwardStatus(true, ""))) }
        val port = PortTunnel("port", ssh.id, Forward("port", ForwardType.REMOTE, "0.0.0.0", 8080), on = true)
        val proxy = PortTunnel("proxy", home.id, Forward("proxy", ForwardType.REMOTE_SOCKS, "127.0.0.1", 1080), on = true)
        val database = PortTunnel("db", ssh.id, Forward("db", ForwardType.LOCAL, "127.0.0.1", 5432, "10.0.0.8", 5432), on = true, name = "Company database")
        listOf(port, proxy, database).forEach(Store::putTunnel)
        up(port, 12 * 86_400_000L)
        up(proxy, 3 * 3_600_000L)
        up(database, 300_000L)
        Store.setShareProxy(true)
        (field(SharedProxy, "_state") as MutableStateFlow<SharedProxy.State>).value = SharedProxy.State(listOf("192.168.43.1"), 2)
        useProxy()
        open()
        compose.onAllNodesWithText("2 up").onFirst().assertExists()
        // In the row under the buttons, and in the graph, where the way of the proxy goes on to the VPN.
        waitFor("This phone and 1 device, 4 connections, 2 reverse tunnels up")
        compose.onAllNodesWithText("Programs · on this phone").onFirst().assertExists()
        shoot("home-proxy")
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 500f) }
        shoot("home-proxy-graph")
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -500f) }
        settle()
        compose.onAllNodes(hasText("Tunnels") and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnLongClick)
        settle()
        compose.onAllNodesWithText("Up for 12 days").onFirst().assertExists()
        shoot("proxy-tunnels")
        tap("Back")
        tap("Proxy")
        compose.onAllNodesWithText("Up for 12 days").assertCountEquals(0)
        compose.onAllNodesWithText("192.168.43.1 : 8080").onFirst().assertExists()
        compose.onAllNodesWithText("Traffic of the proxy").onFirst().assertExists()
        // The one that used the most comes right after the phone itself.
        compose.onAllNodesWithText("192.168.43.20, 3 connections").onFirst().assertExists()
        shoot("proxy")
        tap("iPhone")
        compose.onAllNodesWithText("video.example.com").onFirst().assertExists()
        shoot("proxy-user")
        tap("Back")
        tap("Tunnels")
        tap("Add")
        shoot("proxy-add")
        tap("Reach this phone from outside", sheet = true)
        // There are two servers, so which one is not clear.
        tap("Save")
        compose.onAllNodesWithText("Choose an SSH server").onFirst().assertExists()
        tap("Choose an SSH server")
        tap("Home server", sheet = true)
        shoot("proxy-new")
        tap("Save")
        val made = Store.vault.value.tunnels.last()
        assertEquals(listOf(home.id, "127.0.0.1", 8080, 8080, true, true), listOf(made.server, made.forward.bindHost, made.forward.bindPort, made.forward.targetPort, made.on, made.always))
        // Internet for a server, from one connection. The port is taken there already.
        tap("Add")
        tap("Give internet to a server", sheet = true)
        shoot("tunnel-new")
        tap("Choose an SSH server")
        tap("Home server", sheet = true)
        tap("Start")
        compose.onAllNodes(hasText("already uses port 1080", substring = true)).onFirst().assertExists()
        tap("Back")
        compose.onAllNodesWithText("socks5h://127.0.0.1:1080").onFirst().assertExists()
        tap("Internet from")
        tap(v2ray.displayName, sheet = true)
        assertEquals(v2ray.id, Store.vault.value.tunnels.single { it.id == "proxy" }.exit)
        shoot("tunnel-cards")
        // Stopping the VPN is not their business.
        Store.clearChain()
        assertEquals(4, Store.vault.value.wantedTunnels.size)
        settle()
        // The page is still at the part that the new one was made from.
        compose.onAllNodesWithText("Add").onFirst().assertExists()
        // A tunnel that is a proxy says "Proxy" too.
        compose.onNode(hasText("Proxy") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).performSemanticsAction(SemanticsActions.OnClick)
        settle()
        compose.onAllNodesWithText("Off until the VPN is connected").onFirst().assertExists()
        // The firewall has it as a sender, with a rule of its own for a site.
        tap("Back")
        firewall("Rules")
        tap("Add a rule")
        tap("A tunnel")
        tap("Home server")
        compose.onNode(hasText("Site or address") and hasSetTextAction()).performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("video.example.com")) }
        settle()
        tap("Blocked", sheet = true)
        shoot("tunnel-rule")
        tap("Save", sheet = true)
        assertEquals(listOf("video.example.com" to AppRoutes.BLOCK), Store.vault.value.tunnels.single { it.id == "proxy" }.rules.map { it.filter.site to it.target })
        tap("Back")
        compose.onAllNodesWithText("video.example.com").onFirst().assertExists()
        shoot("tunnel-rules")
        listOf(port, proxy, database, made).forEach { t -> TunnelHub.update(t.key) { TunnelStatus() } }
        (field(SharedProxy, "_state") as MutableStateFlow<SharedProxy.State>).value = SharedProxy.State()
    }

    @Test fun theProxyPageTurnsAHotspotOn() {
        val android = Hotspot.maker
        val host = Host.current
        var started: ((String, String, () -> Unit) -> Unit)? = null
        var stopped = {}
        var failed: (String) -> Unit = {}
        var asked = 0
        var closed = 0
        Hotspot.maker = object : Hotspot.Maker {
            override fun start(ctx: Context, onStarted: (String, String, () -> Unit) -> Unit, onStopped: () -> Unit, onFailed: (String) -> Unit) {
                asked++
                started = onStarted
                stopped = onStopped
                failed = onFailed
            }
        }
        var regular = false
        // Whatever has an address will do.
        Host.current = object : Host by host {
            override fun sharedAddresses() = if (!regular && !Hotspot.state.value.ready) emptyList() else java.net.NetworkInterface.getByInetAddress(java.net.InetAddress.getByName("127.0.0.1")).interfaceAddresses.filter { it.address is java.net.Inet4Address }
        }
        try {
            shadowOf(ctx as Application).grantPermissions(Manifest.permission.NEARBY_WIFI_DEVICES)
            fill()
            open()
            tap("Proxy")
            shoot("proxy-hotspot-off")
            tap("Turn the hotspot on")
            assertEquals(1, asked)
            // The hotspot is of no use without it.
            assertTrue(Store.vault.value.shareProxy)
            compose.onAllNodesWithText("Turning on").onFirst().assertExists()
            // Off and on again while Android is still at it asks only once.
            tap("Turn the hotspot off")
            tap("Turn the hotspot on")
            assertEquals(1, asked)
            compose.runOnIdle { started!!("AndroidShare_4821", "k7m2p9xw4t") { closed++ } }
            settle()
            compose.onAllNodesWithText("AndroidShare_4821").onFirst().assertExists()
            compose.onAllNodesWithText("k7m2p9xw4t").onFirst().assertExists()
            // The address is there before the VPN is.
            compose.onAllNodesWithText("127.0.0.1 : 8080").onFirst().assertExists()
            compose.onAllNodesWithText("Works once the VPN is connected").onFirst().assertExists()
            // For the picture, one that a hotspot could have.
            @Suppress("UNCHECKED_CAST")
            (field(Hotspot, "_state") as MutableStateFlow<Hotspot.State>).let { it.value = it.value.copy(address = "192.168.49.1") }
            shoot("proxy-hotspot")
            tap("Turn the hotspot off")
            assertEquals(1, closed)
            // The proxy lets go of it some seconds later. Until then it is not taken for the phone's own hotspot.
            @Suppress("UNCHECKED_CAST")
            val shared = field(SharedProxy, "_state") as MutableStateFlow<SharedProxy.State>
            shared.value = SharedProxy.State(listOf("192.168.49.1"))
            settle()
            compose.onAllNodesWithText("The phone's regular hotspot is on").assertCountEquals(0)
            shared.value = SharedProxy.State()
            compose.onAllNodesWithText("AndroidShare_4821").assertCountEquals(0)
            // Turned off before it was there: it goes as soon as it comes.
            tap("Turn the hotspot on")
            tap("Turn the hotspot off")
            compose.runOnIdle { started!!("AndroidShare_1", "x") { closed++ } }
            assertEquals(2, closed)
            assertFalse(Hotspot.state.value.on)
            tap("Turn the hotspot on")
            compose.runOnIdle { failed("No free channel.") }
            settle()
            compose.onAllNodesWithText("No free channel.").onFirst().assertExists()
            tap("Turn the hotspot on")
            compose.runOnIdle { started!!("AndroidShare_2", "x") { closed++ } }
            compose.runOnIdle { stopped() }
            settle()
            assertEquals(3, closed)
            compose.onAllNodesWithText("Android turned the hotspot off.").onFirst().assertExists()
            // The phone's regular one: the same switch says whether its devices may use the proxy.
            Hotspot.stop()
            regular = true
            settle(6_000)
            compose.onAllNodesWithText("The phone's regular hotspot is on").onFirst().assertExists()
            compose.onAllNodesWithText("127.0.0.1 : 8080").onFirst().assertExists()
            shoot("proxy-hotspot-regular")
            tap("Its devices can use the proxy")
            assertFalse(Store.vault.value.shareProxy)
            compose.onAllNodesWithText("Its devices can't use the proxy").onFirst().assertExists()
            compose.onAllNodesWithText("127.0.0.1 : 8080").assertCountEquals(0)
            tap("Its devices can use the proxy")
            assertTrue(Store.vault.value.shareProxy)
            assertFalse(Hotspot.state.value.on)
        } finally {
            Hotspot.stop()
            Hotspot.maker = android
        }
    }

    @Test fun oneTapTurnsTheFirewallOnForWhatIsConnected() {
        ShadowVpnService.setPrepareResult(null)
        fill()
        connect()
        Store.setFirewall(false)
        vpnState().value = VpnState(ownerId = v2ray.id)
        open()
        compose.onAllNodesWithText("Turn the firewall on").onFirst().assertExists()
        tap("Turn the firewall on")
        assertEquals(true, Store.vault.value.leads)
        assertEquals(2, Store.chain.size)
    }

    @Test fun aNewAppIsAskedAboutAndCanBeBlockedFromTheNotification() {
        val shown = shadowOf(ctx.getSystemService(NotificationManager::class.java))
        ctx.getSharedPreferences("new-apps", Context.MODE_PRIVATE).edit().putLong("since", 1_000).commit()
        fun come(pkg: String, at: Long) = shadowOf(ctx.packageManager).installPackage(PackageInfo().apply {
            packageName = pkg
            firstInstallTime = at
            requestedPermissions = arrayOf(Manifest.permission.INTERNET)
            requestedPermissionsFlags = intArrayOf(PackageInfo.REQUESTED_PERMISSION_GRANTED)
            applicationInfo = ApplicationInfo().apply { packageName = pkg; nonLocalizedLabel = pkg.substringAfter('.') }
        })
        fun look() {
            // Android's list of changes is always empty here.
            NewApps.javaClass.getDeclaredField("changes").apply { isAccessible = true }.setInt(NewApps, -1)
            NewApps.check(ctx)
        }
        Store.setFirewall(true)
        come("com.old", 500)
        come("com.fresh", 2_000)
        look()
        assertNull(shown.getNotification("com.old", NewApps.NOTIFICATION))
        assertEquals(listOf("Block", "Allow"), shown.getNotification("com.fresh", NewApps.NOTIFICATION).actions.map { it.title.toString() })
        assertNull(Store.vault.value.appRoutes.apps["com.fresh"])
        // Blocked at once, if the user wants that.
        Store.setOnNewApp(OnNewApp.BLOCK)
        come("com.next", 3_000)
        look()
        assertEquals(AppRoutes.BLOCK, Store.vault.value.appRoutes.apps["com.next"])
        assertEquals("next is blocked", shadowOf(shown.getNotification("com.next", NewApps.NOTIFICATION)).contentTitle)
        // Nobody is told twice, or about what came while the firewall was off.
        ctx.getSystemService(NotificationManager::class.java).cancelAll()
        Store.setFirewall(false)
        come("com.off", 4_000)
        look()
        Store.setFirewall(true)
        look()
        assertEquals(0, shown.size())
    }

    @Suppress("UNCHECKED_CAST")
    private fun updateState() = field(UpdateController, "_state") as MutableStateFlow<UpdateState>

    @Test fun aNewVersionIsToldOnceAndOpensFromTheNotification() {
        val manager = ctx.getSystemService(NotificationManager::class.java)
        val shown = shadowOf(manager)
        val hour = 3_600_000L
        val start = 1_000 * hour
        var looks = 0
        // Counted from the installed version: a release has a number like 42000, and other builds have 1.
        fun look(at: Long, version: Int, fails: Boolean = false) = UpdateNotice.check(ctx, now = at, wanted = true) {
            looks++
            if (fails) throw IOException("no network")
            Updater.Remote(BuildConfig.VERSION_CODE + version, "0.$version.0")
        }
        // The version that is installed is no news, and a look that failed is repeated soon.
        look(start, 90, fails = true)
        look(start, 0)
        assertEquals(0, shown.size())
        look(start + hour, 90)
        assertEquals(2, looks)
        look(start + 13 * hour, 90)
        val told = shown.getNotification(UpdateNotice.NOTIFICATION)
        assertEquals("Tunely 0.90.0 is out", shadowOf(told).contentTitle)
        assertEquals(listOf("Download"), told.actions.map { it.title.toString() })
        // Once for each version.
        manager.cancelAll()
        look(start + 26 * hour, 90)
        assertEquals(0, shown.size())
        look(start + 39 * hour, 91)
        assertEquals(1, shown.size())

        fill()
        connect()
        open()
        compose.onAllNodesWithText("Tunely 0.91.0 is out").onFirst().assertIsDisplayed()
        shoot("update-home")
        // Tunely was closed since, and the notification is tapped.
        updateState().value = UpdateState.Idle
        val tapped = shadowOf(shown.getNotification(UpdateNotice.NOTIFICATION).contentIntent).savedIntent
        compose.runOnIdle { UpdateNotice.open(activity, tapped) }
        settle()
        await("Update available")
        compose.onAllNodesWithText("Update available").onFirst().assertIsDisplayed()
        assertEquals(0, shown.size())
        shoot("update-settings")
    }

    @Test fun showsWhereAnAppConnectsToAndBlocksSomeOfIt() {
        ShadowVpnService.setPrepareResult(null)
        fill()
        Requests.clear()
        Store.setFirewall(true)
        open()
        firewall("Live")
        shoot("requests-none")
        tap("Check one app")
        tap("Chat")
        assertEquals(setOf("com.chat"), Store.vault.value.watched)
        assertEquals(true, Store.vault.value.looks)
        fun ask(host: String, port: Int, tcp: Boolean, up: Int, down: Int, ip: String? = null) = Requests.begin("com.chat", tcp, host, port)!!.also { r ->
            ip?.let(r::at)
            if (up > 0) r.sent(ByteArray(up), up)
            r.got(ByteArray(down), down)
            r.way = if (tcp) SiteRules.VPN else AppRoutes.DIRECT
        }
        repeat(3) { ask("api.chat.example.com", 443, true, 2_100, 48_000, "203.0.113.20").end() }
        ask("media.chat.example.com", 443, true, 900, 2_300_000, "203.0.113.21")
        ask("198.51.100.7", 5222, true, 640, 1_200)
        ask("stun.example.org", 3478, false, 120, 180, "192.0.2.44").end()
        repeat(2) { ask("track.ads.example.net", 443, true, 0, 0).refuse(Requests.Why.AD) }
        val http = "GET /config?v=7 HTTP/1.1\r\nHost: old.example.com\r\n\r\n".toByteArray()
        Requests.begin("com.chat", true, "203.0.113.80", 80)!!.run { sent(http, http.size); end() }
        settle(1_500)
        await("GET /config?v=7")
        shoot("requests-list")
        tap("Places")
        await("api.chat.example.com")
        shoot("requests-places")
        tap("198.51.100.7")
        tap("Block", sheet = true)
        assertEquals(listOf(Filter("198.51.100.7")), Store.vault.value.appRoutes.filters["com.chat"])
        shoot("requests-sheet")
        tap("For all apps", sheet = true)
        tap("Port 5222", sheet = true)
        tap("Direct", sheet = true)
        assertEquals(listOf(Filter(port = 5222, target = AppRoutes.DIRECT)), Store.vault.value.appRoutes.filters[AppRoutes.EVERY])
        assertEquals(9L to 2L, Requests.count(1, "com.chat").let { it.all to it.blocked })
    }

    @Test fun showsAllRequestsLiveAndTheFilters() {
        ShadowVpnService.setPrepareResult(null)
        fill()
        Requests.clear()
        Store.setFirewall(true)
        Store.setWatchAll(true)
        Store.putFilter("com.chat", Filter("198.51.100.0/24", target = ssh.id))
        Store.putFilter("com.chat", Filter("ads.example.com"))
        Store.putFilter(AppRoutes.EVERY, Filter(port = 25))
        fun ask(app: String, host: String, port: Int, way: String?, down: Int) = Requests.begin(app, true, host, port)!!.also { r ->
            r.way = way
            if (down > 0) { r.sent(ByteArray(700), 700); r.got(ByteArray(down), down) }
        }
        ask("com.video", "video.example.net", 443, SiteRules.VPN, 5_400_000)
        ask("com.chat", "198.51.100.7", 5222, AppRoutes.DIRECT, 1_200)
        ask("com.chat", "ads.example.com", 443, null, 0).refuse(Requests.Why.DENIED)
        open()
        firewall("Live")
        await("video.example.net")
        shoot("live-all")
        tap("Filters")
        await("198.51.100.0/24")
        shoot("live-filters")
        tap("Add a filter")
        shoot("live-new-filter")
        firewall("Rules")
        await("198.51.100.0/24")
        shoot("rules-filters")
    }

    @Test fun sendsOnePortOfASiteItsOwnWay() {
        fill()
        Store.setTheme(2)
        Store.putFilter(AppRoutes.EVERY, Filter("git.example.com", 22, target = SiteRules.VPN))
        open()
        firewall("Rules")
        await("git.example.com:22")
        scrollTo("Add a rule")
        tap("Add a rule")
        shoot("rule-new")
        tap("Anywhere")
        tap("Apps")
        compose.onAllNodesWithText("Only over this network").onFirst().assertExists()
        shoot("rule-new-apps")
        tap("Everyone")
        tap("Sites and addresses")
        tap("One site, by port or by app")
        compose.onNode(hasText("Site or address") and hasSetTextAction()).performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("git.example.com")) }
        settle()
        tap("Web 80, 443", sheet = true)
        tap("Direct", sheet = true)
        shoot("filter-ports")
        tap("Save", sheet = true)
        assertEquals(Filter("git.example.com", ports = "80,443", target = AppRoutes.DIRECT), Store.vault.value.appRoutes.filters[AppRoutes.EVERY]!!.last())
    }

    @Test fun choosesAnotherConnectionWhileOff() {
        fill()
        open()
        shoot("home-off")
        tap("Frankfurt")
        shoot("home-choose")
        tap("Paris", sheet = true)
        assertEquals(listOf(ssh.id, ikev2.id), Store.vault.value.plan.map { it.id })
        assertEquals(true, Store.vault.value.plan.last().vpn)
        tab("VPN")
        tap("Take Paris out")
        assertEquals(listOf(ssh.id), Store.vault.value.plan.map { it.id })
        assertEquals(true, Store.vault.value.plan.last().vpn)
    }

    /** Drags the row of [name] by its handle, [rows] down or, below zero, up. */
    private fun drag(name: String, rows: Int) {
        val handle = compose.onNode(hasContentDescription("Move $name"))
        handle.performTouchInput { down(center) }
        // In steps, as a finger does, with a frame after each.
        repeat(12) {
            handle.performTouchInput { moveBy(Offset(0f, rows * 60.dp.toPx() / 12)) }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        handle.performTouchInput { up() }
        settle()
    }

    @Test fun dragsVpnsIntoAnotherOrder() {
        fill()
        Store.setPlan(listOf(ChainEntry(ssh.id), ChainEntry(wireGuard.id), ChainEntry(v2ray.id, vpn = true)))
        open()
        tab("VPN")
        // Not connected: it counts at once.
        drag("Frankfurt", -2)
        val first = listOf(ChainEntry(v2ray.id), ChainEntry(ssh.id), ChainEntry(wireGuard.id, vpn = true))
        assertEquals(first, Store.vault.value.plan)
        drag("Office server", -1)
        assertEquals(listOf(ssh.id, v2ray.id, wireGuard.id), Store.vault.value.plan.map { it.id })

        // Connected: what runs stays as it is until they may connect again.
        ShadowVpnService.setPrepareResult(null)
        connect()
        settle()
        val ran = Store.chain
        drag("Office server", 1)
        assertEquals(ran, Store.chain)
        compose.onNode(hasText("Not in use yet: they have to connect again")).assertExists()
        shoot("vpn-reordered")
        tap("Undo")
        compose.onAllNodes(hasText("Apply and reconnect")).assertCountEquals(0)
        drag("Office server", 1)
        generateSequence { shadowOf(ctx as Application).nextStartedService }.count()
        tap("Apply and reconnect")
        assertEquals(first, Store.chain)
        assertEquals(first, Store.vault.value.plan)
        val started = generateSequence { shadowOf(ctx as Application).nextStartedService }.map { it.action }.toList()
        assertTrue("$started", TunnelService.ACTION_RESTART in started)
    }

    /** An app that can be a VPN, as Android lists it. */
    private fun installVpn(pkg: String, name: String) {
        install(pkg, name, 0xFF455A64)
        val service = ComponentName(pkg, "$pkg.Vpn")
        shadowOf(ctx.packageManager).apply {
            addServiceIfNotPresent(service).apply {
                permission = Manifest.permission.BIND_VPN_SERVICE
                applicationInfo = ctx.packageManager.getApplicationInfo(pkg, 0)
            }
            addIntentFilterForService(service, IntentFilter(VpnService.SERVICE_INTERFACE))
        }
    }

    @Test fun anotherVpnIsTurnedOffAndTunelyConnects() {
        ShadowVpnService.setPrepareResult(null)
        fill()
        installVpn("com.other", "Other VPN")
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val vpn = ShadowNetwork.newInstance(77)
        val caps = ShadowNetworkCapabilities.newInstance().also { shadowOf(it).addTransportType(NetworkCapabilities.TRANSPORT_VPN) }
        shadowOf(cm).addNetwork(vpn, null)
        shadowOf(cm).setNetworkCapabilities(vpn, caps)
        // Without the firewall, the other one is in nobody's way.
        Store.setFirewall(true)
        open()
        await("Turn it off and connect")
        compose.onAllNodes(hasText("probably Other VPN", substring = true)).onFirst().assertExists()
        shoot("home-other-vpn")
        // Android ends it as soon as Tunely may have the VPN.
        shadowOf(cm).removeNetwork(vpn)
        tap("Turn it off and connect")
        assertEquals(Store.vault.value.lastChain, Store.vault.value.chain)
        val started = generateSequence { shadowOf(ctx as Application).nextStartedService }.map { it.action }.toList()
        assertTrue("$started", TunnelService.ACTION_RESTART in started)
    }

    @Test fun connectionsAndSubscriptionsAreScanned() {
        var see: (String) -> Unit = {}
        val camera = qrCamera
        qrCamera = { onText, _ ->
            see = onText
            Box(Modifier.fillMaxSize().background(Color.DarkGray))
        }
        try {
            open()
            tab("VPN")
            fun scan() {
                compose.onNode(hasContentDescription("Add") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
                settle()
                tap("Scan a QR code", sheet = true)
            }
            fun show(code: String) = compose.runOnIdle { see(code) }.also { settle() }

            // Android asks first. Until it is allowed there is no picture.
            scan()
            compose.onAllNodesWithText("Allow the camera").onFirst().assertExists()
            shoot("scan-permission")
            tap("Cancel", sheet = true)

            shadowOf(ctx as Application).grantPermissions(Manifest.permission.CAMERA)
            scan()
            shoot("scan")
            show("WIFI:S:Home;T:WPA;P:12345678;;")
            compose.onAllNodesWithText("There is no link or connection in this code that Tunely knows").onFirst().assertExists()
            shoot("scan-unknown")
            assertTrue(Store.profiles.isEmpty())

            // The camera sees a code more than once before the page closes.
            compose.runOnIdle { repeat(3) { see(v2ray.xrayLink) } }
            settle()
            assertEquals(listOf("Frankfurt"), Store.profiles.map { it.name })
            compose.onAllNodesWithText("Scan a QR code").assertCountEquals(0)

            // Into the page of a new V2Ray connection.
            compose.onNode(hasContentDescription("Add") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
            settle()
            tap("V2Ray", sheet = true)
            tap("Scan")
            show("https://panel.example.com/sub/abc123")
            compose.onAllNodesWithText("This is not the code of a V2Ray connection").onFirst().assertExists()
            show("trojan://secret@nl.example.com:443#Amsterdam")
            compose.onNode(hasText("trojan://secret@nl.example.com:443#Amsterdam") and hasSetTextAction()).assertExists()
            shoot("scan-v2ray")

            // The link of a subscription goes to its dialog. That is not opened here: under Robolectric,
            // Compose never comes to rest while a dialog has a text field in it, not even a plain one.
            val links = mutableListOf<String?>()
            compose.runOnUiThread {
                activity.setContent { ConnectionsScreen(onDetails = {}, onAdd = {}, onAddSocks = {}, onSubscription = {}, onAddSubscription = { links += it }, onKeyhan = {}, onNetSwitch = {}, onBridge = {}) }
            }
            settle()
            scan()
            show("https://panel.example.com/sub/abc123")
            assertEquals(listOf<String?>("https://panel.example.com/sub/abc123"), links)
            compose.onAllNodesWithText("Scan a QR code").assertCountEquals(0)
            assertEquals(1, Store.profiles.size)
        } finally {
            qrCamera = camera
        }
    }

    @Test fun startsEmpty() {
        open()
        shoot("home-empty")
        tab("VPN")
        shoot("connections-empty")
    }

    @Test fun aNewInstallAsksForTheModeAndSimpleWorksWithOneButton() {
        ShadowVpnService.setPrepareResult(null)
        vaultState().value = Vault.fresh()
        install("ir.divar", "Divar", 0xFFA62626)
        install("com.chat", "Chat", 0xFF2AABEE)
        open()
        shoot("mode-question")
        tap("Simple")
        assertEquals(AppMode.SIMPLE, Store.vault.value.mode)
        await("Iranian sites and 1 Iranian app don't use the VPN")
        assertEquals(mapOf("ir.divar" to AppRoutes.DIRECT), Store.vault.value.appRoutes.apps)
        shoot("simple-empty")
        // Nothing of Advanced is there.
        compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).assertCountEquals(0)
        compose.onAllNodesWithText("Firewall").assertCountEquals(0)
        tap("Add a VPN")
        shoot("simple-add")
        // Added from the clipboard or a file, which leads back to the button.
        Store.upsert(v2ray)
        settle()
        Store.upsert(ikev2)
        settle()
        shoot("simple-off")
        assertFalse(Store.vault.value.on)
        tap("Connect")
        assertEquals(listOf(v2ray.id), Store.vault.value.chain.map { it.id })
        assertTrue(Store.vault.value.on)
        val now = System.currentTimeMillis()
        Store.putExitIp(v2ray, ExitIp("198.51.100.24", "DE", now))
        TunnelHub.update(v2ray.id) { it.copy(phase = Phase.CONNECTED, since = now - 754_000, proxyPort = 52011) }
        vpnState().value = VpnState(ownerId = v2ray.id, up = true)
        shoot("simple")
        tap("Secure DNS")
        assertEquals(DnsSettings().route, Store.vault.value.dns.route)
        tap("Block ads and trackers")
        assertFalse(Store.vault.value.ads.on)
        tap("Iran goes direct")
        assertEquals(emptyMap<String, String>(), Store.vault.value.appRoutes.apps)
        tap("Settings")
        shoot("simple-settings")
        // The other mode has its own settings, and the connection goes on.
        tap("Advanced")
        assertEquals(AppMode.ADVANCED, Store.vault.value.mode)
        assertTrue(Store.vault.value.ads.on)
        assertEquals(listOf(v2ray.id), Store.vault.value.chain.map { it.id })
        tap("Simple")
        assertFalse(Store.vault.value.ads.on)
    }

    @Test fun drawsSimpleInTheDark() {
        Store.setTheme(2)
        vaultState().value = Vault.fresh()
        open()
        shoot("mode-question-dark")
        tap("Advanced")
        assertEquals(AppMode.ADVANCED, Store.vault.value.mode)
        assertTrue(Store.vault.value.ads.on)
        tab("Home")
        Store.setMode(AppMode.SIMPLE)
        Store.upsert(v2ray)
        settle()
        shoot("simple-off-dark")
        val now = System.currentTimeMillis()
        Store.putExitIp(v2ray, ExitIp("198.51.100.24", "DE", now))
        Store.runPlan(listOf(ChainEntry(v2ray.id, vpn = true)))
        TunnelHub.update(v2ray.id) { it.copy(phase = Phase.CONNECTED, since = now - 754_000, proxyPort = 52011) }
        vpnState().value = VpnState(ownerId = v2ray.id, up = true)
        shoot("simple-dark")
        Store.setTheme(0)
    }
}
