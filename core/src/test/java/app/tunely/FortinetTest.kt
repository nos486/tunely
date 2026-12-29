package app.tunely

import app.tunely.fortinet.FortiReply
import app.tunely.fortinet.FortiSettings
import app.tunely.fortinet.FortiSslClient
import app.tunely.fortinet.fortiRealm
import app.tunely.ikev2.Eap
import app.tunely.tunnel.Bytes
import app.tunely.tunnel.Dialer
import app.tunely.tunnel.PacketPipe
import app.tunely.tunnel.ServerTrust
import app.tunely.tunnel.VpnConfigException
import app.tunely.tunnel.getShort
import app.tunely.tunnel.httpLine
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlin.concurrent.thread

class FortinetTest {
    @Test
    fun readsTheServersQuestions() {
        val code = FortiReply.read(200, "ret=2,reqid=77,polid=1-1-9,grp=G,portal=full,magic=1-55,tokeninfo=,chal_msg=Enter+the+code", "sam", "staff") as FortiReply.Asks
        assertEquals("Enter the code", code.message)
        assertFalse(code.push)
        assertEquals("username=sam&code=123456&realm=staff&reqid=77&polid=1-1-9&grp=G&portal=full&magic=1-55", code.answer("123456"))

        val push = FortiReply.read(200, "ret=2,reqid=77,polid=1-1-9,grp=G,portal=full,magic=1-55,tokeninfo=ftm_push,chal_msg=", "sam", "") as FortiReply.Asks
        assertTrue(push.push)
        assertEquals("username=sam&code=&realm=&reqid=77&polid=1-1-9&grp=G&portal=full&ftmpush=1", push.answer(null))

        val page = """<html><form action="/remote/logincheck"><b>Code from the SMS</b><input type="hidden" name="magic" value="1&amp;2"><input type='password' name='credential'></form>"""
        val html = FortiReply.read(401, page, "sam", "") as FortiReply.Asks
        assertEquals("Code from the SMS", html.message)
        assertEquals("magic=1%262&credential=9", html.answer("9"))
    }

    @Test
    fun readsRefusals() {
        fun why(code: Int, body: String) = (FortiReply.read(code, body, "sam", "") as FortiReply.Refused).why
        assertEquals("", why(405, "<html>Not allowed</html>"))
        assertEquals("", why(200, "ret=0,redir=/remote/login?&err=sslvpn_login_permission_denied&lang=en"))
        assertEquals("the password has expired", why(200, "ret=0,redir=/remote/login?&err=sslvpn_login_password_expired&lang=en"))
    }

    @Test
    fun readsTheSettings() {
        val s = FortiSettings.parse(SETTINGS)!!
        assertEquals("10.0.0.7", s.ip)
        assertEquals(listOf("10.0.0.53", "10.0.0.54"), s.dns)
        assertEquals(listOf("10.11.1.0/24"), s.only)
        assertTrue(s.canReturn)
        assertNull(FortiSettings.parse("<html>login</html>"))
    }

    @Test
    fun findsTheRealm() {
        assertEquals("", fortiRealm("", "/"))
        assertEquals("staff", fortiRealm("", "/staff"))
        assertEquals("staff", fortiRealm("", "/remote/login?realm=staff"))
        assertEquals("", fortiRealm("", "/remote/login"))
        assertEquals("other", fortiRealm("other", "/staff"))
        assertThrows(VpnConfigException::class.java) { fortiRealm("", "/a/b") }
    }

    /** IKEv2's plain question: the password first, and then codes from the user. */
    @Test
    fun asksForCodesInIkev2() {
        fun question(text: String) = byteArrayOf(1, 1, 0, 0, 6) + text.toByteArray()
        val eap = Eap("sam", "secret") { _, hint -> if (hint == "Token") "123456" else null }
        assertEquals("secret", eap.answer(question("Password"))!!.drop(5).toByteArray().decodeToString())
        assertEquals("123456", eap.answer(question("Token"))!!.drop(5).toByteArray().decodeToString())
        assertThrows(VpnConfigException::class.java) { eap.answer(question("Other")) }
        val alone = Eap("sam", "secret").also { it.answer(question("Password")) }
        assertThrows(VpnConfigException::class.java) { alone.answer(question("Token")) }
    }

    /** Signs in with a code, carries a packet, and comes back without signing in again after the connection drops. */
    @Test
    fun connectsOverSslVpn() {
        val store = PppTest().store
        val context = SSLContext.getInstance("TLS").apply {
            init(KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, "testtest".toCharArray()) }.keyManagers, null, null)
        }
        val pin = ServerTrust.fingerprint(store.getCertificate("a") as X509Certificate)
        val asked = LinkedBlockingQueue<String>()
        val tunnels = LinkedBlockingQueue<Socket>()
        context.serverSocketFactory.createServerSocket(0, 20, InetAddress.getLoopbackAddress()).use { listener ->
            thread(isDaemon = true) {
                runCatching {
                    while (true) {
                        val s = listener.accept()
                        thread(isDaemon = true) { runCatching { s.use { serve(it, asked, tunnels) } } }
                    }
                }
            }
            fun client(password: String) = FortiSslClient("127.0.0.1", listener.localPort, "sam", password, "staff", pin, Dialer(), "test", { _, _ -> "123456" })

            val wrong = client("wrong")
            assertThrows(VpnConfigException::class.java) { wrong.connect() }
            wrong.close()
            asked.clear()

            repeat(2) { round ->
                val right = client("p&ss")
                val address = right.connect()
                assertEquals("10.0.0.7", address.ip)
                assertEquals(listOf("10.0.0.53", "10.0.0.54"), address.dns)
                assertEquals(if (round == 0) 2 else 0, asked.count { it == "/remote/logincheck" })
                asked.clear()
                val packet = ByteArray(100) { if (it == 0) 0x45 else it.toByte() }
                val out = LinkedBlockingQueue(listOf(packet))
                val back = LinkedBlockingQueue<ByteArray>()
                right.start(object : PacketPipe {
                    override fun read(buf: ByteArray, offset: Int, timeoutMs: Int): Int {
                        val p = out.poll(50, TimeUnit.MILLISECONDS) ?: return 0
                        p.copyInto(buf, offset)
                        return p.size
                    }

                    override fun write(buf: ByteArray, offset: Int, length: Int) {
                        back += buf.copyOfRange(offset, offset + length)
                    }
                })
                assertArrayEquals(packet, back.poll(5, TimeUnit.SECONDS))
                assertTrue(right.isAlive())
                tunnels.poll(5, TimeUnit.SECONDS)!!.close()
                val until = System.nanoTime() + 5_000_000_000
                while (right.isAlive() && System.nanoTime() < until) Thread.sleep(20)
                assertFalse(right.isAlive())
                assertFalse("a dropped connection is tried again", right.ended)
                right.close()
            }
        }
    }

    private fun serve(s: Socket, asked: LinkedBlockingQueue<String>, tunnels: LinkedBlockingQueue<Socket>) {
        val input = DataInputStream(s.getInputStream())
        val out = s.getOutputStream()
        fun answer(code: Int, body: String, header: String = "") = out.write("HTTP/1.1 $code X\r\n${header}Content-Length: ${body.length}\r\n\r\n$body".toByteArray())
        while (true) {
            val path = input.httpLine().split(' ')[1]
            val headers = generateSequence { input.httpLine().ifEmpty { null } }.toList()
            val length = headers.firstOrNull { it.startsWith("Content-Length:") }?.substringAfter(':')?.trim()?.toInt() ?: 0
            val body = ByteArray(length).also(input::readFully).decodeToString()
            val known = "Cookie: SVPNCOOKIE=a+b/c==" in headers
            asked += path
            when {
                path == "/remote/logincheck" && body == "username=sam&credential=p%26ss&realm=staff&ajax=1&just_logged_in=1" -> answer(200, "ret=2,reqid=7,magic=1,tokeninfo=")
                path == "/remote/logincheck" && body == "username=sam&code=123456&realm=staff&reqid=7&magic=1" -> answer(200, "ret=1,redir=/", "Set-Cookie: SVPNCOOKIE=a+b/c==; path=/; secure\r\n")
                path == "/remote/logincheck" -> answer(405, "")
                !known -> answer(403, "")
                path == "/remote/fortisslvpn_xml" -> answer(200, SETTINGS)
                path == "/remote/sslvpn-tunnel" -> {
                    tunnels += s
                    return carry(input, out)
                }
                else -> answer(404, "")
            }
        }
    }

    /** PPP without a sign-in, in FortiGate's frames, that sends each packet back. */
    private fun carry(input: DataInputStream, out: java.io.OutputStream) {
        fun send(p: ByteArray) = out.write(Bytes().short(p.size + 6).short(0x5050).short(p.size).add(p).done())
        fun control(protocol: Int, code: Int, id: Int, data: ByteArray) = send(Bytes().short(0xFF03).short(protocol).byte(code).byte(id).short(4 + data.size).add(data).done())
        control(0xC021, 1, 1, byteArrayOf(1, 4, 5, 0x4A))
        while (true) {
            val head = ByteArray(6).also(input::readFully)
            check(head.getShort(2) == 0x5050 && head.getShort(0) == head.getShort(4) + 6)
            val p = ByteArray(head.getShort(4)).also(input::readFully)
            val protocol = p.getShort(2)
            if (protocol == 0x21) {
                send(p)
                continue
            }
            if (p[4].toInt() != 1) continue
            val data = p.copyOfRange(8, p.size)
            val ours = byteArrayOf(3, 6, 10, 0, 0, 7)
            when {
                protocol == 0xC021 -> {
                    control(protocol, 2, p[5].toInt(), data)
                    control(0x8021, 1, 1, byteArrayOf(3, 6, 10, 0, 0, 1))
                }
                data.size > 6 -> control(protocol, 4, p[5].toInt(), data.copyOfRange(6, data.size))
                data.contentEquals(ours) -> control(protocol, 2, p[5].toInt(), data)
                else -> control(protocol, 3, p[5].toInt(), ours)
            }
        }
    }

    private companion object {
        val SETTINGS = """<?xml version='1.0' encoding='utf-8'?><sslvpn-tunnel ver='2' dtls='1' patch='1'><auth-ses check-src-ip='1' tun-connect-without-reauth='1' tun-user-ses-timeout='240' />
            <ipv4><dns ip='10.0.0.53' /><dns ip="10.0.0.54" domain="corp.example"/><split-dns domains='a.example' dnsserver1='10.9.9.9' /><assigned-addr ipv4='10.0.0.7' />
            <split-tunnel-info><addr ip='10.11.1.0' mask='255.255.255.0' /></split-tunnel-info><split-tunnel-info negate='1'><addr ip='1.2.3.4' mask='255.255.255.255' /></split-tunnel-info></ipv4>
            <ipv6><dns ipv6='cafe::1' /></ipv6></sslvpn-tunnel>"""
    }
}
