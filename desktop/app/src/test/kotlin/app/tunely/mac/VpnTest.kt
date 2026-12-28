package app.tunely.mac

import app.tunely.Host
import app.tunely.data.AppRoutes
import app.tunely.data.DnsSettings
import app.tunely.data.Filter
import app.tunely.data.Kind
import app.tunely.data.LogBus
import app.tunely.data.Net
import app.tunely.data.Profile
import app.tunely.data.Store
import app.tunely.data.Usage
import app.tunely.service.Phase
import app.tunely.service.TunnelHub
import app.tunely.vpn.NameLog
import app.tunely.vpn.Requests
import app.tunely.xray.freePort
import com.sun.jna.NativeLibrary
import com.sun.jna.platform.win32.Kernel32
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * The VPN itself, where nothing asks for permission: as an administrator of Windows, or with a sudo that
 * asks no password on Linux. It takes over the network of the whole machine for a moment, so it only runs
 * when TUNELY_VPN_TEST is set, as the "Windows and Linux apps" workflow does.
 */
class VpnTest {
    private val dir: File = Files.createTempDirectory("tunely").toRealPath().toFile()
    private val program = File(System.getProperty("tunely.xray").orEmpty())
    private val id = "b831381d-6324-4d53-ad4f-8cda48b30811"

    /** Two programs that are not the system's own and know nothing of proxies. */
    private val curl: File by lazy { copyOfCurl("one") }
    private val other: File by lazy { copyOfCurl("other") }
    private val curlApp get() = curl.invariantSeparatorsPath

    private fun copyOfCurl(name: String): File {
        val from = if (Os.windows) File(System.getenv("SystemRoot"), "System32/curl.exe") else File("/usr/bin/curl")
        return from.copyTo(File(dir, name + if (Os.windows) ".exe" else "")).apply { setExecutable(true) }
    }

    private fun waitFor(what: String, sec: Int = 40, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + sec * 1000
        while (!ok()) {
            if (System.currentTimeMillis() > end) throw AssertionError("$what\n" + LogBus.lines.value.joinToString("\n") { "${it.profileName}: ${it.text}" })
            Thread.sleep(100)
        }
    }

    private val nowhere = if (Os.windows) "NUL" else "/dev/null"

    private fun page(url: String, with: File = curl): String = run(with.path, "-sS", "-m", "15", "-o", nowhere, "-w", "%{http_code}", url, timeoutSec = 20).output

    /** curl says why before it says that there was no answer. */
    private fun refused(url: String): Boolean = page(url).endsWith("000")

    /** Where it breaks, when it does: each part of the way on its own. */
    private fun report(proxy: Int, card: String): String {
        fun said(vararg command: String) = "\$ " + command.joinToString(" ") + "\n" + runCatching { run(*command, timeoutSec = 20).output.trim().take(4_000) }.getOrElse { "$it" }
        fun ask(vararg way: String) = said(curl.path, "-sS", "-m", "8", "-o", nowhere, "-w", "%{http_code} from %{remote_ip}", *way)
        val system = if (Os.windows) listOf(said("ipconfig", "/all"), said("route", "print", "-4"), said("nslookup", "example.com"))
        else listOf(said("ip", "address"), said("ip", "route"), said("ip", "route", "get", "1.1.1.1"), said("resolvectl", "status"), said("cat", "/etc/resolv.conf"))
        return (listOf(
            ask("https://example.com"),
            ask("https://1.1.1.1"),
            ask("-x", "socks5h://127.0.0.1:${Net.outside}", "https://example.com"),
            ask("-x", "socks5h://127.0.0.1:${Net.outside}", "https://1.1.1.1"),
            ask("-x", "socks5h://127.0.0.1:$proxy", "https://example.com"),
        ) + system).joinToString("\n") + listOf(File(dir, "server.log"), File(dir, "server.out"))
            .joinToString("") { f -> "\n== ${f.name}\n" + runCatching { f.readText().takeLast(6_000) }.getOrElse { "$it" } } +
            "\n== Tunely\n" + LogBus.lines.value.joinToString("\n") { "${it.profileName}: ${it.text}" }
    }

    /** The Xray that the helper started: the only one that this program didn't. */
    private fun tunnelXrays(): List<Long> {
        val own = ProcessHandle.current().children().map { it.pid() }.toList().toSet()
        val all = if (Os.windows) ProcessHandle.allProcesses().filter { it.info().command().orElse("").endsWith("xray.exe") }.map { it.pid() }.toList()
        else run("pgrep", "-x", "xray").output.lines().mapNotNull { it.toLongOrNull() }
        return all - own
    }

    private fun end(pid: Long) {
        if (Os.windows) ProcessHandle.of(pid).ifPresent { it.destroyForcibly() } else run("sudo", "-n", "kill", "-KILL", "$pid")
    }

    private fun freeze(pid: Long) {
        if (!Os.windows) {
            run("sudo", "-n", "kill", "-STOP", "$pid")
            return
        }
        val h = Kernel32.INSTANCE.OpenProcess(0x0800, false, pid.toInt())
        assertEquals(0, NativeLibrary.getInstance("ntdll").getFunction("NtSuspendProcess").invokeInt(arrayOf(h)))
        Kernel32.INSTANCE.CloseHandle(h)
    }

    private fun sudo(command: List<String>): () -> Finished? {
        val p = ProcessBuilder(listOf("sudo", "-n") + command).redirectErrorStream(true).redirectOutput(File(dir, "helper.out")).start()
        return { if (p.isAlive) null else Finished(p.exitValue(), File(dir, "helper.out").readText()) }
    }

    private fun interfaceIsThere() = NetworkInterface.networkInterfaces().anyMatch { it.isUp && it.interfaceAddresses.any { a -> a.address.hostAddress == Helper.ADDRESS } }

    @Test fun everyProgramGoesThroughTheConnection() {
        assumeTrue(System.getenv("TUNELY_VPN_TEST") != null)
        val network = MacNetwork.read()!!
        println("On $network")
        // The V2Ray server is on this machine as well, so its own traffic has to stay out of the tunnel.
        val port = freePort()
        val seen = File(dir, "server.log")
        File(dir, "server.json").writeText(
            """{"log":{"access":"${seen.invariantSeparatorsPath}","loglevel":"info"},"dns":{"servers":["${network.dns.first()}"]},"inbounds":[{"port":$port,"listen":"127.0.0.1","protocol":"vless",
            "settings":{"clients":[{"id":"$id"}],"decryption":"none"},"streamSettings":{"network":"ws"}}],
            "outbounds":[{"protocol":"freedom","settings":{"finalRules":[{"action":"allow"}]},"streamSettings":{"sockopt":{"domainStrategy":"UseIPv4","interface":"${network.card}"}}}]}""",
        )
        val server = ProcessBuilder(program.path, "run", "-c", "$dir/server.json").redirectErrorStream(true).redirectOutput(File(dir, "server.out")).start()
        val vpn = if (Os.windows) Vpn(dir, program) else Vpn(dir, program, ::sudo)
        val host = MacHost(dir, program, { ByteArray(32) }, vpn = vpn)
        Host.current = host
        Store.init()
        Usage.init()
        val p = Profile(
            kind = Kind.XRAY, name = "A", host = "127.0.0.1", port = port,
            xrayLink = "vless://$id@127.0.0.1:$port?type=ws&encryption=none&security=none#A",
        )
        Store.upsert(p)
        val tunnels = Tunnels(host)
        try {
            assertEquals("200", page("https://example.com"))
            assertFalse(seen.exists() && "example.com" in seen.readText())

            // Without the firewall it is only a proxy, for programs that are pointed at it.
            tunnels.start(p, system = true)
            waitFor("the connection is up", 60) { TunnelHub.get(p.id)?.phase == Phase.CONNECTED }
            assertEquals("200", page("https://example.com"))
            assertFalse("example.com" in seen.readText())
            assertFalse(interfaceIsThere())
            val shared = Store.vault.value.proxyPorts
            fun through(proxy: String) = run(curl.path, "-sS", "-m", "15", "-x", proxy, "-o", nowhere, "-w", "%{http_code}", "https://example.com", timeoutSec = 20).output
            waitFor("SOCKS5 at the shared port") { through("socks5h://127.0.0.1:${shared.socks}") == "200" }
            assertTrue(seen.readText(), "example.com:443" in seen.readText())
            assertEquals("200", through("http://127.0.0.1:${shared.http}"))
            seen.writeText("")

            // Beside the tunnel, a program can have the port that another one has in it.
            val beside = Socket().apply {
                bind(InetSocketAddress(NetworkInterface.getByName(network.card)?.inetAddresses?.asSequence()?.firstOrNull { it is Inet4Address }, 0))
                connect(InetSocketAddress("1.1.1.1", 443), 10_000)
            }
            val samePort = if (Os.windows) emptyArray() else arrayOf("--interface", Helper.ADDRESS, "--local-port", "${beside.localPort}")

            tunnels.setFirewall(true)
            waitFor("the VPN is up", 60) { host.route.value.ownerId == p.id || host.wall.value.problem != null }
            assertEquals(WallState(up = true), host.wall.value)
            assertTrue(host.arrives())
            assertEquals("200", page("https://example.com"))
            assertTrue(seen.readText(), "example.com:443" in seen.readText())
            assertEquals("Tunely's own is no other VPN", null, OtherVpn.read())
            assertEquals(network.card, MacNetwork.read()?.card)

            // What each program uses is counted, and what Tunely carries is not counted again.
            val looking = CoroutineScope(Dispatchers.IO).also { it.launch { Usage.watch() } }
            Thread.sleep(3_000)
            run(curl.path, *samePort, "-sS", "-m", "30", "--limit-rate", "1M", "-o", nowhere, "https://speed.cloudflare.com/__down?bytes=5000000", timeoutSec = 40)
            fun used() = Usage.history.value.days.values.flatMap { it.entries }.associate { it.key to it.value.down }
            waitFor("curl's download is counted, ${used()}") { (used()[curlApp] ?: 0) > 4_000_000 }
            looking.cancel()
            beside.close()
            println("Counted: ${used()}")
            assertTrue("${used()}", used().getValue(curlApp) < 6_500_000)
            assertTrue("${used()}", used().keys.none { "xray" in it })

            // Its interface ends by itself, and comes back.
            assertEquals(1, tunnelXrays().size)
            tunnelXrays().forEach(::end)
            // Nothing goes out around it meanwhile.
            val meanwhile = List(5) { page("https://example.org").also { Thread.sleep(200) } }
            assertTrue("$meanwhile", "200" !in meanwhile || "example.org" in seen.readText())
            println("While it was away: $meanwhile")
            assertTrue(LogBus.lines.value.joinToString("\n") { it.text }, LogBus.lines.value.none { "around the VPN" in it.text })
            waitFor("the VPN comes back", 60) { page("https://www.wikipedia.org") in listOf("200", "301") && "wikipedia.org" in seen.readText() }

            // Its interface is there but lets nothing through: Tunely sees that by itself.
            waitFor("a look gets through") { host.arrives() }
            waitFor("Tunely's own look got through") { host.looksWork }
            tunnelXrays().forEach(::freeze)
            assertFalse(host.arrives())
            seen.writeText("")
            waitFor("the VPN is made again", 90) { page("https://example.com") == "200" && "example.com:443" in seen.readText() }
            assertEquals(p.id, host.route.value.ownerId)

            // A program with a rule of its own goes around it, and back.
            Store.setApp(curlApp, AppRoutes.DIRECT)
            waitFor("curl goes around the VPN", 60) {
                seen.writeText("")
                page("https://example.net") == "200" && "example.net" !in seen.readText()
            }
            assertEquals(p.id, host.route.value.ownerId)
            waitFor("others stay in the VPN") { page("https://example.net", with = other) == "200" && "example.net" in seen.readText() }
            Store.setApp(curlApp, null)
            waitFor("curl goes through the VPN again", 60) { page("https://example.net") == "200" && "example.net" in seen.readText() }

            tunnels.stop(p.id)
            waitFor("the VPN is off") { host.route.value.ownerId == null }
            // The system's VPN stays for as long as the firewall is on, with nothing in it now.
            assertEquals(WallState(up = true), host.wall.value)
            assertTrue(interfaceIsThere())
            seen.writeText("")
            waitFor("traffic goes out again") { page("https://example.org") == "200" }
            assertFalse("example.org" in seen.readText())

            // The firewall alone: it stops an app, then only its way to one site, and tells who asked.
            Store.setApp(curlApp, AppRoutes.BLOCK)
            waitFor("curl is blocked") { refused("https://example.org") }
            Store.setApp(curlApp, null)
            waitFor("curl is free") { page("https://example.org") == "200" }
            assertEquals(WallState(up = true), host.wall.value)

            Store.putFilter(curlApp, Filter("example.org"))
            // While the tunnel is made again nothing gets out either, but then nobody asked the firewall.
            waitFor("curl can't open that site") { refused("https://example.org") && Requests.list(curlApp).any { it.name == "example.org" } }
            assertEquals("200", page("https://example.com"))
            // All others go straight out over the network card, and Tunely doesn't see them.
            assertEquals("200", page("https://example.net", with = other))
            assertTrue("${Requests.list()}", Requests.list().none { it.name == "example.net" })
            val asked = Requests.list(curlApp)
            assertEquals("$asked", Requests.Why.DENIED, asked.first { it.name == "example.org" }.why)
            assertTrue("$asked", asked.any { it.name == "example.com" && !it.blocked && it.way == AppRoutes.DIRECT && it.down > 0 })
            Store.removeFilter(curlApp, Filter("example.org"))

            // It holds for a program that was given nothing too, and with a connection.
            Store.setWatchAll(true)
            waitFor("the requests of all come", 60) { page("https://example.net", with = other) == "200" && Requests.list().any { it.name == "example.net" } }
            tunnels.start(p, system = true)
            waitFor("the VPN is up again", 60) { host.route.value.ownerId == p.id }
            waitFor("traffic goes through it") { page("https://example.net") == "200" && "example.net" in seen.readText() }
            // A blocked app gets nothing at the proxy's port either.
            waitFor("curl may use the proxy") { through("socks5h://127.0.0.1:${shared.socks}") == "200" }
            Store.setApp(curlApp, AppRoutes.BLOCK)
            waitFor("curl is refused there") { through("socks5h://127.0.0.1:${shared.socks}").endsWith("000") }
            Store.setApp(curlApp, null)
            waitFor("curl is let in again") { through("socks5h://127.0.0.1:${shared.socks}") == "200" }
            tunnels.disconnect()
            waitFor("only the firewall stays") { host.route.value.ownerId == null && host.wall.value.up }
            seen.writeText("")
            waitFor("traffic goes out") { page("https://example.org") == "200" }
            assertFalse("example.org" in seen.readText())

            // Without a VPN, the user's DNS server is asked, and sites are opened so that their name can be cut in two.
            Store.setWatchAll(false)
            NameLog.clear()
            Store.setDns(DnsSettings(alone = true, split = true))
            waitFor("names come to Tunely") {
                !refused("https://www.iana.org") && NameLog.latest().any { it.name == "www.iana.org" && it.by != null && it.by != NameLog.NETWORK && it.error == null }
            }
            // The two settings were changed one after the other, and the tunnel may just be made again for the second.
            waitFor("sites open") { page("https://example.org") == "200" }
            Store.setDns(DnsSettings())
            tunnels.setFirewall(false)
            waitFor("the firewall is off") { !host.wall.value.up }
            waitFor("all is as before") { page("https://example.org") == "200" }
        } catch (e: Throwable) {
            println(report(TunnelHub.get(p.id)?.proxyPort ?: 0, network.card))
            throw e
        } finally {
            host.close()
            server.destroy()
            server.waitFor(5, TimeUnit.SECONDS)
        }
        waitFor("the helper ends") { tunnelXrays().isEmpty() && !interfaceIsThere() }
        assertEquals(network, MacNetwork.read())
        waitFor("the network is as it was") { page("https://example.com") == "200" }
    }
}
