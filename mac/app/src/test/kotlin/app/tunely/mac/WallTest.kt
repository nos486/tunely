package app.tunely.mac

import app.tunely.Host
import app.tunely.data.AppRoutes
import app.tunely.data.DnsSettings
import app.tunely.data.Filter
import app.tunely.data.Kind
import app.tunely.data.LogBus
import app.tunely.data.Profile
import app.tunely.data.Store
import app.tunely.data.Usage
import app.tunely.data.Vault
import app.tunely.geo.AdBlock
import app.tunely.geo.GeoRules
import app.tunely.vpn.Requests
import java.io.DataInputStream
import java.io.File
import java.io.RandomAccessFile
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Answers like vpn.sh, but makes no tunnel. */
class FakeHelper(dir: File) {
    private val folder = File(dir, "helper")
    /** What it was told, such as "up servers 1". */
    val said = CopyOnWriteArrayList<String>()
    @Volatile var asked = 0
    /** The user gives no password. */
    @Volatile var cancel = false

    val vpn = Vpn(dir, File(dir, "program").apply { writeText("") }, folder) {
        asked++
        if (cancel) Finished(1, "execution error: User canceled. (-128)") else start(File(dir, "vpn-${ProcessHandle.current().pid()}"))
    }

    private fun start(pipe: File): Finished {
        val from = RandomAccessFile(pipe, "rw")
        say("0 down")
        Thread {
            from.use {
                while (true) {
                    val words = from.readLine().split(' ')
                    if (words[0] == "quit") break
                    said += (words.take(1) + words.drop(2)).joinToString(" ")
                    say("${words[1]} ${words[0]}")
                }
            }
            folder.deleteRecursively()
        }.apply { isDaemon = true }.start()
        return Finished(0, "")
    }

    private fun say(text: String) {
        folder.mkdirs()
        val new = File(folder, "new").apply { writeText(text) }
        new.renameTo(File(folder, "status"))
    }
}

/** The firewall: when its tunnel is there, and what comes of what comes through it. */
class WallTest {
    private val dir: File = Files.createTempDirectory("tunely").toFile()
    private val helper = FakeHelper(dir)
    private val host = MacHost(
        dir, File(dir, "xray"), { ByteArray(32) }, vpn = helper.vpn,
        outside = Outside(File(dir, "xray")) { MacNetwork("en0", listOf("192.0.2.1")) },
        meter = AppMeter(emptyList(), { ProcessBuilder("sleep", "100").start() }),
    )
    private val mail = "/Applications/Mail.app"

    init {
        Host.current = host
        Store.init()
        // Another test may have been here before.
        val f = Store::class.java.getDeclaredField("_vault").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (f.get(Store) as MutableStateFlow<Vault>).value = Vault()
        GeoRules.init()
        AdBlock.init()
        Usage.init()
    }

    @After fun close() = host.close()

    private fun waitFor(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!ok()) {
            if (System.currentTimeMillis() > end) throw AssertionError("$what\n${helper.said}\n" + LogBus.lines.value.joinToString("\n") { it.text })
            Thread.sleep(20)
        }
    }

    /** Asks for [site] as the tunnel does for the app with the number [login]. Says whether it was let through. */
    private fun ask(site: String, login: String?): Boolean = Socket("127.0.0.1", helper.vpn.port).use { s ->
        s.soTimeout = 10_000
        val input = DataInputStream(s.getInputStream())
        val out = s.getOutputStream()
        out.write(if (login == null) byteArrayOf(5, 1, 0) else byteArrayOf(5, 2, 0, 2))
        assertEquals(5, input.read())
        if (input.read() == 2) {
            out.write(byteArrayOf(1, login!!.length.toByte()) + login.toByteArray() + byteArrayOf(1, 'x'.code.toByte()))
            input.readNBytes(2)
        }
        out.write(byteArrayOf(5, 1, 0, 3, site.length.toByte()) + site.toByteArray() + byteArrayOf(0, 80))
        input.readNBytes(2).getOrNull(1)?.toInt() == 0
    }

    @Test fun itsTunnelIsThereWhileItIsOn() {
        val tunnels = Tunnels(host)
        tunnels.guard()
        Thread.sleep(300)
        assertEquals(WallState(), host.wall.value)
        assertEquals(0, helper.asked)

        // With nothing to do, nothing comes through it.
        tunnels.setFirewall(true)
        waitFor("the firewall is on") { host.wall.value.up }
        assertEquals(listOf("up servers 4"), helper.said)

        // Only the app that is blocked comes to Tunely. All others go straight out.
        Store.setApp(mail, AppRoutes.BLOCK)
        waitFor("the app comes") { "app=" in helper.said.last() }
        val up = helper.said.last()
        assertTrue(up, up.startsWith("up servers 1 ") && up.endsWith(" card=en0"))
        val login = Regex(" app=(\\d+):" + Regex.escape("$mail/")).find(up)!!.groupValues[1]
        assertFalse(ask("example.com", login))

        // To see all requests, all traffic has to come.
        Store.setWatchAll(true)
        waitFor("all traffic comes") { "card=" !in helper.said.last() }
        // What the tunnel before still brings has the old number.
        assertFalse(ask("example.com", login))
        assertEquals(Requests.Why.APP, Requests.list(mail).first().why)
        Store.putFilter(AppRoutes.EVERY, Filter("example.org"))
        assertFalse(ask("www.example.org", null))
        assertEquals(Requests.Why.DENIED, Requests.list(MacApps.OTHERS).first().why)

        // The tunnel leads to a connection from the moment that starts, before it is up, and never goes away.
        val (p, q) = listOf("A", "B").map { Profile(kind = Kind.SSH, name = it, host = "192.0.2.7") }
        listOf(p, q).forEach(Store::upsert)
        // What was changed above has been followed by then. From here on this test says who has the traffic.
        Thread.sleep(500)
        host.follow(p, 1)
        host.syncWall()
        assertEquals(p.id to WallState(up = true), host.route.value.ownerId to host.wall.value)
        assertFalse(ask("example.com", null))
        // Another one in its place changes nothing for macOS.
        val said = helper.said.size
        host.follow(q, 2)
        host.syncWall()
        assertEquals(q.id to said, host.route.value.ownerId to helper.said.size)
        host.follow(null, 0)
        host.syncWall()
        assertEquals(null to WallState(up = true), host.route.value.ownerId to host.wall.value)
        assertEquals(1, helper.asked)
        assertTrue("${helper.said}", helper.said.none { it == "down" })

        tunnels.setFirewall(false)
        waitFor("the firewall is down") { helper.said.last() == "down" }
        waitFor("it says so") { host.wall.value == WallState() }
    }

    @Test fun sitesBlockedByNameTakeAllTraffic() {
        val tunnels = Tunnels(host)
        Store.setDns(DnsSettings(alone = true))
        tunnels.setFirewall(true)
        // Only what is looked up comes to Tunely.
        waitFor("the firewall is up") { host.wall.value.up }
        assertTrue(helper.said.last(), "card=en0" in helper.said.last())
        Store.setDns(DnsSettings(alone = true, split = true))
        waitFor("all traffic comes") { "card=" !in helper.said.last() }
        Store.setDns(DnsSettings(alone = true))
        waitFor("it goes straight out again") { "card=en0" in helper.said.last() }
    }

    @Test fun withoutThePasswordItAsksOnce() {
        helper.cancel = true
        val tunnels = Tunnels(host)
        Store.setApp(mail, AppRoutes.BLOCK)
        tunnels.setFirewall(true)
        waitFor("it says why") { host.wall.value.problem != null }
        Store.setApp("/Applications/Chess.app", AppRoutes.BLOCK)
        tunnels.guard()
        Thread.sleep(500)
        assertEquals(1, helper.asked)
        helper.cancel = false
        tunnels.setFirewall(true)
        waitFor("it tried again") { host.wall.value.up }
        assertEquals(2, helper.asked)
    }
}
