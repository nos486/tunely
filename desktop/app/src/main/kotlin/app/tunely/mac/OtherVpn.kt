package app.tunely.mac

import java.io.File
import java.net.NetworkInterface

/**
 * A VPN that has this PC's traffic and is not Tunely's. [id] is how the system can turn it off: the name
 * of one of Windows' own, or a connection of NetworkManager on Linux. Null for others.
 */
data class OtherVpn(val name: String? = null, val id: String? = null, val sure: Boolean = false) {
    companion object {
        fun read(): OtherVpn? = runCatching { if (Os.windows) windows() else linux() }.getOrNull()

        private fun windows(): OtherVpn? {
            val main = Windows.mainAdapter()?.takeIf { it.isTunnel && it.name != Helper.TUNNEL } ?: return null
            return OtherVpn(main.name, main.name.takeIf { main.isWindowsOwnVpn }, sure = true)
        }

        private fun linux(): OtherVpn? {
            val card = cardOf(run("ip", "-4", "route", "get", "1.1.1.1").output)?.takeIf { it != Helper.TUNNEL } ?: return null
            // 65534 is a tunnel of a program or WireGuard's, 512 is PPP.
            val type = runCatching { File("/sys/class/net/$card/type").readText().trim() }.getOrNull()
            if (type != "65534" && type != "512" && !File("/sys/class/net/$card/tun_flags").exists()) return null
            val list = runCatching { run("nmcli", "-t", "-f", "UUID,TYPE,DEVICE,NAME", "connection", "show", "--active").output }.getOrDefault("")
            return connection(list, card)?.let { (id, name) -> OtherVpn(name, id, sure = true) } ?: OtherVpn(card, sure = true)
        }

        internal fun cardOf(route: String): String? = Regex("""\bdev (\S+)""").find(route)?.groupValues?.get(1)

        /**
         * The id and the name of what is on [card]. NetworkManager lists the VPN of a plugin with the network
         * card under it, and its tunnel, if at all, as a connection of the type tun, which is not the one to turn off.
         */
        internal fun connection(list: String, card: String): Pair<String, String>? {
            val all = list.lines().map { it.split(':', limit = 4) }.filter { it.size == 4 }
            val one = all.singleOrNull { it[1] == "vpn" } ?: all.firstOrNull { it[2] == card && it[1] != "tun" }
            return one?.let { it[0] to it[3].replace("\\:", ":") }
        }

        /** Turns [vpn] off, and waits until it is. False if it stays. */
        fun turnOff(vpn: OtherVpn): Boolean {
            val id = vpn.id ?: return false
            runCatching { if (Os.windows) run("rasdial.exe", id, "/disconnect", timeoutSec = 30) else run("nmcli", "connection", "down", id, timeoutSec = 30) }
            repeat(20) {
                if (read() == null) return true
                Thread.sleep(250)
            }
            return false
        }

        /** Changes when a VPN comes or goes. Takes no other program, so it can be looked at often. */
        fun trace(): Set<String> = runCatching {
            NetworkInterface.networkInterfaces().filter { it.isUp && !it.isLoopback }
                .map { card -> card.name + card.interfaceAddresses.map { it.address.hostAddress } }.toList().toSet()
        }.getOrDefault(emptySet())
    }
}
