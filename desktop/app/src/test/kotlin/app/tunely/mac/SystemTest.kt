package app.tunely.mac

import app.tunely.data.Used
import app.tunely.vpn.VpnConfig
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** The parts that talk to Windows or Linux. */
class SystemTest {
    private val dir: File = Files.createTempDirectory("tunely").toRealPath().toFile()
    private val program = File(System.getProperty("tunely.xray").orEmpty())

    @Test fun namesStayWhenAppsAreUpdated() {
        fun win(path: String) = Programs.lasting(path, windows = true)
        assertEquals("C:/Users/a/AppData/Local/Discord", win("C:/Users/a/AppData/Local/Discord/app-1.0.9164/Discord.exe"))
        assertEquals("C:/Program Files (x86)/Microsoft/EdgeWebView/Application", win("C:/Program Files (x86)/Microsoft/EdgeWebView/Application/138.0.3351.83/msedgewebview2.exe"))
        assertEquals("C:/Program Files/WindowsApps/Claude_pzs8sxrjxfjjc/app/claude.exe", win("C:/Program Files/WindowsApps/Claude_1.2.3.0_x64__pzs8sxrjxfjjc/app/claude.exe"))
        assertEquals("C:/Program Files/7-Zip/7zFM.exe", win("C:/Program Files/7-Zip/7zFM.exe"))
        fun linux(path: String) = Programs.lasting(path, windows = false)
        assertEquals("/snap/firefox", linux("/snap/firefox/6436/usr/lib/firefox/firefox"))
        assertEquals("/tmp/.mount/obsidian", linux("/tmp/.mount_ObsidiXy12/usr/bin/obsidian"))
        assertEquals("/opt/google/chrome/chrome", linux("/opt/google/chrome/chrome"))
        assertEquals("a,b %", Programs.decode("a%2Cb %25"))
        assertEquals(AppMeter.OWN, Programs.appOf("/opt/tunely/lib/app/resources/xray", listOf("/opt/tunely/")))
        assertEquals(AppMeter.SYSTEM, Programs.appOf(if (Os.windows) "c:/windows/System32/svchost.exe" else "/usr/lib/systemd/systemd-resolved", emptyList()))
    }

    @Test fun findsTheProgramBehindAConnection() {
        val lines = """
              sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
               0: 0100007F:0438 00000000:0000 0A 00000000:00000000 00:00000000 00000000  1000        0 11 1 0 100 0 0 10 0
               1: 0A01A8C0:C001 08080808:01BB 01 00000000:00000000 00:00000000 00000000  1000        0 12 1 0 20 4 30 10 -1
               2: 0100007F:C001 0100007F:0438 01 00000000:00000000 00:00000000 00000000  1000        0 13 1 0 20 4 30 10 -1
               3: 0100007F:0438 0100007F:C001 01 00000000:00000000 00:00000000 00000000  1000        0 14 1 0 20 4 30 10 -1
               4: 0000000000000000FFFF00000100007F:C002 0000000000000000FFFF00000100007F:0438 01 00000000:00000000 00:00000000 00000000  1000        0 15 1 0
        """.trimIndent().lines()
        assertEquals(listOf(13L, 15L, null), listOf(0xC001, 0xC002, 0xC003).map { Programs.socketAt(it, lines.asSequence()) })

        // Another program, which connects and waits for an answer.
        ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 20_000
            val curl = ProcessBuilder("curl", "-s", "-m", "30", "--noproxy", "127.0.0.1", "http://127.0.0.1:${server.localPort}/").start()
            try {
                server.accept().use { s ->
                    val path = Programs.behind(s.port)
                    assertTrue("$path", path != null && path.substringAfterLast('/').removeSuffix(".exe") == "curl" && Os.isApp(path) && '\\' !in path)
                }
            } finally {
                curl.destroyForcibly()
            }
            // Tunely itself is nobody to ask about.
            Socket("127.0.0.1", server.localPort).use { assertNull(Programs.behind(it.localPort)) }
        }
    }

    /** As desktop/native says it. What it finds no process for has a number of its own. */
    @Test fun readsTheMeter() {
        val seen = ArrayList<Map<Int, AppMeter.Count>>()
        val samples = AppMeter.Samples { seen += it }
        for (l in listOf(",bytes_in,bytes_out", "?.2147483647,30,4", "?.4294967295,1,1", "C:/a%2Cb.exe.1204,500,20", ",bytes_in,bytes_out")) samples.line(l)
        assertEquals(mapOf(Int.MAX_VALUE to Used(up = 4, down = 30), 1204 to Used(up = 20, down = 500)), seen.single().mapValues { it.value.used })
    }

    @Test fun theHelperTakesOnlyWhatItKnows() {
        val apps = mapOf(1 to listOf("/opt/My App/run", "C:/100%20/a.exe"), 2 to listOf("curl", "no\"quote", "no\nline"))
        val words = Vpn.words(apps)
        assertEquals(listOf("app=1:/opt/My%20App/run", "app=1:C:/100%2520/a.exe", "app=2:curl"), words)
        val w = Helper.parse(listOf("names", "INTERNET") + words + listOf("card=Wi-Fi%202", "what=else"))!!
        assertTrue(w.names)
        assertEquals("Wi-Fi 2", w.card)
        assertEquals(listOf(1 to "/opt/My App/run", 1 to "C:/100%20/a.exe", 2 to "curl"), w.apps)
        assertNull(Helper.parse(listOf("names", "EVERYTHING")))
        assertNull(Helper.parse(listOf("", "ALL")))
        // Nothing gets out of its string in the script.
        assertEquals(emptyList<Any>(), Helper.parse(listOf("names", "ALL", "app=1:a\"]=1", "app=2000:a", "app=0:a"))!!.apps)
        assertTrue("[\"${if (Os.windows) "c:/100%20/a.exe" else "C:/100%20/a.exe"}\"] = \"app1\"," in Helper.route(w))

        val config = Json.parseToJsonElement(Helper.config(w, 1234, "route.lua", ipv6 = false)).jsonObject
        assertEquals(listOf("front", "app1", "app2", "rest", "dns"), config.getValue("outbounds").jsonArray.map { it.jsonObject.getValue("tag").toString().trim('"') })
        assertFalse("::" in config.getValue("inbounds").toString())
    }

    /** Xray itself reads the config and the script. */
    @Test fun xrayTakesTheHelpersConfig() {
        assumeTrue("no Xray", program.isFile)
        for (words in listOf("names ALL", "servers COMPANY card=lo", "names INTERNET app=1:curl app=2:/opt/a/ card=lo")) {
            val w = Helper.parse(words.split(' '))!!
            val script = File(dir, "route.lua").apply { writeText(Helper.route(w)) }
            val said = run(program.path, "run", "-test", "-c", "stdin:", input = Helper.config(w, 1234, script.path, ipv6 = true))
            assertTrue("$words: ${said.output}", "Configuration OK" in said.output)
        }
    }

    @Test fun routesLeaveTheLocalNetworkOut() {
        val internet = Vpn.routes(Vpn.Range.INTERNET)
        assertTrue("8.0.0.0/7" in internet && "11.0.0.0/8" in internet)
        assertFalse(internet.any { it.startsWith("10.") })
        assertTrue("8.0.0.0/5" in Vpn.routes(Vpn.Range.COMPANY))
        // What is behind a VPN has to win over the network that the computer is on, which may be the same.
        assertEquals(internet + listOf("192.168.1.0/25", "192.168.1.128/25"), Vpn.routes(Vpn.Range.INTERNET, nets = listOf("192.168.1.0/24")))
        assertEquals(listOf("10.0.0.0/8"), Helper.parse(listOf("names", "INTERNET", "net=10.0.0.0/8", "net=10.0.0.0", "net=x/8"))!!.nets)
        assertEquals(listOf("0.0.0.0/1", "128.0.0.0/1"), Vpn.routes(Vpn.Range.ALL, ipv6 = false))
        assertTrue(Vpn.routes(Vpn.Range.INTERNET, ipv6 = false).none { ':' in it })
    }

    @Test fun readsTheNetwork() {
        assertEquals("eth0", MacNetwork.defaultCard("default via 10.0.0.1 dev wlan0 proto dhcp metric 600\ndefault via 192.168.1.1 dev eth0 proto dhcp src 192.168.1.7 metric 100"))
        assertEquals("ppp0", MacNetwork.defaultCard("default dev ppp0 scope link\ndefault dev tunely0 metric 0"))
        assertNull(MacNetwork.defaultCard(""))
        assertEquals(listOf("192.168.1.1", "9.9.9.9"), MacNetwork.servers("nameserver 127.0.0.53 nameserver 192.168.1.1 fe80::1 9.9.9.9 ${VpnConfig.DNS_V4} 9.9.9.9"))
    }

    @Test fun tellsTheCardsApart() {
        fun linux(name: String, path: String, wireless: Boolean = false) = Cards.linuxKind(name, wireless, path)
        assertEquals(CardKind.WIFI, linux("wlx1", "/sys/devices/pci0000:00/0000:00:14.0/usb1/1-2/1-2:1.0/net/wlx1", wireless = true))
        assertEquals(CardKind.CABLE, linux("enp3s0", "/sys/devices/pci0000:00/0000:00:1c.0/0000:03:00.0/net/enp3s0"))
        assertEquals(CardKind.USB, linux("enx0c5b8f279a64", "/sys/devices/pci0000:00/0000:00:14.0/usb1/1-2/1-2:1.0/net/enx0c5b8f279a64"))
        assertEquals(CardKind.MOBILE, linux("wwan0", "/sys/devices/pci0000:00/0000:00:14.0/usb1/1-3/1-3:1.4/net/wwan0"))
        assertEquals(CardKind.MOBILE, linux("ppp0", "/sys/devices/virtual/net/ppp0"))
        assertNull(linux("tap7", "/sys/devices/virtual/net/tap7"))
        assertEquals(CardKind.WIFI, Cards.windowsKind(71, "Intel(R) Wi-Fi 6 AX201 160MHz"))
        assertEquals(CardKind.CABLE, Cards.windowsKind(6, "Realtek PCIe GbE Family Controller"))
        assertEquals(CardKind.USB, Cards.windowsKind(6, "Remote NDIS based Internet Sharing Device"))
        assertEquals(CardKind.MOBILE, Cards.windowsKind(243, "Generic Mobile Broadband Adapter"))
        assertEquals(
            mapOf("wlan0" to "10.0.0.1", "usb0" to "192.168.8.1"),
            Cards.gateways("default via 10.0.0.1 dev wlan0 proto dhcp metric 600\ndefault via 10.0.0.9 dev wlan0 metric 700\ndefault dev ppp0 scope link\ndefault via 192.168.8.1 dev usb0 metric 100\n"),
        )
    }

    /** This machine's own, whatever they are. */
    @Test fun findsAllNetworkCards() {
        val all = Cards.read()
        println("The cards: $all")
        for (c in all) assertEquals(c.address, Cards.address(c.name))
        assertTrue("$all", all.all { c -> c.prefix in 1..32 && c.dns.isNotEmpty() && c.gateway?.let { Regex("[0-9.]+").matches(it) } != false })
        assertNull(Cards.address("no-such-card"))
        if (Os.windows) assertTrue("$all", all.any { it.gateway != null })
    }

    @Test fun theHelperTakesOnlyGatesThatItKnows() {
        val card = Card("usb 0", "", CardKind.CABLE, "192.168.8.100", 24, dns = listOf("1.1.1.1", "8.8.8.8"))
        assertEquals(Gate(20000, card, "192.168.8.2"), Helper.gate("gate=20000:192.168.8.100/24:192.168.8.2:1.1.1.1,8.8.8.8:usb%200"))
        for (no in listOf("gate=20000", "gate=20000:192.168.8.100/24:router:1.1.1.1:usb0", "gate=20000:192.168.8.100/24:192.168.8.2::usb0", "gate=20000:192.168.8.100/24:192.168.8.2:1.1.1.1:../etc", "app=1:curl")) assertNull(no, Helper.gate(no))
    }

    /** This machine's own. */
    @Test fun findsTheNetworkCard() {
        assumeTrue(Os.windows || runCatching { run("ip", "-V") }.isSuccess)
        val n = MacNetwork.read()
        println("The network: $n, another VPN: ${OtherVpn.read()}")
        assumeTrue("no network", n != null)
        assertTrue("$n", n!!.dns.isNotEmpty() && n.card.isNotEmpty())
        if (Os.windows) assertTrue(java.net.NetworkInterface.networkInterfaces().anyMatch { it.isUp && !it.isLoopback })
        else assertTrue("$n", java.net.NetworkInterface.getByName(n.card) != null)
    }

    @Test fun knowsOtherVpns() {
        assertEquals("tun0", OtherVpn.cardOf("1.1.1.1 dev tun0 src 10.8.0.2 uid 1000 \n    cache"))
        val list = "aaa:vpn:wlan0:Work\nbbb:tun:tun0:tun0\nccc:802-11-wireless:wlan0:Home\\: 5G"
        assertEquals("aaa" to "Work", OtherVpn.connection(list, "tun0"))
        assertEquals("ddd" to "Home\u0020WG", OtherVpn.connection("ddd:wireguard:wg0:Home WG\nccc:802-3-ethernet:eth0:Wired", "wg0"))
        assertNull(OtherVpn.connection("bbb:tun:tun0:tun0", "tun0"))
    }

    @Test fun keepsItsKey() {
        val key = SavedKey(dir).takeIf { Os.windows } ?: SavedKey(dir, windows = false, secretTool = { _, _ -> throw IOException("no such program") })
        val bytes = key.bytes
        assertEquals(32, bytes.size)
        assertFalse(bytes.toList() == File(dir, "key").readBytes().toList())
        assertArrayEquals(bytes, SavedKey(dir).bytes)
        if (!Os.windows) assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(File(dir, "key").toPath())))
        // A new one could not open what the old one closed.
        File(dir, "vault.bin").writeText("x")
        File(dir, "key").delete()
        assertThrows(IOException::class.java) { SavedKey(dir, windows = Os.windows, secretTool = { _, _ -> Finished(1, "") }).bytes }
    }

    @Test fun keepsItsKeyInTheKeyring() {
        val ring = HashMap<String, String>()
        val tool = { args: List<String>, input: String ->
            if (args[0] == "store") Finished(0, "").also { ring[args.drop(2).joinToString()] = input }
            else ring[args.drop(1).joinToString()].let { Finished(if (it == null) 1 else 0, it.orEmpty()) }
        }
        val bytes = SavedKey(dir, windows = false, secretTool = tool).bytes
        assertArrayEquals(bytes, SavedKey(dir, windows = false, secretTool = tool).bytes)
        assertFalse(File(dir, "key").exists())
        assertEquals(1, ring.size)
    }

    @Test fun putsGnomesProxyBack() {
        val now = mutableMapOf("org.gnome.system.proxy mode" to "'auto'", "org.gnome.system.proxy.socks host" to "''", "org.gnome.system.proxy.socks port" to "0")
        val before = now.toMap()
        val gnome = GnomeSettings { a ->
            val name = "${a[1]} ${a[2]}"
            if (a[0] == "set") now[name] = a[3]
            Finished(0, now.getValue(name))
        }
        val file = File(dir, "before.json")
        SystemProxy(file, program, gnome).set(1080)
        assertEquals("'manual'", now["org.gnome.system.proxy mode"])
        assertEquals("1080", now["org.gnome.system.proxy.socks port"])
        // After a crash, by another Tunely.
        SystemProxy(file, program, gnome).restore()
        assertEquals(before, now)
        SystemProxy(file, program, gnome).set(1080)
        now["org.gnome.system.proxy mode"] = "'none'"
        SystemProxy(file, program, gnome).restore()
        assertEquals("the user changed it", "'none'", now["org.gnome.system.proxy mode"])
    }

    /** Windows' real settings, so only on a machine that is only for tests. */
    @Test fun windowsProgramsFollowTheProxy() {
        assumeTrue(Os.windows && System.getenv("TUNELY_VPN_TEST") != null)
        val web = java.net.ServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1"))
        val asked = java.util.concurrent.ArrayBlockingQueue<Int>(10)
        // Stands for the SOCKS5 proxy: it only has to be asked.
        kotlin.concurrent.thread(isDaemon = true) { while (true) web.accept().use { asked.offer(it.getInputStream().read()) } }
        fun server() = runCatching { Advapi32Util.registryGetStringValue(WinReg.HKEY_CURRENT_USER, "Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings", "ProxyServer") }.getOrNull()
        val before = server()
        val proxy = SystemProxy(File(dir, "before.json"), program)
        proxy.set(web.localPort)
        try {
            assertTrue("${server()}", server()!!.startsWith("127.0.0.1:"))
            run("powershell.exe", "-NoProfile", "-Command", "try { Invoke-WebRequest -UseBasicParsing -TimeoutSec 10 http://example.com } catch {}", timeoutSec = 60)
            assertEquals(5, asked.poll(5, TimeUnit.SECONDS))
        } finally {
            proxy.restore()
        }
        assertEquals(before, server())
    }

    @Test fun opensAtLogin() {
        val app = File(dir, "My Tunely").apply { mkdirs() }
        assumeTrue("changes the registry", !Os.windows || System.getenv("TUNELY_VPN_TEST") != null)
        val item = LoginItem(app, dir)
        assertFalse(item.on)
        item.on = true
        assertTrue(item.on)
        if (!Os.windows) assertTrue("Exec=\"${app.path}/bin/tunely\" --hidden" in File(dir, "tunely.desktop").readText())
        item.on = false
        assertFalse(item.on)
        item.on = false
        assertFalse(LoginItem(null, dir).supported)
    }

    @Test fun findsLinuxApps() {
        assumeFalse(Os.windows)
        val sh = File("/bin/sh").canonicalPath
        val script = File(dir, "opt/browser/browser-wrapper").apply { parentFile.mkdirs(); writeText("#!/bin/sh\nexec \"\$HERE/browser\"\n"); setExecutable(true) }
        File(sh).copyTo(File(script.parentFile, "browser")).setExecutable(true)
        File(dir, "a.desktop").writeText("[Desktop Entry]\nType=Application\nName=The Browser\nIcon=browser\nExec=env A=b \"$script\" --new %U\n[Desktop Action x]\nName=Other\nExec=/no\n")
        File(dir, "b.desktop").writeText("[Desktop Entry]\nType=Application\nName=Hidden\nNoDisplay=true\nExec=$sh\n")
        File(dir, "c.desktop").writeText("[Desktop Entry]\nType=Application\nName=Gone\nExec=/no/such/program\n")
        val apps = MacApps.installed(listOf(dir))
        assertEquals(listOf("$dir/opt/browser/browser"), apps)
        assertEquals("The Browser", MacApps.name(apps[0]))
        assertEquals("browser", MacApps.icon(apps[0]))
        assertEquals(listOf("$dir/opt/browser/browser"), MacApps.programs(apps[0]))
        assertEquals(listOf("$dir/opt/"), MacApps.programs("$dir/opt"))
    }

    @Test fun findsWindowsApps() {
        assumeTrue(Os.windows)
        val start = System.nanoTime()
        val apps = MacApps.installed()
        println("${(System.nanoTime() - start) / 1_000_000} ms, Windows was asked ${MacApps.asked} times, and again ${kotlin.system.measureTimeMillis { MacApps.installed() }} ms")
        println("Found: " + apps.joinToString { "${MacApps.name(it)} ($it)" })
        assertTrue("$apps", apps.any { it.contains("/Google/Chrome/") || it.contains("/Edge/") || it.contains("/Mozilla Firefox/") })
        assertTrue(apps.all { Os.isApp(it) && '\\' !in it })
    }

    @Test fun readsShortcuts() {
        fun link(path: String, wide: Boolean): ByteArray {
            val head = if (wide) 0x24 else 0x1C
            val text = if (wide) byteArrayOf(0) + (path + "\u0000\u0000").toByteArray(Charsets.UTF_16LE) else path.toByteArray() + byteArrayOf(0, 0)
            val b = java.nio.ByteBuffer.allocate(76 + 2 + 5 + head + text.size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            b.putInt(0, 76).putInt(20, 3).putShort(76, 5)
            val info = 76 + 2 + 5
            b.putInt(info, head + text.size).putInt(info + 4, head).putInt(info + 8, 1)
            if (wide) b.putInt(info + 28, head + 1).putInt(info + 32, head + text.size - 2) else b.putInt(info + 16, head).putInt(info + 24, head + text.size - 1)
            return b.position(info + head).put(text).array()
        }
        assertEquals("C:\\Apps\\a.exe", MacApps.targetOf(link("C:\\Apps\\a.exe", wide = false)))
        assertEquals("C:\\برنامه\\a.exe", MacApps.targetOf(link("C:\\برنامه\\a.exe", wide = true)))
        assertNull(MacApps.targetOf(ByteArray(100)))
    }

    @Test fun quotesWordsForWindows() {
        assertEquals("a", Windows.quoted("a"))
        assertEquals("\"\"", Windows.quoted(""))
        assertEquals("\"C:\\Program Files\\\\\"", Windows.quoted("C:\\Program Files\\"))
        assertEquals("\"a \\\"b\\\\\\\" c\"", Windows.quoted("a \"b\\\" c"))
    }

    @Test fun aSecondOneOpensTheWindowOfTheFirst() {
        val opened = java.util.concurrent.CountDownLatch(1)
        Os.onOpenAgain(dir) { opened.countDown() }
        Os.alreadyOpen(dir)
        assertTrue(opened.await(5, TimeUnit.SECONDS))
    }
}
