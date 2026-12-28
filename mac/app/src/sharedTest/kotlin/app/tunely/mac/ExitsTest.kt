package app.tunely.mac

import app.tunely.Host
import app.tunely.data.AppRoutes
import app.tunely.data.Exit
import app.tunely.data.LogBus
import app.tunely.data.Store
import app.tunely.vpn.Socks5Client
import java.io.File
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.nio.file.Files
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Apps that may only go out by one network of the computer. */
class ExitsTest {
    private val dir: File = Files.createTempDirectory("tunely").toFile()
    private val card = Card("usb0", "USB network", CardKind.USB, "192.168.8.100", 24, "192.168.8.1", listOf("192.168.8.1"))

    init {
        Host.current = MacHost(dir, File(dir, "xray"), { ByteArray(32) }, vpn = FakeHelper(dir).vpn)
        freshStore()
    }

    @Test fun aGatewayIsAnotherAddressInTheSameNetwork() {
        assertTrue(card.reaches("192.168.8.1"))
        assertFalse(card.reaches("192.168.8.100"))
        assertFalse(card.reaches("192.168.9.1"))
        assertTrue(card.copy(prefix = 16).reaches("192.168.9.1"))
        for (no in listOf("", "192.168.8", "192.168.8.256", "192.168.8.x", "fe80::1")) assertFalse(no, card.reaches(no))
    }

    /** Over the card that leads back here, which every computer has. */
    @Test fun theWayIsThereOnlyWhileItsNetworkIs() {
        val program = File(System.getProperty("tunely.xray").orEmpty())
        assumeTrue("no Xray", program.isFile)
        assumeFalse("its name there is not the one that Java says", System.getProperty("os.name").startsWith("Windows"))
        val web = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) { runCatching { while (true) web.accept().use { it.getOutputStream().write("hello".toByteArray()) } } }
        val name = NetworkInterface.networkInterfaces().filter { it.isLoopback }.findFirst().get().name
        val here = card.copy(name = name, address = "127.0.0.1", prefix = 8)
        var address: String? = null
        val exits = Exits(program, { listOf(here) }, { address })
        val exit = Exit(name, "Here")
        fun fetch() = Socks5Client.connect(exits.port(exit), "127.0.0.1", web.localPort, 5_000).use { it.getInputStream().readBytes().decodeToString() }
        try {
            exits.sync(listOf(exit))
            assertEquals(-1, exits.port(exit))
            assertTrue(LogBus.lines.value.any { "Apps that may only use Here have no internet" in it.text })

            address = "127.0.0.1"
            exits.check()
            assertEquals("hello", fetch())
            // Gone from one moment to the next, before anybody has looked.
            address = null
            assertEquals(-1, exits.port(exit))
            exits.check()
            address = "127.0.0.1"
            assertEquals(-1, exits.port(exit))
            exits.check()
            assertEquals("hello", fetch())
            exits.sync(emptyList())
            assertEquals(-1, exits.port(exit))
        } finally {
            exits.close(); web.close()
        }
    }

    @Test fun anotherGatewayIsMadeByTheHelper() {
        val told = ArrayList<List<Gate>>()
        var address: String? = card.address
        val exits = Exits(File(dir, "xray"), { listOf(card) }, { address }) { told += it }
        val (second, wrong) = listOf("192.168.8.2", "10.0.0.1").map { Exit(card.name, card.title, it) }
        exits.sync(listOf(second, second.copy(name = "Modem"), wrong))
        assertEquals(-1, exits.port(wrong))
        if (!Os.GATEWAYS) {
            assertEquals(-1, exits.port(second))
            assertEquals(emptyList<List<Gate>>(), told)
            return
        }
        assertEquals(listOf(Gate(exits.port(second), card, "192.168.8.2")), told.single())
        exits.check()
        assertEquals(1, told.size)
        address = null
        exits.check()
        assertEquals(-1, exits.port(second))
        assertEquals(emptyList<Gate>(), told.last())
    }

    @Test fun anotherWayForAnAppEndsItsNetwork() {
        val modem = Exit("no-such-card", "USB network")
        fun routed() = Store.vault.value.appRoutes.routed
        try {
            Store.setExit(Here.MAIL, modem)
            assertEquals(mapOf(Here.MAIL to modem), routed())
            assertEquals(AppRoutes.DIRECT, Store.vault.value.appRoutes.apps[Here.MAIL])
            Store.setApp(Here.MAIL, AppRoutes.DIRECT)
            assertEquals(emptyMap<String, Exit>(), routed())
            Store.setExits(modem, listOf(Here.MAIL, Here.SLACK))
            Store.setApp(Here.SLACK, null)
            assertEquals(setOf(Here.MAIL), Store.vault.value.appRoutes.exits.keys)
        } finally {
            Store.setApp(Here.MAIL, null)
        }
    }
}
