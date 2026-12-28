package app.tunely.mac

import app.tunely.data.Used
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.IPHlpAPI
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.Shell32
import com.sun.jna.platform.win32.ShellAPI
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinError
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.io.IOException

/** What Tunely asks Windows itself. The places in its structures are those of 64-bit Windows. */
internal object Windows {
    class Adapter(val index: Int, val name: String, val about: String, val type: Int, val up: Boolean, val dns: List<String>, val address: String? = null, val prefix: Int = 0) {
        /** Made by a program and not a card in this PC: of a VPN, or of virtual machines. */
        val isTunnel get() = type == PPP || type == VIRTUAL || type == TUNNEL
        val isWindowsOwnVpn get() = type == PPP
    }

    class Route(val isDefault: Boolean, val card: Int, val metric: Int, val gateway: String = "", val to: String = "", val length: Int = 0)

    private interface IpHelper : StdCallLibrary {
        fun GetAdaptersAddresses(family: Int, flags: Int, reserved: Pointer?, out: Pointer, size: IntByReference): Int
        fun GetIpForwardTable(out: Pointer?, size: IntByReference, order: Boolean): Int
        fun GetExtendedTcpTable(out: Pointer?, size: IntByReference, order: Boolean, family: Int, kind: Int, reserved: Int): Int
        fun InitializeIpForwardEntry(row: Pointer)
        fun CreateIpForwardEntry2(row: Pointer): Int
        fun DeleteIpForwardEntry2(row: Pointer): Int
        fun GetBestInterface(address: Int, index: IntByReference): Int
    }

    private val ip by lazy { Native.load("iphlpapi", IpHelper::class.java) }

    private const val PPP = 23
    private const val VIRTUAL = 53
    private const val TUNNEL = 131
    /** The table of the connections, with the process of each. */
    private const val CONNECTIONS = 4
    private const val ESTABLISHED = 5
    /** There is no other route to these addresses, so it only serves to know them by. */
    private const val HOP_METRIC = 21700
    private const val ERROR_OBJECT_ALREADY_EXISTS = 5010

    fun adapters(): List<Adapter> {
        val size = IntByReference(32 * 1024)
        lateinit var memory: Memory
        for (attempt in 0..4) {
            memory = Memory(size.value.toLong())
            // IPv4, without the lists of anycast and multicast addresses.
            when (val e = ip.GetAdaptersAddresses(2, 0x2 or 0x4, null, memory, size)) {
                0 -> break
                WinError.ERROR_BUFFER_OVERFLOW -> if (attempt == 4) throw IOException("Windows did not tell its network cards")
                WinError.ERROR_NO_DATA -> return emptyList()
                else -> throw IOException("Windows did not tell its network cards: error $e")
            }
        }
        val all = ArrayList<Adapter>()
        var a: Pointer? = memory
        while (a != null) {
            val dns = ArrayList<String>()
            var own = a.getPointer(24)
            while (own != null && own.getPointer(16).getShort(0).toInt() != 2) own = own.getPointer(8)
            var server = a.getPointer(48)
            while (server != null) {
                val at = server.getPointer(16)
                if (at.getShort(0).toInt() == 2) dns += ipv4(at, 4)
                server = server.getPointer(8)
            }
            all += Adapter(a.getInt(4), a.getPointer(72).getWideString(0), a.getPointer(64).getWideString(0), a.getInt(100), a.getInt(104) == 1, dns, own?.getPointer(16)?.let { ipv4(it, 4) }, own?.getByte(56)?.toInt() ?: 0)
            a = a.getPointer(8)
        }
        return all
    }

    private fun ipv4(at: Pointer, offset: Long) = at.getByteArray(offset, 4).joinToString(".") { "${it.toInt() and 0xFF}" }

    /** All that went over the card with the number [index] so far. */
    fun bytes(index: Int): Used {
        val row = IPHlpAPI.MIB_IF_ROW2().apply { InterfaceIndex = index }
        val e = IPHlpAPI.INSTANCE.GetIfEntry2(row)
        if (e != 0) throw IOException("Windows did not tell what goes over the network card: error $e")
        return Used(up = row.OutOctets, down = row.InOctets)
    }

    /** Those of IPv4. The metric is that of the route and of its card together. */
    fun routes(): List<Route> {
        val size = IntByReference(0)
        ip.GetIpForwardTable(null, size, false)
        for (attempt in 0..4) {
            val m = Memory(size.value.toLong().coerceAtLeast(64))
            when (val e = ip.GetIpForwardTable(m, size, false)) {
                0 -> return List(m.getInt(0)) { i ->
                    val r = 4L + i * 56
                    Route(m.getInt(r) == 0 && m.getInt(r + 4) == 0, m.getInt(r + 16), m.getInt(r + 36), ipv4(m.share(r + 12), 0), ipv4(m.share(r), 0), Integer.bitCount(m.getInt(r + 4)))
                }
                WinError.ERROR_INSUFFICIENT_BUFFER -> continue
                WinError.ERROR_NO_DATA -> return emptyList()
                else -> throw IOException("Windows did not tell its routes: error $e")
            }
        }
        return emptyList()
    }

    /** Makes the route to the one address [to] by [gateway] over [card], or takes it away. Takes an administrator. */
    fun hop(add: Boolean, to: String, gateway: String, card: Int): Boolean {
        fun bytes(ip: String) = ip.split('.').map { it.toInt().toByte() }.toByteArray()
        // MIB_IPFORWARD_ROW2
        val row = Memory(104)
        ip.InitializeIpForwardEntry(row)
        row.setInt(8, card)
        row.setShort(12, 2)
        row.write(16, bytes(to), 0, 4)
        row.setByte(40, 32)
        row.setShort(44, 2)
        row.write(48, bytes(gateway), 0, 4)
        row.setInt(84, HOP_METRIC)
        row.setInt(88, 3)
        val e = if (add) ip.CreateIpForwardEntry2(row) else ip.DeleteIpForwardEntry2(row)
        return e == 0 || e == if (add) ERROR_OBJECT_ALREADY_EXISTS else WinError.ERROR_NOT_FOUND
    }

    /** Takes all of them away, which only the metric tells from others. */
    fun dropHops() = routes().filter { it.length == 32 && it.metric in HOP_METRIC..HOP_METRIC + 9999 }.forEach { hop(false, it.to, it.gateway, it.card) }

    /** The process whose end of a connection is at 127.0.0.1:[port], or null if there is none. */
    fun processAt(port: Int): Long? {
        val size = IntByReference(0)
        ip.GetExtendedTcpTable(null, size, false, 2, CONNECTIONS, 0)
        for (attempt in 0..4) {
            // More may have come since it told the size.
            size.value += 4096
            val m = Memory(size.value.toLong())
            when (val e = ip.GetExtendedTcpTable(m, size, false, 2, CONNECTIONS, 0)) {
                0 -> return (0 until m.getInt(0)).map { 4L + it * 24 }.firstOrNull { r ->
                    // The address and the port are in the order of the network.
                    m.getInt(r) == ESTABLISHED && m.getByte(r + 4).toInt() == 127 && (m.getByte(r + 8).toInt() and 0xFF shl 8 or (m.getByte(r + 9).toInt() and 0xFF)) == port
                }?.let { m.getInt(it + 20).toLong() and 0xFFFFFFFFL }
                WinError.ERROR_INSUFFICIENT_BUFFER -> continue
                else -> throw IOException("Windows did not tell its connections: error $e")
            }
        }
        return null
    }

    /** The card over which this PC reaches the internet now. */
    fun mainAdapter(): Adapter? {
        val index = IntByReference()
        // 1.1.1.1 reads the same in either order.
        if (ip.GetBestInterface(0x01010101, index) != 0) return null
        return adapters().firstOrNull { it.index == index.value }
    }

    /**
     * Starts [command] after Windows has asked the user whether it may change this PC. The result says how it
     * ended, and is null while it runs.
     */
    fun startAsAdministrator(command: List<String>): () -> Finished? {
        val info = ShellAPI.SHELLEXECUTEINFO().apply {
            fMask = SEE_MASK_NOCLOSEPROCESS or SEE_MASK_NOASYNC
            lpVerb = "runas"
            lpFile = command.first()
            lpParameters = command.drop(1).joinToString(" ", transform = ::quoted)
            nShow = WinUser.SW_HIDE
        }
        if (!Shell32.INSTANCE.ShellExecuteEx(info)) {
            val e = Native.getLastError()
            return { Finished(if (e == WinError.ERROR_CANCELLED) Vpn.REFUSED else e, "Windows' error $e") }
        }
        val process = info.hProcess
        return {
            val code = IntByReference()
            if (process == null || !Kernel32.INSTANCE.GetExitCodeProcess(process, code) || code.value == WinBase.STILL_ACTIVE) null
            else Finished(code.value, "")
        }
    }

    /** As programs take a line apart into words. */
    internal fun quoted(word: String): String =
        if (word.isNotEmpty() && word.none { it.isWhitespace() || it == '"' }) word
        else "\"" + word.replace(Regex("""(\\*)"""")) { it.groupValues[1].repeat(2) + "\\\"" }.replace(Regex("""(\\+)$""")) { it.value.repeat(2) } + "\""

    private const val SEE_MASK_NOCLOSEPROCESS = 0x40
    private const val SEE_MASK_NOASYNC = 0x100
}
