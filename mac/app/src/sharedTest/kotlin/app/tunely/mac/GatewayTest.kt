package app.tunely.mac

import app.tunely.Host
import app.tunely.data.Exit
import app.tunely.data.LogBus
import app.tunely.data.Store
import app.tunely.data.Usage
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * An app that leaves by another gateway, for real: like VpnTest only where TUNELY_VPN_TEST is set. The other gateway is
 * an address that nobody has. First the system is told that it is at a place where nobody is either, then that it is
 * at the network's own gateway.
 */
class GatewayTest {
    private val dir: File = Files.createTempDirectory("tunely").toRealPath().toFile()
    private val nowhere = if (File.separatorChar == '\\') "NUL" else "/dev/null"

    private fun waitFor(what: String, sec: Int = 40, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + sec * 1000
        while (!ok()) {
            if (System.currentTimeMillis() > end) throw AssertionError("$what\n" + LogBus.lines.value.joinToString("\n") { it.text } + "\n" +
                File("/var/run").listFiles { f -> f.name.startsWith("tunely.") }.orEmpty().flatMap { it.walk().filter { f -> f.name in listOf("log", "config.json", "status") } }.joinToString("\n") { "$it: " + runCatching { it.readText().takeLast(1500) }.getOrElse { e -> "$e" } })
            Thread.sleep(200)
        }
    }

    private fun page(url: String) = run(Here.CURL.path, "-sS", "-m", "6", "-o", nowhere, "-w", "%{http_code}", url, timeoutSec = 15).output.takeLast(3)

    /** This program is another app. */
    private fun others() = Socket().use { s -> runCatching { s.connect(InetSocketAddress("1.0.0.1", 443), 5_000) }.isSuccess }

    @Test fun anAppLeavesByAnotherGateway() {
        assumeTrue(System.getenv("TUNELY_VPN_TEST") != null)
        val card = Cards.read().first { it.gateway != null }
        val own = card.gateway!!
        assertTrue(others())
        val there = Here.hardwareAddress(own, card.name)
        val other = (100..250).map { own.substringBeforeLast('.') + ".$it" }.first { it != card.address && card.reaches(it) }
        println("$card, whose gateway is at $there. The other one: $other")
        val host = MacHost(dir, File(System.getProperty("tunely.xray")), { ByteArray(32) }, vpn = Here.realVpn(dir, File(System.getProperty("tunely.xray"))))
        Host.current = host
        freshStore()
        Usage.init()
        MacApps.installed()
        val app = Here.CURL.canonicalFile.invariantSeparatorsPath
        val tunnels = Tunnels(host)
        try {
            Here.setNeighbour(other, "02:00:00:00:00:99", card.name)
            Store.setExit(app, Exit(card.name, card.kind.words, other))
            tunnels.setFirewall(true)
            waitFor("the firewall is up", 60) { host.wall.value.up }
            if (Here.STRICT) {
                waitFor("curl leaves by it") { page("https://1.1.1.1") == "000" && Here.sentBy(other).isNotEmpty() }
                repeat(3) { assertEquals("000", page("https://1.1.1.1")) }
            }
            waitFor("others go on") { others() }
            Here.setNeighbour(other, there, card.name)
            waitFor("curl gets through") { page("https://1.1.1.1") in listOf("200", "301") }
            waitFor("also by name") { page("https://example.com") == "200" }
            val sent = Here.sentBy(other)
            println("By the other gateway: $sent")
            assertTrue(sent.isNotEmpty())
            assertTrue("others don't", others() && "1.0.0.1" !in sent)

            Store.setExit(app, Exit(card.name, card.kind.words))
            waitFor("by the network's own again") { page("https://1.1.1.1") in listOf("200", "301") && Here.sentBy(other).isEmpty() }
            Store.setExit(app, Exit(card.name, card.kind.words, other))
            waitFor("and back") { page("https://1.1.1.1") in listOf("200", "301") && Here.sentBy(other).isNotEmpty() }
            tunnels.setFirewall(false)
            waitFor("nothing is left") { !host.wall.value.up && Here.sentBy(other).isEmpty() }
            waitFor("all is as before") { page("https://1.1.1.1") in listOf("200", "301") }
        } finally {
            host.close()
            Here.setNeighbour(other, null, card.name)
        }
    }
}
