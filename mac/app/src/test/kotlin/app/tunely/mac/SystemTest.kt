package app.tunely.mac

import app.tunely.data.Net
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.InetAddress
import java.math.BigInteger
import java.io.File
import java.io.IOException
import java.nio.file.Files

class SystemTest {
    private val dir: File = Files.createTempDirectory("tunely").toFile()

    /** Answers like networksetup. */
    private class Mac(vararg services: String) {
        val socks = services.associateWith { Triple(false, "", 0) }.toMutableMap()
        var refuse = false

        fun run(args: List<String>): Finished {
            val s = args.getOrNull(1).orEmpty()
            val old = socks[s] ?: Triple(false, "", 0)
            return when (args[0]) {
                "-listallnetworkservices" -> Finished(0, "An asterisk (*) denotes that a network service is disabled.\n" + socks.keys.joinToString("\n") + "\n*Old Modem")
                "-getsocksfirewallproxy" -> Finished(0, "Enabled: ${if (old.first) "Yes" else "No"}\nServer: ${old.second}\nPort: ${old.third}\nAuthenticated Proxy Enabled: 0")
                "-setsocksfirewallproxy" -> {
                    if (refuse) return Finished(14, "** Error: Command requires admin privileges.")
                    socks[s] = Triple(true, args[2], args[3].toInt())
                    Finished(0, "")
                }
                "-setsocksfirewallproxystate" -> {
                    socks[s] = old.copy(first = args[2] == "on")
                    Finished(0, "")
                }
                else -> throw IllegalArgumentException("$args")
            }
        }
    }

    @Test fun proxySettingsComeBack() {
        val mac = Mac("Wi-Fi", "USB 10/100 LAN")
        mac.socks["Wi-Fi"] = Triple(true, "proxy.example.com", 8080)
        val before = mac.socks.toMap()
        val file = File(dir, "before.json")
        val p = SystemProxy(file, mac::run)
        p.set(5001)
        p.set(5002)
        assertTrue(mac.socks.values.all { it == Triple(true, "127.0.0.1", 5002) })
        // Another run of Tunely, after a crash.
        SystemProxy(file, mac::run).restore()
        assertEquals(before["Wi-Fi"], mac.socks["Wi-Fi"])
        assertFalse(mac.socks.getValue("USB 10/100 LAN").first)
        assertFalse(file.exists())
    }

    @Test fun proxyChangedByTheUserStays() {
        val mac = Mac("Wi-Fi")
        val p = SystemProxy(File(dir, "b.json"), mac::run)
        p.set(5001)
        mac.socks["Wi-Fi"] = Triple(true, "10.0.0.1", 1080)
        p.restore()
        assertEquals(Triple(true, "10.0.0.1", 1080), mac.socks["Wi-Fi"])
    }

    @Test fun refusedProxyIsAnError() {
        val mac = Mac("Wi-Fi").apply { refuse = true }
        val e = assertThrows(IOException::class.java) { SystemProxy(File(dir, "c.json"), mac::run).set(5001) }
        assertTrue(e.message!!.contains("admin"))
        assertFalse(mac.socks.getValue("Wi-Fi").first)
    }

    @Test fun keyIsMadeOnceAndNeverReplaced() {
        var item: String? = null
        var made = 0
        val keychain = { args: Array<String>, input: String ->
            if (args[1] == "-i") {
                assertTrue(args.none { it.length > 40 })
                item = input.trim().substringAfterLast(" \"").removeSuffix("\"")
                made++
                Finished(0, "")
            } else item?.let { Finished(0, it) } ?: Finished(44, "not found")
        }
        val vault = File(dir, "vault.bin")
        val key = KeychainKey(vault, keychain).bytes
        assertEquals(32, key.size)
        vault.writeBytes(SecretBox { key }.encrypt("hello".toByteArray()))
        assertArrayEquals(key, KeychainKey(vault, keychain).bytes)
        assertEquals(1, made)
        assertEquals("hello", SecretBox { key }.decrypt(vault.readBytes()).decodeToString())

        item = null
        assertThrows(IOException::class.java) { KeychainKey(vault, keychain).bytes }
        assertEquals(1, made)
    }

    @Test fun readsCounters() {
        val json = """{"stat":[{"name":"outbound>>>proxy>>>traffic>>>uplink","value":"12"},{"name":"outbound>>>proxy>>>traffic>>>downlink","value":34},{"name":"outbound>>>proxy>>>traffic>>>downlink"}]}"""
        assertEquals(12L to 34L, XrayProcess.counters(json))
        assertEquals(0L to 0L, XrayProcess.counters("failed to dial"))
    }

    @Test fun readsTheNetwork() {
        val answers = mutableMapOf(
            "State:/Network/Global/IPv4" to "<dictionary> {\n  PrimaryInterface : en0\n  PrimaryService : AB-12\n  Router : 192.168.1.1\n}",
            "State:/Network/Service/AB-12/DNS" to "<dictionary> {\n  DomainName : lan\n  ServerAddresses : <array> {\n    0 : 192.168.1.1\n    1 : fe80::1%en0\n  }\n}",
        )
        val show = { key: String -> answers[key] ?: "  No such key" }
        assertEquals(MacNetwork("en0", listOf("192.168.1.1")), MacNetwork.read(show))
        answers["Setup:/Network/Service/AB-12/DNS"] = "<dictionary> {\n  ServerAddresses : <array> {\n    0 : 9.9.9.9\n    1 : 1.0.0.1\n  }\n}"
        assertEquals(listOf("9.9.9.9", "1.0.0.1"), MacNetwork.read(show)!!.dns)
        answers.clear()
        assertEquals(null, MacNetwork.read(show))
    }

    @Test fun findsTheCardsThatAreOnANetwork() {
        val titles = Cards.titles("\nHardware Port: Wi-Fi\nDevice: en0\nEthernet Address: 00:00\n\nHardware Port: USB 10/100/1000 LAN\nDevice: en7\nEthernet Address: 00:01\n\nVLAN Configurations\n===\n")
        assertEquals(mapOf("en0" to "Wi-Fi", "en7" to "USB 10/100/1000 LAN"), titles)
        fun service(card: String, router: String) = "<dictionary> {\n  Addresses : <array> {\n    0 : 1.2.3.4\n  }\n  InterfaceName : $card\n  Router : $router\n}"
        val answers = mapOf(
            "State:/Network/Service/AB-1/IPv4" to service("en0", "192.168.1.1"), "State:/Network/Service/AB-2/IPv4" to service("en7", "192.168.8.1"),
            "State:/Network/Service/VPN/IPv4" to service("utun4", "10.0.0.1"),
            "State:/Network/Service/AB-2/DNS" to "<dictionary> {\n  ServerAddresses : <array> {\n    0 : 192.168.8.1\n  }\n}",
        )
        val services = answers.keys.filter { it.endsWith("IPv4") }.mapIndexed { i, k -> "  subKey [$i] = $k" }.joinToString("\n")
        val at = mapOf("en0" to ("192.168.1.20" to 24), "en7" to ("192.168.8.100" to 24), "utun4" to ("10.0.0.2" to 32))
        val all = Cards.read({ answers[it] ?: "  No such key" }, titles, services, at::get)
        assertEquals(listOf("en0" to CardKind.WIFI, "en7" to CardKind.USB), all.map { it.name to it.kind })
        assertEquals(Card("en7", "USB 10/100/1000 LAN", CardKind.USB, "192.168.8.100", 24, "192.168.8.1", listOf("192.168.8.1")), all[1])
        // One that has lost its address.
        assertEquals(listOf("en0"), Cards.read({ answers[it] ?: "" }, titles, services, (at - "en7")::get).map { it.name })
    }

    @Test fun wayOutCarriesConnections() {
        val program = File(System.getProperty("tunely.xray").orEmpty())
        assumeTrue("no Xray", program.isFile)
        val web = java.net.ServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1"))
        kotlin.concurrent.thread(isDaemon = true) { while (true) web.accept().use { it.getOutputStream().write("hello".toByteArray()) } }
        val files = File(dir, "out")
        app.tunely.Host.current = MacHost(files, program, { ByteArray(32) })
        freshStore()
        var card = "no-card"
        val outside = Outside(program) { MacNetwork(card, listOf("192.0.2.1")) }
        try {
            repeat(2) {
                outside.open()
                Net.connect("127.0.0.1", web.localPort, 5_000).use { s -> assertEquals("hello", s.getInputStream().readBytes().decodeToString()) }
                card = "another"
            }
        } finally {
            outside.close()
        }
        assertEquals(0, Net.outside)
    }

    /** The routes of a tunnel, as address and length. */
    private fun routes(range: Vpn.Range, turn: Int) = Vpn.routes(range, turn).split(',').map { it.trim('"').split('/').let { (a, p) -> InetAddress.getByName(a) to p.toInt() } }

    private fun List<Pair<InetAddress, Int>>.lead(ip: String): Boolean {
        val to = BigInteger(1, InetAddress.getByName(ip).address)
        val bits = InetAddress.getByName(ip).address.size * 8
        return any { (a, p) -> a.address.size * 8 == bits && to.shiftRight(bits - p) == BigInteger(1, a.address).shiftRight(bits - p) }
    }

    @Test fun routesLeaveTheLocalNetworkOut() {
        for (turn in 0..1) {
            val internet = routes(Vpn.Range.INTERNET, turn)
            val company = routes(Vpn.Range.COMPANY, turn)
            val all = routes(Vpn.Range.ALL, turn)
            for (r in listOf(internet, company, all)) {
                for (ip in listOf("1.1.1.1", "8.8.8.8", "198.18.0.2", "203.0.113.9", "2606:4700::1111")) assertTrue("$ip $r", r.lead(ip))
                // One from the address zero would hide the way out beside the tunnel.
                assertTrue("$r", r.none { it.first.isAnyLocalAddress })
            }
            for (ip in listOf("10.1.2.3", "192.168.1.1", "172.16.0.9")) assertEquals(listOf(false, true, true), listOf(internet, company, all).map { it.lead(ip) })
            assertEquals(listOf(false, false, true), listOf(internet, company, all).map { it.lead("224.0.0.251") })
            // What is behind a VPN wins over the network that the Mac is on, and no route is one of the other turn's.
            for (bits in listOf(8, 16, 23, 24, 31, 32)) Vpn.netRoutes(listOf("192.168.1.12/$bits"), turn).map { it.substringAfter('/').toInt() }.forEach {
                assertTrue("$bits $turn $it", it % 2 == turn && (it > bits || bits > 30))
            }
            val nothing = routes(Vpn.Range.NOTHING, turn)
            assertTrue(nothing.lead("198.18.0.2") && !nothing.lead("1.1.1.1") && !nothing.lead("198.18.1.1"))
        }
    }

    /** macOS keeps one route for the same addresses, so the second tunnel would get none of its own. */
    @Test fun aTunnelAndTheNextHaveNoRouteInCommon() {
        val (one, next) = listOf(0, 1).map { turn -> Vpn.Range.entries.flatMap { routes(it, turn) }.toSet() }
        assertEquals(emptySet<Any>(), one intersect next)
    }

    @Test fun findsTheAppBehindAConnectionToTheProxy() {
        assertEquals(listOf(501L, 77L), Programs.pids("p501\nf12\np77\nf3\n"))
        val apps = listOf("/Applications/Chat.app", "/Applications/Big.app", "/Applications/Big.app/Contents/Small.app", "/usr/bin/curl", AppMeter.SYSTEM)
        assertEquals("/Applications/Chat.app", ownerOf("/Applications/Chat.app/Contents/MacOS/Chat", apps))
        assertEquals("/Applications/Big.app/Contents/Small.app", ownerOf("/Applications/Big.app/Contents/Small.app/Contents/MacOS/Small", apps))
        assertEquals("/usr/bin/curl", ownerOf("/usr/bin/curl", apps))
        assertEquals(null, ownerOf("/Applications/Chatter.app/Contents/MacOS/Chatter", apps))
    }
}
