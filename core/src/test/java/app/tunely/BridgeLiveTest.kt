package app.tunely

import app.tunely.data.AuthType
import app.tunely.data.Bridge
import app.tunely.data.Forward
import app.tunely.data.ForwardType
import app.tunely.data.LogBus
import app.tunely.data.Profile
import app.tunely.data.Store
import app.tunely.keyhan.KeyhanException
import app.tunely.service.Link
import app.tunely.service.Phase
import app.tunely.service.PortTunnels
import app.tunely.service.TunnelHub
import app.tunely.service.TunnelRunner
import app.tunely.ssh.BridgeServer
import app.tunely.ssh.KeyTools
import app.tunely.ssh.TunnelSession
import app.tunely.vpn.Socks5Client
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.ServerSocket
import java.nio.file.Files

/**
 * A bridge over a real OpenSSH server on this machine. It changes ~/.ssh of whoever runs it, and puts it back, so it only
 * runs when asked to: TUNELY_SSHD=1 ./gradlew :core:test --tests '*BridgeLiveTest*'
 */
class BridgeLiveTest {
    private val dir = files
    private val home = File(System.getProperty("user.home"), ".ssh")
    private val keys = File(home, "authorized_keys")
    private var before: ByteArray? = null
    private val sshPort = free()
    private var sshd: Process? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var server: Profile

    private fun free() = ServerSocket(0).use { it.localPort }

    private fun sh(vararg command: String) = assertEquals(0, ProcessBuilder(*command).inheritIO().start().waitFor())

    @Before fun start() {
        assumeTrue(System.getenv("TUNELY_SSHD") == "1")
        Host.current = object : Host {
            override val files = dir
            override fun encrypt(plain: ByteArray) = plain
            override fun decrypt(data: ByteArray) = data
            override fun setting(name: String, default: Int) = default
            override fun setSetting(name: String, value: Int) {}
            override fun asset(name: String): InputStream = throw IOException(name)
            override fun alert(id: Int, title: String, text: String) {}
            override fun ask(profile: Profile, title: String, hint: String): String? = null
            override fun xray(onMessage: (String) -> Unit): XrayCore = throw IOException("none")
            override fun keyhan(profile: Profile, socksPort: Int, onDns: (List<String>) -> Unit): Link = throw KeyhanException("none")
            override fun vpnUp(profile: Profile, socksPort: Int) {}
            override fun vpnWait(profileId: String) {}
            override fun vpnDown(profileId: String) {}
        }
        Store.init()
        val admin = KeyTools.generate("admin")
        home.mkdirs()
        before = keys.takeIf { it.exists() }?.readBytes()
        // Without an end of its last line, as some editors leave it.
        keys.writeText("# mine\n" + admin.publicLine)
        sh("chmod", "600", keys.path)
        sh("ssh-keygen", "-qt", "ed25519", "-N", "", "-f", "$dir/host")
        File(dir, "conf").writeText("Port $sshPort\nListenAddress 127.0.0.1\nHostKey $dir/host\nPidFile none\nPasswordAuthentication no\nStrictModes no\n")
        sshd = ProcessBuilder("/usr/sbin/sshd", "-D", "-f", "$dir/conf", "-E", "$dir/log").start()
        server = Profile(id = "s", name = "S", host = "127.0.0.1", port = sshPort, username = System.getProperty("user.name"), authType = AuthType.KEY, privateKey = admin.privateKey)
        Store.upsert(server)
        Thread.sleep(500)
    }

    @After fun stop() {
        if (sshd == null) return
        PortTunnels.stopAll()
        scope.cancel()
        sshd?.destroy()
        before?.let(keys::writeBytes) ?: keys.delete()
        File(dir, "host").delete()
    }

    private companion object {
        /** The saved data is one for the whole program. */
        val files: File = Files.createTempDirectory("bridge").toFile()
    }

    private fun until(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) {
            assertTrue("$what: ${TunnelHub.status.value}", System.currentTimeMillis() < end)
            Thread.sleep(50)
        }
    }

    private fun Bridge.files() = home.list().orEmpty().filter { mark in it }

    private fun giving(b: Bridge) = b.give.copy(forwards = listOf(Forward("f", ForwardType.REMOTE_SOCKS, "127.0.0.1", b.port)))

    @Test fun aNewLoginEndsTheOldOne() {
        val b = BridgeServer.make(server, "B", "")
        assertTrue(b.strict)
        val first = TunnelSession(giving(b), listOf(b.give))
        first.connect()
        assertTrue(first.startForwards().getValue("f").ok)
        val second = TunnelSession(giving(b), listOf(b.give))
        second.connect()
        assertTrue(second.startForwards().getValue("f").ok)
        until("the first is gone") { !first.isAlive() }
        assertTrue(second.isAlive())

        // Nothing else can be done with this key.
        val other = TunnelSession(b.give.copy(forwards = listOf(Forward("o", ForwardType.REMOTE, "127.0.0.1", free()))), listOf(b.give))
        other.connect()
        assertFalse(other.startForwards().getValue("o").ok)
        other.close()

        val next = BridgeServer.make(server, "B", "", b)
        assertEquals(b.id, next.id)
        assertThrows(Exception::class.java) { TunnelSession(b.give, listOf(b.give)).connect() }
        assertEquals(emptyList<String>(), b.files())
        BridgeServer.remove(server, next)
        assertEquals(emptyList<String>(), next.files())
        assertEquals(listOf("# mi", "ssh-"), keys.readLines().map { it.take(4) })
        assertFalse(File(home, "authorized_keys.tunely").exists())
    }

    @Test fun fromOnePhoneThroughTheOther() {
        val b = BridgeServer.make(server, "B", "")
        // What the other phone goes out by: here the server itself, which finds this machine by a name.
        val out = TunnelRunner("s", scope, free(), 0, vpn = false).also { it.start() }
        Store.acceptGift(b.copy(exit = "s").gift(Store.vault.value))
        val login = Store.profile("give${b.id}")!!
        assertEquals("s", Store.vault.value.tunnels.single().exit)
        val watch = scope.launch { PortTunnels.watch(scope) }
        Store.upsert(b.use)
        val port = free()
        val user = TunnelRunner(b.id, scope, port, 0, vpn = true).also { it.start() }
        until("connected") { TunnelHub.get(b.id)?.phase == Phase.CONNECTED && TunnelHub.get("s")?.phase == Phase.CONNECTED }

        val web = ServerSocket(0)
        Background.serve(web, "web") { c ->
            c.getInputStream().transferTo(c.getOutputStream())
            c.close()
        }
        val here = ProcessBuilder("hostname").start().inputStream.reader().readText().trim()
        val data = ByteArray(3_000_000) { it.toByte() }
        val s = Socks5Client.connect(port, here, web.localPort, 10_000)
        scope.launch { s.getOutputStream().write(data); s.shutdownOutput() }
        val back = s.getInputStream().readBytes()
        assertEquals("as much as was sent. ${LogBus.lines.value.takeLast(12).joinToString("\n") { it.toString() }}", data.size, back.size)
        assertTrue(data.contentEquals(back))
        // Not to the other phone itself.
        assertThrows(IOException::class.java) { Socks5Client.connect(port, "127.0.0.1", web.localPort, 10_000) }

        Store.setTunnelOn(b.id, false)
        until("the other phone is off") { !TunnelHub.get("tunnel@${b.id}")!!.let { it.phase == Phase.CONNECTED } }
        runCatching { Socks5Client.connect(port, here, web.localPort, 10_000).close() }
        until("noticed") { TunnelHub.get(b.id)?.phase == Phase.RECONNECTING && "other phone" in TunnelHub.get(b.id)!!.lastError }
        Store.setTunnelOn(b.id, true)
        until("back") { TunnelHub.get(b.id)?.phase == Phase.CONNECTED }
        Socks5Client.connect(port, here, web.localPort, 10_000).close()

        BridgeServer.remove(server, b)
        until("cut off") { TunnelHub.get("tunnel@${b.id}")?.phase == Phase.ERROR }
        assertTrue("new link" in TunnelHub.get("tunnel@${b.id}")!!.message)
        assertTrue(login.gives)
        user.stop()
        out.stop()
        watch.cancel()
        web.close()
    }
}
